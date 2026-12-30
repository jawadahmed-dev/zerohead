mod common;

use common::{Behaviour, Bucket, Fields, Server, sha256_hex};
use std::fs;
use std::path::PathBuf;
use std::time::{Duration, Instant};
use zerohead_update::{Outcome, PLATFORM};

#[test]
fn cleanup_matches_the_installation_and_never_follows_a_sibling_link() {
    use zerohead_update::desktop::{clean, launcher};
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead");
    fs::create_dir_all(launcher(&app).parent().unwrap()).unwrap();
    fs::write(launcher(&app), "working").unwrap();
    let new = |suffix: &str| {
        let path = root.path().join(format!(".zerohead-{suffix}"));
        fs::create_dir(&path).unwrap();
        path
    };
    let unknown = new("other1");
    let foreign = new("other2");
    let ours = new("ours12");
    let marker = "zerohead-staging-v1";
    fs::write(foreign.join(marker), "another app").unwrap();
    fs::write(ours.join(marker), app.as_os_str().as_encoded_bytes()).unwrap();
    #[cfg(unix)]
    std::os::unix::fs::symlink(&unknown, ours.join("nested")).unwrap();
    clean(&app, "1.2.3").unwrap();
    assert!(!ours.exists());
    assert!(unknown.exists() && foreign.exists());
    assert_eq!(fs::read_to_string(launcher(&app)).unwrap(), "working");
}

#[cfg(windows)]
#[test]
fn interrupted_move_is_repaired_once_and_never_over_an_installed_app() {
    use zerohead_update::desktop::{launcher, repair};
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead-desktop");
    let work = root.path().join(".zerohead-abc123");
    let previous = work.join("previous");
    fs::create_dir_all(&previous).unwrap();
    fs::write(launcher(&previous), "old").unwrap();
    fs::write(
        work.join("zerohead-staging-v1"),
        app.as_os_str().as_encoded_bytes(),
    )
    .unwrap();
    fs::create_dir(&app).unwrap();
    repair(&app, &work).unwrap();
    assert!(previous.exists());
    fs::remove_dir(&app).unwrap();
    repair(&app, &work).unwrap();
    assert_eq!(fs::read_to_string(launcher(&app)).unwrap(), "old");
    assert!(!work.exists());

    // A setup before the next login must recover a self-update too. Even a setup that then fails.
    fs::create_dir(&work).unwrap();
    fs::write(
        work.join("zerohead-staging-v1"),
        app.as_os_str().as_encoded_bytes(),
    )
    .unwrap();
    fs::rename(&app, &previous).unwrap();
    let notes = root.path().join("notes");
    fs::write(&notes, work.to_str().unwrap()).unwrap();
    zerohead_update::desktop::clean_elsewhere(&notes, true).unwrap();
    zerohead_update::desktop::setup::begin(&app).unwrap();
    zerohead_update::desktop::setup::undo(&app).unwrap();
    assert_eq!(fs::read_to_string(launcher(&app)).unwrap(), "old");
    assert!(!work.exists());
}

/// The setup unpacks beside the app, so what was there starts until the very end, and also when the
/// computer was switched off between the two moves.
#[cfg(windows)]
#[test]
fn a_setup_that_was_cut_short_leaves_the_app_that_was_there() {
    use zerohead_update::desktop::{launcher, registers, repair, setup};
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead-desktop");
    let work = root.path().join(".zerohead-setup1");
    // As Tauri's setup leaves it: the server beside the launcher, and an uninstaller of its own.
    fs::create_dir(&app).unwrap();
    for file in ["zerohead.exe", "uninstall.exe"] {
        fs::write(app.join(file), "old").unwrap();
    }
    fs::write(launcher(&app), "old").unwrap();
    // That uninstaller must never be started by a repair: it would remove the app and the service.
    assert!(!registers(&app));
    let old = || fs::read_to_string(launcher(&app)).unwrap() == "old" && !registers(&app);
    let unpack = || {
        setup::begin(&app).unwrap();
        fs::create_dir(work.join("new")).unwrap();
        fs::write(work.join("new/part"), "half").unwrap();
    };

    // While it unpacks. The next setup starts afresh.
    unpack();
    assert!(old());
    unpack();
    // Between the moves. The next login puts it back, and so does the next setup.
    for next_setup in [false, true] {
        fs::rename(&app, work.join("previous")).unwrap();
        if next_setup {
            setup::begin(&app).unwrap();
            assert!(work.exists() && !work.join("new").exists());
        } else {
            repair(&app, &work).unwrap();
            assert!(!work.exists());
            unpack();
        }
        assert!(old());
    }
    // What does not open is thrown away, and nothing was moved for it.
    unpack();
    assert!(!setup::finish(&app, "1.2.3", |_| panic!("moved")).unwrap());
    assert!(old() && !work.exists());
    // A folder that this setup did not make is none of its business.
    fs::create_dir_all(work.join("new")).unwrap();
    fs::write(work.join("mine"), "keep").unwrap();
    assert!(setup::finish(&app, "1.2.3", |_| Ok(())).is_err());
    assert!(setup::begin(&app).is_err());
    assert_eq!(fs::read_to_string(work.join("mine")).unwrap(), "keep");
    assert!(old() && work.exists());
    // The app since then is told apart by where its updater is.
    fs::create_dir_all(app.join("app/resources")).unwrap();
    fs::write(app.join("app/resources/zerohead-app-update.exe"), "").unwrap();
    assert!(registers(&app));
}

#[cfg(windows)]
#[test]
fn setup_leaves_an_unrelated_installation_folder_alone() {
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead-desktop");
    fs::create_dir(&app).unwrap();
    fs::write(app.join("mine"), "keep").unwrap();
    assert!(zerohead_update::desktop::setup::begin(&app).is_err());
    fs::write(zerohead_update::desktop::launcher(&app), "old").unwrap();
    assert!(zerohead_update::desktop::setup::begin(&app).is_err());
    assert_eq!(fs::read_to_string(app.join("mine")).unwrap(), "keep");
    // What Windows and Java write there by themselves is nobody's, and holds up no setup.
    fs::remove_file(app.join("mine")).unwrap();
    for file in ["desktop.ini", "Thumbs.db", "hs_err_pid1234.log"] {
        fs::write(app.join(file), "").unwrap();
    }
    zerohead_update::desktop::setup::begin(&app).unwrap();
    // A folder of such a name is somebody's all the same.
    fs::create_dir(app.join("hs_err_pid1.log")).unwrap();
    assert!(zerohead_update::desktop::setup::begin(&app).is_err());
}

fn publish(bucket: &Bucket, system: &str, version: &str, payload: &[u8]) -> PathBuf {
    let platform = format!("desktop-{system}");
    let mut latest = format!("version={version}\napp_version={version}\n");
    let mut last = PathBuf::new();
    let suffixes: &[&str] = match system {
        "windows-x86_64" => &["-setup.exe"],
        "macos-aarch64" => &[".dmg", ".app.tar.gz"],
        "linux-x86_64" => &[".deb", ".rpm", ".AppImage"],
        _ => unreachable!(),
    };
    let folder = bucket.path(&format!("releases/{version}"));
    fs::create_dir_all(&folder).unwrap();
    fs::create_dir_all(bucket.path("latest")).unwrap();
    for suffix in suffixes {
        let file = format!("zerohead-desktop-{version}-{system}{suffix}");
        let sha256 = sha256_hex(payload);
        latest.push_str(&format!("file={file}\nsha256={sha256}\n"));
        last = folder.join(&file);
        if Some(suffix) == suffixes.last() {
            let fields = Fields {
                key_id: bucket.key.id(),
                platform: platform.clone(),
                version: version.to_string(),
                file: file.clone(),
                sha256,
            };
            fs::write(
                folder.join(format!("{file}.signed")),
                fields.statement(&bucket.key),
            )
            .unwrap();
            fs::write(&last, payload).unwrap();
        }
    }
    fs::write(bucket.path(&format!("latest/{platform}")), latest).unwrap();
    last
}

#[test]
fn only_the_signed_update_payload_of_this_system() {
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    for system in ["windows-x86_64", "macos-aarch64", "linux-x86_64"] {
        let file = publish(&bucket, system, "1.2.3", b"payload");
        let check = |running, key| {
            server
                .updater(running, &[key])
                .on_platform(system)
                .desktop()
                .check()
        };
        assert_eq!(check("1.2.3", bucket.key.public), Outcome::UpToDate);
        assert!(matches!(check("1.2.2", [0; 32]), Outcome::NotSigned { .. }));
        let Outcome::Available(found) = check("1.2.2", bucket.key.public) else {
            panic!()
        };
        assert!(file.ends_with(found.file()));
    }
}

/// The size is judged by what the server announces, before anything of it is on the disk. Installed apps
/// keep their limit for ever, so it is well above what a release may be today.
#[test]
fn a_large_release_is_taken_and_a_dead_line_is_not_its_fault() {
    use zerohead_update::Tuning;
    use zerohead_update::desktop::{APPIMAGE_MARK, cut_off, discard, launcher};
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", b"the first of many bytes");
    let desktop = || {
        server
            .updater("1.2.2", &[bucket.key.public])
            .on_platform(PLATFORM)
            .desktop()
    };
    let Outcome::Available(found) = desktop().check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead");
    fs::create_dir_all(launcher(&app).parent().unwrap()).unwrap();
    fs::write(launcher(&app), APPIMAGE_MARK).unwrap();
    let path = format!("releases/1.2.3/{}", found.file());
    let fetch = |updater: zerohead_update::Updater, behaviour| {
        server.behave(&path, behaviour);
        let error = updater.fetch_app(&found, &app).unwrap_err();
        let left = fs::read_dir(root.path()).unwrap().count() - 1;
        assert_eq!(left == 1, cut_off(&error), "only what can go on stays");
        discard(&app).unwrap();
        error
    };

    // Each ends early, but only the last was refused for its size.
    for length in [160_000_000, 250_000_000, 500_000_000] {
        assert!(cut_off(&fetch(desktop(), Behaviour::Promise(length))));
    }
    let refused = fetch(desktop(), Behaviour::Promise(500_000_001));
    assert!(!cut_off(&refused) && refused.to_string().contains("size limit"));

    let wait = Duration::from_secs(20);
    let quick = Tuning {
        archive_silence: Some(Duration::from_millis(200)),
        ..server.quick()
    };
    let begun = Instant::now();
    let patient = Tuning {
        archive_total: wait,
        ..quick
    };
    let silent = fetch(desktop().with_tuning(patient), Behaviour::Silent(wait));
    assert!(cut_off(&silent) && begun.elapsed() < wait / 2);
}

/// Only in desktop-build.yml. Apply the actual installer twice. A signed release whose
/// window reports the wrong version must not touch the installation.
#[test]
#[ignore = "needs a packaged app and a display on a clean runner"]
fn installed_app() {
    assert_eq!(std::env::var("GITHUB_ACTIONS").unwrap(), "true");
    let app = PathBuf::from(std::env::var_os("TEST_DESKTOP_APP").unwrap());
    let payload = fs::read(std::env::var_os("TEST_DESKTOP_UPDATE").unwrap()).unwrap();
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    let updater = server
        .updater("0.0.0", &[bucket.key.public])
        .on_platform(PLATFORM)
        .desktop();
    let version = env!("CARGO_PKG_VERSION");
    for target in [version, "999.0.0"] {
        let file = publish(&bucket, PLATFORM, target, &payload);
        let Outcome::Available(found) = updater.check() else {
            panic!()
        };
        let before = app.metadata().unwrap().modified().unwrap();
        let staged = updater.stage_app(&found, &app);
        assert_eq!(app.metadata().unwrap().modified().unwrap(), before);
        if target == version {
            staged.unwrap().replace().unwrap();
        } else {
            let error = staged.err().unwrap().to_string();
            assert_eq!(error, "the new window did not open");
        }
        fs::write(file, b"bad download").unwrap();
        assert!(updater.stage_app(&found, &app).is_err());
    }
}

/// The app that a browser's AppImage starts (a pressed `zerohead://` link) finds that browser's path in
/// `APPIMAGE`, and hands it on as its own. On Windows and a Mac the helper sees that it is not its app.
#[cfg(target_os = "linux")]
#[test]
fn the_helper_refuses_an_appimage_of_another_program() {
    let root = tempfile::tempdir().unwrap();
    let home = root.path().join("zerohead-desktop");
    fs::create_dir(&home).unwrap();
    let browser = root.path().join("Browser.AppImage");
    fs::write(&browser, OTHER_PROGRAM).unwrap();
    let accepts = || {
        std::process::Command::new(env!("CARGO_BIN_EXE_zerohead-app-update"))
            .arg("--clean")
            .arg(&browser)
            .current_dir(&home)
            .stderr(std::process::Stdio::null())
            .status()
            .unwrap()
            .success()
    };
    assert!(!accepts(), "a browser passes for the zerohead app");
    // The mark counts only at the very end, so a file that was cut off has none.
    for (end, ours) in [("", true), ("x", false)] {
        fs::write(&browser, marked(OTHER_PROGRAM, end)).unwrap();
        assert_eq!(accepts(), ours);
    }
}

#[cfg(target_os = "linux")]
fn marked(program: &[u8], end: &str) -> Vec<u8> {
    [
        program,
        zerohead_update::desktop::APPIMAGE_MARK,
        end.as_bytes(),
    ]
    .concat()
}

#[cfg(target_os = "linux")]
const OTHER_PROGRAM: &[u8] = b"\x7fELF\x02\x01\x01\0AI\x02a browser";

/// A release whose program says at once that its window opened.
#[cfg(target_os = "linux")]
const QUICK_APP: &[u8] = b"#!/bin/sh\nprintf 1.2.3 > \"$ZEROHEAD_APP_HOME/ready\"\nexit\n";

/// What that costs: the browser is gone, and nobody was asked.
#[cfg(target_os = "linux")]
#[test]
fn an_update_never_replaces_the_appimage_of_another_program() {
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", &marked(QUICK_APP, ""));
    let updater = server.updater("1.2.2", &[bucket.key.public]).desktop();
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let browser = root.path().join("Browser.AppImage");
    fs::write(&browser, OTHER_PROGRAM).unwrap();
    let _ = updater
        .stage_app(&found, &browser)
        .and_then(|staged| staged.replace());
    assert!(
        fs::read(&browser).unwrap() == OTHER_PROGRAM,
        "the browser was replaced with zerohead"
    );
    // A release without the mark would be the last update, so it is refused too.
    fs::write(&browser, marked(OTHER_PROGRAM, "")).unwrap();
    updater
        .stage_app(&found, &browser)
        .unwrap()
        .replace()
        .unwrap();
    assert_eq!(fs::read(&browser).unwrap(), marked(QUICK_APP, ""));
    publish(&bucket, PLATFORM, "1.2.4", QUICK_APP);
    let Outcome::Available(unmarked) = updater.check() else {
        panic!()
    };
    assert!(updater.stage_app(&unmarked, &browser).is_err());
}

#[cfg(target_os = "linux")]
#[test]
fn a_download_changed_while_waiting_for_quit_never_replaces_the_app() {
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", &marked(QUICK_APP, ""));
    let updater = server.updater("1.2.2", &[bucket.key.public]).desktop();
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead.AppImage");
    let old = marked(b"working", "");
    fs::write(&app, &old).unwrap();
    let work = updater.fetch_app(&found, &app).unwrap();
    let staged = updater.stage_app(&found, &app).unwrap();
    fs::write(work.join(found.file()), marked(b"damaged", "")).unwrap();
    assert!(staged.replace().is_err());
    assert_eq!(fs::read(app).unwrap(), old);
}

/// Most people never quit an app in the tray: they switch the computer off. The helper is ended with
/// everything else then, and the next start may not fetch the same 100 MB again, every day.
#[cfg(target_os = "linux")]
#[test]
fn a_checked_download_is_not_fetched_again_after_the_computer_was_switched_off() {
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    let file = publish(&bucket, PLATFORM, "1.2.3", &marked(QUICK_APP, ""));
    let updater = server.updater("1.2.2", &[bucket.key.public]).desktop();
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead.AppImage");
    fs::write(&app, marked(b"old", "")).unwrap();
    // A signal runs no destructor.
    std::mem::forget(updater.stage_app(&found, &app).unwrap());
    zerohead_update::desktop::clean(&app, "1.2.2").unwrap();
    drop(updater.stage_app(&found, &app).unwrap());
    let fetched = || {
        let all = server.requests();
        all.iter().filter(|path| file.ends_with(path)).count()
    };
    assert_eq!(fetched(), 1, "the same signed file was fetched again");

    // It is looked at again before it is used, and what is not what was signed is not.
    let kept = || {
        let beside = fs::read_dir(root.path()).unwrap();
        let work = beside
            .map(|entry| entry.unwrap().path())
            .filter(|path| path.is_dir());
        work.map(|work| work.join(found.file())).collect::<Vec<_>>()
    };
    assert_eq!(kept().len(), 1);
    fs::write(&kept()[0], marked(b"#!/bin/sh\nexit\n", "")).unwrap();
    updater.stage_app(&found, &app).unwrap().replace().unwrap();
    assert_eq!(fetched(), 2);
    assert_eq!(fs::read(&app).unwrap(), marked(QUICK_APP, ""));
    assert!(kept().is_empty(), "nothing is left beside the app");
}

/// One that does not open here is tried again without another download, and goes when it is given up. One
/// for a version that this app has by now goes at the next start.
#[cfg(target_os = "linux")]
#[test]
fn a_download_stays_only_as_long_as_it_can_be_used() {
    use zerohead_update::desktop::{clean, discard};
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead.AppImage");
    let old = marked(b"old", "");
    fs::write(&app, &old).unwrap();
    let beside = || fs::read_dir(root.path()).unwrap().count() - 1;
    let publish = |version: &str, app: &[u8]| {
        publish(&bucket, PLATFORM, version, &marked(app, ""));
        let updater = server.updater("0.0.1", &[bucket.key.public]).desktop();
        let Outcome::Available(found) = updater.check() else {
            panic!()
        };
        (updater, found)
    };

    let (updater, broken) = publish("999.0.0", b"#!/bin/sh\nexit 1\n");
    for _ in 0..2 {
        assert!(updater.stage_app(&broken, &app).is_err());
        clean(&app, "0.0.1").unwrap();
        assert_eq!(beside(), 1);
    }
    let all = server.requests();
    let fetched = all.iter().filter(|path| path.ends_with(broken.file()));
    assert_eq!(fetched.count(), 1);
    discard(&app).unwrap();
    assert_eq!(beside(), 0);

    let (updater, past) = publish(
        "0.0.2",
        b"#!/bin/sh\nprintf 0.0.2 > \"$ZEROHEAD_APP_HOME/ready\"\nexit\n",
    );
    drop(updater.stage_app(&past, &app).unwrap());
    assert_eq!(beside(), 1);
    clean(&app, "0.0.2").unwrap();
    assert_eq!(beside(), 0);
    assert_eq!(fs::read(&app).unwrap(), old);
}

/// Said before anything is fetched. An account without administrator rights on a Mac is the usual case.
#[cfg(unix)]
#[test]
fn a_folder_that_this_account_may_not_change_is_an_obstacle() {
    use std::os::unix::fs::PermissionsExt;
    use zerohead_update::desktop::{launcher, obstacle};
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead");
    fs::create_dir_all(launcher(&app).parent().unwrap()).unwrap();
    fs::write(launcher(&app), "").unwrap();
    assert_eq!(obstacle(&app), None);
    let may = |path: &std::path::Path, mode| {
        fs::set_permissions(path, fs::Permissions::from_mode(mode)).unwrap();
    };
    may(root.path(), 0o555);
    assert_eq!(obstacle(&app), Some("folder"));
    may(root.path(), 0o755);
    if app.is_dir() {
        // Somebody else installed it.
        may(&app, 0o555);
        assert_eq!(obstacle(&app), Some("folder"));
        may(&app, 0o755);
    }
    assert_eq!(fs::read_dir(root.path()).unwrap().count(), 1);
}

/// 160 MB at 40 KB a second need more than the hour there is, as on a phone's line that was slowed down. Each
/// try begins with the first byte again, so the app is never updated, is never told so, and keeps the line
/// busy every other hour.
#[test]
fn a_slow_line_gets_the_update_in_the_end() {
    use zerohead_update::Tuning;
    use zerohead_update::desktop::{APPIMAGE_MARK, launcher};
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", &[7; 100_000]);
    let updater = server
        .updater("1.2.2", &[bucket.key.public])
        .on_platform(PLATFORM)
        .desktop()
        .with_tuning(Tuning {
            // The hour. All of it takes one and a half.
            archive_total: Duration::from_secs(1),
            ..server.quick()
        });
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead");
    fs::create_dir_all(launcher(&app).parent().unwrap()).unwrap();
    fs::write(launcher(&app), APPIMAGE_MARK).unwrap();
    server.behave(
        &format!("releases/1.2.3/{}", found.file()),
        Behaviour::Slowly(Duration::from_millis(150)),
    );
    assert!(
        (0..5).any(|_| updater.fetch_app(&found, &app).is_ok()),
        "five tries, and none is any further than the first"
    );
}

/// The beginning can be damaged by now, and a line can answer without looking at the range. Whatever happens,
/// what comes out of it is what was signed.
#[test]
fn what_was_fetched_before_is_used_only_when_it_fits() {
    use zerohead_update::desktop::{APPIMAGE_MARK, clean, cut_off, launcher};
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    let payload = [7; 100_000];
    publish(&bucket, PLATFORM, "1.2.3", &payload);
    let updater = server
        .updater("1.2.2", &[bucket.key.public])
        .on_platform(PLATFORM)
        .desktop();
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead");
    fs::create_dir_all(launcher(&app).parent().unwrap()).unwrap();
    fs::write(launcher(&app), APPIMAGE_MARK).unwrap();
    let path = format!("releases/1.2.3/{}", found.file());
    let part = || {
        let beside = fs::read_dir(root.path()).unwrap();
        let mut folders = beside
            .map(|entry| entry.unwrap().path())
            .filter(|folder| *folder != app);
        folders
            .next()
            .map(|work| work.join(format!("{}.part", found.file())))
    };
    let cut = || {
        server.behave(&path, Behaviour::CutShort);
        assert!(cut_off(&updater.fetch_app(&found, &app).unwrap_err()));
        assert_eq!(fs::read(part().unwrap()).unwrap(), &payload[..50_000]);
    };
    cut();
    // Answered with the first half again, and not put behind the one that is there.
    cut();
    clean(&app, "1.2.2").unwrap();
    #[cfg(windows)]
    {
        // Windows denies reads of locked bytes, even through another handle in this process.
        let held = fs::File::options()
            .write(true)
            .open(part().unwrap())
            .unwrap();
        held.lock().unwrap();
        let error = updater.fetch_app(&found, &app).unwrap_err();
        assert!(!zerohead_update::desktop::no_room(&error), "{error}");
        assert!(cut_off(&error), "a locked download is not a failed release");
        drop(held);
        assert_eq!(fs::read(part().unwrap()).unwrap(), &payload[..50_000]);
    }
    fs::write(part().unwrap(), [0; 50_000]).unwrap();
    server.behave(&path, Behaviour::Slowly(Duration::ZERO));
    let work = updater.fetch_app(&found, &app).unwrap();
    assert_eq!(fs::read(work.join(found.file())).unwrap(), payload);
    let asked = server.requests();
    assert_eq!(asked.iter().filter(|asked| **asked == path).count(), 4);

    // By then the app has this version, from somewhere else.
    fs::remove_dir_all(work).unwrap();
    cut();
    clean(&app, "1.2.3").unwrap();
    assert!(part().is_none());
}

/// "A full disk can be another one tomorrow" (`obstacle`), and no version is to blame for it. But it counts as
/// a try, so after three of them the app says that the version did not work here, and never tries it again.
#[cfg(target_os = "linux")]
#[test]
fn a_full_disk_is_not_the_fault_of_the_version() {
    use std::process::Command;
    use zerohead_update::desktop::cut_off;
    const INSIDE: &str = "TEST_UPDATE_WITHOUT_ROOM";
    if std::env::var_os(INSIDE).is_none() {
        // A program of its own, because the limit is for all of it.
        let alone = "trap '' XFSZ; exec \"$0\" --exact a_full_disk_is_not_the_fault_of_the_version";
        let status = Command::new("sh")
            .args(["-c", alone])
            .arg(std::env::current_exe().unwrap())
            .env(INSIDE, "yes")
            .status();
        assert!(status.unwrap().success(), "see what it says above");
        return;
    }
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", &marked(&[7; 300_000], ""));
    let updater = server.updater("1.2.2", &[bucket.key.public]).desktop();
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead.AppImage");
    fs::write(&app, marked(b"old", "")).unwrap();
    // No file can grow over this, which a program hears in the same way as that the disk is full.
    let room = Command::new("prlimit")
        .arg(format!("--pid={}", std::process::id()))
        .arg("--fsize=100000")
        .status();
    assert!(room.unwrap().success());
    let error = updater.fetch_app(&found, &app).unwrap_err();
    assert!(error.to_string().contains("Could not write"), "{error}");
    assert!(cut_off(&error), "counted against the version: {error}");
}

/// The repair has one try, because Windows forgets it before it starts it. A move waits for a virus scanner,
/// and the repair does not.
#[cfg(windows)]
#[test]
fn a_repair_waits_for_a_virus_scanner_as_a_move_does() {
    use zerohead_update::desktop::{launcher, repair};
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("zerohead-desktop");
    let work = root.path().join(".zerohead-setup1");
    let previous = work.join("previous");
    fs::create_dir_all(&previous).unwrap();
    fs::write(launcher(&previous), "old").unwrap();
    let owner = app.as_os_str().as_encoded_bytes();
    fs::write(work.join("zerohead-staging-v1"), owner).unwrap();
    let scanned = fs::File::open(launcher(&previous)).unwrap();
    let scanner = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_secs(1));
        drop(scanned);
    });
    let repaired = repair(&app, &work);
    scanner.join().unwrap();
    assert!(app.exists(), "the app stays away: {repaired:?}");
}

/// The browser puts an AppImage into Downloads, and many people move it later. What was fetched beside it stays
/// in the old folder for ever then, hidden and over 130 MB large, because only its new neighbours are looked at.
#[cfg(target_os = "linux")]
#[test]
fn nothing_stays_where_the_appimage_was_before() {
    use zerohead_update::desktop::clean_elsewhere;
    let bucket = Bucket::new();
    let server = Server::start(bucket.dir.path());
    publish(&bucket, PLATFORM, "1.2.3", &marked(QUICK_APP, ""));
    let root = tempfile::tempdir().unwrap();
    let notes = root.path().join("folders");
    let updater = server
        .updater("1.2.2", &[bucket.key.public])
        .desktop()
        .noting(notes.clone());
    let Outcome::Available(found) = updater.check() else {
        panic!()
    };
    let (downloads, programs) = (root.path().join("Downloads"), root.path().join("Programs"));
    fs::create_dir(&downloads).unwrap();
    fs::create_dir(&programs).unwrap();
    let app = downloads.join("zerohead.AppImage");
    fs::write(&app, marked(b"old", "")).unwrap();
    // The computer was switched off while the update waited.
    std::mem::forget(updater.stage_app(&found, &app).unwrap());
    let count = |folder| fs::read_dir(folder).unwrap().count();
    // Another copy cleans up, and this one is still there.
    clean_elsewhere(&notes, false).unwrap();
    assert_eq!(count(&downloads), 2);
    let moved = programs.join("zerohead.AppImage");
    fs::rename(&app, &moved).unwrap();
    zerohead_update::desktop::clean(&moved, "1.2.2").unwrap();
    clean_elsewhere(&notes, false).unwrap();
    updater
        .stage_app(&found, &moved)
        .unwrap()
        .replace()
        .unwrap();
    assert_eq!(count(&programs), 1);
    assert_eq!(count(&downloads), 0);
    // To be written down is not enough: the folder itself has to say whose it is.
    let foreign = downloads.join(".zerohead-other1");
    fs::create_dir(&foreign).unwrap();
    fs::write(&notes, foreign.to_str().unwrap()).unwrap();
    clean_elsewhere(&notes, true).unwrap();
    assert!(foreign.exists());
}

#[cfg(target_os = "linux")]
#[test]
fn removing_an_appimage_before_the_helper_hears_about_it_still_discards_the_download() {
    let root = tempfile::tempdir().unwrap();
    let app = root.path().join("gone.AppImage");
    let work = root.path().join(".zerohead-abc123");
    fs::create_dir(&work).unwrap();
    fs::write(
        work.join("zerohead-staging-v1"),
        app.as_os_str().as_encoded_bytes(),
    )
    .unwrap();
    fs::write(work.join("download"), "ours").unwrap();
    let foreign = root.path().join(".zerohead-abc124");
    fs::create_dir(&foreign).unwrap();
    fs::write(foreign.join("zerohead-staging-v1"), "other").unwrap();
    zerohead_update::desktop::discard(&app).unwrap();
    assert!(!work.exists() && foreign.exists());
}
