//! Desktop releases use the server's signed statements. Only the last file in each
//! desktop index is for self-update. A system package may check but never replace itself.
use super::{Latest, PLATFORM, Release, Updater, is_sha256, parse_strict_version};
use std::fs;
use std::io::{self, Read, Seek};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, Instant};

fn suffixes(system: &str) -> Option<&'static [&'static str]> {
    match system {
        "windows-x86_64" => Some(&["-setup.exe"]),
        "macos-aarch64" => Some(&[".dmg", ".app.tar.gz"]),
        "linux-x86_64" => Some(&[".deb", ".rpm", ".AppImage"]),
        _ => None,
    }
}

pub(super) fn latest(text: &str, system: &str) -> Option<Latest> {
    let mut lines = text.lines();
    let version = parse_strict_version(lines.next()?.strip_prefix("version=")?)?;
    if lines.next()? != format!("app_version={version}") {
        return None;
    }
    let mut found = None;
    for suffix in suffixes(system)? {
        let file = format!("zerohead-desktop-{version}-{system}{suffix}");
        if lines.next()?.strip_prefix("file=")? != file {
            return None;
        }
        let sha256 = lines.next()?.strip_prefix("sha256=")?;
        if !is_sha256(sha256) {
            return None;
        }
        found = Some(Latest {
            version: version.clone(),
            file,
            sha256: sha256.to_owned(),
        });
    }
    if lines.next().is_some() { None } else { found }
}

impl Updater {
    pub fn desktop(mut self) -> Self {
        self.platform = format!("desktop-{}", self.platform);
        self.tuning.max_archive = 150_000_000;
        self
    }

    /// Download into a fresh sibling, and see there that it opens. No installed file changes before
    /// `replace`, so a computer that is switched off meanwhile still has the app it had.
    pub fn stage_app(&self, release: &Release, app: &Path) -> io::Result<Staged> {
        let suffix = suffixes(PLATFORM).and_then(|s| s.last());
        if self.platform != format!("desktop-{PLATFORM}")
            || release.version <= self.current
            || !suffix.is_some_and(|s| release.file.ends_with(s))
            || app.is_symlink()
            || !launcher(app).is_file()
            || !is_ours(app)?
        {
            return Err(io::Error::other("wrong application"));
        }
        let parent = app.parent().ok_or_else(|| io::Error::other("no parent"))?;
        let work = tempfile::Builder::new()
            .prefix(".zerohead-")
            .tempdir_in(parent)?;
        fs::write(work.path().join(OWNER), app.as_os_str().as_encoded_bytes())?;
        let archive = work.path().join("setup.exe");
        self.fetch_archive(release, &archive)
            .map_err(|e| io::Error::other(e.to_string()))?;
        let mut new = work.path().join("new");
        if cfg!(windows) {
            if !Command::new(archive)
                .args(["/S", "/STAGE"])
                .status()?
                .success()
            {
                return Err(io::Error::other("installer failed"));
            }
        } else if cfg!(target_os = "macos") {
            let gzip = flate2::read::GzDecoder::new(fs::File::open(archive)?);
            tar::Archive::new(gzip).unpack(work.path())?;
            new = work.path().join("zerohead.app");
        } else {
            fs::rename(archive, &new)?;
            super::make_executable(&new)?;
        }
        // Without the mark it would be the last update this computer gets.
        if !launcher(&new).is_file() || !is_ours(&new)? {
            return Err(io::Error::other("missing launcher"));
        }
        let before = launcher(app).metadata()?.modified()?;
        probe(&new, &release.version.to_string())?;
        Ok(Staged {
            work,
            new,
            app: app.to_owned(),
            before,
        })
    }
}

pub fn launcher(app: &Path) -> PathBuf {
    if cfg!(windows) {
        app.join("zerohead-desktop.exe")
    } else if cfg!(target_os = "macos") {
        app.join("Contents/MacOS/zerohead")
    } else {
        app.to_owned()
    }
}

/// What `scripts/desktop-linux.sh` writes at the end of our AppImage, behind its file system.
pub const APPIMAGE_MARK: &[u8] = b"\nzerohead-desktop-appimage-v1\n";

/// Whether an AppImage is ours. Its path comes from `APPIMAGE`, which another program can have set, so
/// the file itself has to say it before anything is written. Elsewhere the folder says it (`validate`
/// in `desktop/main.rs`).
pub fn is_ours(app: &Path) -> io::Result<bool> {
    if !cfg!(target_os = "linux") {
        return Ok(true);
    }
    let mut file = fs::File::open(app)?;
    let length = APPIMAGE_MARK.len() as u64;
    if file.metadata()?.len() < length {
        return Ok(false);
    }
    file.seek(io::SeekFrom::End(-(length as i64)))?;
    let mut end = Vec::new();
    file.take(length).read_to_end(&mut end)?;
    Ok(end == APPIMAGE_MARK)
}

pub struct Staged {
    work: tempfile::TempDir,
    new: PathBuf,
    app: PathBuf,
    before: std::time::SystemTime,
}

const OWNER: &str = "zerohead-staging-v1";

fn belongs(dir: &Path, app: &Path) -> bool {
    dir.parent() == app.parent()
        && dir.file_name().is_some_and(|name| {
            name.to_str()
                .is_some_and(|s| s.starts_with(".zerohead-") && s.len() == 16)
        })
        && !dir.is_symlink()
        && !dir.join(OWNER).is_symlink()
        && fs::read(dir.join(OWNER)).is_ok_and(|bytes| bytes == app.as_os_str().as_encoded_bytes())
}

/// Only under the helper lock. A name alone never authorizes deletion.
pub fn clean(app: &Path) -> io::Result<()> {
    if app.is_symlink() || !launcher(app).is_file() {
        return Err(io::Error::other("missing app"));
    }
    let parent = app.parent().ok_or_else(|| io::Error::other("no parent"))?;
    for entry in fs::read_dir(parent)?.flatten() {
        let path = entry.path();
        if belongs(&path, app) {
            let _ = fs::remove_dir_all(path);
        }
    }
    Ok(())
}

/// Puts the app back that was moved away when the computer was switched off.
#[cfg(windows)]
pub fn repair(app: &Path, dir: &Path) -> io::Result<()> {
    let previous = dir.join("previous");
    if !app.try_exists()? && belongs(dir, app) && !previous.is_symlink() && starts(&previous) {
        fs::rename(previous, app)?;
        let _ = fs::remove_dir_all(dir);
    }
    Ok(())
}

/// The app of before was made with Tauri, and its program has another name.
#[cfg(windows)]
pub fn starts(app: &Path) -> bool {
    launcher(app).is_file() || app.join("zerohead.exe").is_file()
}

/// The setup program for Windows works beside the app too, in a folder that `clean` knows.
#[cfg(windows)]
pub mod setup {
    use super::*;

    fn folder(app: &Path) -> PathBuf {
        app.with_file_name(".zerohead-setup1")
    }

    /// Repairs what an earlier setup left when it was cut short, and makes room to unpack into.
    pub fn begin(app: &Path) -> io::Result<()> {
        let work = folder(app);
        repair(app, &work)?;
        if work.is_symlink() {
            fs::remove_dir(&work)?;
        } else if work.try_exists()? {
            fs::remove_dir_all(&work)?;
        }
        fs::create_dir_all(&work)?;
        fs::write(work.join(OWNER), app.as_os_str().as_encoded_bytes())
    }

    /// False when the new app does not open here. Nothing was moved then. `arrange` gets the folder
    /// that the next login has to look at, right before the first move.
    pub fn finish(
        app: &Path,
        version: &str,
        arrange: impl FnOnce(&Path) -> io::Result<()>,
    ) -> io::Result<bool> {
        let work = folder(app);
        let new = work.join("new");
        if !belongs(&work, app) || new.is_symlink() {
            return Err(io::Error::other("not unpacked by this setup"));
        }
        if probe(&new, version).is_err() {
            let _ = fs::remove_dir_all(work);
            return Ok(false);
        }
        arrange(&work)?;
        swap(app, &new, &work.join("previous"))?;
        let _ = fs::remove_dir_all(work);
        Ok(true)
    }
}

impl Staged {
    #[cfg(windows)]
    pub fn directory(&self) -> &Path {
        self.work.path()
    }

    /// Called by the separate helper only after the app has closed its pipe.
    pub fn replace(self) -> io::Result<()> {
        if launcher(&self.app).metadata()?.modified()? != self.before || !is_ours(&self.app)? {
            return Err(io::Error::other("the app changed while waiting"));
        }
        #[cfg(unix)]
        {
            use rustix::fs::{CWD, RenameFlags, renameat_with};
            // An interrupted exchange always leaves one complete app at the original path.
            renameat_with(CWD, &self.new, CWD, &self.app, RenameFlags::EXCHANGE)?;
        }
        #[cfg(windows)]
        {
            // Between the two moves there is no app, and `repair` needs this folder then.
            let work = self.work.keep();
            swap(&self.app, &self.new, &work.join("previous"))?;
            let _ = fs::remove_dir_all(work);
        }
        Ok(())
    }
}

/// `previous` is the only copy of the old app between the two moves, and stays when it cannot be put back.
#[cfg(windows)]
fn swap(app: &Path, new: &Path, previous: &Path) -> io::Result<()> {
    let had = app.try_exists()?;
    if had {
        move_folder(app, previous)?;
    }
    move_folder(new, app).or_else(|error| {
        if had {
            move_folder(previous, app)?;
        }
        Err(error)
    })
}

#[cfg(windows)]
fn move_folder(from: &Path, to: &Path) -> io::Result<()> {
    let until = Instant::now() + Duration::from_secs(15);
    while let Err(err) = fs::rename(from, to) {
        if Instant::now() >= until {
            return Err(err);
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    Ok(())
}

fn probe(app: &Path, version: &str) -> io::Result<()> {
    let empty = tempfile::tempdir()?;
    let mut child = Command::new(launcher(app))
        .current_dir(empty.path())
        .env("ZEROHEAD_APP_HOME", empty.path())
        .env("ZEROHEAD_HOME", empty.path().join("empty"))
        .env("APPIMAGE_EXTRACT_AND_RUN", "1")
        .env("JAVA_TOOL_OPTIONS", "-Dapple.awt.UIElement=true")
        .args(["--check", "--offscreen", version])
        .stdout(std::process::Stdio::null())
        .spawn()?;
    let until = Instant::now() + Duration::from_secs(120);
    loop {
        if let Some(status) = child.try_wait()? {
            if status.success() && fs::read_to_string(empty.path().join("ready"))? == version {
                return Ok(());
            }
            break;
        }
        if Instant::now() >= until {
            let _ = child.kill();
            let _ = child.wait();
            break;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    Err(io::Error::other("the new window did not open"))
}
