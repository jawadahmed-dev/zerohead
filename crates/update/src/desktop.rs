//! Desktop releases use the server's signed statements. Only the last file in each
//! desktop index is for self-update. A system package may check but never replace itself.
use super::{Failure, Latest, PLATFORM, Release, Updater, is_sha256, parse_strict_version};
use semver::Version;
use sha2::{Digest as _, Sha256};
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
        // Twice what `scripts/desktop-common.sh` lets a release be. An installed app keeps this number, and
        // one that refused a larger release would never be updated again.
        self.tuning.max_archive = 500_000_000;
        // 250 MB over a slow line, and an end to one that is dead.
        self.tuning.archive_total = Duration::from_secs(60 * 60);
        self.tuning.archive_silence = Some(Duration::from_secs(60));
        self
    }

    /// Writes the folders it makes into this file, for [`clean_elsewhere`].
    pub fn noting(mut self, file: PathBuf) -> Self {
        self.notes = Some(file);
        self
    }

    /// Fetch and unpack beside the app, and see there that it opens. No installed file changes before
    /// `replace`, so a computer that is switched off meanwhile still has the app it had, and what was
    /// fetched is still there the next time.
    pub fn stage_app(&self, release: &Release, app: &Path) -> io::Result<Staged> {
        let work = self.fetch_app(release, app)?;
        let before = launcher(app).metadata()?.modified()?;
        let archive = work.join(&release.file);
        let unpacked = work.join("new");
        // Of a try that was cut short.
        if unpacked.try_exists()? {
            fs::remove_dir_all(&unpacked)?;
        }
        let new = if cfg!(windows) {
            unpacked
        } else if cfg!(target_os = "macos") {
            unpacked.join("zerohead.app")
        } else {
            archive.clone()
        };
        let staged = Staged {
            work,
            new,
            app: app.to_owned(),
            before,
            #[cfg(target_os = "linux")]
            sha256: release.sha256.clone(),
        };
        if cfg!(windows) {
            let status = Command::new(archive).args(["/S", "/STAGE"]).status()?;
            if status.code() == Some(NO_ROOM) {
                return Err(io::Error::new(
                    io::ErrorKind::StorageFull,
                    "no room to unpack it",
                ));
            }
            if !status.success() {
                return Err(io::Error::other("installer failed"));
            }
        } else if cfg!(target_os = "macos") {
            let gzip = flate2::read::GzDecoder::new(fs::File::open(archive)?);
            tar::Archive::new(gzip).unpack(staged.work.join("new"))?;
        } else {
            super::make_executable(&staged.new)?;
        }
        // Without the mark it would be the last update this computer gets.
        if !launcher(&staged.new).is_file() || !is_ours(&staged.new)? {
            return Err(io::Error::other("missing launcher"));
        }
        probe(&staged.new, &release.version.to_string())?;
        Ok(staged)
    }

    /// The folder beside the app with the release's file in it. One from an earlier try is used again when
    /// it still is what was signed, one that was cut off goes on where it was, and any other goes. See
    /// [`cut_off`] and [`no_room`] for an error.
    pub fn fetch_app(&self, release: &Release, app: &Path) -> io::Result<PathBuf> {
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
        // It gets its name only when it is complete and checked.
        let begun = format!("{}{PART}", release.file);
        let mut found = None;
        for work in staging(app)? {
            if found.is_some() {
                let _ = fs::remove_dir_all(work);
            } else if checksum(&work.join(&release.file)).is_ok_and(|sum| sum == release.sha256) {
                return Ok(work);
            } else if fs::symlink_metadata(work.join(&begun)).is_ok_and(|part| part.is_file()) {
                found = Some(work);
            } else {
                let _ = fs::remove_dir_all(work);
            }
        }
        let work = match found {
            Some(work) => work,
            None => self.make_folder(app)?,
        };
        let part = work.join(begun);
        let mut keep_part = true;
        let fetched = fs::File::options()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .open(&part)
            .and_then(|file| {
                self.fetch_into(release, file).map_err(|failure| {
                    let kind = match failure {
                        Failure::CouldNotReach { .. } => io::ErrorKind::ConnectionAborted,
                        Failure::Disk { kind, .. } => kind,
                        _ => {
                            keep_part = false;
                            io::ErrorKind::Other
                        }
                    };
                    io::Error::new(kind, failure)
                })
            })
            .and_then(|()| fs::rename(&part, work.join(&release.file)));
        if let Err(error) = fetched {
            // A cut line or a file in use can go on later. A full disk needs the room.
            let goes_on =
                keep_part && !no_room(&error) && part.metadata().is_ok_and(|part| part.len() > 0);
            if !goes_on {
                let _ = fs::remove_dir_all(work);
            }
            return Err(error);
        }
        Ok(work)
    }

    fn make_folder(&self, app: &Path) -> io::Result<PathBuf> {
        let parent = app.parent().ok_or_else(|| io::Error::other("no parent"))?;
        let work = tempfile::Builder::new().prefix(PREFIX).tempdir_in(parent)?;
        if let Some(notes) = &self.notes {
            let mut all = noted(notes);
            all.push(work.path().to_owned());
            let _ = note(notes, &all);
        }
        fs::write(work.path().join(OWNER), app.as_os_str().as_encoded_bytes())?;
        Ok(work.keep())
    }
}

/// Not the release's fault but the network's, the time's or the disk's: it is fetched again another time.
pub fn cut_off(error: &io::Error) -> bool {
    error.kind() == io::ErrorKind::ConnectionAborted
        || no_room(error)
        || matches!(
            error
                .get_ref()
                .and_then(|cause| cause.downcast_ref::<Failure>()),
            Some(Failure::Disk { .. })
        )
}

/// The disk took no more of it.
pub fn no_room(error: &io::Error) -> bool {
    use io::ErrorKind::{FileTooLarge, QuotaExceeded, StorageFull};
    matches!(error.kind(), StorageFull | QuotaExceeded | FileTooLarge)
}

/// What the setup program ends with when it has no room to unpack (`bundle/installer.nsi`).
const NO_ROOM: i32 = 4;

fn checksum(file: &Path) -> io::Result<String> {
    if file.is_symlink() {
        return Err(io::Error::other("a link"));
    }
    let mut hash = Sha256::new();
    let mut file = fs::File::open(file)?;
    let mut chunk = vec![0; 64 * 1024];
    loop {
        match file.read(&mut chunk)? {
            0 => return Ok(super::hex(&hash.finalize())),
            n => hash.update(&chunk[..n]),
        }
    }
}

/// Why an app can never be replaced where it is, in a word that the app knows. Looked at before anything
/// is fetched.
pub fn obstacle(app: &Path) -> Option<&'static str> {
    let folder = |error: &io::Error| {
        use io::ErrorKind::{PermissionDenied, ReadOnlyFilesystem};
        match error.kind() {
            PermissionDenied => Some("folder"),
            // The disk image that the app came in, for one.
            ReadOnlyFilesystem => Some("readonly"),
            _ => None,
        }
    };
    let trial = match tempfile::Builder::new()
        .prefix(PREFIX)
        .tempdir_in(app.parent()?)
    {
        Ok(trial) => trial,
        // A full disk, for one, can be another one tomorrow.
        Err(error) => return folder(&error),
    };
    #[cfg(unix)]
    {
        use rustix::fs::{Access, CWD, RenameFlags, access, renameat_with};
        use rustix::io::Errno;
        // An app that is a folder has to be ours to be moved into another folder.
        if app.is_dir()
            && let Err(error) = access(app, Access::WRITE_OK)
        {
            return folder(&error.into());
        }
        let (one, two) = (trial.path().join("one"), trial.path().join("two"));
        for file in [&one, &two] {
            fs::write(file, "").ok()?;
        }
        if let Err(error) = renameat_with(CWD, &one, CWD, &two, RenameFlags::EXCHANGE)
            && [Errno::INVAL, Errno::NOSYS, Errno::NOTSUP, Errno::OPNOTSUPP].contains(&error)
        {
            return Some("disk");
        }
    }
    drop(trial);
    None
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
    work: PathBuf,
    new: PathBuf,
    app: PathBuf,
    before: std::time::SystemTime,
    #[cfg(target_os = "linux")]
    sha256: String,
}

/// What was fetched stays for the next time.
impl Drop for Staged {
    fn drop(&mut self) {
        if belongs(&self.work, &self.app) {
            let _ = fs::remove_dir_all(self.work.join("new"));
        }
    }
}

const OWNER: &str = "zerohead-staging-v1";
const PREFIX: &str = ".zerohead-";
/// At the end of a file that is not all there yet.
const PART: &str = ".part";

fn belongs(dir: &Path, app: &Path) -> bool {
    dir.parent() == app.parent()
        && dir.file_name().is_some_and(|name| {
            name.to_str()
                .is_some_and(|s| s.starts_with(PREFIX) && s.len() == 16)
        })
        && plain(dir)
        && plain(&dir.join(OWNER))
        && fs::read(dir.join(OWNER)).is_ok_and(|bytes| bytes == app.as_os_str().as_encoded_bytes())
}

// A junction is a reparse point too, though not necessarily a symbolic link.
fn plain(path: &Path) -> bool {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return false;
    };
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const REPARSE_POINT: u32 = 0x400;
        meta.file_attributes() & REPARSE_POINT == 0
    }
    #[cfg(not(windows))]
    {
        !meta.is_symlink()
    }
}

/// The folders beside the app that an update made. Only under the helper lock. A name alone never
/// authorizes deletion.
fn staging(app: &Path) -> io::Result<Vec<PathBuf>> {
    if app.is_symlink() || !launcher(app).is_file() {
        return Err(io::Error::other("missing app"));
    }
    marked_folders(app)
}

fn marked_folders(app: &Path) -> io::Result<Vec<PathBuf>> {
    let parent = app.parent().ok_or_else(|| io::Error::other("no parent"))?;
    let all = fs::read_dir(parent)?.flatten().map(|entry| entry.path());
    Ok(all.filter(|path| belongs(path, app)).collect())
}

/// Takes away what an update left, but for a file that was fetched for a later version than the
/// `running` one.
pub fn clean(app: &Path, running: &str) -> io::Result<()> {
    let running = parse_strict_version(running).ok_or_else(|| io::Error::other("no version"))?;
    for work in staging(app)? {
        let waits = fs::read_dir(&work)?
            .flatten()
            .filter_map(|entry| version_of(entry.file_name().to_str()?))
            .any(|version| version > running);
        let _ = fs::remove_dir_all(if waits { work.join("new") } else { work });
    }
    Ok(())
}

/// The folders that were made beside any app of this computer, a path in each line.
fn noted(notes: &Path) -> Vec<PathBuf> {
    let text = fs::read_to_string(notes).unwrap_or_default();
    text.lines().map(PathBuf::from).collect()
}

fn note(notes: &Path, all: &[PathBuf]) -> io::Result<()> {
    // Another path could not be found again, and it is no reason to stop.
    let lines = all.iter().filter_map(|path| path.to_str());
    let text: Vec<_> = lines.filter(|path| !path.contains('\n')).collect();
    fs::write(notes, text.join("\n"))
}

/// People move an AppImage or an app of a Mac, and then nothing beside it says what was fetched where it
/// was before. This takes away what [`Updater::noting`] wrote down when its app is not there any more, or
/// `all` of it. Only under the helper lock.
pub fn clean_elsewhere(notes: &Path, all: bool) -> io::Result<()> {
    let before = noted(notes);
    let stays = |work: &Path| {
        if work.parent().is_none_or(|parent| !parent.is_dir()) {
            // On a disk that is not connected now.
            return true;
        }
        let app = fs::read(work.join(OWNER)).ok();
        let Some(app) = app.and_then(|app| String::from_utf8(app).ok()) else {
            return false;
        };
        let app = PathBuf::from(app);
        if !belongs(work, &app) {
            return false;
        }
        // The only copy of an app between two moves is there for `repair`.
        if (!all && app.exists()) || (!launcher(&app).is_file() && work.join("previous").exists()) {
            return true;
        }
        fs::remove_dir_all(work).is_err()
    };
    let after: Vec<_> = before
        .iter()
        .filter(|work| stays(work.as_path()))
        .cloned()
        .collect();
    if after == before {
        return Ok(());
    }
    note(notes, &after)
}

/// Takes away all of it.
pub fn discard(app: &Path) -> io::Result<()> {
    // The helper checked the app before fetching. By removal its launcher can be gone.
    // Never discard the only copy of an app between the two moves on Windows.
    if !app.is_absolute() || app.is_symlink() {
        return Err(io::Error::other("unexpected app path"));
    }
    for work in marked_folders(app)? {
        if launcher(app).is_file() || !work.join("previous").try_exists()? {
            fs::remove_dir_all(work)?;
        }
    }
    Ok(())
}

fn version_of(file: &str) -> Option<Version> {
    let suffix: &str = suffixes(PLATFORM)?.last()?;
    parse_strict_version(
        file.strip_suffix(PART)
            .unwrap_or(file)
            .strip_prefix("zerohead-desktop-")?
            .strip_suffix(suffix)?
            .strip_suffix(PLATFORM)?
            .strip_suffix('-')?,
    )
}

/// Puts the app back that was moved away when the computer was switched off.
#[cfg(windows)]
pub fn repair(app: &Path, dir: &Path) -> io::Result<()> {
    let previous = dir.join("previous");
    if !app.try_exists()? && belongs(dir, app) && plain(&previous) && launcher(&previous).is_file()
    {
        // A virus scanner that looks at it is done in a moment, as after any other move.
        move_folder(&previous, app)?;
        let _ = fs::remove_dir_all(dir);
    }
    Ok(())
}

/// Whether the `uninstall.exe` of this app knows `/REGISTER`. The app of before has the same names for its
/// launcher and its uninstaller, and that one takes any word it does not know for "uninstall": it would
/// remove the app and the service. Only the app since then has its updater in this place.
#[cfg(windows)]
pub fn registers(app: &Path) -> bool {
    let updater = app.join("app/resources/zerohead-app-update.exe");
    updater.is_file() && launcher(app).is_file() && app.join("uninstall.exe").is_file()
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
        if !app.try_exists()? && app.parent().is_some_and(Path::is_dir) {
            // A self-update uses a random folder, not the setup's. Restore it before risking a
            // failed setup that would otherwise supersede its RunOnce entry.
            for dir in marked_folders(app)? {
                repair(app, &dir)?;
                if app.try_exists()? {
                    break;
                }
            }
        }
        check_installation(app)?;
        if work.try_exists()? {
            if belongs(&work, app) {
                undo(app)?;
            } else if plain(&work) && fs::read_dir(&work)?.next().is_none() {
                // A cut between creating the directory and writing its mark.
                fs::remove_dir(&work)?;
            } else {
                return Err(io::Error::new(
                    io::ErrorKind::AlreadyExists,
                    "setup folder in use",
                ));
            }
        }
        fs::create_dir_all(work.parent().ok_or_else(|| io::Error::other("no parent"))?)?;
        fs::create_dir(&work)?;
        fs::write(work.join(OWNER), app.as_os_str().as_encoded_bytes())
    }

    /// Nothing of a setup that failed stays, but for an app that cannot be put back now.
    pub fn undo(app: &Path) -> io::Result<()> {
        let work = folder(app);
        repair(app, &work)?;
        if belongs(&work, app) {
            if !launcher(app).is_file() && work.join("previous").try_exists()? {
                return Err(io::Error::other("previous app still needs repair"));
            }
            fs::remove_dir_all(work)?;
        }
        Ok(())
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
        if !belongs(&work, app) || !plain(&new) {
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

/// What Windows and Java leave in a folder by themselves. Nobody misses it, and it must not keep the
/// app from every later update.
#[cfg(windows)]
fn written_by_itself(name: &str) -> bool {
    matches!(name, "desktop.ini" | "thumbs.db")
        || (["hs_err_pid", "replay_pid"]
            .iter()
            .any(|start| name.starts_with(start))
            && name.ends_with(".log"))
}

/// An installation is replaced as a whole. Refuse an unrelated directory, including a file
/// somebody put beside the launcher. Allow a damaged installation to be installed over.
#[cfg(windows)]
fn check_installation(app: &Path) -> io::Result<()> {
    if !app.try_exists()? {
        return Ok(());
    }
    let conflict = || io::Error::new(io::ErrorKind::AlreadyExists, "installation folder in use");
    if !plain(app) || !app.is_dir() {
        return Err(conflict());
    }
    let mut empty = true;
    for entry in fs::read_dir(app)? {
        let entry = entry?;
        empty = false;
        let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
        let expected = match name.as_str() {
            "zerohead-desktop.exe" | "zerohead.exe" | "uninstall.exe" => {
                entry.file_type()?.is_file()
            }
            "app" | "runtime" => entry.file_type()?.is_dir(),
            name => written_by_itself(name) && entry.file_type()?.is_file(),
        };
        if !expected || !plain(&entry.path()) {
            return Err(conflict());
        }
    }
    if !empty
        && !launcher(app).is_file()
        && !app.join("zerohead.exe").is_file()
        && !app.join("app/resources/zerohead.exe").is_file()
        && !app.join("uninstall.exe").is_file()
    {
        return Err(conflict());
    }
    Ok(())
}

impl Staged {
    #[cfg(windows)]
    pub fn directory(&self) -> &Path {
        &self.work
    }

    /// Called by the separate helper only after the app has closed its pipe.
    pub fn replace(self) -> io::Result<()> {
        if !belongs(&self.work, &self.app)
            || !plain(&self.app)
            || !plain(&self.new)
            || !launcher(&self.new).is_file()
            || launcher(&self.app).metadata()?.modified()? != self.before
            || !is_ours(&self.app)?
        {
            return Err(io::Error::other("the app changed while waiting"));
        }
        // The AppImage itself is the download and may have sat in Downloads for days after --check.
        #[cfg(target_os = "linux")]
        if checksum(&self.new)? != self.sha256 {
            return Err(io::Error::other("the download changed while waiting"));
        }
        #[cfg(unix)]
        {
            use rustix::fs::{CWD, RenameFlags, renameat_with};
            // An interrupted exchange always leaves one complete app at the original path.
            renameat_with(CWD, &self.new, CWD, &self.app, RenameFlags::EXCHANGE)?;
        }
        #[cfg(windows)]
        swap(&self.app, &self.new, &self.work.join("previous"))?;
        let _ = fs::remove_dir_all(&self.work);
        Ok(())
    }
}

/// `previous` is the only copy of the old app between the two moves, and stays when it cannot be put back.
#[cfg(windows)]
fn swap(app: &Path, new: &Path, previous: &Path) -> io::Result<()> {
    check_installation(app)?;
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
