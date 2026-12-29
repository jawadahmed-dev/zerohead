//! A portable copy of one installation (plan 61 §§5, 11). The payload is an ordinary GNU tar
//! ending in `manifest.json`; the outer file is binary age v1, passphrase mode.
//!
//! Library review: `age` is the Rust library behind rage (https://github.com/str4d/rage),
//! licensed MIT OR Apache-2.0; we use the MIT option. The project is maintained (0.11.5
//! maintenance release in July 2026, 0.13 in December); the 0.11 branch is labelled beta,
//! supports Rust 1.65 and provides the safe streaming Read/Write APIs needed here without
//! plugins, an external program, or unsafe code on our side. See https://docs.rs/age/0.11.5/.

#![forbid(unsafe_code)]

mod archive;
mod catalog;
mod database;
pub mod names;
mod restore;

use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

pub use age::secrecy::{ExposeSecret, SecretString};
pub use archive::{check, export, export_offline};
pub use catalog::plan;
pub use restore::{
    accept_start, apply_pending, checklist, completed_start, failed_start, installed, next_epoch,
    pending, prepare, prepare_replacing, preview, start_here, sweep,
};
use zerohead_core::{BackupPhase, BackupStatus};
use zerohead_store::Store;

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("{0} does not have a zerohead database layout. Choose another copy.")]
    Schema(String),
    #[error("Could not check the data for {0}. Repair it or choose another copy.")]
    Company(String),
    #[error("Git is missing. Install Git on this computer and try again.")]
    MissingGit,
    #[error("Could not save {0}. Check that it is readable and try again.")]
    Source(String),
    #[error("This computer already has data. Review what will be replaced and confirm first.")]
    Replace,
    #[error("There are no companies to save. Check which data folder you chose.")]
    Empty,
    #[error("Choose a password with at least 12 characters.")]
    ShortPassword,
    #[error("There is not enough space for {0}. Choose another disk or free up space.")]
    Space(String),
    #[error("This disk cannot hold a file this large. Choose another disk for {0}.")]
    FileSize(String),
    #[error("That password did not open this file. Check it and try again.")]
    Password,
    #[error("This file is damaged or incomplete. Choose another copy.")]
    Damaged,
    #[error("A newer zerohead made this file. Update zerohead before opening it.")]
    Newer,
    #[error(
        "This copy exceeds the size or file count limit. Move large folders out of the agent folders and try again."
    )]
    Limit,
    #[error("This copy contains a link or an unsafe file name.")]
    Unsafe,
    #[error(
        "This computer already has companies. Choose a computer without companies, or replace a restore before starting its agents."
    )]
    Companies,
    #[error("Choose a new file outside the zerohead data folder.")]
    Target,
    #[error("Enter a password to lock or open this file.")]
    EmptyPassword,
    #[error("Cancelled.")]
    Cancelled,
    #[error("Could not save the changes in an open task. Check its project folder and Git.")]
    Git,
    #[error("Could not read or write a file. Check the folder, permissions and free space.")]
    Io(#[from] std::io::Error),
    #[error("The database could not be copied or checked.")]
    Sql(#[from] rusqlite::Error),
    #[error("Could not open or update the zerohead data folder.")]
    Store(#[from] zerohead_store::StoreError),
    #[error("Restart zerohead to finish restoring your data.")]
    Pending,
    #[error(
        "Is zerohead still running on the other computer? Waiting work starts here immediately. Each computer counts its budget separately, so you could pay twice. Confirm to start here."
    )]
    Confirm,
    #[error("Approve this computer on your account before starting your agents here.")]
    Account,
}

pub type Result<T> = std::result::Result<T, Error>;

/// One job. Callbacks contain only fixed human-readable words and counts, never paths or secrets.
pub struct Progress<'a> {
    pub cancelled: &'a AtomicBool,
    pub report: &'a dyn Fn(BackupStatus),
}

impl Progress<'_> {
    fn poll(&self) -> Result<()> {
        if self.cancelled.load(Ordering::Acquire) {
            Err(Error::Cancelled)
        } else {
            Ok(())
        }
    }

    fn send(&self, phase: BackupPhase, bytes: u64, total_bytes: u64) -> Result<()> {
        self.poll()?;
        let message = match phase {
            BackupPhase::Copying if total_bytes > 0 => "Saving your data…",
            BackupPhase::Checking => "Checking the saved file…",
            BackupPhase::Restoring => "Setting up your data…",
            _ => "Counting files…",
        };
        (self.report)(BackupStatus {
            phase,
            bytes,
            total_bytes,
            message: message.into(),
            ..Default::default()
        });
        Ok(())
    }
}

/// The holder must own server.lock (or run in the server which does).
pub struct ExportHold(std::sync::Arc<Store>);

impl ExportHold {
    pub fn take(store: std::sync::Arc<Store>) -> Result<Self> {
        if pending(store.root()) {
            return Err(Error::Pending);
        }
        store.hold_agents(zerohead_core::HoldReason::Export, None)?;
        Ok(Self(store))
    }
}

impl Drop for ExportHold {
    fn drop(&mut self) {
        let _ = self.0.release_hold(zerohead_core::HoldReason::Export);
    }
}

fn private_dir(root: &Path) -> Result<tempfile::TempDir> {
    let dir = tempfile::Builder::new()
        .prefix(".saving-")
        .tempdir_in(root)?;
    zerohead_runner::platform::private::make_private(dir.path())?;
    Ok(dir)
}

pub fn password(value: String) -> Result<SecretString> {
    if value.trim().is_empty() || value.len() > 4096 {
        return Err(Error::EmptyPassword);
    }
    if value.trim().chars().count() < 12 {
        return Err(Error::ShortPassword);
    }
    Ok(value.into())
}

/// 120 independent random bits, grouped for copying by hand.
pub fn suggest_password() -> Result<String> {
    let mut bytes = [0u8; 24];
    getrandom::fill(&mut bytes)
        .map_err(|_| Error::Io(std::io::Error::other("randomness unavailable")))?;
    let alphabet: &[u8; 32] = b"abcdefghijkmnpqrstuvwxyz23456789";
    Ok(bytes
        .as_chunks::<4>()
        .0
        .iter()
        .map(|group| {
            group
                .iter()
                .map(|b| alphabet[(b & 31) as usize] as char)
                .collect::<String>()
        })
        .collect::<Vec<_>>()
        .join("-"))
}

fn sync_folder(path: &Path) -> Result<()> {
    #[cfg(unix)]
    std::fs::File::open(path)?.sync_all()?;
    #[cfg(not(unix))]
    let _ = path;
    Ok(())
}
