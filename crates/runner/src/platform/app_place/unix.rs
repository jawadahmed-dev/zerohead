use std::ffi::OsStr;
use std::io::{ErrorKind, Read as _, Write as _};
use std::os::unix::fs::MetadataExt as _;
use std::path::{Component, Path, PathBuf};

use serde::{Deserialize, Serialize};

use super::{APP_FILE, SEEN_FILE, Seen};
use crate::platform::private;

/// `app.json`, as `plan/61-build-plan.md` §2 has it.
#[derive(Deserialize)]
struct Said {
    version: u32,
    kind: Kind,
    path: PathBuf,
}

#[derive(Deserialize, Clone, Copy, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
enum Kind {
    MacApp,
    Deb,
    Rpm,
    Appimage,
}

/// `app-seen.json`.
#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
struct Found {
    version: u32,
    /// The path in `app.json` that this is about. A new one there begins anew.
    said: PathBuf,
    /// Where the app was. Another path than `said` once the bookmark followed it.
    at: PathBuf,
    disk: Disk,
    /// Which file it is: another one at the same place is a new app and gets a new bookmark.
    inode: u64,
    /// macOS: what follows the app when it is moved.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    bookmark: Option<String>,
}

/// The disk a file is on.
#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
struct Disk {
    mounted_at: PathBuf,
    /// `st_dev`. The same as long as the computer runs, and mostly after a restart too.
    device: u64,
}

pub(super) fn look(data: &Path) -> Seen {
    let Some(said) = read_said(data) else {
        return Seen::Unsure;
    };
    let last = read::<Found>(&data.join(SEEN_FILE))
        .filter(|last| last.version == 1 && last.said == said.path);
    match file_at(&said.path) {
        Is::There if in_bin(&said.path) => return Seen::Gone,
        Is::There => return found(data, &said.path, &said.path, last),
        Is::Unknown => return Seen::Unsure,
        Is::Missing => {}
    }
    // Never found by this server, so nobody knows which disk it was on.
    let Some(last) = last else {
        return Seen::Unsure;
    };
    #[cfg(target_os = "macos")]
    if let Some(now) = last.bookmark.as_deref().and_then(super::macos::follow) {
        // Asked of the bookmark alone: a program without the right to may not look into the Bin.
        if in_bin(&now) {
            return Seen::Gone;
        }
        return match file_at(&now) {
            Is::There => found(data, &said.path, &now, Some(last)),
            Is::Missing | Is::Unknown => Seen::Unsure,
        };
    }
    missing(&last.at, &last.disk, data)
}

pub(super) fn forget(data: &Path) {
    let _ = std::fs::remove_file(data.join(SEEN_FILE));
    // Other programs have a file of this name too, and the data may be in the folder of a project.
    let app = data.join(APP_FILE);
    if read::<Said>(&app).is_some() {
        let _ = std::fs::remove_file(app);
    }
}

/// `None` for whatever this version does not know, and for a path of another system.
fn read_said(data: &Path) -> Option<Said> {
    let said = read::<Said>(&data.join(APP_FILE))?;
    let ours = (said.kind == Kind::MacApp) == cfg!(target_os = "macos");
    let plain = said.path.is_absolute()
        && said.path.file_name().is_some()
        && !said
            .path
            .components()
            .any(|part| part == Component::ParentDir);
    (said.version == 1 && ours && plain).then_some(said)
}

fn read<T: serde::de::DeserializeOwned>(path: &Path) -> Option<T> {
    // Never the whole of something else that got this name.
    let mut text = String::new();
    std::fs::File::open(path)
        .ok()?
        .take(256 << 10)
        .read_to_string(&mut text)
        .ok()?;
    serde_json::from_str(&text).ok()
}

enum Is {
    There,
    /// The system says that nothing has this name.
    Missing,
    /// Anything else: no permission, a disk or a network folder that does not answer, a link
    /// that leads nowhere (its disk may not be there).
    Unknown,
}

fn file_at(path: &Path) -> Is {
    match path.symlink_metadata() {
        Ok(_) if path.metadata().is_ok() => Is::There,
        Err(error) if error.kind() == ErrorKind::NotFound => Is::Missing,
        _ => Is::Unknown,
    }
}

/// The Bin of the user (`~/.Trash`), of another disk (`.Trashes/<uid>`), or of iCloud Drive.
fn in_bin(path: &Path) -> bool {
    cfg!(target_os = "macos")
        && path
            .components()
            .any(|part| part.as_os_str() == ".Trash" || part.as_os_str() == ".Trashes")
}

/// Keeps where the app is, for the look that misses it.
fn found(data: &Path, said: &Path, at: &Path, last: Option<Found>) -> Seen {
    let (Some(disk), Ok(file)) = (disk_of(at), at.metadata()) else {
        // It is there all the same. What cannot be kept only makes a later look unsure.
        return Seen::There;
    };
    let mut now = Found {
        version: 1,
        said: said.to_owned(),
        at: at.to_owned(),
        disk,
        inode: file.ino(),
        bookmark: last.as_ref().and_then(|last| last.bookmark.clone()),
    };
    let followed = !cfg!(target_os = "macos") || now.bookmark.is_some();
    if followed && last.as_ref() == Some(&now) {
        return Seen::There;
    }
    #[cfg(target_os = "macos")]
    {
        now.bookmark = super::macos::bookmark(at);
    }
    #[cfg(not(target_os = "macos"))]
    {
        now.bookmark = None;
    }
    // Not kept: a later look that misses the app is unsure.
    let _ = save(data, &now);
    Seen::There
}

fn save(data: &Path, found: &Found) -> std::io::Result<()> {
    let new = data.join(format!("{SEEN_FILE}.tmp"));
    let _ = std::fs::remove_file(&new);
    let mut file = private::create_private(&new)?;
    file.write_all(&serde_json::to_vec_pretty(found)?)?;
    drop(file);
    std::fs::rename(&new, data.join(SEEN_FILE))
}

/// Whether a file that is missing is really gone, and not only out of reach.
fn missing(at: &Path, was: &Disk, data: &Path) -> Seen {
    let Some((folder, next)) = nearest(at) else {
        return Seen::Unsure;
    };
    let Some(now) = disk_of(&folder) else {
        return Seen::Unsure;
    };
    // The same place with the same number is the same disk. The number alone can change with a
    // restart, so the disks that are there for certain count too: the system's and that of the
    // data folder, which this server runs on.
    let certain = [Path::new("/"), data]
        .iter()
        .filter_map(|path| Some(path.metadata().ok()?.dev()))
        .chain([was.device])
        .any(|device| device == now.device);
    if now.mounted_at != was.mounted_at || !certain {
        return Seen::Unsure;
    }
    // Both ways of asking have to agree.
    let Ok(entries) = std::fs::read_dir(&folder) else {
        return Seen::Unsure;
    };
    for entry in entries {
        match entry {
            Ok(entry) if entry.file_name() != next => {}
            _ => return Seen::Unsure,
        }
    }
    Seen::Gone
}

/// The nearest folder above `path` that is there, without links, and the name in it that is not.
/// A person may have deleted the whole folder that the app was in.
fn nearest(path: &Path) -> Option<(PathBuf, &OsStr)> {
    let mut below = path;
    loop {
        let folder = below.parent()?;
        match file_at(folder) {
            Is::There => return Some((folder.canonicalize().ok()?, below.file_name()?)),
            Is::Missing => below = folder,
            Is::Unknown => return None,
        }
    }
}

fn disk_of(path: &Path) -> Option<Disk> {
    let path = path.canonicalize().ok()?;
    let device = path.metadata().ok()?.dev();
    Some(Disk {
        mounted_at: mount_point(&path, device)?,
        device,
    })
}

/// Linux keeps a list, which also tells folders of one disk that are mounted apart.
#[cfg(target_os = "linux")]
fn mount_point(path: &Path, _: u64) -> Option<PathBuf> {
    mount_point_in(&std::fs::read("/proc/self/mountinfo").ok()?, path)
}

/// The last mount in the list whose folder `path` is in, the deepest one first.
#[cfg(target_os = "linux")]
fn mount_point_in(list: &[u8], path: &Path) -> Option<PathBuf> {
    list.split(|byte| *byte == b'\n')
        .filter_map(|line| line.split(|byte| *byte == b' ').nth(4))
        .map(unescaped)
        .filter(|folder| path.starts_with(folder))
        .max_by_key(|folder| folder.components().count())
}

/// The kernel writes a space, a tab, a line break and a backslash as `\040` and the like.
#[cfg(target_os = "linux")]
fn unescaped(mut word: &[u8]) -> PathBuf {
    use std::os::unix::ffi::OsStringExt as _;
    let mut out = Vec::with_capacity(word.len());
    while let Some((first, rest)) = word.split_first() {
        let code = rest.get(..3).filter(|_| *first == b'\\').and_then(|code| {
            let code = std::str::from_utf8(code).ok()?;
            u8::from_str_radix(code, 8).ok()
        });
        out.push(code.unwrap_or(*first));
        word = &rest[if code.is_some() { 3 } else { 0 }..];
    }
    std::ffi::OsString::from_vec(out).into()
}

/// Elsewhere it is the highest folder that is on the same disk.
#[cfg(not(target_os = "linux"))]
fn mount_point(path: &Path, device: u64) -> Option<PathBuf> {
    path.ancestors()
        .take_while(|folder| folder.metadata().is_ok_and(|meta| meta.dev() == device))
        .last()
        .map(Path::to_owned)
}

#[cfg(test)]
mod tests {
    use std::os::unix::fs::{PermissionsExt as _, symlink};

    use super::super::{forget, look};
    use super::*;

    /// A data folder, and the folder an app is in.
    struct Place {
        dir: tempfile::TempDir,
    }

    impl Place {
        fn new() -> Self {
            let dir = tempfile::tempdir().unwrap();
            for folder in ["data", "apps/zerohead"] {
                std::fs::create_dir_all(dir.path().join(folder)).unwrap();
            }
            let place = Self { dir };
            place.put(&place.app());
            place.says(&place.app());
            place
        }

        fn path(&self, name: &str) -> PathBuf {
            self.dir.path().join(name)
        }

        fn app(&self) -> PathBuf {
            self.path(if cfg!(target_os = "macos") {
                "apps/zerohead/zerohead.app"
            } else {
                "apps/zerohead/zerohead-0.42.0.AppImage"
            })
        }

        fn put(&self, app: &Path) {
            if cfg!(target_os = "macos") {
                std::fs::create_dir_all(app.join("Contents")).unwrap();
            } else {
                std::fs::write(app, "app").unwrap();
            }
        }

        fn take(&self, app: &Path) {
            let gone = std::fs::remove_dir_all(app).or_else(|_| std::fs::remove_file(app));
            gone.unwrap();
        }

        fn says(&self, app: &Path) {
            let kind = if cfg!(target_os = "macos") {
                "mac_app"
            } else {
                "appimage"
            };
            self.write(serde_json::json!({ "version": 1, "kind": kind, "path": app }));
        }

        fn write(&self, app_file: serde_json::Value) {
            std::fs::write(self.path("data").join(APP_FILE), app_file.to_string()).unwrap();
        }

        fn look(&self) -> Seen {
            look(&self.path("data"))
        }

        /// Changes what the last look kept, as another disk or a restart would.
        fn kept(&self, change: impl FnOnce(&mut Found)) {
            let file = self.path("data").join(SEEN_FILE);
            let mut found: Found = read(&file).unwrap();
            change(&mut found);
            std::fs::write(&file, serde_json::to_vec(&found).unwrap()).unwrap();
        }
    }

    #[test]
    fn an_app_that_was_there_and_is_not_any_more_is_gone() {
        let place = Place::new();
        assert_eq!(place.look(), Seen::There);
        let kept = place.path("data").join(SEEN_FILE);
        assert_eq!(kept.metadata().unwrap().permissions().mode() & 0o777, 0o600);
        place.take(&place.app());
        assert_eq!(place.look(), Seen::Gone);
        // Also with its whole folder. And back again.
        std::fs::remove_dir(place.path("apps/zerohead")).unwrap();
        assert_eq!(place.look(), Seen::Gone);
        std::fs::create_dir(place.path("apps/zerohead")).unwrap();
        place.put(&place.app());
        assert_eq!(place.look(), Seen::There);
        forget(&place.path("data"));
        assert!(!kept.exists());
        assert_eq!(place.look(), Seen::Unsure);
        // A file of the same name that the app did not write.
        let app_file = place.path("data").join(APP_FILE);
        assert!(!app_file.exists());
        place.write(serde_json::json!({ "expo": { "name": "Shop" } }));
        forget(&place.path("data"));
        assert!(app_file.exists());
    }

    #[test]
    fn an_app_with_a_new_name_is_there_as_soon_as_it_says_so() {
        let place = Place::new();
        place.look();
        place.take(&place.app());
        let newer = place.path("apps/zerohead/zerohead-newer.AppImage");
        place.put(&newer);
        // The name of a file is never guessed.
        assert_eq!(place.look(), Seen::Gone);
        place.says(&newer);
        assert_eq!(place.look(), Seen::There);
    }

    #[test]
    fn what_the_app_file_does_not_say_plainly_is_a_doubt() {
        let place = Place::new();
        place.look();
        place.take(&place.app());
        let app = place.app();
        let other = if cfg!(target_os = "macos") {
            "deb"
        } else {
            "mac_app"
        };
        let own = if cfg!(target_os = "macos") {
            "mac_app"
        } else {
            "deb"
        };
        for odd in [
            serde_json::json!({ "version": 2, "kind": own, "path": app }),
            serde_json::json!({ "version": 1, "kind": other, "path": app }),
            serde_json::json!({ "version": 1, "kind": "snap", "path": app }),
            serde_json::json!({ "version": 1, "kind": own, "path": "" }),
            serde_json::json!({ "version": 1, "kind": own, "path": "/" }),
            serde_json::json!({ "version": 1, "kind": own, "path": "zerohead" }),
            serde_json::json!({ "version": 1, "kind": own, "path": app.join("../x") }),
            serde_json::json!({ "version": 1, "kind": own }),
            serde_json::json!([]),
        ] {
            place.write(odd.clone());
            assert_eq!(place.look(), Seen::Unsure, "{odd}");
        }
        // An app nobody has seen: its disk is not known.
        place.says(&place.path("apps/zerohead/never-seen"));
        assert_eq!(place.look(), Seen::Unsure);
        place.says(&place.app());
        assert_eq!(place.look(), Seen::Gone);
        std::fs::remove_file(place.path("data").join(APP_FILE)).unwrap();
        assert_eq!(place.look(), Seen::Unsure);
    }

    #[test]
    fn a_disk_that_is_not_there_is_a_doubt() {
        let place = Place::new();
        place.look();
        place.take(&place.app());
        assert_eq!(place.look(), Seen::Gone);
        // The number of a disk may change with a restart. This one is the data folder's, which
        // is there for certain.
        place.kept(|found| found.disk.device += 1);
        assert_eq!(place.look(), Seen::Gone);
        // The app was on a USB disk, and what is left is the folder it was mounted on.
        place.kept(|found| found.disk.mounted_at = place.path("apps"));
        assert_eq!(place.look(), Seen::Unsure);
        // Nothing but the disk of the app is known: another one is mounted at its place.
        let was = disk_of(&place.path("apps")).unwrap();
        let folder = place.path("apps/zerohead/zerohead");
        let elsewhere = Path::new("/nowhere");
        assert_eq!(missing(&folder, &was, elsewhere), Seen::Gone);
        let another = Disk {
            device: was.device + 1,
            ..was
        };
        let on_root = Path::new("/").metadata().unwrap().dev() == was.device;
        let expected = if on_root { Seen::Gone } else { Seen::Unsure };
        assert_eq!(missing(&folder, &another, elsewhere), expected);
    }

    #[test]
    fn what_cannot_be_looked_at_is_a_doubt() {
        let place = Place::new();
        place.look();
        let folder = place.path("apps/zerohead");
        let may = |mode| {
            let mode = std::fs::Permissions::from_mode(mode);
            std::fs::set_permissions(&folder, mode).unwrap();
        };
        // The app is there, and nobody may see it.
        may(0o000);
        let hidden = place.look();
        may(0o755);
        assert_eq!(hidden, Seen::Unsure);
        // It is not there, but its folder cannot be listed to make sure.
        place.take(&place.app());
        may(0o300);
        let unlisted = place.look();
        may(0o755);
        assert_eq!(unlisted, Seen::Unsure);
        assert_eq!(place.look(), Seen::Gone);

        // Its folder is a link to a disk that is not mounted, or the app itself is one.
        std::fs::remove_dir(&folder).unwrap();
        symlink(place.path("not-mounted"), &folder).unwrap();
        assert_eq!(place.look(), Seen::Unsure);
        std::fs::remove_file(&folder).unwrap();
        std::fs::create_dir(&folder).unwrap();
        symlink(place.path("not-mounted"), place.app()).unwrap();
        assert_eq!(place.look(), Seen::Unsure);
        // A file took the place of the folder.
        std::fs::remove_dir_all(&folder).unwrap();
        std::fs::write(&folder, "").unwrap();
        assert_eq!(place.look(), Seen::Unsure);
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn a_moved_app_is_followed_and_the_bin_is_gone() {
        let place = Place::new();
        assert_eq!(place.look(), Seen::There);
        // Moved and renamed, twice, with looks in between and without the app saying so.
        std::fs::create_dir(place.path("other")).unwrap();
        let mut at = place.app();
        for next in ["other/zerohead.app", "other/My zerohead.app"] {
            std::fs::rename(&at, place.path(next)).unwrap();
            at = place.path(next);
            assert_eq!(place.look(), Seen::There, "{next}");
            place.kept(|found| assert_eq!(found.at.canonicalize().ok(), at.canonicalize().ok()));
        }
        // Into the Bin of a disk, and back.
        for bin in [".Trash", ".Trashes/501"] {
            std::fs::create_dir_all(place.path(bin)).unwrap();
            let binned = place.path(bin).join("zerohead.app");
            std::fs::rename(&at, &binned).unwrap();
            assert_eq!(place.look(), Seen::Gone, "{bin}");
            std::fs::rename(&binned, &at).unwrap();
            assert_eq!(place.look(), Seen::There, "{bin}");
        }
        // Deleted from where it was moved to.
        place.take(&at);
        assert_eq!(place.look(), Seen::Gone);
        // A new one where the first one was.
        place.put(&place.app());
        assert_eq!(place.look(), Seen::There);
        // Started from the Bin, it says so itself.
        let binned = place.path(".Trash/zerohead.app");
        place.put(&binned);
        place.says(&binned);
        assert_eq!(place.look(), Seen::Gone);
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn the_mount_point_is_the_deepest_one_that_holds_the_path() {
        let list = b"22 1 8:2 / / rw,relatime shared:1 - ext4 /dev/sda2 rw\n\
            30 22 8:3 / /home rw - ext4 /dev/sda3 rw\n\
            31 22 8:17 / /media/a/USB\\040disk rw - vfat /dev/sdb1 rw\n\
            32 22 8:2 /srv/apps /home/a/apps rw - ext4 /dev/sda2 rw\n";
        let at = |path: &str| mount_point_in(list, Path::new(path)).unwrap();
        assert_eq!(at("/usr/bin"), Path::new("/"));
        assert_eq!(at("/home/a"), Path::new("/home"));
        assert_eq!(at("/homework"), Path::new("/"));
        assert_eq!(at("/media/a/USB disk/apps"), Path::new("/media/a/USB disk"));
        assert_eq!(at("/media/a/USB"), Path::new("/"));
        // A folder of the same disk that is mounted apart.
        assert_eq!(at("/home/a/apps/x"), Path::new("/home/a/apps"));
        assert_eq!(mount_point_in(b"", Path::new("/usr")), None);
    }
}
