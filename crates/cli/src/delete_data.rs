//! `service uninstall --from-app --delete-data`: deletes a person's companies from this computer
//! (`plan/61-build-plan.md` §2, "Removing zerohead"). Only this command does, and only when it is
//! asked to by that name. What keeps it from the wrong files:
//!
//! * The folder has to be a data folder of zerohead ([`check`]): not a link, never the root, a
//!   home folder or a folder above one, and with zerohead's own database in it.
//! * No server and no copy may be at work on it. Whoever does holds `server.lock`, so this takes
//!   the lock first and keeps it to the end.
//! * Only names that zerohead gives are deleted ([`ours`]), which are those `crates/backup`'s
//!   catalog has and what stands beside them for a moment. Everything else is left and named.
//! * When something else is in the folder too, it is a folder of the person's, such as the one of a
//!   project. Then what has a name that anybody could use ([`ordinary`]) may be the person's as
//!   well, and is left and named.
//! * No link is followed. Folders are opened one inside the other and never by their whole path,
//!   so a link that takes the place of a folder in between leads nowhere either. A disk that is
//!   mounted somewhere inside is left, with all that is on it.

use std::ffi::{OsStr, OsString};
use std::fs::{File, TryLockError};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use cap_std::ambient_authority;
use cap_std::fs::{Dir, Metadata};
use etcetera::base_strategy::{BaseStrategy as _, choose_native_strategy};
use rusqlite::{Connection, OpenFlags};
use zerohead_backup::names::{Kind, ours, ours_of_company};

/// Only a folder that has it is a data folder, so it is the last thing to go.
const DATABASE: &str = "instance.sqlite";

/// How long a server that was just stopped may take to give its lock back.
const PATIENCE: Duration = Duration::from_secs(20);

/// The folder to delete from, without links above it. `None` when there is none any more.
pub fn check(home: &Path) -> Result<Option<PathBuf>> {
    let no = |why: &str| {
        format!(
            "{} is not deleted, because {why}. Nothing was changed",
            home.display()
        )
    };
    let real = match home.symlink_metadata() {
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(error).with_context(|| no("it cannot be read")),
        Ok(found) if !found.is_dir() => bail!(no("it is a link or no folder")),
        Ok(_) => home
            .canonicalize()
            .with_context(|| no("it cannot be read"))?,
    };
    if holds_more(&real, &homes()?) {
        bail!(no("other things than zerohead's are in that folder"));
    }
    if !has_database(&real) {
        bail!(no("it does not look like a data folder of zerohead"));
    }
    Ok(Some(real))
}

/// The root of a disk, a folder a person keeps everything in, and every folder above one.
fn holds_more(folder: &Path, homes: &[PathBuf]) -> bool {
    folder.parent().is_none() || homes.iter().any(|home| home.starts_with(folder))
}

/// The home folder of this user, and the folders in it that all programs share.
fn homes() -> Result<Vec<PathBuf>> {
    let native = choose_native_strategy().context("this system has no home folder")?;
    let variables = ["HOME", "USERPROFILE", "LOCALAPPDATA", "APPDATA"];
    let folders = [
        native.home_dir().to_owned(),
        native.data_dir(),
        native.config_dir(),
        native.cache_dir(),
        std::env::temp_dir(),
        std::env::current_exe()?,
    ];
    Ok(variables
        .into_iter()
        .filter_map(std::env::var_os)
        .map(PathBuf::from)
        .chain(folders)
        .flat_map(|folder| [folder.canonicalize().ok(), Some(folder)])
        .flatten()
        .filter(|folder| folder.is_absolute())
        .collect())
}

/// zerohead's own database, of this version or another one: it has the tables of its first version.
fn has_database(folder: &Path) -> bool {
    let file = folder.join(DATABASE);
    let tables = || -> rusqlite::Result<i64> {
        Connection::open_with_flags(&file, OpenFlags::SQLITE_OPEN_READ_ONLY)?.query_row(
            "SELECT count(*) FROM sqlite_master WHERE type = 'table'
             AND name IN ('companies', 'devices', 'pairing_codes', 'settings')",
            [],
            |row| row.get(0),
        )
    };
    file.symlink_metadata().is_ok_and(|meta| meta.is_file()) && tables() == Ok(4)
}

/// Keeps every server and every copy away from the folder.
fn lock(folder: &Path, patience: Duration) -> Result<File> {
    let path = folder.join("server.lock");
    if path.symlink_metadata().is_ok_and(|meta| !meta.is_file()) {
        bail!(
            "the data stays in {}: its lock is not a file",
            folder.display()
        );
    }
    let lock = File::options()
        .create(true)
        .read(true)
        .write(true)
        .truncate(false)
        .open(path)?;
    let started = Instant::now();
    loop {
        match lock.try_lock() {
            Ok(()) => return Ok(lock),
            Err(TryLockError::Error(error)) => return Err(error.into()),
            Err(TryLockError::WouldBlock) if started.elapsed() < patience => {
                std::thread::sleep(Duration::from_millis(200));
            }
            Err(TryLockError::WouldBlock) => bail!(
                "zerohead still runs with the data in {}, so the data stays. Stop it, then try again",
                folder.display()
            ),
        }
    }
}

/// Names in the data folder that are zerohead's, but that anybody could have given. What is inside
/// the folder of a company is in a place that nobody else makes.
fn ordinary(name: &str) -> bool {
    matches!(
        name,
        "patches"
            | "tmp"
            | "logs"
            | "updates"
            | "skills"
            | "voice"
            | "browser"
            | "chats"
            | "app.json"
    )
}

/// What a system puts into every folder that somebody opened, and says nothing about whose it is.
fn harmless(name: &str) -> bool {
    matches!(
        name,
        ".DS_Store" | ".localized" | ".directory" | "Thumbs.db" | "desktop.ini" | "Desktop.ini"
    )
}

/// Whether zerohead has the folder for itself.
fn is_shared(root: &Dir) -> Result<bool> {
    let strange = |name: &OsString, known: &dyn Fn(&str) -> bool| {
        !name
            .to_str()
            .is_some_and(|name| known(name) || harmless(name))
    };
    let own = |name: &str| name == "server.lock" || ours(name).is_some();
    if names(root)?.iter().any(|name| strange(name, &own)) {
        return Ok(true);
    }
    // A link in its place is left as it is.
    let meta = root.symlink_metadata("companies");
    Ok(meta.is_ok_and(|meta| meta.is_dir())
        && names(&root.open_dir("companies")?)?
            .iter()
            .any(|name| strange(name, &is_company)))
}

/// The folder of a company is named by its ID, and one that is being made is marked.
fn is_company(name: &str) -> bool {
    zerohead_backup::names::id(name.strip_prefix(".staging-").unwrap_or(name))
}

/// Deletes the data in a folder that [`check`] allowed. Answers what is left of it, by names
/// inside the folder with `/` between them. The folder itself goes when nothing is.
pub fn delete(folder: &Path) -> Result<Vec<String>> {
    // Again: the service was removed since then.
    let Some(folder) = check(folder)? else {
        return Ok(Vec::new());
    };
    let lock = lock(&folder, PATIENCE)?;
    let root = Dir::open_ambient_dir(&folder, ambient_authority())?;
    let mut job = Job {
        disk: disk(&root)?,
        left: Vec::new(),
        failed: None,
    };
    // Decided before anything goes.
    let shared = is_shared(&root)?;
    let deletes = |name: &str, kind| ours(name) == Some(kind) && !(shared && ordinary(name));
    for name in names(&root)? {
        match name.to_str() {
            // Last of all: it keeps a server away from what is half deleted.
            Some("server.lock") => {}
            // Each company by itself, and before the database that names them all.
            Some("companies") => job.companies(&root),
            Some(known) if deletes(known, Kind::Folder) => job.entry(&root, &name, known),
            Some(known) if deletes(known, Kind::File) => {}
            _ => job.left.push(name.to_string_lossy().into_owned()),
        }
    }
    // Each step only when the one before did all of its work, so that a second try finds what the
    // first one could not delete.
    let mut files = names(&root)?;
    files.retain(|name| name.to_str().is_some_and(|name| deletes(name, Kind::File)));
    files.sort_by_key(|name| name == DATABASE);
    for name in files {
        job.no_failure(&folder)?;
        job.file(&root, &name, &name.to_string_lossy());
    }
    job.no_failure(&folder)?;
    let locked = root.remove_file("server.lock").is_err();
    drop(root);
    drop(lock);
    if locked {
        let _ = std::fs::remove_file(folder.join("server.lock"));
    }
    // Refused by the system when anything is in it.
    let _ = std::fs::remove_dir(&folder);
    job.left.sort();
    Ok(job.left)
}

struct Job {
    disk: Disk,
    /// What zerohead does not know, what is a link where a folder or a file of its own should be,
    /// and other disks.
    left: Vec<String>,
    /// The first thing that should have gone and did not.
    failed: Option<(String, std::io::Error)>,
}

impl Job {
    fn no_failure(&mut self, folder: &Path) -> Result<()> {
        let Some((name, error)) = self.failed.take() else {
            return Ok(());
        };
        Err(error).with_context(|| {
            format!(
                "not all of the data could be deleted. {} is still there",
                folder.join(name).display()
            )
        })
    }

    fn note(&mut self, name: &str, done: std::io::Result<()>) {
        if let Err(error) = done
            && self.failed.is_none()
        {
            self.failed = Some((name.to_owned(), error));
        }
    }

    fn companies(&mut self, root: &Dir) {
        let Some((all, inside)) = self.folder(root, "companies".as_ref(), "companies") else {
            return;
        };
        for name in inside {
            let shown = format!("companies/{}", name.to_string_lossy());
            if !name.to_str().is_some_and(is_company) {
                self.left.push(shown);
                continue;
            }
            let Some((company, inside)) = self.folder(&all, &name, &shown) else {
                continue;
            };
            for part in inside {
                let shown = format!("{shown}/{}", part.to_string_lossy());
                match part.to_str().and_then(ours_of_company) {
                    Some(Kind::Folder) => self.entry(&company, &part, &shown),
                    Some(Kind::File) => self.file(&company, &part, &shown),
                    None => self.left.push(shown),
                }
            }
            drop(company);
            self.remove_folder(&all, &name, &shown);
        }
        drop(all);
        self.remove_folder(root, "companies".as_ref(), "companies");
    }

    /// Opens a folder of zerohead's to go through it. A link or a file in its place is left.
    fn folder(&mut self, parent: &Dir, name: &OsStr, shown: &str) -> Option<(Dir, Vec<OsString>)> {
        if !parent
            .symlink_metadata(name)
            .is_ok_and(|meta| meta.is_dir())
        {
            self.left.push(shown.to_owned());
            return None;
        }
        let opened = parent.open_dir(name).and_then(|dir| {
            let (disk, names) = (disk(&dir)?, names(&dir)?);
            Ok((dir, disk, names))
        });
        match opened {
            Ok((dir, disk, names)) if disk == self.disk => Some((dir, names)),
            Ok(_) => {
                self.left.push(shown.to_owned());
                None
            }
            Err(error) => {
                self.note(shown, Err(error));
                None
            }
        }
    }

    /// A folder of zerohead's, with everything in it.
    fn entry(&mut self, parent: &Dir, name: &OsStr, shown: &str) {
        match parent.symlink_metadata(name) {
            Ok(meta) if meta.is_dir() => self.tree(parent, name, shown),
            _ => self.left.push(shown.to_owned()),
        }
    }

    /// A file of zerohead's.
    fn file(&mut self, parent: &Dir, name: &OsStr, shown: &str) {
        match parent.symlink_metadata(name) {
            Ok(meta) if meta.is_file() => {
                let done = unlink(parent, name, &meta);
                self.note(shown, done);
            }
            _ => self.left.push(shown.to_owned()),
        }
    }

    /// Whatever it is. In here a link goes, and what it leads to stays.
    fn tree(&mut self, parent: &Dir, name: &OsStr, shown: &str) {
        let meta = match parent.symlink_metadata(name) {
            Ok(meta) => meta,
            Err(error) => return self.note(shown, Err(error)),
        };
        if !meta.is_dir() {
            let done = unlink(parent, name, &meta);
            return self.note(shown, done);
        }
        // Not on a folder that is only mounted here.
        let elsewhere = parent
            .open_dir(name)
            .and_then(|dir| disk(&dir))
            .is_ok_and(|disk| disk != self.disk);
        if !elsewhere {
            make_writable(parent, name, &meta);
        }
        let Some((dir, inside)) = self.folder(parent, name, shown) else {
            return;
        };
        for child in inside {
            self.tree(
                &dir,
                &child,
                &format!("{shown}/{}", child.to_string_lossy()),
            );
        }
        drop(dir);
        self.remove_folder(parent, name, shown);
    }

    /// Unless something in it was left, which was named.
    fn remove_folder(&mut self, parent: &Dir, name: &OsStr, shown: &str) {
        let inside = format!("{shown}/");
        if self.failed.is_none() && !self.left.iter().any(|left| left.starts_with(&inside)) {
            let done = parent.remove_dir(name);
            self.note(shown, done);
        }
    }
}

fn names(dir: &Dir) -> std::io::Result<Vec<OsString>> {
    dir.entries()?.map(|entry| Ok(entry?.file_name())).collect()
}

/// The disk that a folder is on, and where it was mounted: a folder can be mounted inside another
/// one of the same disk, and then only the second tells them apart. Windows shows what is mounted
/// in a folder as a link.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Disk {
    number: u64,
    mount: Vec<u8>,
}

fn disk(dir: &Dir) -> std::io::Result<Disk> {
    #[cfg(unix)]
    let number = cap_std::fs::MetadataExt::dev(&dir.dir_metadata()?);
    #[cfg(not(unix))]
    let number = dir.dir_metadata().map(|_| 0)?;
    Ok(Disk {
        number,
        mount: mount(dir)?,
    })
}

/// The kernel's number of the mount. `statx` has the same one, but only since Linux 5.8.
#[cfg(target_os = "linux")]
fn mount(dir: &Dir) -> std::io::Result<Vec<u8>> {
    use std::os::fd::AsRawFd as _;
    let about = std::fs::read_to_string(format!("/proc/self/fdinfo/{}", dir.as_raw_fd()))?;
    about
        .lines()
        .find_map(|line| line.strip_prefix("mnt_id:"))
        .map(|id| id.trim().as_bytes().to_vec())
        .ok_or_else(|| std::io::Error::other("this system does not say what is mounted where"))
}

/// The folder it is mounted on. A mount of macOS may show the disk number of what is below it.
#[cfg(target_os = "macos")]
fn mount(dir: &Dir) -> std::io::Result<Vec<u8>> {
    let on = rustix::fs::fstatfs(dir)?.f_mntonname;
    Ok(on
        .iter()
        .take_while(|c| **c != 0)
        .map(|c| c.cast_unsigned())
        .collect())
}

#[cfg(not(any(target_os = "linux", target_os = "macos")))]
fn mount(_: &Dir) -> std::io::Result<Vec<u8>> {
    Ok(Vec::new())
}

/// Some tools make their folders read-only, and then nothing in them can be deleted.
fn make_writable(parent: &Dir, name: &OsStr, meta: &Metadata) {
    #[cfg(unix)]
    {
        use cap_std::fs::{Permissions, PermissionsExt as _};
        if meta.permissions().mode() & 0o700 != 0o700 {
            let _ = parent.set_permissions(name, Permissions::from_mode(0o700));
        }
    }
    #[cfg(not(unix))]
    let _ = (parent, name, meta);
}

/// Removes a file, or a link and not what it leads to.
fn unlink(parent: &Dir, name: &OsStr, meta: &Metadata) -> std::io::Result<()> {
    let done = parent.remove_file(name);
    #[cfg(windows)]
    let done = done.or_else(|error| {
        if meta.is_file() {
            let mut permissions = meta.permissions();
            permissions.set_readonly(false);
            parent.set_permissions(name, permissions)?;
            return parent.remove_file(name);
        }
        // A link to a folder.
        parent.remove_dir(name).map_err(|_| error)
    });
    #[cfg(not(windows))]
    let _ = meta;
    done
}

#[cfg(test)]
mod tests {
    use std::fs;
    use zerohead_store::Store;

    use super::*;

    const COMPANY: &str = "companies/0197f0c2-1111-7abc-8def-001122334455";

    /// A data folder with one company, as a server that was stopped leaves it, and something of
    /// the person's beside it.
    struct Place(tempfile::TempDir);

    impl Place {
        fn new() -> Self {
            let place = Self(tempfile::tempdir().unwrap());
            drop(Store::open(place.data()).unwrap());
            for file in [
                "server.lock",
                "connector.key",
                "app.json",
                "app-seen.json",
                "access.json.tmp",
                "connect-link.json.4711-3.tmp",
                "skills-index.sqlite-wal",
                "logs/zerohead.log",
                "updates/0.1.0/instance.sqlite",
                ".saving-x/part",
                &format!("{COMPANY}/company.sqlite"),
                &format!("{COMPANY}/memory-index.sqlite-shm"),
                &format!("{COMPANY}/memory/.git/objects/ab/cd"),
                &format!("{COMPANY}/agents/a/project/node_modules/x/index.js"),
            ] {
                place.write(file);
            }
            fs::create_dir(place.path("mine")).unwrap();
            fs::write(place.path("mine/letter"), "dear").unwrap();
            place
        }

        fn path(&self, name: &str) -> PathBuf {
            self.0.path().join(name)
        }

        fn data(&self) -> PathBuf {
            self.path("data")
        }

        fn write(&self, name: &str) {
            let file = self.data().join(name);
            fs::create_dir_all(file.parent().unwrap()).unwrap();
            fs::write(file, name).unwrap();
        }

        fn untouched(&self) {
            assert_eq!(fs::read(self.path("mine/letter")).unwrap(), b"dear");
        }
    }

    /// A link to a folder, or on Windows, where a link needs a right of its own, a junction.
    fn link(to: &Path, at: &Path) {
        #[cfg(unix)]
        std::os::unix::fs::symlink(to, at).unwrap();
        #[cfg(windows)]
        {
            let made = std::process::Command::new("cmd")
                .args(["/c", "mklink", "/J"])
                // It takes a slash for a switch.
                .args([at, to].map(|path| path.components().collect::<PathBuf>()))
                .output()
                .unwrap();
            assert!(made.status.success(), "{made:?}");
        }
    }

    #[test]
    fn everything_of_zerohead_goes_and_the_folder_with_it() {
        let place = Place::new();
        // A read-only file, as Git keeps its objects.
        let object = place.data().join(COMPANY).join("memory/.git/objects/ab/cd");
        let mut only_read = object.metadata().unwrap().permissions();
        only_read.set_readonly(true);
        fs::set_permissions(&object, only_read).unwrap();
        assert_eq!(delete(&place.data()).unwrap(), [""; 0]);
        assert!(!place.data().exists());
        place.untouched();
        // Nothing is there any more, and that is no fault.
        assert_eq!(delete(&place.data()).unwrap(), [""; 0]);
    }

    /// Every name an export takes and a restore puts back is known here as well, or it would be
    /// left.
    #[test]
    fn every_name_in_the_catalog_of_an_export_is_known_here() {
        let quoted = |source: &'static str, from: &str, to: &str| -> Vec<&'static str> {
            let list = &source[source.find(from).unwrap()..];
            let list = &list[..list.find(to).unwrap()];
            list.split('"').skip(1).step_by(2).collect()
        };
        let mut names = quoted(
            include_str!("../../backup/src/catalog.rs"),
            "let parts: Vec<_> = name.split",
            "\n}",
        );
        // The slash that the name is split at.
        names.retain(|name| *name != "/");
        let mut restored = quoted(
            include_str!("../../backup/src/restore.rs"),
            "const ITEMS",
            "];",
        );
        restored.push(Store::RESTORE_HOLD);
        assert!(names.len() > 8 && restored.len() > 8, "{names:?}");
        for name in &names {
            let known = ours(name).or(ours_of_company(name));
            assert!(known.is_some(), "{name}");
        }
        for name in restored {
            assert!(ours(name).is_some(), "{name}");
        }
    }

    #[test]
    fn recovery_copies_markers_and_sandbox_staging_go_as_well() {
        let place = Place::new();
        for name in [
            "before-restore-recovery-0197f0c2-3333-7abc-8def-001122334455/next/connector.key",
            ".restore-accepted",
            &format!("{COMPANY}/sandbox-staging/0197f0c2-4444-7abc-8def-001122334455/plan"),
        ] {
            place.write(name);
        }
        assert_eq!(delete(&place.data()).unwrap(), [""; 0]);
        place.untouched();
    }

    #[test]
    fn only_the_exact_name_of_replaced_data_is_ours() {
        for (name, known) in [
            ("before-restore-2026-12-29-101500", true),
            ("before-restore-2026-12-29-101500-1798538100000", true),
            ("before-restore-2026-12-29-101500-", false),
            ("before-restore-2026-12-29", false),
            ("before-restore-photos", false),
            ("before-restore-", false),
        ] {
            assert_eq!(ours(name) == Some(Kind::Folder), known, "{name}");
        }
    }

    #[test]
    fn what_zerohead_does_not_know_is_left_and_named() {
        let place = Place::new();
        for mine in [
            "notes.txt",
            "photos/cat.jpg",
            "companies/plans.txt",
            "companies/0197F0C2-1111-7abc-8def-001122334455x/a",
            &format!("{COMPANY}/invoice.pdf"),
        ] {
            place.write(mine);
        }
        let left = delete(&place.data()).unwrap();
        let invoice = format!("{COMPANY}/invoice.pdf");
        let expected = [
            "app.json",
            "companies/0197F0C2-1111-7abc-8def-001122334455x",
            invoice.as_str(),
            "companies/plans.txt",
            "logs",
            "notes.txt",
            "photos",
            "updates",
        ];
        assert_eq!(left, expected);
        assert!(place.data().join("photos/cat.jpg").exists());
        assert!(place.data().join(COMPANY).join("invoice.pdf").exists());
        for gone in [
            "instance.sqlite",
            "connector.key",
            "server.lock",
            ".saving-x",
        ] {
            assert!(!place.data().join(gone).exists(), "{gone}");
        }
        assert!(!place.data().join(COMPANY).join("company.sqlite").exists());
    }

    /// `zerohead serve --home .` in the folder of a project: some names of zerohead are ordinary
    /// words, and nobody can tell whose they are then.
    #[test]
    fn in_a_folder_of_the_person_a_name_that_anybody_could_use_is_left() {
        for mine in ["package.json", "companies/Acme/contract.pdf"] {
            let place = Place::new();
            for name in [mine, "patches/left-pad+1.3.0.patch", "tmp/draft.md"] {
                place.write(name);
            }
            let left = delete(&place.data()).unwrap();
            for name in ["patches", "tmp", "logs", "updates", "app.json"] {
                assert!(left.iter().any(|left| left == name), "{name}: {left:?}");
                assert!(place.data().join(name).exists(), "{name}");
            }
            assert_eq!(left.len(), 6, "{left:?}");
            assert!(place.data().join(mine).exists());
            assert!(!place.data().join(COMPANY).exists());
            assert!(!place.data().join(DATABASE).exists());
        }
    }

    #[test]
    fn what_a_system_puts_into_every_folder_changes_nothing() {
        let place = Place::new();
        place.write(".DS_Store");
        place.write("companies/Thumbs.db");
        let left = delete(&place.data()).unwrap();
        assert_eq!(left, [".DS_Store", "companies/Thumbs.db"]);
        assert!(!place.data().join("logs").exists());
        // Every such name is one that zerohead has.
        for name in ["patches", "chats", "skills", "voice", "browser", "app.json"] {
            assert!(ordinary(name) && ours(name).is_some(), "{name}");
        }
    }

    #[test]
    fn no_link_is_followed_wherever_it_is() {
        let place = Place::new();
        let (data, mine) = (place.data(), place.path("mine"));
        // In an agent's folder the link goes. Where a folder of zerohead's should be, it is left.
        link(&mine, &data.join(COMPANY).join("agents/a/link"));
        link(&mine, &data.join("chats"));
        link(&mine, &data.join(COMPANY).join("runs"));
        link(
            &mine,
            &data.join("companies/0197f0c2-2222-7abc-8def-001122334455"),
        );
        let left = delete(&data).unwrap();
        let runs = format!("{COMPANY}/runs");
        let expected = [
            runs.as_str(),
            "companies/0197f0c2-2222-7abc-8def-001122334455",
            "chats",
        ];
        assert_eq!(left.len(), expected.len(), "{left:?}");
        assert!(expected.iter().all(|name| left.iter().any(|l| l == name)));
        assert!(!data.join(COMPANY).join("agents").exists());
        place.untouched();
    }

    #[test]
    fn a_folder_that_is_no_data_folder_is_never_touched() {
        let place = Place::new();
        let refused = |folder: &Path| delete(folder).unwrap_err().to_string();
        // The way to it may be a link, but not the folder itself.
        link(&place.data(), &place.path("link"));
        assert!(refused(&place.path("link")).contains("link"));
        // Any other folder, also with a database of someone else in it.
        let mine = place.path("mine");
        fs::create_dir(mine.join("companies")).unwrap();
        assert!(refused(&mine).contains("does not look like"));
        fs::write(mine.join(DATABASE), "no database").unwrap();
        assert!(refused(&mine).contains("does not look like"));
        fs::remove_file(mine.join(DATABASE)).unwrap();
        let other = Connection::open(mine.join(DATABASE)).unwrap();
        other
            .execute_batch("CREATE TABLE companies (id); CREATE TABLE settings (id)")
            .unwrap();
        drop(other);
        assert!(refused(&mine).contains("does not look like"));
        assert!(mine.join(DATABASE).exists());
        assert!(place.data().join("instance.sqlite").exists());
        place.untouched();
    }

    #[test]
    fn a_home_folder_the_root_and_what_holds_them_are_never_deleted_from() {
        let homes = homes().unwrap();
        for home in &homes {
            for folder in home.ancestors() {
                assert!(holds_more(folder, &homes), "{}", folder.display());
            }
        }
        let native = choose_native_strategy().unwrap();
        assert!(!holds_more(&native.data_dir().join("zerohead"), &homes));
        assert!(holds_more(native.home_dir(), &homes));
        // Also when zerohead was told to keep its data there.
        let place = Place::new();
        let real = place.data().canonicalize().unwrap();
        assert!(
            holds_more(&real, &[real.join("x")]) && holds_more(&real, std::slice::from_ref(&real))
        );
        assert!(!holds_more(&real, &[place.path("mine")]));
    }

    #[test]
    fn a_folder_a_server_works_on_is_left_as_it_is() {
        let place = Place::new();
        let held = File::options()
            .write(true)
            .open(place.data().join("server.lock"))
            .unwrap();
        held.lock().unwrap();
        let error = lock(&place.data(), Duration::ZERO).unwrap_err().to_string();
        assert!(error.contains("still runs"), "{error}");
        drop(held);
        lock(&place.data(), Duration::ZERO).unwrap();
        // A database of a newer zerohead is one as well.
        let conn = Connection::open(place.data().join("instance.sqlite")).unwrap();
        conn.pragma_update(None, "user_version", 9_999).unwrap();
        drop(conn);
        assert!(check(&place.data()).unwrap().is_some());
        // And so is what a first try could not delete.
        fs::remove_dir_all(place.data().join("companies")).unwrap();
        assert_eq!(delete(&place.data()).unwrap(), [""; 0]);
        assert!(!place.data().exists());
    }

    #[test]
    fn another_disk_inside_is_left_with_all_that_is_on_it() {
        let place = Place::new();
        let company = Dir::open_ambient_dir(place.data().join(COMPANY), ambient_authority());
        let company = company.unwrap();
        let mut job = Job {
            // As if everything in the folder were on another one.
            disk: Disk {
                number: disk(&company).unwrap().number + 1,
                ..disk(&company).unwrap()
            },
            left: Vec::new(),
            failed: None,
        };
        job.entry(&company, "agents".as_ref(), "agents");
        assert_eq!(job.left, ["agents"]);
        let deep = "agents/a/project/node_modules/x/index.js";
        assert!(place.data().join(COMPANY).join(deep).exists());
    }

    #[cfg(unix)]
    fn ran(program: &str, words: &[&OsStr]) -> bool {
        let done = std::process::Command::new(program).args(words).output();
        eprintln!("{program} {words:?}: {done:?}");
        done.is_ok_and(|done| done.status.success())
    }

    /// Not another disk, and so the same number. Only root can make one, so this passes where the
    /// person who runs the tests cannot become root without a password, but never on GitHub.
    #[cfg(target_os = "linux")]
    #[test]
    fn a_folder_that_is_mounted_inside_is_left_with_all_that_is_in_it() {
        let place = Place::new();
        let mine = place.path("mine");
        let at = place.data().join(COMPANY).join("agents/a/photos");
        fs::create_dir(&at).unwrap();
        let mount = ["-n", "mount", "--bind"].map(OsStr::new);
        if !ran(
            "sudo",
            &[&mount[..], &[mine.as_ref(), at.as_ref()]].concat(),
        ) {
            // GitHub's computers let everybody.
            assert!(std::env::var_os("GITHUB_ACTIONS").is_none());
            return;
        }
        let left = delete(&place.data());
        assert!(ran(
            "sudo",
            &["-n".as_ref(), "umount".as_ref(), at.as_ref()]
        ));
        assert_eq!(left.unwrap(), [format!("{COMPANY}/agents/a/photos")]);
        place.untouched();
    }

    /// A disk image, which anybody can mount.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_disk_that_is_mounted_inside_is_left_with_all_that_is_on_it() {
        let place = Place::new();
        let (image, at) = (
            place.path("disk.dmg"),
            place.data().join(COMPANY).join("agents/a/photos"),
        );
        fs::create_dir(&at).unwrap();
        let create = [
            "create",
            "-size",
            "10m",
            "-fs",
            "HFS+",
            "-volname",
            "zerohead-test",
        ];
        let create = create.map(OsStr::new);
        assert!(ran("hdiutil", &[&create[..], &[image.as_ref()]].concat()));
        let attach = ["attach", "-nobrowse", "-mountpoint"].map(OsStr::new);
        let attach = [&attach[..], &[at.as_ref(), image.as_ref()]].concat();
        assert!(ran("hdiutil", &attach));
        fs::write(at.join("cat.jpg"), "cat").unwrap();
        let open = |path: &Path| disk(&Dir::open_ambient_dir(path, ambient_authority()).unwrap());
        let (inside, outside) = (open(&at).unwrap(), open(&place.data()).unwrap());
        let left = delete(&place.data());
        let there = fs::read(at.join("cat.jpg"));
        assert!(ran(
            "hdiutil",
            &["detach".as_ref(), at.as_ref(), "-force".as_ref()]
        ));
        assert_eq!(left.unwrap(), [format!("{COMPANY}/agents/a/photos")]);
        assert_eq!(there.unwrap(), b"cat");
        // Told apart by the place too, and not by the number alone.
        assert_ne!(inside.mount, outside.mount);
        assert!(outside.mount.starts_with(b"/"));
    }

    #[cfg(unix)]
    #[test]
    fn read_only_folders_go_and_a_failure_keeps_the_database_for_another_try() {
        use std::os::unix::fs::PermissionsExt as _;
        let place = Place::new();
        let project = place.data().join(COMPANY).join("agents/a/project");
        fs::set_permissions(&project, fs::Permissions::from_mode(0o555)).unwrap();
        let mut job = Job {
            disk: Disk {
                number: 0,
                mount: Vec::new(),
            },
            left: Vec::new(),
            failed: None,
        };
        job.note("logs/x", Err(std::io::ErrorKind::PermissionDenied.into()));
        let error = job.no_failure(Path::new("/data")).unwrap_err().to_string();
        assert!(error.contains("/data/logs/x is still there"), "{error}");
        assert_eq!(delete(&place.data()).unwrap(), [""; 0]);
        assert!(!place.data().exists());
    }
}
