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
    live.stop().await;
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
