//! What a person could lose around a saved file and a service without its app (review of
//! 2026-12-30).

mod common;

use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::SeqCst};
use std::time::Duration;

use common::{PATIENCE, TestServer, fake_agent};
use serde_json::{Value, json};
use zerohead_backup::{ExportHold, Progress, SecretString, apply_pending, export, prepare};
use zerohead_runner::platform::app_place::Seen;
use zerohead_server::update::{AppTiming, Helper, Unit, UpdateOptions};
use zerohead_store::Store;

/// The disk of a computer broke, and the newest file is five weeks old. Bo was in the archive then,
/// with weeks to go. He is on hold with everybody else, and nobody pressed anything yet.
#[tokio::test]
async fn an_archived_agent_from_an_old_file_can_still_be_taken_back() {
    let dir = tempfile::tempdir().unwrap();
    let (from, to) = (dir.path().join("from"), dir.path().join("to"));
    let source = Arc::new(Store::open(&from).unwrap());
    let company = source.create_company("Acme").unwrap().id;
    let folder = source.company_dir(&company);
    let archived = zerohead_core::now_ms() - 35 * 24 * 60 * 60 * 1000;
    rusqlite::Connection::open(folder.join("company.sqlite"))
        .unwrap()
        .execute(
            "INSERT INTO agents(id,name,title,adapter,adapter_config,status,archived_at,created_at,updated_at)
             VALUES ('bo','Bo','Writer','claude_code','{}','paused',?1,1,1)",
            [archived],
        )
        .unwrap();
    let work = folder.join("agents/bo/novel.md");
    std::fs::create_dir_all(work.parent().unwrap()).unwrap();
    std::fs::write(&work, "Chapter one").unwrap();
    let progress = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    let password: SecretString = zerohead_store::new_token().into();
    let file = dir.path().join("copy.zerohead");
    export(
        &ExportHold::take(source).unwrap(),
        &file,
        &password,
        &progress,
    )
    .unwrap();
    let target = Store::open(&to).unwrap();
    prepare(&target, &file, &password, &progress).unwrap();
    drop(target);
    apply_pending(&to).unwrap();
    let work = to
        .join("companies")
        .join(company.as_str())
        .join("agents/bo/novel.md");
    assert!(work.is_file(), "it came with the file");

    let home = to.clone();
    let server = TestServer::start_unconnected_with(|config| config.home = home).await;
    assert!(server.server.engine().agents_held());
    let mut client = server.client().await;
    // The sweep of the archive runs at the start. Give it the time that a person needs to look.
    tokio::time::sleep(Duration::from_secs(2)).await;
    let back = client
        .call(
            "agents.restore",
            json!({"company_id": company.as_str(), "agent_id": "bo"}),
        )
        .await;
    server.stop().await;
    assert!(back.is_ok(), "{back:?}");
    assert!(work.is_file(), "his folder was deleted");
}

/// The file of the app was moved or got another name (an AppImage), so its place is empty.
#[derive(Default)]
struct Moved {
    gone: AtomicBool,
    looks: AtomicUsize,
    removers: AtomicUsize,
}

impl Unit for Moved {
    fn name(&self) -> &str {
        "zerohead-test"
    }
    fn main_pid(&self) -> Result<u32, String> {
        Ok(std::process::id())
    }
    fn start_helper(&self, _: &Helper) -> Result<(), String> {
        unreachable!("no update here")
    }
    fn stop_helper(&self) -> Result<(), String> {
        Ok(())
    }
    fn made_by_app(&self) -> bool {
        true
    }
    fn see_app(&self, _: &Path) -> Seen {
        self.looks.fetch_add(1, SeqCst);
        if self.gone.load(SeqCst) {
            Seen::Gone
        } else {
            Seen::There
        }
    }
    fn start_remover(&self, _: &Path) -> Result<(), String> {
        self.removers.fetch_add(1, SeqCst);
        Ok(())
    }
    fn app_timing(&self) -> AppTiming {
        AppTiming {
            look: Duration::from_millis(20),
            wait: Duration::from_millis(200),
            stopping: Duration::from_secs(2),
        }
    }
}

/// The person has the app open and moves its file from Downloads to where apps belong. The app goes
/// on, and so does its connection with the token that only programs of this user on this computer
/// can read.
#[tokio::test]
async fn an_app_that_is_open_is_not_gone_when_its_file_was_moved() {
    let unit = Arc::new(Moved::default());
    let own: Arc<dyn Unit> = unit.clone();
    let server = TestServer::start_with(|config| {
        config.update = UpdateOptions {
            unit: Some(own),
            ..Default::default()
        };
    })
    .await;
    let access = std::fs::read(server.dir.path().join("data/access.json")).unwrap();
    let access: Value = serde_json::from_slice(&access).unwrap();
    let mut app = server.connect().await;
    app.ok("auth.login", json!({"token": access["token"]}))
        .await;
    let company =
        app.ok("companies.create", json!({"name": "Acme"})).await["company"]["id"].clone();
    let agent = app
        .ok(
            "agents.create",
            json!({"company_id": company, "name": "Ada", "title": "Engineer",
                   "adapter": "claude_code", "adapter_config": fake_agent("hang")}),
        )
        .await["agent"]["id"]
        .clone();
    app.ok(
        "tasks.create",
        json!({"company_id": company, "title": "A long one", "assignee_agent_id": agent}),
    )
    .await;
    let deadline = tokio::time::Instant::now() + PATIENCE;
    loop {
        let runs = app.ok("runs.list", json!({"company_id": company})).await;
        if runs["runs"][0]["status"] == "running" {
            break;
        }
        assert!(tokio::time::Instant::now() < deadline, "{runs}");
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    unit.gone.store(true, SeqCst);
    let before = unit.looks.load(SeqCst);
    while unit.looks.load(SeqCst) < before + 40 && unit.removers.load(SeqCst) == 0 {
        // The app is there and asks something now and then.
        app.ok("agents.hold_status", json!({})).await;
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    let runs = app.ok("runs.list", json!({"company_id": company})).await;
    let removers = unit.removers.load(SeqCst);
    server.stop().await;
    assert_eq!(
        runs["runs"][0]["status"], "running",
        "cut short for nothing"
    );
    assert_eq!(removers, 0, "removed under the open app");
}
