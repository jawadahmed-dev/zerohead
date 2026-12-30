//! Only the server holding server.lock recovers renderers. Unlike managed sessions these
//! never reuse a profile. Two matching records bind a short, private temporary directory
//! to the installation that created it. Chromium needs short Unix socket paths.
use super::*;
use crate::runtime::{query_process_start_token, runtime_metadata_dir};
use process_wrap::tokio::ChildWrapper;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use sysinfo::UpdateKind;

const PREFIX: &str = "zerohead-page-";
const MARKER: &str = "renderer.json";

fn root(home: &Path) -> PathBuf {
    runtime_metadata_dir(home).join("pages")
}

fn ordinary(path: &Path) -> bool {
    let Ok(meta) = path.symlink_metadata() else {
        return false;
    };
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if meta.file_attributes() & 0x400 != 0 {
            return false;
        }
    }
    meta.is_dir()
}

fn safe_root(dir: &Path) -> bool {
    dir.ancestors().take(3).all(ordinary)
}

pub(super) struct Workspace {
    folder: tempfile::TempDir,
    marker: Option<PathBuf>,
    pub profile: PathBuf,
    pub temp: PathBuf,
}

impl Workspace {
    pub fn new(home: Option<&Path>) -> Result<Self> {
        let mut builder = tempfile::Builder::new();
        builder.prefix(PREFIX).rand_bytes(20);
        let folder = builder.tempdir()?;
        let marker = if let Some(home) = home {
            let dir = root(home);
            fs::create_dir_all(&dir)?;
            if !safe_root(&dir) {
                return Err(BrowserError::PageProfile);
            }
            Some(dir.join(folder.path().file_name().ok_or_else(failed)?))
        } else {
            None
        };
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            fs::set_permissions(folder.path(), fs::Permissions::from_mode(0o700))?;
        }
        let profile = folder.path().to_owned();
        let temp = folder.path().join("tmp");
        fs::create_dir(&temp)?;
        Ok(Self {
            folder,
            marker,
            profile,
            temp,
        })
    }

    pub fn track(&self, pid: u32) -> Result<()> {
        let record = Owner {
            pid,
            start: query_process_start_token(pid).ok_or_else(failed)?,
            profile: self.profile.clone(),
        };
        let data = serde_json::to_vec(&record)?;
        fs::write(self.folder.path().join(MARKER), &data)?;
        let marker = self.marker.as_ref().ok_or_else(failed)?;
        fs::create_dir(marker)?;
        fs::write(marker.join(MARKER), data)?;
        Ok(())
    }

    pub fn matches(&self, endpoint: &str) -> bool {
        let file = self.profile.join("DevToolsActivePort");
        if !ordinary(&self.profile)
            || !file
                .symlink_metadata()
                .is_ok_and(|m| m.is_file() && m.len() <= 1024)
        {
            return false;
        }
        let Ok(port) = fs::read_to_string(file) else {
            return false;
        };
        let mut lines = port.lines();
        let (Some(number), Some(path)) = (lines.next(), lines.next()) else {
            return false;
        };
        number.parse::<u16>().is_ok_and(|n| n != 0)
            && path.starts_with("/devtools/browser/")
            && endpoint == format!("ws://127.0.0.1:{number}{path}")
    }
}

impl Drop for Workspace {
    fn drop(&mut self) {
        if let Some(marker) = &self.marker
            && fs::remove_dir_all(self.folder.path()).is_ok()
        {
            let _ = fs::remove_file(marker.join(MARKER));
            let _ = fs::remove_dir(marker);
        }
    }
}

#[derive(Serialize, Deserialize)]
struct Owner {
    pid: u32,
    start: String,
    profile: PathBuf,
}

/// Leave any doubtful marker for another start. A process with a reused PID, a missing
/// start time or merely a similar argument must never receive a signal.
pub fn recover(home: &Path) {
    let dir = root(home);
    if !safe_root(&dir) {
        return;
    }
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let folder = entry.path();
        if !entry.file_name().to_string_lossy().starts_with(PREFIX) || !ordinary(&folder) {
            continue;
        }
        let marker = folder.join(MARKER);
        if !marker
            .symlink_metadata()
            .is_ok_and(|m| m.is_file() && m.len() < 65536)
        {
            continue;
        }
        let Ok(bytes) = fs::read(&marker) else {
            continue;
        };
        let Ok(record) = serde_json::from_slice::<Owner>(&bytes) else {
            continue;
        };
        if record.profile != std::env::temp_dir().join(entry.file_name())
            || record.pid == 0
            || !record.start.parse::<u64>().is_ok_and(|n| n != 0)
        {
            continue;
        }
        let Ok(mut system) = System::new() else {
            continue;
        };
        let pid = Pid::from_u32(record.pid);
        system.refresh_processes_specifics(
            ProcessesToUpdate::Some(&[pid]),
            true,
            ProcessRefreshKind::nothing().with_cmd(UpdateKind::Always),
        );
        let exact = format!("--user-data-dir={}", record.profile.display());
        let owned = system.process(pid).is_some_and(|process| {
            process.start_time().to_string() == record.start
                && process.cmd().iter().any(|v| v == exact.as_str())
                && process
                    .cmd()
                    .iter()
                    .any(|v| v == "--remote-debugging-port=0")
                && process.cmd().iter().any(|v| v == "--headless=new")
        });
        // A reboot may have cleared the temporary directory. With neither that directory
        // nor a matching renderer, only the installation's own stale record is left.
        if !owned
            && record
                .profile
                .symlink_metadata()
                .is_err_and(|e| e.kind() == std::io::ErrorKind::NotFound)
        {
            let _ = fs::remove_file(marker);
            let _ = fs::remove_dir(folder);
            continue;
        }
        let proof = record.profile.join(MARKER);
        if !ordinary(&record.profile)
            || !proof
                .symlink_metadata()
                .is_ok_and(|m| m.is_file() && m.len() == bytes.len() as u64)
            || !fs::read(proof).is_ok_and(|b| b == bytes)
        {
            continue;
        }
        if let Some(process) = system.process(pid) {
            if !owned {
                continue;
            }
            if !process.kill() {
                continue;
            }
            // Windows may still have profile files open. If cleanup fails the marker is
            // retained below so the next start can finish the job.
        }
        if fs::remove_dir_all(&record.profile).is_err() && record.profile.exists() {
            continue;
        }
        let _ = fs::remove_file(marker);
        let _ = fs::remove_dir(folder);
    }
}

/// The asynchronous path closes over CDP first. If the caller disappears halfway through,
/// kill the owned process group/job before TempDir drops, even during runtime shutdown.
pub(super) struct Child(pub Box<dyn ChildWrapper>);

impl Drop for Child {
    fn drop(&mut self) {
        if self.0.id().is_some() {
            let _ = self.0.start_kill();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Read;

    #[test]
    fn review2_profile_must_have_the_same_debug_endpoint() {
        let home = tempfile::tempdir().unwrap();
        let work = Workspace::new(Some(home.path())).unwrap();
        let address = "ws://127.0.0.1:5678/devtools/browser/abc";
        assert!(!work.matches(address));
        let file = work.profile.join("DevToolsActivePort");
        fs::write(&file, "5678\n/devtools/browser/another").unwrap();
        assert!(!work.matches(address));
        fs::write(file, "5678\n/devtools/browser/abc").unwrap();
        assert!(work.matches(address));
    }

    #[test]
    fn review2_recovery_only_ends_the_recorded_process_with_its_own_profile() {
        let home = tempfile::tempdir().unwrap();
        let work = Workspace::new(Some(home.path())).unwrap();
        let python = if cfg!(windows) { "python" } else { "python3" };
        let mut child = std::process::Command::new(python)
            .args(["-c", "import sys; print('x', flush=True); sys.stdin.read()"])
            .args(launch_args(work.profile.to_str().unwrap()))
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .spawn()
            .unwrap();
        child.stdout.take().unwrap().read_exact(&mut [0]).unwrap();
        let other = Workspace::new(Some(home.path())).unwrap();
        other.track(child.id()).unwrap();
        recover(home.path());
        assert!(child.try_wait().unwrap().is_none());
        assert!(other.profile.exists());
        work.track(child.id()).unwrap();
        let marker = work.marker.as_ref().unwrap().join(MARKER);
        let original = fs::read(&marker).unwrap();
        let mut record: Owner = serde_json::from_slice(&fs::read(&marker).unwrap()).unwrap();
        record.start = "1".into();
        fs::write(&marker, serde_json::to_vec(&record).unwrap()).unwrap();
        fs::write(
            work.profile.join(MARKER),
            serde_json::to_vec(&record).unwrap(),
        )
        .unwrap();
        recover(home.path());
        assert!(child.try_wait().unwrap().is_none());
        fs::write(&marker, &original).unwrap();
        fs::write(work.profile.join(MARKER), original).unwrap();
        recover(home.path());
        drop(child.stdin.take());
        assert!(!child.wait().unwrap().success());
        recover(home.path());
        assert!(!work.profile.exists());
        assert!(!other.profile.exists());
    }

    // PAGE3-6: after a crash and a restart of the computer the temporary folder is empty. The
    // record in the data folder is then of no use, and every later start keeps it and reads it.
    #[test]
    fn review3_a_record_whose_folder_is_gone_goes_too() {
        let home = tempfile::tempdir().unwrap();
        let work = Workspace::new(Some(home.path())).unwrap();
        work.track(std::process::id()).unwrap();
        let marker = work.marker.clone().unwrap();
        fs::remove_dir_all(&work.profile).unwrap();
        // As if the process had ended: nothing runs its destructor.
        std::mem::forget(work);
        recover(home.path());
        recover(home.path());
        assert!(!marker.exists(), "{}", marker.display());
    }
}
