#[path = "../../server/tests/common/mod.rs"]
mod common;

use std::fs;
use std::process::Command;
use zerohead_core::HoldReason;
use zerohead_store::Store;

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn commands_use_a_live_server_then_restore_offline_without_echoing_the_password() {
    let live = common::TestServer::start_unconnected().await;
    let home = live.server.store().root();
    live.server.store().create_company("Example").unwrap();
    fs::write(home.join("unknown"), "left behind").unwrap();
    let dest = live.dir.path().join("other");
    let file = live.dir.path().join("copy.age");
    let password = zerohead_store::new_token();
    let password_file = live.dir.path().join("password");
    fs::write(&password_file, format!("{password}\n")).unwrap();
    for (command, root) in [("export", home), ("restore", dest.as_path())] {
        let mut cmd = Command::new(env!("CARGO_BIN_EXE_zerohead"));
        if command == "restore" {
            cmd.arg("restore").arg("--yes");
        } else {
            cmd.arg(command);
        }
        cmd.arg(&file)
            .arg("--home")
            .arg(root)
            .arg("--password-file")
            .arg(&password_file);
        let refused = cmd.env("ZEROHEAD_AGENT_SESSION", "test").output().unwrap();
        assert!(!refused.status.success());
        let result = cmd.env_remove("ZEROHEAD_AGENT_SESSION").output().unwrap();
        let err = String::from_utf8_lossy(&result.stderr);
        assert!(
            !err.contains(&password)
                && !String::from_utf8_lossy(&result.stdout).contains(&password)
        );
        assert!(result.status.success(), "{err}");
        let output = String::from_utf8_lossy(&result.stdout);
        assert!(
            output.contains("Example") && output.contains("Left out: unknown"),
            "{output}"
        );
    }
    let copy = Store::open(&dest).unwrap();
    assert_eq!(copy.list_companies().unwrap()[0].name, "Example");
    assert!(
        copy.agent_holds()
            .unwrap()
            .iter()
            .any(|h| h.reason == HoldReason::Restored)
    );
    drop(copy);
    let second = live.dir.path().join("second.age");
    fs::write(dest.join("unknown"), "left out").unwrap();
    let saved = Command::new(env!("CARGO_BIN_EXE_zerohead"))
        .arg("export")
        .arg(&second)
        .arg("--home")
        .arg(&dest)
        .arg("--password-file")
        .arg(&password_file)
        .output()
        .unwrap();
    assert!(
        saved.status.success(),
        "{}",
        String::from_utf8_lossy(&saved.stderr)
    );
    let output = String::from_utf8_lossy(&saved.stdout);
    assert!(
        output.contains("Example") && output.contains("Left out: unknown"),
        "{output}"
    );
    let mut start = Command::new(env!("CARGO_BIN_EXE_zerohead"));
    start.args(["restore", "--start-here", "--home"]).arg(&dest);
    for (answers, success) in [("yes\nno\n", false), ("yes\nyes\n", true)] {
        use std::io::Write;
        let mut cmd = start
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
            .unwrap();
        cmd.stdin
            .take()
            .unwrap()
            .write_all(answers.as_bytes())
            .unwrap();
        let out = cmd.wait_with_output().unwrap();
        assert_eq!(
            out.status.success(),
            success,
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        assert_eq!(Store::open(&dest).unwrap().restore_marked(), !success);
    }
    live.stop().await;
}

#[test]
fn offline_export_migrates_a_copy_even_before_the_first_account() {
    let dir = tempfile::tempdir().unwrap();
    let home = dir.path().join("old");
    let store = Store::open(&home).unwrap();
    let company = store.create_company("Saved").unwrap();
    drop(store);
    let instance = home.join("instance.sqlite");
    fs::remove_file(&instance).unwrap();
    let db = rusqlite::Connection::open(&instance).unwrap();
    db.execute_batch(include_str!(
        "../../store/migrations/instance/0001_init.sql"
    ))
    .unwrap();
    db.pragma_update(None, "user_version", 1).unwrap();
    db.execute(
        "INSERT INTO companies VALUES (?1,'Saved',1,1)",
        [company.id.as_str()],
    )
    .unwrap();
    drop(db);
    let original = fs::read(&instance).unwrap();
    let pass = dir.path().join("pass");
    fs::write(&pass, zerohead_store::new_token()).unwrap();
    let file = dir.path().join("copy.age");
    let result = Command::new(env!("CARGO_BIN_EXE_zerohead"))
        .arg("export")
        .arg(&file)
        .arg("--home")
        .arg(&home)
        .arg("--password-file")
        .arg(&pass)
        .output()
        .unwrap();
    assert!(
        result.status.success(),
        "{}",
        String::from_utf8_lossy(&result.stderr)
    );
    assert!(file.is_file());
    assert_eq!(fs::read(instance).unwrap(), original);
}

#[test]
fn no_empty_export_from_a_mistyped_path() {
    let temp = tempfile::tempdir().unwrap();
    let root = temp.path().join("missing");
    let result = Command::new(env!("CARGO_BIN_EXE_zerohead"))
        .arg("export")
        .arg(temp.path().join("copy.age"))
        .arg("--home")
        .arg(&root)
        .output()
        .unwrap();
    assert!(!result.status.success());
    assert!(!root.exists());
}
