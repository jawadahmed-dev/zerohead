//! The lock, rather than a health check or a stale access file, decides who owns the data.

use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use zerohead_backup::{self as backup, ExportHold, ExposeSecret, Progress, SecretString};
use zerohead_client::RpcClient;
use zerohead_core::{BackupPhase, BackupStatus, HoldReason};
use zerohead_store::Store;

fn read_password(file: Option<PathBuf>, saving: bool) -> Result<SecretString> {
    if let Some(path) = file {
        let mut contents = String::new();
        File::open(path)?.take(4099).read_to_string(&mut contents)?;
        if contents.ends_with('\n') {
            contents.pop();
            if contents.ends_with('\r') {
                contents.pop();
            }
        }
        return Ok(backup::password(contents)?);
    }
    if saving {
        eprintln!(
            "We cannot open this file without the password. If you forget it, the file is lost."
        );
    }
    let password = backup::password(rpassword::prompt_password("Password: ")?)?;
    if saving && password.expose_secret() != rpassword::prompt_password("Type it again: ")? {
        bail!("The passwords do not match.");
    }
    Ok(password)
}

pub fn run(
    home: &Path,
    file: PathBuf,
    stop: Option<bool>,
    password_file: Option<PathBuf>,
) -> Result<()> {
    if std::env::var_os("ZEROHEAD_AGENT_SESSION").is_some() {
        bail!("Only the owner can save or restore a copy.");
    }
    let file = std::path::absolute(file)?;
    let password = read_password(password_file, stop.is_some())?;
    fs::create_dir_all(home)?;
    let lock = File::options()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(home.join("server.lock"))?;
    let rt = tokio::runtime::Runtime::new()?;
    match lock.try_lock() {
        Ok(()) => {
            let cancelled = Arc::new(AtomicBool::new(false));
            let flag = cancelled.clone();
            rt.spawn(async move {
                if tokio::signal::ctrl_c().await.is_ok() {
                    flag.store(true, Ordering::Release);
                }
            });
            let last = std::cell::Cell::new(None);
            let progress = Progress {
                cancelled: &cancelled,
                report: &|status| {
                    let now = (status.phase, status.bytes / (16 << 20));
                    if last.replace(Some(now)) != Some(now) {
                        show(&status);
                    }
                },
            };
            if backup::pending(home) {
                bail!("Restart zerohead to finish restoring your data.");
            }
            let store = Arc::new(Store::open(home)?);
            store.release_hold(HoldReason::Export)?;
            if stop.is_some() {
                let hold = ExportHold::take(store)?;
                let info = backup::export(&hold, &file, &password, &progress)?;
                for excluded in info.excluded {
                    eprintln!("Left out: {excluded}");
                }
                for task in info.uncommitted {
                    eprintln!("{}: {}", task.title, task.patch);
                }
                println!("Your file is saved and checked.");
            } else {
                backup::prepare(&store, &file, &password, &progress)?;
                drop(store);
                backup::apply_pending(home)?;
                let restored = Store::open(home)?;
                let checklist = backup::checklist(&restored)?;
                if !checklist.held {
                    bail!("Could not verify the hold on restored agents.");
                }
                println!(
                    "Your data is restored. Your agents are on hold. Open zerohead to finish setting up."
                );
            }
            Ok(())
        }
        Err(std::fs::TryLockError::WouldBlock) => rt.block_on(online(home, &file, stop, password)),
        Err(std::fs::TryLockError::Error(e)) => Err(e.into()),
    }
}

fn show(status: &BackupStatus) {
    if status.total_bytes == 0 {
        eprintln!("{}", status.message);
    } else {
        eprintln!(
            "{} {} of {} bytes",
            status.message, status.bytes, status.total_bytes
        );
    }
}

async fn online(
    home: &Path,
    file: &Path,
    stop: Option<bool>,
    password: SecretString,
) -> Result<()> {
    let access: Value = serde_json::from_slice(
        &fs::read(home.join("access.json"))
            .context("Wait for zerohead to finish starting, then try again.")?,
    )?;
    let address: std::net::SocketAddr = access["url"]
        .as_str()
        .and_then(|s| s.trim_end_matches('/').strip_prefix("http://"))
        .and_then(|s| s.parse().ok())
        .context("Could not find zerohead on this computer.")?;
    if !address.ip().is_loopback() || access["version"] != 1 || !access["token"].is_string() {
        bail!("Could not find zerohead on this computer.");
    }
    let (client, _, mut events, _) =
        RpcClient::connect_with_token(address, access["token"].as_str().unwrap()).await?;
    tokio::spawn(async move { while events.recv().await.is_some() {} });
    let mut params = json!({"path":file,"password":password.expose_secret()});
    let method = if let Some(stop) = stop {
        params["stop_runs"] = stop.into();
        "backup.start"
    } else {
        "restore.start"
    };
    let mut status: BackupStatus = client.call(method, &params).await?;
    drop(params);
    drop(password);
    loop {
        show(&status);
        match status.phase {
            BackupPhase::Done | BackupPhase::RestartNeeded => return Ok(()),
            BackupPhase::Failed | BackupPhase::Cancelled | BackupPhase::Idle => {
                bail!("The copy did not finish.")
            }
            _ => (),
        }
        let method = tokio::select! {
            _ = tokio::signal::ctrl_c() => "backup.cancel",
            () = tokio::time::sleep(Duration::from_millis(500)) => "backup.status",
        };
        status = client.call(method, &json!({})).await?;
    }
}
