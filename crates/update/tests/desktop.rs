mod common;

use common::{Bucket, Fields, Server, sha256_hex};
use std::fs;
use std::path::PathBuf;
use zerohead_update::{Outcome, PLATFORM};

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

/// Only in desktop-build.yml. Apply the actual installer twice. A signed release whose
/// window reports the wrong version must give us back the exact original installation.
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
        let staged = updater.stage_app(&found, &app).unwrap();
        assert_eq!(app.metadata().unwrap().modified().unwrap(), before);
        let result = staged.replace();
        if target == version {
            result.unwrap();
        } else {
            assert_eq!(
                result.unwrap_err().to_string(),
                "the new window did not open"
            );
            assert_eq!(app.metadata().unwrap().modified().unwrap(), before);
        }
        fs::write(file, b"bad download").unwrap();
        assert!(updater.stage_app(&found, &app).is_err());
    }
}
