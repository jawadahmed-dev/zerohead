//! Work that reaches its time limit goes on by itself once, and then the owner is asked
//! (`plan/57`). Real scheduler passes with an adapter whose every run runs out of time.

use std::sync::{Arc, Mutex};
use std::time::Duration;

use async_trait::async_trait;
use serde_json::json;
use tokio::sync::{broadcast, mpsc};
use zerohead_core::rpc::RunsContinueParams;
use zerohead_core::{
    Actor, AdapterKind, Agent, AgentTrust, Company, Event, InboxItemKind, Run, RunEvent,
    RunOutcome, RunStatus, Task, TaskKind, TaskPriority, TaskStatus, now_ms,
};
use zerohead_engine::{Engine, EngineConfig, EngineError, Published};
use zerohead_runner::{AgentAdapter, CancelHandle, RunHandle, RunSpec, RunnerError};
use zerohead_store::{CompanyDb, NewAgent, NewTask, RunFilter, Store};

/// Every run ends at once, as if its time was over.
#[derive(Default)]
struct TooSlow {
    specs: Mutex<Vec<(String, Duration)>>,
}

#[async_trait]
impl AgentAdapter for TooSlow {
    fn kind(&self) -> AdapterKind {
        AdapterKind::ClaudeCode
    }

    async fn start(&self, spec: RunSpec) -> Result<RunHandle, RunnerError> {
        let (sender, events) = mpsc::channel(4);
        let started = (spec.prompt, spec.timeout);
        self.specs.lock().unwrap().push(started);
        sender.try_send(RunEvent::Started { pid: 1 }).unwrap();
        let ended = RunEvent::Finished {
            outcome: RunOutcome::TimedOut,
            exit_code: None,
            result_text: None,
            error: Some("timed out after 1800 s".into()),
        };
        sender.try_send(ended).unwrap();
        Ok(RunHandle {
            events,
            cancel: CancelHandle::new(),
        })
    }
}

struct Fixture {
    engine: Engine,
    company: Company,
    db: Arc<CompanyDb>,
    adapter: Arc<TooSlow>,
    ada: Agent,
    events: broadcast::Receiver<Published>,
    _dir: tempfile::TempDir,
}

fn fixture(configure: impl FnOnce(&mut EngineConfig)) -> Fixture {
    let dir = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(dir.path()).unwrap());
    let company = store.create_company("Acme").unwrap();
    let db = store.company(&company.id).unwrap();
    db.reconcile_bot_chats(true).unwrap();
    let adapter = Arc::new(TooSlow::default());
    let runs = adapter.clone();
    let mut config = EngineConfig {
        require_connected_harness: false,
        max_runs: 8,
        adapters: Arc::new(move |_| Ok(runs.clone() as Arc<dyn AgentAdapter>)),
        ..EngineConfig::default()
    };
    configure(&mut config);
    let ada = db
        .create_agent(NewAgent {
            name: "Ada".into(),
            title: "Engineer".into(),
            reports_to: None,
            adapter: AdapterKind::ClaudeCode,
            adapter_config: json!({}),
            trust: AgentTrust::Trusted,
            heartbeat_interval_s: None,
            instructions: String::new(),
            paused: false,
            independent: false,
            project_ids: vec![],
            default_project_id: None,
            fallback_chain: Vec::new(),
            fallback_mode: None,
            workspace_mode: None,
            full_subagent_control: None,
        })
        .unwrap();
    let engine = Engine::new(store, config);
    Fixture {
        events: engine.subscribe(),
        engine,
        company,
        db,
        adapter,
        ada,
        _dir: dir,
    }
}

impl Fixture {
    fn task(&self) -> Task {
        let task = NewTask {
            title: "Plan the launch".into(),
            description: String::new(),
            status: TaskStatus::Todo,
            kind: TaskKind::Work,
            priority: TaskPriority::Medium,
            project_id: None,
            inherit_default_project: false,
            assignee_agent_id: Some(self.ada.id.clone()),
            assignee_team_id: None,
            parent_task_id: None,
            created_by: Actor::User,
            blocked_by: Vec::new(),
            workspace_mode: None,
            model_override: None,
            effort_override: None,
            model_override_set_by: None,
            invoked_skill_path: None,
            invocation: None,
        };
        self.engine.create_task(&self.company.id, task).unwrap()
    }

    /// Ten passes, each after everything the pass before it started is over.
    async fn passes(&self) {
        for _ in 0..10 {
            self.engine.tick().await.unwrap();
            while self.engine.runs_going() > 0 {
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
        }
    }

    /// The oldest first.
    fn runs(&self) -> Vec<Run> {
        let mut runs = self.db.list_runs(&RunFilter::default(), 100).unwrap();
        runs.reverse();
        runs
    }

    fn open(&self) -> Vec<InboxItemKind> {
        let items = self.db.list_inbox_items(false, now_ms()).unwrap().items;
        items.into_iter().map(|item| item.kind).collect()
    }

    fn press(&self, run: &Run, key: &str) -> Result<bool, EngineError> {
        self.engine.continue_run(&RunsContinueParams {
            company_id: self.company.id.clone(),
            run_id: run.id.clone(),
            request_id: key.into(),
        })
    }

    /// The Inbox items told since the last look, and whether each is still open.
    fn told(&mut self) -> Vec<(InboxItemKind, bool)> {
        let mut told = Vec::new();
        while let Ok(published) = self.events.try_recv() {
            if let Event::InboxUpdated { item } = published.event {
                told.push((item.kind, item.done_at.is_none()));
            }
        }
        told
    }
}

#[tokio::test]
async fn two_runs_and_no_more_when_every_run_runs_out_of_time() {
    let mut f = fixture(|_| {});
    let task = f.task();
    f.passes().await;
    let runs = f.runs();
    assert_eq!(runs.len(), 2, "exactly one more run");
    assert!(runs.iter().all(|run| run.status == RunStatus::TimedOut));
    assert_eq!([runs[0].continues, runs[1].continues], [true, false]);
    assert_eq!(f.open(), [InboxItemKind::TimeLimit]);
    assert_eq!(f.told(), [(InboxItemKind::TimeLimit, true)]);

    let prompts = f.adapter.specs.lock().unwrap().clone();
    assert!(
        !prompts[0].0.contains("ran out of time"),
        "{}",
        prompts[0].0
    );
    for words in [
        "stopped by the time limit",
        "Its files are as it left them",
        "First look at what is already done",
        "Do not repeat anything that was already sent",
    ] {
        assert!(prompts[1].0.contains(words), "{words}: {}", prompts[1].0);
    }
    let notes = f.db.list_comments(&task.id).unwrap();
    let notes: Vec<_> = notes.iter().map(|note| note.body.as_str()).collect();
    assert!(notes[0].ends_with("It goes on by itself."), "{notes:?}");
    assert!(
        notes[1].ends_with("not be retried automatically."),
        "{notes:?}"
    );

    // One press is the owner's word: one run, which may again go on once.
    assert!(f.press(&runs[1], "a").unwrap());
    assert!(!f.press(&runs[1], "a").unwrap(), "the same press");
    assert_eq!(f.open(), []);
    f.passes().await;
    assert_eq!(f.runs().len(), 4);
    assert_eq!(
        f.told(),
        [
            (InboxItemKind::TimeLimit, false),
            (InboxItemKind::TimeLimit, true)
        ]
    );
    assert!(f.press(&runs[1], "b").is_err(), "it has a newer run");
}

#[tokio::test]
async fn switched_off_every_timeout_asks() {
    let f = fixture(|config| config.continue_after_time_limit = false);
    f.task();
    f.passes().await;
    assert_eq!(f.runs().len(), 1);
    assert_eq!(f.open(), [InboxItemKind::TimeLimit]);
    // It counts from the next run that ends.
    f.engine.set_continue_after_time_limit(true);
    assert!(f.press(&f.runs()[0], "a").unwrap());
    f.passes().await;
    assert_eq!(f.runs().len(), 3);
}

#[tokio::test]
async fn an_update_and_a_full_hour_hold_what_goes_on() {
    let f = fixture(|config| config.runs_per_hour = 1);
    f.task();
    f.passes().await;
    assert_eq!(f.runs().len(), 1, "the hour is full");
    assert_eq!(f.db.pending_wakeups().unwrap().len(), 1);
    let hold = f.engine.hold_for_update().await;
    f.engine.set_runs_per_hour(10);
    f.passes().await;
    assert_eq!(f.runs().len(), 1, "an update holds it");
    drop(hold);
    f.passes().await;
    assert_eq!(f.runs().len(), 2);
}

#[tokio::test]
async fn a_new_time_limit_is_for_the_runs_that_start_after_it() {
    let f = fixture(|config| config.runs_per_hour = 1);
    f.task();
    f.passes().await;
    f.engine.set_run_timeout(Duration::from_secs(600));
    f.engine.set_runs_per_hour(10);
    f.passes().await;
    let limits: Vec<_> = {
        let specs = f.adapter.specs.lock().unwrap();
        specs.iter().map(|(_, limit)| limit.as_secs()).collect()
    };
    assert_eq!(limits, [1800, 600]);
    let kept = |run: &Run| f.db.ended_by_time(&run.id).unwrap().unwrap();
    assert_eq!(
        f.runs().iter().map(kept).collect::<Vec<_>>(),
        [1_800_000, 600_000]
    );
}
