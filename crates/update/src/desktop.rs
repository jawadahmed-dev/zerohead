//! Desktop releases use the server's signed statements. Only the last file in each
//! desktop index is for self-update. A system package may check but never replace itself.
use super::{Latest, PLATFORM, Release, Updater, is_sha256, parse_strict_version};
use std::fs;
use std::io;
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

    /// Download into a fresh sibling. No installed file changes before `replace`.
    pub fn stage_app(&self, release: &Release, app: &Path) -> io::Result<Staged> {
        let suffix = suffixes(PLATFORM).and_then(|s| s.last());
        if self.platform != format!("desktop-{PLATFORM}")
            || release.version <= self.current
            || !suffix.is_some_and(|s| release.file.ends_with(s))
            || app.is_symlink()
            || !launcher(app).is_file()
        {
            return Err(io::Error::other("wrong application"));
        }
        let parent = app.parent().ok_or_else(|| io::Error::other("no parent"))?;
        let work = tempfile::Builder::new()
            .prefix(".zerohead-")
            .tempdir_in(parent)?;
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
        if !launcher(&new).is_file() {
            return Err(io::Error::other("missing launcher"));
        }
        Ok(Staged {
            work,
            new,
            app: app.to_owned(),
            before: launcher(app).metadata()?.modified()?,
            version: release.version.to_string(),
        })
    }
}

fn launcher(app: &Path) -> PathBuf {
    if cfg!(windows) {
        app.join("zerohead-desktop.exe")
    } else if cfg!(target_os = "macos") {
        app.join("Contents/MacOS/zerohead")
    } else {
        app.to_owned()
    }
}

pub struct Staged {
    work: tempfile::TempDir,
    new: PathBuf,
    app: PathBuf,
    before: std::time::SystemTime,
    version: String,
}

impl Staged {
    /// Called by the separate helper only after the app has closed its pipe.
    pub fn replace(self) -> io::Result<()> {
        if launcher(&self.app).metadata()?.modified()? != self.before {
            return Err(io::Error::other("the app changed while waiting"));
        }
        let old = self.work.path().join("previous");
        let until = Instant::now() + Duration::from_secs(15);
        while let Err(err) = fs::rename(&self.app, &old) {
            if !cfg!(windows) || Instant::now() >= until {
                return Err(err);
            }
            std::thread::sleep(Duration::from_millis(100));
        }
        // No cleanup may delete the last working copy if a rename back fails.
        let work = self.work.keep();
        let result = fs::rename(&self.new, &self.app).and_then(|()| {
            probe(&self.app, &self.version).inspect_err(|_| {
                let _ = fs::rename(&self.app, &self.new);
            })
        });
        if result.is_err() {
            fs::rename(old, &self.app)?;
        }
        let _ = fs::remove_dir_all(work);
        result
    }
}

fn probe(app: &Path, version: &str) -> io::Result<()> {
    let empty = tempfile::tempdir()?;
    let mut child = Command::new(launcher(app))
        .current_dir(empty.path())
        .env("ZEROHEAD_APP_HOME", empty.path())
        .env("ZEROHEAD_HOME", empty.path().join("empty"))
        .env("APPIMAGE_EXTRACT_AND_RUN", "1")
        .args(["--check", version])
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
