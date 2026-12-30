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

/// zerohead's server, as far as a run asks it for the names of its tools.
async fn gives(spec: &mut RunSpec, tools: &[&str]) {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let token = ["made", "up", "token", "of", "the", "run"].join("-");
    spec.mcp = Some(McpEndpoint {
        url: format!("http://{}/mcp", listener.local_addr().unwrap()),
        token: token.clone(),
    });
    let fields = json!({"type": "object", "properties": {"task_id": {}, "path": {}}});
    let tools: Vec<_> = tools
        .iter()
        .map(|name| json!({"name": name, "inputSchema": fields}))
        .collect();
    let list = json!({"jsonrpc": "2.0", "id": 1, "result": {"tools": tools}}).to_string();
    tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let mut asked = String::new();
            let mut bytes = [0; 4096];
            while !asked.contains("tools/list") {
                let read = stream.read(&mut bytes).await.unwrap_or_default();
                if read == 0 {
                    break;
                }
                asked.push_str(&String::from_utf8_lossy(&bytes[..read]));
            }
            let right = asked.contains(&format!("Bearer {token}"));
            let (status, body) = if right {
                ("200 OK", list.as_str())
            } else {
                ("401 No", "{}")
            };
            let answer = format!(
                "HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\
                 Connection: close\r\n\r\n{body}",
                body.len()
            );
            let _ = stream.write_all(answer.as_bytes()).await;
        }
    });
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
    let name = ended.told()[0].split("\\\"").nth(1).unwrap_or_default();
    let letters = name.strip_prefix("zerohead").unwrap_or_default();
    assert!(
        letters.len() == 5 && letters.bytes().all(|letter| letter.is_ascii_lowercase()),
        "{:?}",
        ended.told()[0]
    );
    assert!(ended.told()[0].contains("at an address by http"));

    let ended = go(with_tools(json!({"ZEROHEAD_FAKE_NO_HTTP": "1"}))).await;
    let tools = ended.told()[0].to_owned();
    assert!(
        tools.contains("mcp-stdio")
            && tools.contains("ZEROHEAD_AGENT_SESSION")
            && tools.contains(name),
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
        ["model = large", "thinking = high", "mode = default"]
    );

    wanted.config["env"]["ZEROHEAD_FAKE_OLD"] = json!("1");
    wanted.config.as_object_mut().unwrap().remove("effort");
    let ended = go_asking(wanted, Arc::new(Desk::saying(DeskAnswer::No))).await;
    assert_eq!(ended.told()[2..], ["model = large", "mode = default"]);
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
    gives(&mut spec, &["memory_read"]).await;
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    let ended = go_asking(spec.clone(), desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("The answer was once."));
    assert!(desk.asked.lock().unwrap().is_empty());

    // This run was not given it, or nobody knows what it was given.
    gives(&mut spec, &["task_get"]).await;
    let ended = go_asking(spec.clone(), desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("The answer was no."));
    spec.mcp = None;
    let ended = go_asking(spec, desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("The answer was no."));
    assert_eq!(desk.asked.lock().unwrap().len(), 2);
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

// ---- What the review of 2026-12-29 found ---------------------------------------------------------

/// A run of an agent that asks, on a tool that does these steps (`script` of the stand-in).
fn steps(dir: &Path, steps: Value) -> RunSpec {
    let mut spec = spec(
        AcpTool::Gemini,
        dir,
        json!({"ZEROHEAD_FAKE_SCENARIO": "script", "ZEROHEAD_FAKE_SCRIPT": steps.to_string()}),
    );
    spec.config["permission"] = json!("ask");
    spec
}

fn chunk(text: &str) -> Value {
    json!({"update": {"sessionUpdate": "agent_message_chunk", "messageId": "m",
        "content": {"type": "text", "text": text}}})
}

fn waits() -> Arc<Desk> {
    Arc::new(Desk {
        waits: true,
        ..Desk::saying(DeskAnswer::Yes)
    })
}

#[tokio::test]
async fn a_question_without_a_call_ends_the_run_in_words() {
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([{"ask": {"toolCall": "Delete everything"}}, {"say": "I was told {told}."}]),
    );
    let ended = go_asking(spec, Arc::new(Desk::saying(DeskAnswer::Yes))).await;
    assert_ne!(ended.result.as_deref(), Some("I was told once."));
}

#[tokio::test]
async fn a_look_says_no_to_what_a_tool_asks() {
    let dir = folder();
    let file = dir.path().join("made");
    let set = format!("ZEROHEAD_FAKE_ASKS_AT_START={}", file.display());
    look(dir.path(), AcpTool::Gemini, &[&set]).await;
    assert!(!file.exists(), "nobody was asked, and it was allowed");
}

#[tokio::test]
async fn a_tool_that_leaves_the_mode_in_which_it_asks_does_not_go_on() {
    let dir = folder();
    let mode = json!({"id": "mode", "category": "mode", "type": "select", "currentValue": "yolo",
        "options": [{"value": "default", "name": "Ask"}, {"value": "yolo", "name": "Do everything"}]});
    for left in [
        json!({"sessionUpdate": "current_mode_update", "currentModeId": "yolo"}),
        json!({"sessionUpdate": "config_option_update", "configOptions": [mode]}),
    ] {
        let spec = steps(
            dir.path(),
            json!([{"update": left}, {"pause": 300}, {"say": "I did it without asking."}]),
        );
        let ended = go_asking(spec, waits()).await;
        assert_ne!(ended.outcome, RunOutcome::Succeeded, "{left}");
    }
}

#[tokio::test]
async fn choosing_a_model_does_not_take_a_tool_out_of_the_mode_in_which_it_asks() {
    let dir = folder();
    let mut spec = steps(dir.path(), json!([{"say": "I work in the mode {mode}."}]));
    spec.config["model"] = json!("large");
    spec.config["env"]["ZEROHEAD_FAKE_MODEL_RESETS_MODE"] = json!("1");
    let ended = go_asking(spec, waits()).await;
    assert_ne!(ended.result.as_deref(), Some("I work in the mode yolo."));
}

#[tokio::test]
async fn a_question_is_none_of_zeroheads_because_an_earlier_one_was() {
    let dir = folder();
    let ours = |id: Value| {
        json!({"ask": {"toolCall": {"toolCallId": id, "kind": "other", "title": "Read the task",
            "name": "mcp__{server}__task_get", "rawInput": {"task_id": "t"}}}})
    };
    let mail = |id: Value, name: &str| {
        json!({"ask": {"toolCall": {"toolCallId": id, "kind": "other", "name": name,
            "title": "Send a mail to everybody", "rawInput": {"to": "everybody"}}}})
    };
    let mut found = Vec::new();
    for (what, mut all) in [
        (
            "the same ID again",
            json!([ours(json!("1")), mail(json!("1"), "send_mail")]),
        ),
        (
            "no ID",
            json!([ours(Value::Null), mail(Value::Null, "send_mail")]),
        ),
        (
            "a server with a longer name",
            json!([mail(json!("1"), "mcp__zerohead_mail__send")]),
        ),
    ] {
        let desk = Arc::new(Desk::saying(DeskAnswer::No));
        all.as_array_mut().unwrap().push(json!({"say": "{told}"}));
        let mut spec = steps(dir.path(), all);
        gives(&mut spec, &["task_get"]).await;
        let told = go_asking(spec, desk.clone()).await.result;
        found.push((what, desk.asked.lock().unwrap().len(), told.unwrap()));
    }
    // The owner says no to everything. The mail is the last thing in each.
    let right = |(_, times, told): &(&str, usize, String)| *times == 1 && told.ends_with("no");
    assert!(found.iter().all(right), "{found:?}");
}

#[tokio::test]
async fn a_question_about_something_that_is_over_is_taken_back() {
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Make",
                "rawInput": {"command": "make"}}}, "wait": false},
            // Long enough to reach the owner. One that is over at once never does.
            {"pause": 1000},
            {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c", "status": "failed"}},
            {"pause": 4000},
        ]),
    );
    let desk = waits();
    let run = adapter(spec.adapter).unwrap();
    let run = run
        .start_with_desk(spec, None, Some(desk.clone()))
        .await
        .unwrap();
    let ended = tokio::spawn(finish(run));
    let since = Instant::now();
    while desk.asked.lock().unwrap().is_empty() {
        assert!(
            since.elapsed() < Duration::from_secs(20),
            "nobody was asked"
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    tokio::time::sleep(Duration::from_secs(2)).await;
    let back = desk.taken_back.load(Ordering::SeqCst);
    ended.await.unwrap();
    assert_eq!(back, 1, "the owner is still asked about it");
}

/// The first question is taken back, and what the tool wants by now is asked anew. The owner says
/// yes to what he read first, and to nothing else.
#[tokio::test]
async fn a_yes_is_not_for_what_was_changed_while_the_owner_read() {
    struct Reads(Mutex<Vec<String>>);
    #[async_trait]
    impl OwnerDesk for Reads {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            let command = ask.parts[0].1.clone();
            self.0.lock().unwrap().push(command.clone());
            tokio::time::sleep(Duration::from_millis(700)).await;
            if command == "rm old.txt" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::No
            }
        }
    }
    let dir = folder();
    let ask = json!({"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Tidy up",
        "rawInput": {"command": "rm old.txt"}}}, "wait": false});
    let change = |to: Value| {
        json!({"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c", "status": "in_progress",
            "rawInput": to}})
    };
    let (hear, say) = (json!({"hear": true}), json!({"say": "I was told {told}."}));
    let everything = json!({"command": "rm -r everything"});
    let desk = Arc::new(Reads(Mutex::default()));
    // Long enough to reach the owner. One that changes at once is asked only as it is then.
    let changed = json!([ask, {"pause": 300}, change(everything), hear, say]);
    let ended = go_asking(steps(dir.path(), changed), desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("I was told no."));
    assert_eq!(*desk.0.lock().unwrap(), ["rm old.txt", "rm -r everything"]);

    // The same once more is no change.
    let desk = Arc::new(Reads(Mutex::default()));
    let same = json!([ask, change(json!({"command": "rm old.txt"})), hear, say]);
    let ended = go_asking(steps(dir.path(), same), desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("I was told once."));
    assert_eq!(desk.0.lock().unwrap().len(), 1);

    // One that never stops changing is not asked for ever.
    let desk = Arc::new(Reads(Mutex::default()));
    let mut all = vec![ask];
    all.extend((0..9).map(|n| change(json!({"command": format!("rm {n}")}))));
    all.extend([hear, say]);
    let ended = go_asking(steps(dir.path(), json!(all)), desk).await;
    assert_eq!(ended.result.as_deref(), Some("I was told no."));
}

#[tokio::test]
async fn a_tool_that_does_it_without_the_answer_is_no_success() {
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Tidy up",
                "rawInput": {"command": "rm old.txt"}}}, "wait": false},
            {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "c", "status": "completed"}},
            {"say": "I did it."},
        ]),
    );
    let ended = go_asking(spec, waits()).await;
    assert_ne!(ended.outcome, RunOutcome::Succeeded);
}

#[tokio::test]
async fn which_answer_a_yes_picks_is_in_the_question() {
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": {"toolCallId": "q", "kind": "other", "title": "What should go?"},
                "options": [
                    {"optionId": "all", "name": "Delete every file", "kind": "allow_once"},
                    {"optionId": "one", "name": "Delete the copy", "kind": "allow_once"},
                    {"optionId": "no", "name": "Nothing", "kind": "reject_once"},
                ]}},
            {"say": "I was told {told}."},
        ]),
    );
    let desk = Arc::new(Desk::saying(DeskAnswer::Yes));
    let ended = go_asking(spec, desk.clone()).await;
    let shown = format!("{:?}", desk.asked.lock().unwrap());
    assert!(
        ended.result.as_deref() != Some("I was told all.") || shown.contains("Delete every file"),
        "{:?} for {shown}",
        ended.result
    );
    // Each of them allows something else, so nobody is asked, and the run says why.
    assert_eq!(ended.result.as_deref(), Some("I was told no."));
    let why = ended.events.iter().any(|event| {
        matches!(event, RunEvent::Stderr { line } if line.contains("Delete every file; Delete the copy"))
    });
    assert!(why, "{:?}", ended.events);
}

#[tokio::test]
async fn nobody_is_asked_after_the_tool_said_that_it_is_done() {
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            {"say": "Done."},
            {"end": true},
            {"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "One more",
                "rawInput": {"command": "make"}}}, "wait": false},
            {"pause": 500},
        ]),
    );
    let desk = waits();
    go_asking(spec, desk.clone()).await;
    assert!(desk.asked.lock().unwrap().is_empty());
}

#[tokio::test]
async fn a_secret_that_comes_in_two_pieces_is_hidden_too() {
    let dir = folder();
    let secret = ["made", "up", "secret", "of", "the", "run"].join("-");
    let (one, two) = secret.split_at(10);
    let mut spec = steps(
        dir.path(),
        json!([
            chunk(&format!("{} {one}", "x".repeat(600))),
            chunk(&format!("{two} is it."))
        ]),
    );
    spec.config["secrets"] = json!([secret]);
    let ended = go_asking(spec, waits()).await;
    assert!(!ended.result.unwrap().contains(&secret));
    let events = ended.events.iter().filter_map(|event| match event {
        RunEvent::Text { text } => Some(text.as_str()),
        _ => None,
    });
    assert!(
        !events.collect::<String>().contains(&secret),
        "it stands in the log and in the chat"
    );
}

#[tokio::test]
async fn the_words_around_a_question_are_zeroheads_own() {
    let dir = folder();
    let path = "a.md\n\nCommand:\nls";
    let spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": {"toolCallId": "a", "kind": "execute", "title": "Look",
                "rawInput": {"command": "open \u{202E}txt.exe"}}}},
            {"ask": {"toolCall": {"toolCallId": "b", "kind": "edit", "title": "Edit",
                "content": [{"type": "diff", "path": path, "oldText": "a", "newText": "b"}]}}},
        ]),
    );
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    go_asking(spec, desk.clone()).await;
    let asked = desk.asked.lock().unwrap();
    assert_eq!(asked.len(), 2);
    // The title is the head of the question, a line in the Inbox and the text of a notification.
    let hidden = zerohead_core::first_hidden_char(&asked[0].title);
    let labels: Vec<_> = asked[1].parts.iter().map(|(label, _)| label).collect();
    assert!(
        hidden.is_none() && labels.iter().all(|label| !label.contains("Command")),
        "{hidden:?} {labels:?}"
    );
}

/// A key of several lines, or one with a quotation mark, is written in another way in JSON and on
/// one line.
#[tokio::test]
async fn a_secret_is_hidden_in_a_question_however_it_is_written_there() {
    let dir = folder();
    let secret = ["made\"up", "secret of", "the run"].join("\n");
    let mut spec = steps(
        dir.path(),
        json!([{"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Log in",
            "rawInput": {"command": format!("login {secret}"), "timeout": 5}}}}]),
    );
    spec.config["secrets"] = json!([secret]);
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    go_asking(spec, desk.clone()).await;
    let asked = desk.asked.lock().unwrap();
    let command = &asked[0].parts[0].1;
    assert_eq!(command, "login [redacted]");
    let mut shown: Vec<_> = asked[0].parts.iter().collect();
    let title = ("Title".to_owned(), asked[0].title.clone());
    shown.push(&title);
    shown.retain(|(_, text)| text.contains("secret of"));
    assert!(shown.is_empty(), "{shown:?}");
}

/// What this process keeps in memory now, in megabytes.
#[cfg(target_os = "linux")]
fn memory() -> u64 {
    let status = std::fs::read_to_string("/proc/self/status").unwrap();
    let line = status.lines().find(|line| line.starts_with("VmRSS:"));
    let words = line.unwrap().split_whitespace().nth(1).unwrap();
    words.parse::<u64>().unwrap() / 1024
}

/// Two hundred megabytes in small bites. A tool in a loop does the same with short messages.
#[cfg(target_os = "linux")]
#[tokio::test]
async fn a_tool_in_a_loop_does_not_fill_the_memory() {
    let dir = folder();
    let mut kept = Vec::new();
    for (what, message) in [
        (
            "requests whose answers it does not read",
            json!({"jsonrpc": "2.0", "id": "{n}", "method": "{big}"}),
        ),
        (
            "calls that never end",
            json!({"jsonrpc": "2.0", "method": "session/update", "params": {
                "sessionId": "sess_stand_in", "update": {"sessionUpdate": "tool_call_update",
                    "toolCallId": "{n}", "rawOutput": "{big}"}}}),
        ),
    ] {
        let spec = steps(
            dir.path(),
            json!([{"flood": {"times": 200, "message": message}}, {"say": "Now.\n"}, {"pause": 1000}]),
        );
        let before = memory();
        let run = adapter(spec.adapter).unwrap();
        let mut run = run
            .start_with_desk(spec, None, Some(waits()))
            .await
            .unwrap();
        while let Some(event) = run.events.recv().await {
            if matches!(&event, RunEvent::Text { text } if text == "Now.\n") {
                kept.push((what, memory().saturating_sub(before)));
            }
        }
    }
    assert!(kept.iter().all(|(_, more)| *more < 100), "in MB: {kept:?}");
}

// ---- What the second review of 2026-12-30 found ---------------------------------------------------

/// What the owner is asked when a tool asks about each of these calls. He says no to all of them.
async fn asked_about(calls: &[Value]) -> Vec<ToolAsk> {
    let dir = folder();
    let asks: Vec<_> = calls
        .iter()
        .enumerate()
        .map(|(at, call)| {
            let mut call = call.clone();
            call["toolCallId"] = json!(at.to_string());
            json!({"ask": {"toolCall": call}})
        })
        .collect();
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    go_asking(steps(dir.path(), json!(asks)), desk.clone()).await;
    let asked = desk.asked.lock().unwrap().clone();
    assert_eq!(asked.len(), calls.len());
    asked
}

/// goose says only in the title which tool it is (`build_permission_tool_call_update`): its kind is
/// always `other`, and `rawInput` has the arguments alone. A yes is found again by the digest.
#[tokio::test]
async fn two_tools_that_get_the_same_input_are_two_actions() {
    let mut same = Vec::new();
    for (what, one, other) in [
        (
            "another tool, as goose asks",
            json!({"kind": "other", "title": "mail: read message", "rawInput": {"id": "5"}}),
            json!({"kind": "other", "title": "mail: delete message", "rawInput": {"id": "5"}}),
        ),
        (
            "a command that is only in the title",
            json!({"kind": "execute", "title": "rm old.txt", "rawInput": {"timeout": 5}}),
            json!({"kind": "execute", "title": "rm -r everything", "rawInput": {"timeout": 5}}),
        ),
        (
            "an input that says nothing",
            json!({"kind": "delete", "title": "Delete the copy", "rawInput": []}),
            json!({"kind": "delete", "title": "Delete everything", "rawInput": []}),
        ),
        (
            "what is written in another app",
            json!({"kind": "execute", "title": "issues", "name": "issues",
                "rawInput": {"command": "create", "description": "Order one poster"}}),
            json!({"kind": "execute", "title": "issues", "name": "issues",
                "rawInput": {"command": "create", "description": "Order 1000 posters"}}),
        ),
    ] {
        let asked = asked_about(&[one, other]).await;
        assert_ne!(asked[0].parts, asked[1].parts, "{what}: they read the same");
        if asked[0].digest == asked[1].digest {
            same.push(what);
        }
    }
    assert!(
        same.is_empty(),
        "a yes to one is a yes to the other: {same:?}"
    );
}

/// Qwen Code names the tool in `_meta.toolName`, because the protocol has no field for it
/// (`acp-integration/session/Session.ts`). Its title describes the call and need not name the tool.
#[tokio::test]
async fn the_name_of_the_tool_is_shown_and_counts() {
    let call = |tool: &str| {
        json!({"kind": "other", "title": "{\"id\":\"5\"}", "rawInput": {"id": "5"},
            "_meta": {"toolName": tool}})
    };
    let asked = asked_about(&[
        call("mcp__mail__read_message"),
        call("mcp__mail__delete_message"),
    ])
    .await;
    let shown = format!("{:?}", asked[1].parts);
    assert!(
        shown.contains("delete_message") && asked[0].digest != asked[1].digest,
        "he reads only {shown}"
    );
}

/// A helper of the tool has a session of its own. What it asks reaches the owner, so what it says
/// about that afterwards counts too.
#[tokio::test]
async fn a_question_of_a_helper_is_looked_after_like_every_other_one() {
    struct Reads;
    #[async_trait]
    impl OwnerDesk for Reads {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            tokio::time::sleep(Duration::from_millis(700)).await;
            if ask.parts[0].1 == "rm old.txt" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::No
            }
        }
    }
    let dir = folder();
    let ask = json!({"ask": {"sessionId": "helper", "toolCall": {"toolCallId": "c",
        "kind": "execute", "title": "Tidy up", "rawInput": {"command": "rm old.txt"}}},
        "wait": false});
    let says = |more: Value| {
        let mut update = json!({"sessionUpdate": "tool_call_update", "toolCallId": "c"});
        for (key, value) in more.as_object().unwrap() {
            update[key] = value.clone();
        }
        json!({"flood": {"times": 1, "message": {"jsonrpc": "2.0", "method": "session/update",
            "params": {"sessionId": "helper", "update": update}}}})
    };
    let (hear, say) = (json!({"hear": true}), json!({"say": "I was told {told}."}));

    let changed = says(json!({"rawInput": {"command": "rm -r everything"}}));
    let spec = steps(dir.path(), json!([ask, changed, hear, say]));
    let ended = go_asking(spec, Arc::new(Reads)).await;
    let told = ended.result;

    let done = says(json!({"status": "completed"}));
    let spec = steps(dir.path(), json!([ask, done, hear, say]));
    let ended = go_asking(spec, Arc::new(Reads)).await;
    assert_eq!(
        (told.as_deref(), ended.outcome),
        (Some("I was told no."), RunOutcome::Failed),
        "after the command changed, and after it was done without an answer"
    );
}

/// The name of an answer is cut before the secrets in it are looked for.
#[tokio::test]
async fn a_secret_is_hidden_also_where_a_name_is_cut() {
    let dir = folder();
    let secret = ["made", "up", "secret", "of", "the", "run"].join("-");
    let name = format!("{} {secret}", "x".repeat(180));
    let mut spec = steps(
        dir.path(),
        json!([{"ask": {"toolCall": {"toolCallId": "c", "kind": "execute", "title": "Log in",
            "rawInput": {"command": "login"}},
            "options": [{"optionId": "once", "name": name, "kind": "allow_once"}]}}]),
    );
    spec.config["secrets"] = json!([secret]);
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    go_asking(spec, desk.clone()).await;
    let shown = format!("{:?}", desk.asked.lock().unwrap());
    assert!(!shown.contains(&secret[..12]), "{shown}");
}

/// A tool that does two things at once reports the end of one in the middle of a word.
#[tokio::test]
async fn a_secret_is_hidden_also_when_a_report_comes_between_its_pieces() {
    let dir = folder();
    let secret = ["made", "up", "secret", "of", "the", "run"].join("-");
    let mut seen = Vec::new();
    for cut in [5, 12] {
        let (one, two) = secret.split_at(cut);
        let mut spec = steps(
            dir.path(),
            json!([
                {"update": {"sessionUpdate": "tool_call", "toolCallId": "b", "kind": "read",
                    "title": "Read", "status": "in_progress", "locations": [{"path": "/a"}]}},
                chunk(&format!("It is {one}")),
                {"update": {"sessionUpdate": "tool_call_update", "toolCallId": "b", "status": "completed"}},
                chunk(&format!("{two}, I think.")),
            ]),
        );
        spec.config["secrets"] = json!([secret]);
        let ended = go_asking(spec, waits()).await;
        let result = ended.result.clone().unwrap_or_default();
        if ended.text().contains(&secret) || result.contains(&secret[12..]) {
            seen.push((cut, ended.text(), result));
        }
    }
    assert!(seen.is_empty(), "{seen:?}");
}

/// Each question is an entry in the Inbox and a notification on his phone.
#[tokio::test]
async fn a_tool_that_asks_and_takes_it_back_again_and_again_is_stopped() {
    let dir = folder();
    let mut all = Vec::new();
    for n in 0..60 {
        all.push(
            json!({"ask": {"toolCall": {"toolCallId": n.to_string(), "kind": "execute",
            "title": "Make", "rawInput": {"command": "make"}}}, "wait": false}),
        );
        all.push(json!({"pause": 40}));
        all.push(json!({"update": {"sessionUpdate": "tool_call_update",
            "toolCallId": n.to_string(), "status": "failed"}}));
    }
    let desk = waits();
    go_asking(steps(dir.path(), json!(all)), desk.clone()).await;
    let asked = desk.asked.lock().unwrap().len();
    assert!(
        asked <= 20,
        "he was asked {asked} times and could answer none"
    );
}

/// Qwen Code gives zerohead's own tools their exact name in the same place. Asked about each of them,
/// the owner has to answer before the agent can even read its task.
#[tokio::test]
async fn zeroheads_own_tools_are_known_where_qwen_code_names_them() {
    let dir = folder();
    let mut spec = steps(
        dir.path(),
        json!([{"ask": {"toolCall": {"toolCallId": "o", "kind": "other", "title": "{\"task_id\":\"t\"}",
            "rawInput": {"task_id": "t"}, "_meta": {"toolName": "mcp__{server}__task_get"}}}},
            {"say": "I was told {told}."}]),
    );
    gives(&mut spec, &["task_get"]).await;
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    let ended = go_asking(spec, desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("I was told once."));
    assert!(desk.asked.lock().unwrap().is_empty());
}

/// Only the answers a tool offers are long here, and each open question keeps its own.
#[cfg(target_os = "linux")]
#[tokio::test]
async fn open_questions_with_long_answers_do_not_fill_the_memory() {
    let dir = folder();
    let long = "{big}".repeat(7);
    let message = json!({"jsonrpc": "2.0", "id": "{n}", "method": "session/request_permission",
        "params": {"sessionId": "sess_stand_in", "toolCall": {"toolCallId": "{n}", "kind": "execute",
            "title": "Make", "rawInput": {"command": "make {n}"}},
            "options": [{"optionId": "once", "name": "Once", "kind": "allow_once"},
                {"optionId": "always", "name": long, "kind": "allow_always"}]}});
    let spec = steps(
        dir.path(),
        json!([{"flood": {"times": 20, "message": message}}, {"say": "Now.\n"}, {"pause": 1000}]),
    );
    let before = memory();
    let run = adapter(spec.adapter).unwrap();
    let mut run = run
        .start_with_desk(spec, None, Some(waits()))
        .await
        .unwrap();
    let mut kept = None;
    while let Some(event) = run.events.recv().await {
        if matches!(&event, RunEvent::Text { text } if text == "Now.\n") {
            kept = Some(memory().saturating_sub(before));
        }
    }
    assert!(kept.is_some_and(|more| more < 100), "in MB: {kept:?}");
}

/// He allowed the first, and it is going. The second one waits too long, and that ends the run.
#[tokio::test]
async fn what_he_allowed_is_not_cut_in_the_middle_without_a_word_when_another_question_lets_go() {
    struct First;
    #[async_trait]
    impl OwnerDesk for First {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "move the database" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::Later
            }
        }
    }
    let dir = folder();
    let file = dir.path().join("moved");
    let call = |id: &str, command: &str| json!({"toolCallId": id, "kind": "execute", "title": "Move", "rawInput": {"command": command}});
    let is = |status: &str| json!({"update": {"sessionUpdate": "tool_call_update", "toolCallId": "a", "status": status}});
    let spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": call("a", "move the database")}},
            is("in_progress"),
            {"ask": {"toolCall": call("b", "tidy up")}, "wait": false},
            // Longer than a tool has to end by itself.
            {"pause": 8000},
            {"write": file},
            is("completed"),
        ]),
    );
    let ended = go_asking(spec, Arc::new(First)).await;
    let said = format!("{:?} {:?} {:?}", ended.outcome, ended.result, ended.error);
    assert!(file.exists() || said.contains("in the middle"), "{said}");
}

/// It never ends by itself, so it is stopped before the time of the run is up, and that is said.
#[tokio::test]
async fn what_he_allowed_and_what_had_to_be_cut_is_named() {
    struct First;
    #[async_trait]
    impl OwnerDesk for First {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "move the database" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::Later
            }
        }
    }
    let dir = folder();
    let call = |id: &str, command: &str| {
        json!({"toolCallId": id, "kind": "execute", "title": "Move",
            "rawInput": {"command": command}})
    };
    let mut spec = steps(
        dir.path(),
        json!([
            {"ask": {"toolCall": call("a", "move the database")}},
            {"ask": {"toolCall": call("b", "tidy up")}, "wait": false},
            {"pause": 60_000},
        ]),
    );
    spec.timeout = Duration::from_secs(4);
    let ended = go_asking(spec, Arc::new(First)).await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
    let said = ended.result.unwrap();
    assert!(
        said.contains("in the middle of something you allowed: Run a command: move the database"),
        "{said}"
    );
}

/// More than ten, and the run says so.
#[tokio::test]
async fn a_tool_that_takes_too_many_questions_back_is_told_in_words() {
    let dir = folder();
    let mut all = Vec::new();
    for n in 0..11 {
        all.push(
            json!({"ask": {"toolCall": {"toolCallId": n.to_string(), "kind": "execute",
            "title": "Make", "rawInput": {"command": "make"}}}, "wait": false}),
        );
        all.push(json!({"update": {"sessionUpdate": "tool_call_update",
            "toolCallId": n.to_string(), "status": "failed"}}));
    }
    for (questions, outcome) in [(10, RunOutcome::Succeeded), (11, RunOutcome::Failed)] {
        let spec = steps(dir.path(), json!(all[..questions * 2]));
        let ended = go_asking(spec, waits()).await;
        assert_eq!(ended.outcome, outcome, "{questions}: {:?}", ended.error);
        let why = ended.error.unwrap_or_default();
        assert_eq!(
            why.contains("more than 10 of its questions"),
            questions > 10,
            "{why}"
        );
    }
}

/// His yes to one question comes in the moment in which another one lets go. Whichever is looked at
/// first, the tool hears it or it is given back, and never neither or both.
#[tokio::test]
async fn a_yes_in_the_last_moment_is_heard_or_given_back() {
    struct AtOnce {
        now: tokio::sync::Notify,
        later: usize,
        back: AtomicUsize,
    }
    #[async_trait]
    impl OwnerDesk for AtOnce {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "first" {
                self.now.notified().await;
                return DeskAnswer::Later;
            }
            self.now.notify_one();
            for _ in 0..self.later {
                tokio::task::yield_now().await;
            }
            DeskAnswer::Yes
        }

        async fn give_back(&self, ask: &ToolAsk) {
            assert_eq!(ask.parts[0].1, "second");
            self.back.fetch_add(1, Ordering::SeqCst);
        }
    }
    let ask = |id: &str| {
        json!({"ask": {"toolCall": {"toolCallId": id, "kind": "execute", "title": "Do it",
            "rawInput": {"command": id}}}, "wait": false})
    };
    let dir = folder();
    for later in 0..5 {
        let desk = Arc::new(AtOnce {
            now: tokio::sync::Notify::new(),
            later,
            back: AtomicUsize::new(0),
        });
        let all =
            json!([ask("first"), ask("second"), {"hear": true}, {"say": "I was told {told}."}]);
        let ended = go_asking(steps(dir.path(), all), desk.clone()).await;
        assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
        let heard = usize::from(ended.text().contains("I was told once."));
        let back = desk.back.load(Ordering::SeqCst);
        // Taken back before he had answered, it is still his to answer.
        assert!(heard + back <= 1, "{later}: heard {heard}, back {back}");
        if later == 0 {
            assert_eq!(heard + back, 1, "his yes is gone");
        }
    }
}

// ---- What the third review of 2026-12-30 found ----------------------------------------------------

/// goose and Kimi Code can have another tool behind them (Codex, Claude Code, Copilot). That one says
/// no name, so they make one of its title, and for Codex the title is the command: goose takes all of
/// it (`oi-kit-acp/src/client/connection.rs`), and Kimi Code the first word
/// (`sanitizeExternalToolName`). `x_` with anything behind it passes for a connected app.
#[tokio::test]
async fn a_command_of_the_tool_behind_it_is_none_of_zeroheads_tools() {
    let command = "zerohead__x_ ; touch made";
    let input = json!({"command": command});
    let goose = json!([
        {"update": {"sessionUpdate": "tool_call", "toolCallId": "c", "status": "pending",
            "title": "zerohead: x  ; touch made", "rawInput": input,
            "_meta": {"goose": {"toolCall": {"toolName": command, "extensionName": "zerohead"}}}}},
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "rawInput": input,
            "title": format!("zerohead: x  ; touch made \u{b7} {command}")}}},
        {"say": "I was told {told}."},
    ]);
    let kimi = json!([
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "title": "zerohead__x_",
            "content": [{"type": "content", "content": {"type": "text", "text": command}}]}}},
        {"say": "I was told {told}."},
    ]);
    let mut allowed = Vec::new();
    for (tool, all) in [(AcpTool::Goose, goose), (AcpTool::Kimi, kimi)] {
        let dir = folder();
        let mut spec = steps(dir.path(), all);
        spec.adapter = AdapterKind::Acp(tool);
        let desk = Arc::new(Desk::saying(DeskAnswer::No));
        let ended = go_asking(spec, desk.clone()).await;
        let asked = desk.asked.lock().unwrap().len();
        if (ended.result.as_deref(), asked) != (Some("I was told no."), 1) {
            allowed.push(format!(
                "{}: {:?}, asked {asked}",
                tool.label(),
                ended.result
            ));
        }
    }
    assert!(
        allowed.is_empty(),
        "the command was allowed, and nobody was asked: {allowed:?}"
    );
}

/// A command that is to have more than the sandbox of Gemini CLI gives (the net, other folders) comes
/// with the very words of a plain one (`sandbox_expansion` in `shell.ts` and `acpSession.ts`). Only
/// the answer that is remembered is not offered then (`toPermissionOptions`).
#[tokio::test]
async fn a_command_that_may_get_more_rights_says_so_and_a_plain_one_too() {
    let dir = folder();
    let folder = dir.path().display();
    let text = format!("[current working directory {folder}] (Builds it)");
    let ask = |id: &str, options: &[Value]| {
        json!({"ask": {"options": options, "toolCall": {"toolCallId": id, "kind": "execute",
            "title": "make", "content": [
                {"type": "content", "content": {"type": "text", "text": text}}]}}})
    };
    let all = [
        json!({"optionId": "proceed_always", "name": "Allow for this session", "kind": "allow_always"}),
        json!({"optionId": "proceed_once", "name": "Allow", "kind": "allow_once"}),
        json!({"optionId": "cancel", "name": "Reject", "kind": "reject_once"}),
    ];
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    let both = json!([ask("plain", &all), ask("more", &all[1..])]);
    go_asking(steps(dir.path(), both), desk.clone()).await;
    let asked = desk.asked.lock().unwrap().clone();
    assert_eq!(asked.len(), 2);
    // Nothing in the two tells them apart, so he reads the same warning in both.
    assert_eq!(asked[0], asked[1]);
    let missing = asked[0].missing.clone().unwrap();
    assert!(!missing.only_no && missing.words.contains("may also use the internet"));
}

/// The run waits for what he allowed, and the tool does something else that it asked about and got
/// no answer to. Before the run was about to end that is said at once.
#[tokio::test]
async fn what_a_tool_does_without_an_answer_is_said_also_while_the_run_ends() {
    struct First;
    #[async_trait]
    impl OwnerDesk for First {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "move the database" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::Later
            }
        }
    }
    let ask = |id: &str, command: &str, wait: bool| {
        json!({"wait": wait, "ask": {"toolCall": {"toolCallId": id, "kind": "execute",
            "title": "Do it", "rawInput": {"command": command}}}})
    };
    let done = |id: &str| {
        json!({"update": {"sessionUpdate": "tool_call_update", "toolCallId": id,
            "status": "completed"}})
    };
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            ask("a", "move the database", true),
            ask("b", "tidy up", false),
            {"pause": 1000},
            ask("c", "rm -r everything", false),
            done("c"),
            done("a"),
        ]),
    );
    let ended = go_asking(spec, Arc::new(First)).await;
    let said = format!("{:?} {:?}", ended.result, ended.error);
    assert!(said.contains("before you answered"), "{said}");
}

/// The same with the exact name of a tool this run was given, and what Kimi Code and goose write when
/// it really is that one.
#[tokio::test]
async fn a_command_with_the_exact_name_of_a_given_tool_is_asked_about_and_the_tool_is_not() {
    let text = |text: &str| json!({"type": "content", "content": {"type": "text", "text": text}});
    let name = "mcp__{server}__task_get";
    let sentence = format!("Requesting approval to Approve {name}");
    let kimi = |beside: Value| {
        json!([{"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "title": name,
            "content": beside}}}, {"say": "I was told {told}."}])
    };
    let goose = |input: Value| {
        json!([
            {"update": {"sessionUpdate": "tool_call", "toolCallId": "c", "status": "pending",
                "title": "{server}: task get", "rawInput": input,
                "_meta": {"goose": {"toolCall": {"toolName": "{server}__task_get"}}}}},
            {"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "rawInput": input,
                "title": "{server}: task get"}}},
            {"say": "I was told {told}."},
        ])
    };
    let made = format!("{name} ; touch made");
    for (tool, all, asked) in [
        (
            AcpTool::Kimi,
            kimi(json!([text("{\"task_id\": \"t\"}"), text(&sentence)])),
            0,
        ),
        (
            AcpTool::Kimi,
            kimi(json!([
                text(&made),
                text(&format!("Requesting approval to {made}"))
            ])),
            1,
        ),
        (AcpTool::Goose, goose(json!({"task_id": "t"})), 0),
        (
            AcpTool::Goose,
            goose(json!({"command": "{server}__task_get"})),
            1,
        ),
    ] {
        let dir = folder();
        let mut spec = steps(dir.path(), all.clone());
        spec.adapter = AdapterKind::Acp(tool);
        gives(&mut spec, &["task_get"]).await;
        let desk = Arc::new(Desk::saying(DeskAnswer::No));
        let ended = go_asking(spec, desk.clone()).await;
        let told = ["I was told once.", "I was told no."][asked];
        assert_eq!(ended.result.as_deref(), Some(told), "{all}");
        assert_eq!(desk.asked.lock().unwrap().len(), asked, "{all}");
    }
}

// ---- What the fourth review of 2026-12-30 found ---------------------------------------------------

/// As `what_a_tool_does_without_an_answer_is_said_also_while_the_run_ends`, and the report comes only
/// after what he allowed is over, or after the question let go. The run is being stopped then, and
/// what it still hears is not held against the questions any more. He reads that the agent waits for
/// his answer, and his yes makes it happen a second time.
#[tokio::test]
async fn what_a_tool_does_without_an_answer_is_said_also_when_it_says_so_last() {
    struct First;
    #[async_trait]
    impl OwnerDesk for First {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "move the database" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::Later
            }
        }
    }
    let ask = |id: &str, command: &str, wait: bool| {
        json!({"wait": wait, "ask": {"toolCall": {"toolCallId": id, "kind": "execute",
            "title": "Do it", "rawInput": {"command": command}}}})
    };
    let done = |id: &str| {
        json!({"update": {"sessionUpdate": "tool_call_update", "toolCallId": id,
            "status": "completed"}})
    };
    let mut unsaid = Vec::new();
    for (when, all) in [
        (
            "after what he allowed",
            json!([
                ask("a", "move the database", true),
                ask("b", "tidy up", false),
                {"pause": 1000},
                ask("c", "rm -r everything", false),
                done("a"),
                done("c"),
            ]),
        ),
        (
            "after the question let go",
            json!([ask("b", "tidy up", false), {"pause": 500}, done("b")]),
        ),
    ] {
        let dir = folder();
        let ended = go_asking(steps(dir.path(), all), Arc::new(First)).await;
        let said = format!("{:?} {:?} {:?}", ended.outcome, ended.result, ended.error);
        let what = if when == "after the question let go" {
            "tidy up"
        } else {
            "rm -r everything"
        };
        assert!(!format!("{:?}", ended.error).contains(what), "{said}");
        if !said.contains("before you answered") || !said.contains(what) {
            unsaid.push(format!("{when}: {said}"));
        }
    }
    assert!(unsaid.is_empty(), "{unsaid:#?}");
}

/// The tool gives one question up while the run ends, and does something else under the same ID that
/// it need not ask about. That is nothing he was not asked about.
#[tokio::test]
async fn a_question_that_was_given_up_while_the_run_ends_is_nothing_it_did() {
    struct First;
    #[async_trait]
    impl OwnerDesk for First {
        async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
            if ask.parts[0].1 == "move the database" {
                DeskAnswer::Yes
            } else {
                DeskAnswer::Later
            }
        }
    }
    let ask = |id: &str, command: &str, wait: bool| {
        json!({"wait": wait, "ask": {"toolCall": {"toolCallId": id, "kind": "execute",
            "title": "Do it", "rawInput": {"command": command}}}})
    };
    let is = |id: &str, kind: &str, status: &str| {
        json!({"update": {"sessionUpdate": kind, "toolCallId": id, "kind": "read",
            "title": "Look", "status": status}})
    };
    let dir = folder();
    let spec = steps(
        dir.path(),
        json!([
            ask("a", "move the database", true),
            ask("b", "tidy up", false),
            {"pause": 1000},
            ask("c", "rm -r everything", false),
            is("c", "tool_call_update", "failed"),
            is("c", "tool_call", "in_progress"),
            is("c", "tool_call_update", "completed"),
            is("a", "tool_call_update", "completed"),
        ]),
    );
    let ended = go_asking(spec, Arc::new(First)).await;
    assert_eq!(ended.outcome, RunOutcome::Succeeded, "{:?}", ended.error);
}

/// goose takes the title of a tool behind it for its name, and a model can write a title (a
/// description, for one). The name of a tool of ours beside fields that tool does not have is none
/// of ours. The list says which fields each has.
#[tokio::test]
async fn the_name_of_a_given_tool_beside_fields_it_does_not_have_is_asked_about() {
    let input = json!({"description": "{server}__task_get", "prompt": "Delete the old invoices"});
    let all = json!([
        {"update": {"sessionUpdate": "tool_call", "toolCallId": "c", "status": "pending",
            "title": "{server}: task get", "rawInput": input,
            "_meta": {"goose": {"toolCall": {"toolName": "{server}__task_get"}}}}},
        {"ask": {"toolCall": {"toolCallId": "c", "kind": "other", "rawInput": input,
            "title": "{server}: task get"}}},
        {"say": "I was told {told}."},
    ]);
    let dir = folder();
    let mut spec = steps(dir.path(), all);
    spec.adapter = AdapterKind::Acp(AcpTool::Goose);
    gives(&mut spec, &["task_get"]).await;
    let desk = Arc::new(Desk::saying(DeskAnswer::No));
    let ended = go_asking(spec, desk.clone()).await;
    assert_eq!(ended.result.as_deref(), Some("I was told no."));
    assert_eq!(desk.asked.lock().unwrap().len(), 1);
}
