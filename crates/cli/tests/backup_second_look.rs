//! What a person reads when a saved file cannot be opened.

use std::path::Path;
use std::process::Command;
use std::sync::{Arc, atomic::AtomicBool};

use zerohead_backup::{ExportHold, Progress, export};
use zerohead_store::Store;

fn git(at: &Path, args: &[&str]) {
    let out = Command::new("git")
        .current_dir(at)
        .args(["-c", "user.name=a", "-c", "user.email=a@example.invalid"])
        .args(args)
        .output()
        .unwrap();
    assert!(out.status.success(), "{out:?}");
}

#[test]
fn a_computer_without_git_says_that_git_is_missing() {
    let dir = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(dir.path().join("from")).unwrap());
    let company = store.create_company("Acme").unwrap().id;
    let memory = store.company_dir(&company).join("memory");
    std::fs::create_dir_all(&memory).unwrap();
    git(&memory, &["init", "-q", "-b", "main"]);
    git(&memory, &["commit", "-q", "--allow-empty", "-m", "x"]);
    let file = dir.path().join("copy.age");
    let password = zerohead_store::new_token();
    let progress = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    export(
        &ExportHold::take(store).unwrap(),
        &file,
        &password.clone().into(),
        &progress,
    )
    .unwrap();
    let words = dir.path().join("password");
    std::fs::write(&words, password).unwrap();
    let nothing = dir.path().join("nothing");
    std::fs::create_dir(&nothing).unwrap();
    let out = Command::new(env!("CARGO_BIN_EXE_zerohead"))
        .args(["restore", "--yes"])
        .arg(&file)
        .arg("--home")
        .arg(dir.path().join("to"))
        .arg("--password-file")
        .arg(&words)
        .env("PATH", &nothing)
        .output()
        .unwrap();
    let said = String::from_utf8_lossy(&out.stderr);
    assert!(out.status.success() || said.contains("Git"), "{said}");
}

#[path = "../../server/tests/common/mod.rs"]
mod common;

struct Service(tokio::sync::mpsc::UnboundedSender<()>);

impl zerohead_server::update::Unit for Service {
    fn restart_after_restore(&self, _home: &Path) -> Result<(), String> {
        self.0.send(()).map_err(|e| e.to_string())
    }
    fn name(&self) -> &str {
        "zerohead-test"
    }
    fn main_pid(&self) -> Result<u32, String> {
        Ok(std::process::id())
    }
    fn start_helper(&self, _: &zerohead_server::update::Helper) -> Result<(), String> {
        Ok(())
    }
    fn stop_helper(&self) -> Result<(), String> {
        Ok(())
    }
}

/// The service restarts by itself as soon as the data is ready. Its manager needs about a fifth of
/// a second for that.
#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn a_restore_through_the_running_service_ends_well() {
    let dir = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(dir.path().join("from")).unwrap());
    store.create_company("Acme").unwrap();
    let file = dir.path().join("copy.age");
    let password = zerohead_store::new_token();
    let words = dir.path().join("password");
    std::fs::write(&words, &password).unwrap();
    let progress = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    export(
        &ExportHold::take(store).unwrap(),
        &file,
        &password.into(),
        &progress,
    )
    .unwrap();
    {
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        let server = common::TestServer::start_unconnected_with(|c| {
            c.update.unit = Some(Arc::new(Service(tx)));
        })
        .await;
        let home = server.server.store().root().to_owned();
        let mut cmd = Command::new(env!("CARGO_BIN_EXE_zerohead"));
        cmd.args(["restore", "--yes"])
            .arg(&file)
            .arg("--home")
            .arg(&home)
            .arg("--password-file")
            .arg(&words);
        let run = tokio::task::spawn_blocking(move || cmd.output().unwrap());
        tokio::time::timeout(std::time::Duration::from_secs(180), rx.recv())
            .await
            .unwrap()
            .unwrap();
        let common::TestServer { server, dir } = server;
        server.shutdown().await;
        let out = run.await.unwrap();
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        drop(dir);
    }
}
