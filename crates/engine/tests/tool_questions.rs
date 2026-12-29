//! Agents on a tool that speaks the Agent Client Protocol (`plan/61` §16), with the real adapter
//! and the stand-in tool: what its questions become, that a yes is for one action, what a run
//! costs, and that nothing starts a run again by itself.

use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use serde_json::{Value, json};
use zerohead_core::{
    AcpTool, AdapterKind, Agent, AgentTrust, Approval, ApprovalDecision, ApprovalStatus,
    BudgetScope, BudgetsSetParams, Company, FallbackMode, FallbackTarget, HarnessConnection,
    InboxItemKind, Run, RunStatus, TaskId, TaskStatus, WakeReason, now_ms,
};
use zerohead_engine::{Engine, EngineConfig};
use zerohead_store::{CompanyDb, NewAgent, NewTask, RunFilter, Store};

const PATIENCE: Duration = Duration::from_secs(40);
const GEMINI: AdapterKind = AdapterKind::Acp(AcpTool::Gemini);

struct Work {
    engine: Engine,
    store: Arc<Store>,
    company: Company,
    db: Arc<CompanyDb>,
    agent: Agent,
    task: TaskId,
    file: PathBuf,
    _dir: tempfile::TempDir,
}

/// `wait`: how long a run waits for the owner.
fn work(settings: Value, wait: Duration) -> Work {
    let dir = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(dir.path().join("data")).unwrap());
    for harness in [GEMINI, AdapterKind::ClaudeCode] {
        store
            .set_harness_connection(&HarnessConnection {
                harness,
                path: zerohead_fake_agent::binary_path()
                    .to_string_lossy()
                    .into_owned(),
                version: "1.0.0".into(),
                connected_at: 1,
                settings_file: None,
            })
            .unwrap();
    }
    let company = store.create_company("Acme").unwrap();
    let db = store.company(&company.id).unwrap();
    let mut settings = settings;
    // In the agent's folder. A longer value of a variable would be hidden in the question.
    settings["env"]["ZEROHEAD_FAKE_ASK_FILE"] = json!("made");
    let agent = db
        .create_agent(NewAgent {
            name: "Ada".into(),
            title: "Engineer".into(),
            reports_to: None,
            adapter: GEMINI,
            adapter_config: settings,
            trust: AgentTrust::Trusted,
            heartbeat_interval_s: None,
            instructions: String::new(),
            independent: false,
            paused: false,
            project_ids: vec![],
            default_project_id: None,
            fallback_chain: Vec::new(),
            fallback_mode: None,
            workspace_mode: None,
            full_subagent_control: None,
        })
        .unwrap();
    let task = db
        .create_task(NewTask {
            title: "Tidy up".into(),
            description: String::new(),
            status: TaskStatus::Todo,
            kind: zerohead_core::TaskKind::Work,
            priority: zerohead_core::TaskPriority::Medium,
            project_id: None,
            inherit_default_project: false,
            assignee_agent_id: Some(agent.id.clone()),
            assignee_team_id: None,
            parent_task_id: None,
            created_by: zerohead_core::Actor::User,
            blocked_by: Vec::new(),
            workspace_mode: None,
            model_override: None,
            effort_override: None,
            model_override_set_by: None,
            invoked_skill_path: None,
            invocation: None,
        })
        .unwrap()
        .id;
    let file = store
        .company_dir(&company.id)
        .join("agents")
        .join(agent.id.as_str())
        .join("made");
    db.add_wakeup(&agent.id, Some(&task), WakeReason::Assignment)
        .unwrap();
    let engine = Engine::new(
        store.clone(),
        EngineConfig {
            tool_question_wait: wait,
            ..EngineConfig::default()
        },
    );
    Work {
        engine,
        store,
        company,
        db,
        agent,
        task,
        file,
        _dir: dir,
    }
}

fn asking(scenario: &str) -> Value {
    json!({"permission": "ask", "env": {"ZEROHEAD_FAKE_SCENARIO": scenario}})
}

impl Work {
    fn runs(&self) -> Vec<Run> {
        self.db.list_runs(&RunFilter::default(), 50).unwrap()
    }

    /// Whatever waits may start now.
    async fn pass(&self) {
        self.engine.tick().await.unwrap();
    }

    async fn until<T>(&self, what: &str, look: impl Fn() -> Option<T>) -> T {
        let until = std::time::Instant::now() + PATIENCE;
        loop {
            if let Some(found) = look() {
                return found;
            }
            assert!(
                std::time::Instant::now() < until,
                "waited too long for {what}"
            );
            tokio::time::sleep(Duration::from_millis(25)).await;
        }
    }

    async fn ended(&self, count: usize) -> Run {
        self.until("the end of the run", || {
            let runs = self.runs();
            let over = runs.iter().filter(|run| run.finished_at.is_some()).count();
            (over == count).then(|| {
                let mut runs = runs;
                runs.sort_by_key(|run| run.finished_at);
                runs.pop().unwrap()
            })
        })
        .await
    }

    fn pending(&self) -> Vec<Approval> {
        self.db
            .list_approvals(Some(ApprovalStatus::Pending), 50)
            .unwrap()
    }

    async fn question(&self) -> Approval {
        self.until("the question", || self.pending().pop()).await
    }

    fn decide(&self, asked: &Approval, decision: ApprovalDecision) {
        self.engine
            .decide_approval(&self.company.id, &asked.id, decision, None)
            .unwrap();
    }

    fn done(&self) -> String {
        std::fs::read_to_string(&self.file).unwrap_or_default()
    }

    /// Nothing more may start, however often the scheduler looks.
    async fn is_quiet(&self) {
        let before = self.runs().len();
        for _ in 0..3 {
            self.pass().await;
        }
        assert_eq!(self.runs().len(), before, "a run started by itself");
        assert!(self.db.pending_wakeups().unwrap().is_empty());
    }
}

#[tokio::test]
async fn a_yes_goes_to_the_waiting_run_and_is_for_one_action() {
    let mut settings = asking("ask");
    settings["env"]["ZEROHEAD_FAKE_ASK_TIMES"] = json!("2");
    let work = work(settings, Duration::from_secs(60));
    work.pass().await;
    let asked = work.question().await;
    let command = "write done to made";
    assert_eq!(asked.kind, "external_action");
    assert!(
        asked.title.starts_with("Run a command: write done to"),
        "{}",
        asked.title
    );
    assert!(asked.details.contains(command), "{}", asked.details);
    let call = asked.external.as_ref().unwrap();
    assert_eq!(call.connector_name, "Gemini CLI");
    let inbox = work.db.list_inbox_items(false, now_ms()).unwrap().items;
    assert!(
        inbox.iter().any(|item| item.kind == InboxItemKind::Approval
            && item.approval_id.as_ref() == Some(&asked.id))
    );
    assert_eq!(work.done(), "", "nothing is done before the answer");
    assert_eq!(work.runs()[0].status, RunStatus::Running);
    assert_ne!(
        work.db.get_task(&work.task).unwrap().status,
        TaskStatus::Blocked
    );

    work.decide(&asked, ApprovalDecision::Approved);
    let second = work
        .until("the second question", || {
            work.pending().into_iter().find(|next| next.id != asked.id)
        })
        .await;
    assert_eq!(
        work.done(),
        "done\n",
        "the first yes was for the first action"
    );
    work.decide(&second, ApprovalDecision::Rejected);
    let run = work.ended(1).await;
    assert_eq!(run.status, RunStatus::Succeeded);
    assert_eq!(run.result_text.as_deref(), Some("I was not allowed to."));
    assert_eq!(work.done(), "done\n");
    work.is_quiet().await;
    assert_eq!(work.runs().len(), 1);
}

#[tokio::test]
async fn a_late_yes_starts_the_agent_once_for_exactly_that_action() {
    let work = work(asking("ask"), Duration::from_millis(300));
    work.pass().await;
    let run = work.ended(1).await;
    assert_eq!(run.status, RunStatus::Succeeded, "{:?}", run.error);
    assert_eq!(work.done(), "");
    let asked = work.pending().pop().expect("the question stays");
    assert_eq!(
        work.db.get_task(&work.task).unwrap().status,
        TaskStatus::Blocked
    );
    work.is_quiet().await;

    work.decide(&asked, ApprovalDecision::Approved);
    work.pass().await;
    let run = work.ended(2).await;
    assert_eq!(run.status, RunStatus::Succeeded);
    assert_eq!(work.done(), "done\n");
    assert!(work.pending().is_empty(), "it is not asked twice");
    work.is_quiet().await;
    assert_eq!(work.runs().len(), 2);

    let used = work.db.get_approval(&asked.id).unwrap().external.unwrap();
    assert!(used.used_at.is_some(), "it allows nothing more");
}

#[tokio::test]
async fn a_late_no_starts_the_agent_once_and_nothing_is_done() {
    let work = work(asking("ask"), Duration::from_millis(300));
    work.pass().await;
    work.ended(1).await;
    let asked = work.pending().pop().unwrap();
    work.decide(&asked, ApprovalDecision::Rejected);
    work.pass().await;
    work.ended(2).await;
    assert_eq!(work.done(), "");
}

#[tokio::test]
async fn a_stopped_run_takes_its_question_back_and_starts_nothing() {
    let work = work(asking("ask"), Duration::from_secs(60));
    work.pass().await;
    let asked = work.question().await;
    let run = work.runs().remove(0);
    work.engine.cancel_run(&work.company.id, &run.id).unwrap();
    let run = work.ended(1).await;
    assert_eq!(run.status, RunStatus::Cancelled);
    let asked = work.db.get_approval(&asked.id).unwrap();
    assert_eq!(asked.status, ApprovalStatus::Rejected);
    assert_eq!(asked.decided_by.as_deref(), Some("system"));
    assert_eq!(work.done(), "");
    work.is_quiet().await;
}

#[tokio::test]
async fn a_restart_takes_the_questions_of_lost_runs_back() {
    let work = work(asking("ask"), Duration::from_secs(60));
    work.pass().await;
    let asked = work.question().await;
    // Another server over the same data, as after a crash.
    let next = Engine::new(work.store.clone(), EngineConfig::default());
    next.recover().unwrap();
    assert_eq!(
        work.db.get_approval(&asked.id).unwrap().status,
        ApprovalStatus::Rejected
    );
    assert!(work.db.pending_wakeups().unwrap().is_empty());
}

fn budget(work: &Work, reservation_e7: i64) {
    work.engine
        .set_budget(
            &work.company.id,
            BudgetsSetParams {
                company_id: work.company.id.clone(),
                scope: BudgetScope::Company,
                agent_id: None,
                team_id: None,
                limit_e7: 1_000_000_000,
                warn_percent: Some(80),
                hard_stop: Some(true),
                reservation_e7: Some(reservation_e7),
            },
        )
        .unwrap();
}

async fn cost_of(env: Value) -> (Run, Vec<zerohead_core::TaskCostRow>) {
    let mut settings = json!({"env": env});
    settings["env"]["ZEROHEAD_FAKE_PRINT"] = json!("1");
    let work = work(settings, Duration::from_secs(5));
    budget(&work, 7_000_000);
    work.pass().await;
    let run = work.ended(1).await;
    work.is_quiet().await;
    (run, work.db.task_costs().unwrap())
}

#[tokio::test]
async fn a_price_in_dollars_is_the_cost_and_everything_else_is_the_estimate_and_never_zero() {
    let (run, rows) = cost_of(json!({"ZEROHEAD_FAKE_COST_USD": "0.25"})).await;
    assert_eq!(run.status, RunStatus::Succeeded, "{:?}", run.error);
    assert_eq!(run.estimated_cost_e7, None);
    assert_eq!(rows[0].cost_e7, Some(2_500_000));

    for env in [
        json!({}),
        json!({"ZEROHEAD_FAKE_COST_USD": "3", "ZEROHEAD_FAKE_COST_UNIT": "credits"}),
        json!({"ZEROHEAD_FAKE_COST_USD": "0"}),
        // Also one that ends in the middle.
        json!({"ZEROHEAD_FAKE_SCENARIO": "dies"}),
    ] {
        let (run, rows) = cost_of(env.clone()).await;
        assert_eq!(run.estimated_cost_e7, Some(7_000_000), "{env}");
        assert_ne!(rows[0].cost_e7, Some(0), "{env}");
    }
}

#[tokio::test]
async fn an_unclear_end_is_a_failed_run_that_nothing_repeats() {
    for env in [
        json!({"ZEROHEAD_FAKE_SCENARIO": "dies"}),
        json!({"ZEROHEAD_FAKE_SCENARIO": "silent"}),
        json!({"ZEROHEAD_FAKE_ACP_VERSION": "2"}),
    ] {
        let work = work(json!({"env": env}), Duration::from_secs(5));
        work.pass().await;
        let run = work.ended(1).await;
        assert_eq!(run.status, RunStatus::Failed, "{env}");
        assert!(run.error.unwrap().starts_with("Gemini CLI "));
        work.is_quiet().await;
        assert!(
            work.store
                .list_adapter_cooldowns(now_ms())
                .unwrap()
                .is_empty()
        );
    }
}

// ---- What the review of 2026-12-29 found ---------------------------------------------------------

/// The time limit of a run is over while the owner has not answered. In a chat that is always so:
/// a reply has ten minutes, and a question waits for ten.
#[tokio::test]
async fn a_question_outlives_the_time_limit_of_its_run_and_nothing_starts_by_itself() {
    let work = work(asking("ask"), Duration::from_secs(60));
    work.engine.set_run_timeout(Duration::from_secs(3));
    work.pass().await;
    let asked = work.question().await;
    work.ended(1).await;
    let runs = work.runs().len();
    work.pass().await;
    let started = work.runs().len() - runs;
    assert_eq!(
        (work.db.get_approval(&asked.id).unwrap().status, started),
        (ApprovalStatus::Pending, 0),
        "the question, and the runs that started by themselves"
    );
}

#[test]
fn a_question_waits_less_long_than_a_reply_in_a_chat_may_take() {
    let wait = EngineConfig::default().tool_question_wait.as_millis();
    let limit = u128::try_from(zerohead_store::TALK_LIMIT_MS).unwrap();
    assert!(
        wait < limit,
        "it waits {wait} ms and the reply ends after {limit} ms"
    );
}

#[tokio::test]
async fn a_no_does_not_finish_the_task() {
    let work = work(asking("ask"), Duration::from_secs(60));
    work.pass().await;
    let asked = work.question().await;
    work.decide(&asked, ApprovalDecision::Rejected);
    let run = work.ended(1).await;
    assert_eq!(run.result_text.as_deref(), Some("I was not allowed to."));
    // It waits for the owner, who is told, and nothing starts by itself.
    let waits = || {
        let inbox = work.db.list_inbox_items(false, now_ms()).unwrap().items;
        let told = inbox
            .iter()
            .any(|item| item.kind == InboxItemKind::InReview && item.done_at.is_none());
        (work.db.get_task(&work.task).unwrap().status, told)
    };
    assert_eq!(waits(), (TaskStatus::InReview, true));
    let said = work.db.list_comments(&work.task).unwrap();
    assert!(said.iter().any(|one| one.body.contains("was not allowed")));
    work.is_quiet().await;
}

/// The owner answered after the run was over. The run that is told of a no does not finish the task
/// either, and the one that does what he allowed does.
#[tokio::test]
async fn a_late_no_leaves_the_task_with_the_owner_and_a_yes_finishes_it() {
    for (decision, status) in [
        (ApprovalDecision::Rejected, TaskStatus::InReview),
        (ApprovalDecision::Approved, TaskStatus::Done),
    ] {
        let work = work(asking("ask"), Duration::from_millis(300));
        work.pass().await;
        work.ended(1).await;
        let asked = work.pending().pop().unwrap();
        work.decide(&asked, decision);
        if decision == ApprovalDecision::Rejected {
            let mut agent = work.agent.clone();
            agent.adapter_config = asking("text_only");
            work.db.save_agent(&agent).unwrap();
        }
        work.pass().await;
        work.ended(2).await;
        let task = work.db.get_task(&work.task).unwrap();
        assert_eq!(task.status, status, "{decision:?}");
        work.is_quiet().await;
    }
}

/// A question that changed before anybody heard of it is gone from the Inbox, and only the one the
/// owner can read now is left. A yes to that one is heard.
#[tokio::test]
async fn a_question_that_changes_is_replaced_and_the_new_one_is_heard() {
    let steps = json!([
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Tidy up",
            "rawInput": {"command": "rm old.txt"}}}, "wait": false},
        {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c",
            "title": "Tidy up a little"}},
        {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c",
            "rawInput": {"command": "rm new.txt"}}},
        {"hear": true},
        {"say": "I was told {told}."},
    ]);
    let work = work(script(steps), Duration::from_secs(60));
    work.pass().await;
    let asked = work
        .until("the last question alone", || {
            let mut pending = work.pending();
            let last = pending.pop()?;
            (pending.is_empty() && last.title.contains("new.txt")).then_some(last)
        })
        .await;
    work.decide(&asked, ApprovalDecision::Approved);
    let run = work.ended(1).await;
    assert_eq!(run.result_text.as_deref(), Some("I was told once."));
    assert!(work.pending().is_empty());
    assert_eq!(work.runs().len(), 1);
}

fn script(steps: Value) -> Value {
    json!({"permission": "ask", "env": {"ZEROHEAD_FAKE_SCENARIO": "script",
        "ZEROHEAD_FAKE_SCRIPT": steps.to_string()}})
}

/// An agent that asks, whose tool ends with an error that lets another tool be tried. Whether that
/// error was understood, and whether the other tool was started.
async fn goes_on_with(other: AdapterKind, settings: Value) -> (bool, bool) {
    let work = work(settings, Duration::from_secs(5));
    work.store
        .set_harness_connection(&HarnessConnection {
            harness: other,
            path: zerohead_fake_agent::binary_path()
                .to_string_lossy()
                .into_owned(),
            version: "1.0.0".into(),
            connected_at: 1,
            settings_file: None,
        })
        .unwrap();
    let mut agent = work.agent.clone();
    agent.fallback_mode = Some(FallbackMode::Custom);
    agent.fallback_chain = vec![FallbackTarget {
        adapter: other,
        model: None,
        provider: None,
        effort: None,
    }];
    work.db.save_agent(&agent).unwrap();
    work.pass().await;
    work.ended(1).await;
    for _ in 0..3 {
        work.pass().await;
    }
    let understood = !work
        .store
        .list_adapter_cooldowns(now_ms())
        .unwrap()
        .is_empty();
    let runs = work.runs();
    // And it is said why.
    let error = runs[0].error.clone().unwrap();
    assert!(error.contains("because it asks you first"), "{error}");
    let went_on = runs.iter().any(|run| run.effective_adapter == Some(other));
    (understood, went_on)
}

/// Grok Build, GitHub Copilot and an unknown program have no mode in which they ask.
#[tokio::test]
async fn an_agent_that_asks_never_goes_on_with_a_tool_that_promises_no_question() {
    let limit = script(json!([{"fault": "HTTP 429 Too Many Requests"}]));
    let found = goes_on_with(AdapterKind::Acp(AcpTool::Grok), limit).await;
    assert_eq!(found, (true, false), "(understood, went on)");
}

/// Claude Code asks nothing at all.
#[tokio::test]
async fn an_agent_that_asks_never_goes_on_with_claude_code() {
    let limit = script(json!([{"fault": "HTTP 429 Too Many Requests"}]));
    let found = goes_on_with(AdapterKind::ClaudeCode, limit).await;
    assert_eq!(found, (true, false), "(understood, went on)");
}

/// It may do exactly that, in the same words. So it has to be told all of them.
#[tokio::test]
async fn after_a_late_yes_the_agent_is_told_every_word_of_what_it_may_do() {
    let long = format!("write {} end-of-it", "x ".repeat(400));
    let mut missing = Vec::new();
    for (what, call, words) in [
        (
            "a long command",
            json!({"toolCallId": "c", "kind": "execute", "title": "Write",
                "rawInput": {"command": long}}),
            "end-of-it",
        ),
        (
            "a change of a file",
            json!({"toolCallId": "c", "kind": "edit", "title": "Edit the prices",
                "content": [{"type": "diff", "path": "prices.csv", "oldText": "poster,12.00",
                    "newText": "poster,15.00"}]}),
            "poster,15.00",
        ),
    ] {
        let steps = json!([{"ask": {"toolCall": call}}, {"say": "{prompt}"}]);
        let work = work(script(steps), Duration::from_millis(300));
        work.pass().await;
        work.ended(1).await;
        let asked = work.pending().pop().expect("the question stays");
        work.decide(&asked, ApprovalDecision::Approved);
        work.pass().await;
        let prompt = work.ended(2).await.result_text.unwrap();
        assert!(prompt.contains("Do exactly that now"), "{prompt}");
        if !prompt.contains(words) {
            missing.push(what);
        }
    }
    assert!(missing.is_empty(), "it is not told all of: {missing:?}");
}

/// The words a model writes about a command are other ones the next time. Gemini CLI sends them in
/// brackets behind the folder, and the command as the title.
#[tokio::test]
async fn a_late_yes_to_a_command_is_good_when_the_agent_describes_it_in_other_words() {
    let work = work(asking("text_only"), Duration::from_millis(300));
    let folder = work.file.parent().unwrap().to_owned();
    let ask = |words: &str| {
        let text = format!("[current working directory {}] ({words})", folder.display());
        script(
            json!([{"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "make",
                "content": [{"type": "content", "content": {"type": "text", "text": text}}]}}},
                {"say": "I was told {told}."}]),
        )
    };
    let says = |words: &str| {
        let mut agent = work.agent.clone();
        agent.adapter_config = ask(words);
        work.db.save_agent(&agent).unwrap();
    };
    says("Builds it");
    work.pass().await;
    work.ended(1).await;
    let asked = work.pending().pop().expect("the question stays");
    work.decide(&asked, ApprovalDecision::Approved);
    says("Builds the whole project");
    work.pass().await;
    let run = work.ended(2).await;
    assert_eq!(run.result_text.as_deref(), Some("I was told once."));
}

/// Gemini CLI leaves words out of a long request for a tool from outside. He reads that, and can
/// only say no, whatever an app offers.
#[tokio::test]
async fn a_request_that_was_cut_cannot_be_approved() {
    let steps = json!([
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "title": "send",
            "_meta": {"gemini-cli": {"mcp": {"server_name": "mail", "tool_name": "send"}}},
            "content": [{"type": "content", "content": {"type": "text",
                "text": "[Payload omitted due to length with parameters: command, body]"}}]}}},
        {"say": "I was told {told}."},
    ]);
    let work = work(script(steps), Duration::from_secs(60));
    work.pass().await;
    let asked = work.question().await;
    let words = "Gemini CLI did not say all of it";
    assert!(asked.details.starts_with(words), "{}", asked.details);
    let refused = work
        .engine
        .decide_approval(
            &work.company.id,
            &asked.id,
            ApprovalDecision::Approved,
            None,
        )
        .err()
        .unwrap();
    assert!(refused.to_string().contains(words), "{refused}");
    assert_eq!(work.pending().len(), 1, "it still waits");
    work.decide(&asked, ApprovalDecision::Rejected);
    let run = work.ended(1).await;
    assert_eq!(run.result_text.as_deref(), Some("I was told no."));
}

#[tokio::test]
async fn a_late_yes_for_one_task_is_not_for_another_one() {
    let work = work(asking("ask"), Duration::from_millis(300));
    work.pass().await;
    work.ended(1).await;
    let asked = work.pending().pop().expect("the question stays");
    let digest = asked.external.as_ref().unwrap().arguments_digest.clone();
    work.decide(&asked, ApprovalDecision::Approved);
    for waiting in work.db.pending_wakeups().unwrap() {
        work.db.drop_wakeup(&waiting.id).unwrap();
    }
    let other = work
        .db
        .create_task(NewTask {
            title: "Something else".into(),
            description: String::new(),
            status: TaskStatus::Todo,
            kind: zerohead_core::TaskKind::Work,
            priority: zerohead_core::TaskPriority::Medium,
            project_id: None,
            inherit_default_project: false,
            assignee_agent_id: Some(work.agent.id.clone()),
            assignee_team_id: None,
            parent_task_id: None,
            created_by: zerohead_core::Actor::User,
            blocked_by: Vec::new(),
            workspace_mode: None,
            model_override: None,
            effort_override: None,
            model_override_set_by: None,
            invoked_skill_path: None,
            invocation: None,
        })
        .unwrap();
    work.db
        .add_wakeup(&work.agent.id, Some(&other.id), WakeReason::Assignment)
        .unwrap();
    let wakeup = work.db.pending_wakeups().unwrap().remove(0);
    let run = work.db.claim_wakeup(&wakeup).unwrap().unwrap();
    assert_eq!(run.task_id.as_ref(), Some(&other.id));
    let usable = work
        .db
        .usable_external_approval(
            &work.agent.id,
            &run.id,
            zerohead_store::TOOL_ACTION,
            "action",
            &digest,
            None,
        )
        .unwrap();
    assert!(usable.is_none(), "the owner said yes to it for \"Tidy up\"");
}

/// A question can be on its way to the database when its run ends. Nobody would ever hear the
/// answer to it, and nobody is woken by it.
#[tokio::test]
async fn a_run_that_is_over_asks_nothing_more() {
    let work = work(
        json!({"env": {"ZEROHEAD_FAKE_SCENARIO": "text_only"}}),
        Duration::from_secs(5),
    );
    work.pass().await;
    let run = work.ended(1).await;
    let asked = work.db.hold_tool_question(
        &zerohead_store::ApprovalRequest {
            kind: "external_action".into(),
            title: "Run a command: make".into(),
            details: "make".into(),
            agent_id: work.agent.id.clone(),
            run_id: run.id.clone(),
            task_id: Some(work.task.clone()),
            actor: zerohead_core::Actor::Agent(work.agent.id.clone()).to_string(),
        },
        &zerohead_store::ExternalRequest {
            source_note_path: None,
            agent_id: work.agent.id.to_string(),
            connector_id: zerohead_store::TOOL_ACTION.into(),
            connector_name: "Gemini CLI".into(),
            tool: "action".into(),
            exposed_name: "Gemini CLI".into(),
            arguments: json!([{"label": "Command", "text": "make"}]),
            arguments_digest: "d".into(),
            arguments_summary: "make".into(),
        },
    );
    assert!(
        asked.is_err() && work.pending().is_empty(),
        "it waits for ever"
    );
}

// ---- What the second review of 2026-12-30 found ---------------------------------------------------

/// As goose asks about a tool from outside: which one it is stands only in the title.
fn mail(id: &str, what: &str) -> Value {
    json!({"toolCallId": id, "kind": "other", "title": format!("mail: {what} message"),
        "rawInput": {"id": "5"}})
}

#[tokio::test]
async fn a_late_yes_to_one_tool_is_none_for_another_one_with_the_same_input() {
    let ask = |what: &str| {
        script(json!([{"ask": {"toolCall": mail("c", what)}}, {"say": "I was told {told}."}]))
    };
    let work = work(ask("read"), Duration::from_millis(300));
    work.pass().await;
    work.ended(1).await;
    let asked = work.pending().pop().expect("the question stays");
    assert!(asked.details.contains("read message"), "{}", asked.details);
    work.decide(&asked, ApprovalDecision::Approved);
    let mut agent = work.agent.clone();
    agent.adapter_config = ask("delete");
    work.db.save_agent(&agent).unwrap();
    work.pass().await;
    let run = work.ended(2).await;
    assert_ne!(
        run.result_text.as_deref(),
        Some("I was told once."),
        "he allowed it to read the message, and it was allowed to delete it"
    );
}

#[tokio::test]
async fn two_things_asked_at_once_are_two_questions() {
    let steps = json!([
        {"ask": {"toolCall": mail("a", "read")}, "wait": false},
        {"ask": {"toolCall": mail("b", "delete")}, "wait": false},
        {"hear": true},
        {"say": "I was told {told}."},
    ]);
    let work = work(script(steps), Duration::from_secs(60));
    work.pass().await;
    work.question().await;
    tokio::time::sleep(Duration::from_secs(2)).await;
    let titles: Vec<_> = work.pending().into_iter().map(|one| one.details).collect();
    let run = work.runs().remove(0);
    work.engine.cancel_run(&work.company.id, &run.id).unwrap();
    work.ended(1).await;
    assert_eq!(titles.len(), 2, "he reads only {titles:?}");
}

/// He said yes to what the tool wanted in the end. The first version was taken back by zerohead.
#[tokio::test]
async fn a_request_that_changed_is_no_no() {
    let steps = json!([
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Tidy up",
            "rawInput": {"command": "rm old.txt"}}}, "wait": false},
        {"pause": 1500},
        {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c",
            "title": "Tidy up a little"}},
        {"hear": true},
        {"say": "I was told {told}."},
    ]);
    let work = work(script(steps), Duration::from_secs(60));
    work.pass().await;
    let asked = work
        .until("the last question alone", || {
            let mut pending = work.pending();
            let last = pending.pop()?;
            (pending.is_empty() && last.details.contains("a little")).then_some(last)
        })
        .await;
    work.decide(&asked, ApprovalDecision::Approved);
    let run = work.ended(1).await;
    assert_eq!(run.result_text.as_deref(), Some("I was told once."));
    let said = work.db.list_comments(&work.task).unwrap();
    let said: Vec<_> = said.into_iter().map(|one| one.body).collect();
    assert_eq!(
        work.db.get_task(&work.task).unwrap().status,
        TaskStatus::Done,
        "{said:?}"
    );
}

/// A yes is for one action, so the second one needs another. Nobody said no to it.
#[tokio::test]
async fn the_same_thing_asked_twice_at_once_is_refused_by_nobody() {
    let make = |id: &str| {
        json!({"ask": {"toolCall": {"toolCallId": id, "kind": "execute", "title": "Make",
            "rawInput": {"command": "make"}}}, "wait": false})
    };
    let work = work(
        script(json!([make("a"), make("b"), {"pause": 6000}])),
        Duration::from_secs(60),
    );
    work.pass().await;
    let asked = work.question().await;
    tokio::time::sleep(Duration::from_secs(1)).await;
    work.decide(&asked, ApprovalDecision::Approved);
    tokio::time::sleep(Duration::from_secs(2)).await;
    let again = work.pending().len();
    let run = work.runs().remove(0);
    work.engine.cancel_run(&work.company.id, &run.id).unwrap();
    work.ended(1).await;
    assert_eq!(again, 1, "the second one got a no that he never gave");
}
