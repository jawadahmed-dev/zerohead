//! The adapter for tools that speak the Agent Client Protocol, against the stand-in. No real tool
//! is started, and none is looked for: every run and every look names the stand-in's own path.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use async_trait::async_trait;
use serde_json::{Value, json};
use zerohead_core::{AcpTool, EffortLevel, SignIn};
use zerohead_runner::acp::{self, DeskAnswer, OwnerDesk, ToolAsk};
use zerohead_runner::{
    AdapterKind, McpEndpoint, RunEvent, RunHandle, RunOutcome, RunPolicy, RunSpec, RunnerError,
    adapter, harness,
};

fn fake() -> String {
    zerohead_fake_agent::binary_path()
        .to_string_lossy()
        .into_owned()
}

fn spec(tool: AcpTool, folder: &Path, env: Value) -> RunSpec {
    let mut env = env;
    env["ZEROHEAD_FAKE_PRINT"] = json!("1");
    RunSpec {
        run_id: "run-1".into(),
        agent_id: "agent-1".into(),
        adapter: AdapterKind::Acp(tool),
        config: json!({"command": fake(), "env": env,
            "args": if matches!(tool, AcpTool::Other | AcpTool::Vibe) { json!(["acp"]) } else { json!([]) }}),
        cwd: folder.to_path_buf(),
        prompt: "Say hello".into(),
        timeout: Duration::from_secs(60),
        ..RunSpec::default()
    }
}

struct Ended {
    events: Vec<RunEvent>,
    outcome: RunOutcome,
    result: Option<String>,
    error: Option<String>,
}

impl Ended {
    fn text(&self) -> String {
        self.events
            .iter()
            .filter_map(|event| match event {
                RunEvent::Text { text } => Some(text.as_str()),
                _ => None,
            })
            .collect()
    }

    /// What the stand-in was told, in order.
    fn told(&self) -> Vec<&str> {
        self.events
            .iter()
            .filter_map(|event| match event {
                RunEvent::Stderr { line } => line.strip_prefix("told: "),
                _ => None,
            })
            .collect()
    }

    fn costs(&self) -> Vec<Option<i64>> {
        self.events
            .iter()
            .filter_map(|event| match event {
                RunEvent::Usage { cost_e7, .. } => Some(*cost_e7),
                _ => None,
            })
            .collect()
    }
}

async fn finish(mut run: RunHandle) -> Ended {
    let mut events = Vec::new();
    while let Some(event) = tokio::time::timeout(Duration::from_secs(60), run.events.recv())
        .await
        .expect("the run did not end")
    {
        events.push(event);
    }
    let Some(RunEvent::Finished {
        outcome,
        result_text,
        error,
        ..
    }) = events.last().cloned()
    else {
        panic!("no end: {events:?}");
    };
    Ended {
        events,
        outcome,
        result: result_text,
        error,
    }
}

async fn go(spec: RunSpec) -> Ended {
    finish(adapter(spec.adapter).unwrap().start(spec).await.unwrap()).await
}

async fn go_asking(spec: RunSpec, desk: Arc<dyn OwnerDesk>) -> Ended {
    let run = adapter(spec.adapter).unwrap();
    finish(run.start_with_desk(spec, None, Some(desk)).await.unwrap()).await
}

fn folder() -> tempfile::TempDir {
    tempfile::tempdir().unwrap()
}

#[tokio::test]
async fn every_tool_is_started_its_own_way_and_replies() {
    let dir = folder();
    for tool in AcpTool::ALL {
        let ended = go(spec(tool, dir.path(), json!({}))).await;
        assert_eq!(
            ended.outcome,
            RunOutcome::Succeeded,
            "{tool:?} {:?}",
            ended.error
        );
        assert_eq!(ended.result.as_deref(), Some("Hello from the fake agent."));
        assert_eq!(ended.text(), "Hello from the fake agent.");
        assert!(ended.costs().is_empty(), "no report is no cost: {tool:?}");
        assert!(
            ended
                .events
                .iter()
                .any(|event| matches!(event, RunEvent::Session { id } if id == "sess_stand_in"))
        );
    }
}

#[tokio::test]
async fn zeroheads_tools_come_at_an_address_or_through_the_bridge_and_no_argument_has_the_token() {
    let dir = folder();
    let token = ["made", "up", "token", "for", "a", "test"].join("-");
    let with_tools = |env: Value| {
        let mut spec = spec(AcpTool::Gemini, dir.path(), env);
        spec.mcp = Some(McpEndpoint {
            url: "http://127.0.0.1:9/mcp".into(),
            token: token.clone(),
        });
        spec
    };
    let ended = go(with_tools(json!({}))).await;
    assert_eq!(
        ended.told()[0],
        "tools [\"\\\"zerohead\\\" at an address by http\"]"
    );

    let ended = go(with_tools(json!({"ZEROHEAD_FAKE_NO_HTTP": "1"}))).await;
    let tools = ended.told()[0].to_owned();
    assert!(
        tools.contains("mcp-stdio") && tools.contains("ZEROHEAD_AGENT_SESSION"),
        "{tools}"
    );
    assert_eq!(ended.outcome, RunOutcome::Succeeded);
    assert!(!format!("{:?}", ended.events).contains(&token));
}

#[tokio::test]
async fn the_model_the_level_and_the_asking_are_set_in_both_forms() {
    let dir = folder();
    let mut wanted = spec(AcpTool::Gemini, dir.path(), json!({}));
    wanted.config["model"] = json!("large");
    wanted.config["effort"] = json!("high");
    wanted.config["permission"] = json!("ask");
    let ended = go_asking(wanted.clone(), Arc::new(Desk::saying(DeskAnswer::No))).await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
    assert_eq!(
        ended.told()[2..],
        ["mode = default", "model = large", "thinking = high"]
    );

    wanted.config["env"]["ZEROHEAD_FAKE_OLD"] = json!("1");
    wanted.config.as_object_mut().unwrap().remove("effort");
    let ended = go_asking(wanted, Arc::new(Desk::saying(DeskAnswer::No))).await;
    assert_eq!(ended.told()[2..], ["mode = default", "model = large"]);
}

#[tokio::test]
async fn what_the_tool_does_not_offer_ends_the_run_before_the_prompt() {
    let dir = folder();
    let mut model = spec(AcpTool::Qwen, dir.path(), json!({}));
    model.config["model"] = json!("gone");
    let ended = go(model).await;
    assert_eq!(ended.outcome, RunOutcome::Failed);
    assert_eq!(ended.text(), "");
    assert!(
        ended
            .error
            .unwrap()
            .contains("does not offer the model gone now")
    );

    let mut level = spec(AcpTool::Qwen, dir.path(), json!({}));
    level.config["effort"] = json!("max");
    let ended = go(level).await;
    assert!(
        ended
            .error
            .as_deref()
            .unwrap()
            .contains("thinking level \"max\"")
    );
    assert_eq!(ended.text(), "");

    // It should ask, and has no such setting any more: it might ask nothing.
    let mut asks = spec(
        AcpTool::Goose,
        dir.path(),
        json!({"ZEROHEAD_FAKE_NO_MODES": "1"}),
    );
    asks.config["permission"] = json!("ask");
    let ended = go_asking(asks, Arc::new(Desk::saying(DeskAnswer::Yes))).await;
    assert_eq!(ended.outcome, RunOutcome::Failed);
    assert_eq!(ended.text(), "");
    assert!(
        ended
            .error
            .as_deref()
            .unwrap()
            .contains("so it was not started")
    );
}

#[tokio::test]
async fn a_session_of_before_goes_on_and_a_forgotten_one_begins_anew() {
    let dir = folder();
    let mut again = spec(AcpTool::Kimi, dir.path(), json!({}));
    again.resume_session = Some("sess_old".into());
    let ended = go(again.clone()).await;
    assert!(ended.told().contains(&"again"));
    assert_eq!(
        ended.text(),
        "Hello from the fake agent.",
        "nothing of before is told twice"
    );

    again.config["env"]["ZEROHEAD_FAKE_FORGETS"] = json!("1");
    let ended = go(again).await;
    assert!(ended.told().contains(&"new"));
    assert_eq!(ended.text(), "Hello from the fake agent.");
    assert_eq!(ended.outcome, RunOutcome::Succeeded);
}

#[tokio::test]
async fn a_cost_is_the_difference_in_dollars_and_everything_else_is_no_report() {
    let dir = folder();
    let costs = |unit: &str, amount: &str, before: bool, scenario: &str| {
        let mut spec = spec(
            AcpTool::Goose,
            dir.path(),
            json!({"ZEROHEAD_FAKE_COST_USD": amount, "ZEROHEAD_FAKE_COST_UNIT": unit,
                "ZEROHEAD_FAKE_SCENARIO": scenario}),
        );
        spec.resume_session = before.then(|| "sess_old".into());
        async move { go(spec).await.costs() }
    };
    assert_eq!(
        costs("USD", "0.25", false, "text_only").await,
        [Some(2_500_000)]
    );
    assert_eq!(
        costs("USD", "0.25", true, "text_only").await,
        [Some(2_500_000)]
    );
    assert_eq!(costs("credits", "3", false, "text_only").await, []);
    assert_eq!(costs("EUR", "3", false, "text_only").await, []);
    assert_eq!(costs("USD", "0", false, "text_only").await, []);
    // A run that failed cost what it cost.
    assert_eq!(costs("USD", "0.5", false, "error").await, [Some(5_000_000)]);
}

#[tokio::test]
async fn an_end_that_is_not_clear_is_a_failed_run_with_a_plain_reason() {
    let dir = folder();
    for (env, words) in [
        (
            json!({"ZEROHEAD_FAKE_SCENARIO": "dies"}),
            "ended before it was done",
        ),
        (
            json!({"ZEROHEAD_FAKE_SCENARIO": "silent"}),
            "without saying whether it is done",
        ),
        (
            json!({"ZEROHEAD_FAKE_SCENARIO": "too_long"}),
            "too long to read",
        ),
        (
            json!({"ZEROHEAD_FAKE_SCENARIO": "error", "ZEROHEAD_FAKE_ERROR": "No more credit"}),
            "No more credit",
        ),
        (
            json!({"ZEROHEAD_FAKE_STOP_REASON": "max_tokens"}),
            "became too long",
        ),
        (json!({"ZEROHEAD_FAKE_STOP_REASON": "refusal"}), "refused"),
        (
            json!({"ZEROHEAD_FAKE_STOP_REASON": "cancelled"}),
            "stopped by itself",
        ),
        (
            json!({"ZEROHEAD_FAKE_NOT_SIGNED_IN": "1"}),
            "is not signed in. Sign in to it under Agent tools.",
        ),
        (
            json!({"ZEROHEAD_FAKE_ACP_VERSION": "2"}),
            "needs a newer zerohead",
        ),
        (
            json!({"ZEROHEAD_FAKE_ACP_VERSION": "0"}),
            "needs a newer version of it",
        ),
    ] {
        let ended = go(spec(AcpTool::Gemini, dir.path(), env.clone())).await;
        assert_eq!(ended.outcome, RunOutcome::Failed, "{env}");
        let error = ended.error.unwrap();
        assert!(error.contains(words), "{env}: {error}");
        assert!(error.starts_with("Gemini CLI "), "{error}");
        // What a tool prints beside its messages decides nothing.
        assert!(!error.contains("429"), "{error}");
        for word in ["session/", "JSON", "-32"] {
            assert!(!error.contains(word), "{error}");
        }
    }
}

#[tokio::test]
async fn nonsense_and_long_lines_do_not_end_a_run() {
    let dir = folder();
    let ended = go(spec(
        AcpTool::Copilot,
        dir.path(),
        json!({"ZEROHEAD_FAKE_SCENARIO": "nonsense"}),
    ))
    .await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
    assert_eq!(ended.result.as_deref(), Some("Still here."));
    let long = ended.events.iter().filter_map(|event| match event {
        RunEvent::ToolResult { summary, .. } => Some(summary.len()),
        _ => None,
    });
    assert!(long.max().unwrap() < 1000);
}

/// Answers every question the same way, and counts them.
struct Desk {
    answer: DeskAnswer,
    asked: Mutex<Vec<ToolAsk>>,
    taken_back: Arc<AtomicUsize>,
    waits: bool,
}

impl Desk {
    fn saying(answer: DeskAnswer) -> Self {
        Self {
            answer,
            asked: Mutex::default(),
            taken_back: Arc::default(),
            waits: false,
        }
    }
}

#[async_trait]
impl OwnerDesk for Desk {
    async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
        self.asked.lock().unwrap().push(ask);
        if self.waits {
            struct Gone(Arc<AtomicUsize>);
            impl Drop for Gone {
                fn drop(&mut self) {
                    self.0.fetch_add(1, Ordering::SeqCst);
                }
            }
            let _gone = Gone(self.taken_back.clone());
            std::future::pending::<()>().await;
        }
        self.answer.clone()
    }
}

fn asking(dir: &Path, file: &Path, times: u32) -> RunSpec {
    let mut spec = spec(
        AcpTool::Gemini,
        dir,
        json!({"ZEROHEAD_FAKE_SCENARIO": "ask", "ZEROHEAD_FAKE_ASK_FILE": file,
            "ZEROHEAD_FAKE_ASK_TIMES": times.to_string()}),
    );
    spec.config["permission"] = json!("ask");
    spec
}

#[tokio::test]
async fn a_question_shows_every_word_and_yes_is_for_one_action() {
    let dir = folder();
    let file = dir.path().join("made");
    let desk = Arc::new(Desk::saying(DeskAnswer::Yes));
    let ended = go_asking(asking(dir.path(), &file, 3), desk.clone()).await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
    let asked = desk.asked.lock().unwrap();
    assert_eq!(asked.len(), 3, "each action is asked about");
    let command = format!("write done to {}", file.display());
    assert_eq!(asked[0].parts[0], ("Command".to_owned(), command));
    assert!(
        asked[0]
            .parts
            .iter()
            .any(|(label, text)| label == "Folder" && Path::new(text) == dir.path())
    );
    assert_eq!(
        std::fs::read_to_string(&file).unwrap(),
        "done\ndone\ndone\n"
    );
    assert!(!ended.text().contains("always"), "{}", ended.text());
}

#[tokio::test]
async fn no_is_no_and_so_is_a_question_nobody_could_be_asked() {
    let dir = folder();
    let file = dir.path().join("made");
    for answer in [
        DeskAnswer::No,
        DeskAnswer::CannotAsk("Too many wait.".into()),
    ] {
        let ended = go_asking(asking(dir.path(), &file, 1), Arc::new(Desk::saying(answer))).await;
        assert_eq!(ended.outcome, RunOutcome::Succeeded);
        assert_eq!(ended.result.as_deref(), Some("I was not allowed to."));
        assert!(!file.exists());
    }
}

#[tokio::test]
async fn an_agent_that_is_trusted_answers_yes_each_time_and_never_always() {
    let dir = folder();
    let file = dir.path().join("made");
    let mut spec = asking(dir.path(), &file, 2);
    spec.config.as_object_mut().unwrap().remove("permission");
    let ended = go(spec).await;
    assert_eq!(std::fs::read_to_string(&file).unwrap(), "done\ndone\n");
    assert!(!ended.text().contains("always"));
}

#[tokio::test]
async fn an_agent_that_should_ask_is_not_started_where_nobody_can_be_asked() {
    let dir = folder();
    let spec = asking(dir.path(), &dir.path().join("made"), 1);
    let error = adapter(spec.adapter)
        .unwrap()
        .start(spec)
        .await
        .err()
        .unwrap();
    assert!(matches!(error, RunnerError::Refused(_)), "{error}");
}

#[tokio::test]
async fn zeroheads_own_tools_are_not_asked_about() {
    let dir = folder();
    let mut spec = asking(dir.path(), dir.path(), 1);
    spec.config["env"]["ZEROHEAD_FAKE_SCENARIO"] = json!("ask_ours");
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    let ended = go_asking(spec, desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("The answer was once."));
    assert!(desk.asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn a_question_that_waits_too_long_ends_the_run_and_nothing_was_done() {
    let dir = folder();
    let file = dir.path().join("made");
    let ended = go_asking(
        asking(dir.path(), &file, 2),
        Arc::new(Desk::saying(DeskAnswer::Later)),
    )
    .await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded);
    assert_eq!(ended.error, None);
    assert!(
        ended
            .result
            .as_deref()
            .unwrap()
            .contains("wait for your answer")
    );
    assert!(!file.exists());
}

#[tokio::test]
async fn a_stop_takes_the_question_back() {
    let dir = folder();
    let file = dir.path().join("made");
    let desk = Arc::new(Desk {
        waits: true,
        ..Desk::saying(DeskAnswer::Yes)
    });
    let spec = asking(dir.path(), &file, 1);
    let run = adapter(spec.adapter)
        .unwrap()
        .start_with_desk(spec, None, Some(desk.clone()))
        .await
        .unwrap();
    while desk.asked.lock().unwrap().is_empty() {
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    run.cancel.cancel();
    let ended = finish(run).await;
    assert_eq!(ended.outcome, RunOutcome::Cancelled);
    assert_eq!(desk.taken_back.load(Ordering::SeqCst), 1);
    assert!(!file.exists());
}

fn port_of(event: &RunEvent) -> Option<u16> {
    let RunEvent::Text { text } = event else {
        return None;
    };
    text.trim().strip_prefix("leaf port ")?.parse().ok()
}

fn is_open(port: u16) -> bool {
    std::net::TcpStream::connect_timeout(&([127, 0, 0, 1], port).into(), Duration::from_millis(500))
        .is_ok()
}

async fn stopped(scenario: &str) -> (Ended, Duration) {
    let dir = folder();
    let spec = spec(
        AcpTool::Grok,
        dir.path(),
        json!({"ZEROHEAD_FAKE_SCENARIO": scenario}),
    );
    let mut run = adapter(spec.adapter).unwrap().start(spec).await.unwrap();
    let port = loop {
        let event = run.events.recv().await.expect("the run ended early");
        if let Some(port) = port_of(&event) {
            break port;
        }
    };
    assert!(is_open(port));
    let at = Instant::now();
    run.cancel.cancel();
    let ended = finish(run).await;
    let took = at.elapsed();
    let gone = Instant::now();
    while is_open(port) {
        assert!(
            gone.elapsed() < Duration::from_secs(5),
            "something is left running"
        );
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    (ended, took)
}

#[tokio::test]
async fn a_stop_lets_the_tool_end_by_itself_and_leaves_nothing_running() {
    let (ended, took) = stopped("works").await;
    assert_eq!(ended.outcome, RunOutcome::Cancelled);
    assert!(ended.text().contains("I stopped."), "{}", ended.text());
    assert!(took < Duration::from_secs(4), "{took:?}");
}

#[tokio::test]
async fn a_tool_that_does_not_listen_is_ended_after_five_seconds() {
    let (ended, took) = stopped("ignores_stop").await;
    assert_eq!(ended.outcome, RunOutcome::Cancelled);
    assert!(
        took >= Duration::from_secs(5) && took < Duration::from_secs(12),
        "{took:?}"
    );
}

#[tokio::test]
async fn the_time_limit_stops_it_the_same_way() {
    let dir = folder();
    let mut spec = spec(
        AcpTool::Grok,
        dir.path(),
        json!({"ZEROHEAD_FAKE_SCENARIO": "works"}),
    );
    spec.timeout = Duration::from_secs(3);
    let ended = go(spec).await;
    assert_eq!(ended.outcome, RunOutcome::TimedOut);
    assert_eq!(ended.error.as_deref(), Some("timed out after 3 s"));
    assert!(ended.text().contains("I stopped."), "{}", ended.text());
}

#[tokio::test]
async fn what_the_standard_cannot_enforce_is_refused_before_anything_starts() {
    let dir = folder();
    for policy in [
        RunPolicy::AnswerOnly,
        RunPolicy::BotAnswerOnly,
        RunPolicy::Summary,
    ] {
        for tool in AcpTool::ALL {
            let mut spec = spec(tool, dir.path(), json!({}));
            spec.policy = policy;
            let error = adapter(spec.adapter)
                .unwrap()
                .start(spec)
                .await
                .err()
                .unwrap();
            assert!(
                matches!(error, RunnerError::PolicyUnsupported { .. }),
                "{error}"
            );
        }
    }
}

fn look(dir: &Path, tool: AcpTool, set: &[&str]) -> impl Future<Output = harness::Checked> {
    let args: Vec<String> = ["acp".to_owned()]
        .into_iter()
        .chain(set.iter().map(|set| format!("--set={set}")))
        .collect();
    let home = dir.to_path_buf();
    async move {
        let program = PathBuf::from(fake());
        harness::check(AdapterKind::Acp(tool), &program, &args, Some(&home)).await
    }
}

#[tokio::test]
async fn a_look_says_what_a_tool_is_and_can_and_sends_no_prompt() {
    let dir = folder();
    let found = look(dir.path(), AcpTool::Gemini, &[]).await;
    assert_eq!(found.check.problem, None);
    assert_eq!(found.check.version.as_deref(), Some("1.0.0"));
    assert_eq!(found.check.sign_in, SignIn::SignedIn);
    let can = found.check.abilities.unwrap();
    assert!(can.pictures && can.goes_on && can.tools_by_address && !can.instructions_apart);
    assert_eq!(can.sign_in_ways, ["Sign in on a page"]);

    let found = look(dir.path(), AcpTool::Other, &[]).await;
    assert_eq!(found.name.as_deref(), Some("Stand-in"));
    assert_eq!(found.check.sign_in, SignIn::Unknown);
    assert!(
        found
            .check
            .note
            .unwrap()
            .starts_with("Stand-in does not say")
    );

    let found = look(
        dir.path(),
        AcpTool::Gemini,
        &["ZEROHEAD_FAKE_NOT_SIGNED_IN=1"],
    )
    .await;
    assert_eq!(found.check.sign_in, SignIn::NotSignedIn);
    assert_eq!(
        found.check.problem, None,
        "it is there, and can be connected"
    );
}

#[tokio::test]
async fn another_version_ends_a_look_in_words() {
    let dir = folder();
    for (version, words) in [
        ("2", "it needs a newer zerohead"),
        ("0", "zerohead needs a newer version of it"),
    ] {
        let set = format!("ZEROHEAD_FAKE_ACP_VERSION={version}");
        let found = look(dir.path(), AcpTool::Other, &[&set]).await;
        assert_eq!(found.check.problem.as_deref(), Some(words));
        assert_eq!(found.check.version, None);
    }
    // A program that is no such tool at all.
    let program = PathBuf::from(fake());
    let error = acp::probe(AcpTool::Other, &program, &["--version".into()], None)
        .await
        .err()
        .unwrap();
    assert_eq!(error, "it ended before it was done");
}

#[tokio::test]
async fn the_models_and_levels_are_what_the_tool_offers() {
    let args = |set: &[&str]| -> Vec<String> {
        ["acp".to_owned()]
            .into_iter()
            .chain(set.iter().map(|set| format!("--set={set}")))
            .collect()
    };
    let program = PathBuf::from(fake());
    let kind = AdapterKind::Acp(AcpTool::Other);
    for set in [vec![], vec!["ZEROHEAD_FAKE_OLD=1"]] {
        let found = zerohead_runner::models::discover(kind, &program, &args(&set), None)
            .await
            .unwrap();
        let names: Vec<_> = found
            .models
            .iter()
            .map(|m| (m.id.as_str(), m.label.as_str(), m.is_default))
            .collect();
        assert_eq!(names, [("small", "Small", true), ("large", "Large", false)]);
        let levels: &[EffortLevel] = if set.is_empty() {
            &[EffortLevel::Low, EffortLevel::Medium, EffortLevel::High]
        } else {
            &[]
        };
        assert_eq!(found.models[1].effort_levels, levels);
    }
    let error = zerohead_runner::models::discover(
        kind,
        &program,
        &args(&["ZEROHEAD_FAKE_NOT_SIGNED_IN=1"]),
        None,
    )
    .await
    .err()
    .unwrap();
    assert!(error.contains("not signed in"), "{error}");
}
