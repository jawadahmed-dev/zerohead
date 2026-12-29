//! What the server does when the app that set up its service is gone (`plan/61` §13). The service
//! manager and the app are a [`FakeUnit`]: no test runs `systemctl` or `launchctl`, and nothing is
//! removed. The rules about time are tested with the decision itself (`src/app_gone.rs`).

mod common;

use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::SeqCst};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use common::{Client, PATIENCE, TestServer, fake_agent};
use serde_json::{Value, json};
use zerohead_core::UpdatePhase;
use zerohead_runner::platform::app_place::Seen;
use zerohead_server::update::{AppTiming, Helper, Unit, UpdateOptions};

struct FakeUnit {
    from_app: bool,
    seen: Mutex<Seen>,
    looks: AtomicUsize,
    removers: AtomicUsize,
    stopped: AtomicBool,
    look: Duration,
    wait: Duration,
}

impl FakeUnit {
    fn new(from_app: bool, wait: Duration) -> Arc<Self> {
        Self::looking(from_app, Duration::from_millis(20), wait)
    }

    fn looking(from_app: bool, look: Duration, wait: Duration) -> Arc<Self> {
        Arc::new(Self {
            from_app,
            seen: Mutex::new(Seen::There),
            looks: AtomicUsize::new(0),
            removers: AtomicUsize::new(0),
            stopped: AtomicBool::new(false),
            look,
            wait,
        })
    }

    async fn sees(&self, seen: Seen) {
        *self.seen.lock().unwrap() = seen;
        self.a_few_looks().await;
    }

    async fn a_few_looks(&self) {
        let before = self.looks.load(SeqCst);
        eventually("a look", async || self.looks.load(SeqCst) > before + 2).await;
    }
}

impl Unit for FakeUnit {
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
        self.from_app
    }
    fn see_app(&self, _: &Path) -> Seen {
        self.looks.fetch_add(1, SeqCst);
        *self.seen.lock().unwrap()
    }
    fn start_remover(&self, _: &Path) -> Result<(), String> {
        self.removers.fetch_add(1, SeqCst);
        Ok(())
    }
    fn stop_remover(&self) -> Result<(), String> {
        self.stopped.store(true, SeqCst);
        Ok(())
    }
    fn app_timing(&self) -> AppTiming {
        AppTiming {
            look: self.look,
            wait: self.wait,
            stopping: Duration::from_secs(2),
        }
    }
}

const LONG: Duration = Duration::from_secs(3600);

async fn eventually(what: &str, mut check: impl AsyncFnMut() -> bool) {
    let deadline = tokio::time::Instant::now() + PATIENCE;
    while !check().await {
        assert!(tokio::time::Instant::now() < deadline, "never: {what}");
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

async fn server(unit: &Arc<FakeUnit>) -> TestServer {
    let unit: Arc<dyn Unit> = unit.clone();
    TestServer::start_with(|config| {
        config.update = UpdateOptions {
            unit: Some(unit),
            ..Default::default()
        };
    })
    .await
}

/// A company with one agent, and a task for it.
async fn work(client: &mut Client, scenario: &str) -> String {
    let company = client
        .ok("companies.create", json!({ "name": "Acme" }))
        .await;
    let company = company["company"]["id"].as_str().unwrap().to_owned();
    let agent = json!({
        "company_id": company, "name": "Ada", "title": "Engineer", "adapter": "claude_code",
        "adapter_config": fake_agent(scenario),
    });
    let agent = client.ok("agents.create", agent).await["agent"]["id"].clone();
    let task = json!({ "company_id": company, "title": "Look", "assignee_agent_id": agent });
    client.ok("tasks.create", task).await;
    company
}

async fn runs(client: &mut Client, company: &str) -> Vec<Value> {
    let runs = client
        .ok("runs.list", json!({ "company_id": company }))
        .await;
    runs["runs"].as_array().unwrap().clone()
}

#[tokio::test]
async fn nothing_starts_while_the_app_is_gone_and_all_goes_on_when_it_is_back() {
    let unit = FakeUnit::new(true, LONG);
    let server = server(&unit).await;
    let mut client = server.client().await;
    unit.sees(Seen::Gone).await;
    let company = work(&mut client, "text_only").await;
    unit.a_few_looks().await;
    assert!(runs(&mut client, &company).await.is_empty());
    // A doubt is as good as the app itself.
    unit.sees(Seen::Unsure).await;
    eventually("the run that waited", async || {
        let runs = runs(&mut client, &company).await;
        runs.len() == 1 && runs[0]["status"] == "succeeded"
    })
    .await;
    assert_eq!(unit.removers.load(SeqCst), 0);
    server.stop().await;
}

#[tokio::test]
async fn an_app_that_stays_away_ends_the_runs_and_the_helper_is_started_once() {
    let unit = FakeUnit::new(true, Duration::from_millis(200));
    let server = server(&unit).await;
    let mut client = server.client().await;
    let company = work(&mut client, "hang").await;
    eventually("a run", async || {
        runs(&mut client, &company)
            .await
            .iter()
            .any(|run| run["status"] == "running")
    })
    .await;
    unit.sees(Seen::Gone).await;
    eventually("the helper", async || unit.removers.load(SeqCst) == 1).await;
    let ended = runs(&mut client, &company).await;
    assert!(
        ended.iter().all(|run| run["status"] == "cancelled"),
        "{ended:?}"
    );
    // This helper never stops the server. It is given up, once and for all, because another try
    // would end runs again. The agents go on.
    eventually("giving up", async || unit.stopped.load(SeqCst)).await;
    unit.a_few_looks().await;
    let other = work(&mut client, "text_only").await;
    eventually("a new run", async || {
        !runs(&mut client, &other).await.is_empty()
    })
    .await;
    for _ in 0..8 {
        unit.a_few_looks().await;
    }
    assert_eq!(unit.removers.load(SeqCst), 1);
    server.stop().await;
}

#[tokio::test]
async fn an_update_under_way_comes_first() {
    let unit = FakeUnit::new(true, Duration::ZERO);
    let server = server(&unit).await;
    let store = server.server.store();
    let going = UpdatePhase::Restarting {
        version: "9.9.9".into(),
    };
    store.set_update_phase(&going).unwrap();
    // Not even looked for: whoever updates starts the service again.
    eventually("an end of the looks", async || {
        let before = unit.looks.load(SeqCst);
        tokio::time::sleep(Duration::from_millis(100)).await;
        unit.looks.load(SeqCst) == before
    })
    .await;
    *unit.seen.lock().unwrap() = Seen::Gone;
    tokio::time::sleep(Duration::from_millis(100)).await;
    assert_eq!(unit.removers.load(SeqCst), 0);
    store.set_update_phase(&UpdatePhase::Idle).unwrap();
    eventually("the helper", async || unit.removers.load(SeqCst) == 1).await;
    server.stop().await;
}

#[tokio::test]
async fn a_service_that_a_command_made_is_never_looked_at() {
    let unit = FakeUnit::new(false, Duration::ZERO);
    *unit.seen.lock().unwrap() = Seen::Gone;
    let server = server(&unit).await;
    let mut client = server.client().await;
    let company = work(&mut client, "text_only").await;
    eventually("a run", async || {
        !runs(&mut client, &company).await.is_empty()
    })
    .await;
    assert_eq!(unit.looks.load(SeqCst), 0);
    server.stop().await;
}

/// A session with the token of `access.json`, as the app and the commands have one.
async fn program_here(server: &TestServer) -> Client {
    let access = std::fs::read(server.dir.path().join("data/access.json")).unwrap();
    let access: Value = serde_json::from_slice(&access).unwrap();
    let mut program = server.connect().await;
    let token = json!({ "token": access["token"] });
    program.ok("auth.login", token).await;
    program
}

/// The person has the app open and moves its file from Downloads to where apps belong.
#[tokio::test]
async fn an_app_that_is_open_is_not_gone_when_its_file_was_moved() {
    let unit = FakeUnit::new(true, Duration::from_millis(200));
    let server = server(&unit).await;
    let mut app = program_here(&server).await;
    let company = work(&mut app, "hang").await;
    let running = async |app: &mut Client| {
        let runs = runs(app, &company).await;
        runs.len() == 1 && runs[0]["status"] == "running"
    };
    eventually("a run", async || running(&mut app).await).await;
    *unit.seen.lock().unwrap() = Seen::Gone;
    // Longer than the whole wait. The app says nothing meanwhile.
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert!(running(&mut app).await, "cut short for nothing");
    assert_eq!(unit.removers.load(SeqCst), 0, "removed under the open app");
    // Quit, and not started again from its new place.
    drop(app);
    eventually("the helper", async || unit.removers.load(SeqCst) == 1).await;
    server.stop().await;
}

/// A script that asks something again and again is no app.
#[tokio::test]
async fn commands_do_not_keep_a_service_that_nobody_uses() {
    let second = Duration::from_secs(1);
    let unit = FakeUnit::looking(true, second, second);
    let server = server(&unit).await;
    *unit.seen.lock().unwrap() = Seen::Gone;
    let mut asked = 0;
    eventually("the helper", async || {
        let mut command = program_here(&server).await;
        command.ok("companies.list", json!({})).await;
        asked += 1;
        unit.removers.load(SeqCst) == 1
    })
    .await;
    assert!(asked > 1);
    server.stop().await;
}
