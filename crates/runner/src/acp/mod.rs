//! One adapter for every tool that speaks the Agent Client Protocol (`plan/61` §16): zerohead
//! starts the tool's program and drives it over its input and output. What differs between the
//! tools is data (`tools`). What a tool can do is asked of the tool (`probe`), never guessed.

mod ask;
mod given;
mod probe;
mod session;
mod stream;
mod tools;
mod wire;

use std::collections::BTreeMap;
use std::path::Path;
use std::process::Stdio;
use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use serde::Deserialize;
use serde_json::{Value, json};
use tokio::process::Command;
use tokio::sync::mpsc;
use tokio::task::JoinSet;
use zerohead_core::{AcpTool, EffortLevel};

pub use ask::{DeskAnswer, Missing, OwnerDesk, ToolAsk};
pub use probe::{Found, SignInWay, probe, sign_in, sign_in_way};
use session::{Answers, Session, Trouble};
pub use tools::{Tool, WithoutInput, tool};
use wire::Link;

use crate::agent_session::{BIN_VAR, SESSION_VAR};
use crate::codex::prompt_text;
use crate::mcp_file::PrivateFile;
use crate::platform::{self, Child};
use crate::process::{
    DRAIN, REAP_DEADLINE, Tree, finish_task, read_stderr, reap_or_give_up, redact_event,
};
use crate::redact::{for_run, in_other_ways};
use crate::{
    AdapterKind, AgentAdapter, CancelHandle, RunEvent, RunHandle, RunOutcome, RunSpec, RunnerError,
    agent_session, restricted,
};

/// After a stop a tool has this long to end by itself.
const STOP_GRACE: Duration = Duration::from_secs(5);
/// A run that waits for something the owner allowed ends this long before its time is up.
const LEAVE_BEFORE: Duration = Duration::from_secs(10);
/// After its last answer it has this long to put its session away.
const LEAVE_GRACE: Duration = Duration::from_secs(2);

pub struct Acp(pub AcpTool);

/// What `RunSpec::config` may hold for these tools. `command`, `args` and `name` come from the
/// connection (`harness_details`), never from an agent's settings.
#[derive(Debug, Default, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub(crate) struct Config {
    command: Option<String>,
    args: Vec<String>,
    name: Option<String>,
    model: Option<String>,
    effort: Option<String>,
    /// `allow` (the default, as with the other tools) or `ask`.
    permission: Permission,
    env: BTreeMap<String, String>,
    secrets: Vec<String>,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
enum Permission {
    #[default]
    Allow,
    Ask,
}

/// The program of a tool and what stands behind it.
fn command_for(kind: AcpTool, program: &str, args: &[String]) -> Result<Command, RunnerError> {
    let hint = "Look at Agent tools: it may have been removed from this computer";
    let mut command = platform::command(program, hint)?;
    command.args(tool(kind).start).args(args);
    command
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    Ok(command)
}

fn spawn(command: Command) -> Result<Child, RunnerError> {
    let program = command
        .as_std()
        .get_program()
        .to_string_lossy()
        .into_owned();
    platform::spawn(command).map_err(|source| RunnerError::Spawn {
        command: program,
        source,
    })
}

/// zerohead's tools for a tool that cannot use an address: the zerohead program itself, which
/// reads the run's private file. The file's path is in its environment, and the token in neither.
fn bridge(command: &Command, name: &str) -> Option<Value> {
    let of = |name: &str| {
        command
            .as_std()
            .get_envs()
            .find(|(key, _)| *key == name)
            .and_then(|(_, value)| value)
            .map(|value| value.to_string_lossy().into_owned())
    };
    Some(json!({
        "name": name,
        "command": of(BIN_VAR)?,
        "args": ["agent", "mcp-stdio"],
        "env": [{"name": SESSION_VAR, "value": of(SESSION_VAR)?}],
    }))
}

#[async_trait]
impl AgentAdapter for Acp {
    fn kind(&self) -> AdapterKind {
        AdapterKind::Acp(self.0)
    }

    async fn start(&self, spec: RunSpec) -> Result<RunHandle, RunnerError> {
        self.start_with_desk(spec, None, None).await
    }

    async fn start_in_environment(
        &self,
        spec: RunSpec,
        env: Option<crate::env::RunEnvironment>,
    ) -> Result<RunHandle, RunnerError> {
        self.start_with_desk(spec, env, None).await
    }

    async fn start_with_desk(
        &self,
        spec: RunSpec,
        env: Option<crate::env::RunEnvironment>,
        desk: Option<Arc<dyn OwnerDesk>>,
    ) -> Result<RunHandle, RunnerError> {
        restricted::policy_support(self.kind(), spec.policy)?;
        let label = self.0.label();
        if env.is_some() {
            return Err(RunnerError::Refused(format!(
                "{label} works only on this computer itself, not in a sandbox or on another \
                 computer. Choose another tool for this agent, or let it work in the folder"
            )));
        }
        let config = if spec.config.is_null() {
            Config::default()
        } else {
            Config::deserialize(&spec.config)
                .map_err(|error| RunnerError::InvalidConfig(error.to_string()))?
        };
        let effort = config
            .effort
            .as_deref()
            .map(|name| {
                EffortLevel::from_name(name).ok_or_else(|| {
                    RunnerError::InvalidConfig(format!("effort `{name}` is not a level"))
                })
            })
            .transpose()?;
        let answers = match (config.permission, desk) {
            (Permission::Allow, _) => Answers::Yes,
            (Permission::Ask, Some(desk)) => Answers::Ask(desk),
            (Permission::Ask, None) => {
                return Err(RunnerError::Refused(format!(
                    "{label} should ask you first, and there is no way to ask you here"
                )));
            }
        };
        let Some(program) = config
            .command
            .as_deref()
            .or_else(|| crate::harness::spec(self.kind()).map(|spec| spec.program))
            .filter(|program| !program.is_empty())
        else {
            return Err(RunnerError::Refused(format!("{label} is not connected")));
        };
        let mut command = command_for(self.0, program, &config.args)?;
        command
            .current_dir(&spec.cwd)
            .envs(&config.env)
            .envs(spec.env.iter().map(|(name, value)| (name, value)));
        let secrets = in_other_ways(for_run(&spec, &config.secrets));
        let file = agent_session::add(&mut command, &spec)?;
        let server = spec.mcp.as_ref().map(given::server_name);
        let work = Work {
            bridge: server.and_then(|name| bridge(&command, &name)),
            kind: self.0,
            answers,
            effort,
            config,
            secrets,
            spec,
        };
        let child = spawn(command)?;
        let (events, receiver) = mpsc::channel(256);
        let cancel = CancelHandle::new();
        tokio::spawn(supervise(child, events, cancel.clone(), work, file));
        Ok(RunHandle {
            events: receiver,
            cancel,
        })
    }
}

/// Everything one run needs.
struct Work {
    kind: AcpTool,
    spec: RunSpec,
    config: Config,
    effort: Option<EffortLevel>,
    answers: Answers,
    secrets: Vec<String>,
    bridge: Option<Value>,
}

async fn drive(session: &mut Session, work: &Work) -> Result<session::Ended, Trouble> {
    let asks = matches!(work.answers, Answers::Ask(_));
    // While the tool starts. It ends with the run.
    let mut given = JoinSet::new();
    if asks && let Some(mcp) = work.spec.mcp.clone() {
        given.spawn(given::tools(mcp));
    }
    session.hello().await?;
    let is_set = |name: &str| {
        work.config.env.contains_key(name)
            || work.spec.env.iter().any(|(key, _)| key == name)
            || std::env::var_os(name).is_some_and(|value| !value.is_empty())
    };
    let apart = session.abilities.instructions_apart;
    let instructions = work.spec.system_append.as_deref().filter(|_| apart);
    let new = session
        .open(
            work.spec.mcp.as_ref(),
            work.bridge.clone(),
            instructions,
            work.spec.resume_session.as_deref(),
            &is_set,
        )
        .await?;
    if let Some(id) = session.session_id() {
        let mut event = RunEvent::Session { id: id.to_owned() };
        redact_event(&mut event, &work.secrets);
        session.tell(vec![event]).await;
    }
    session
        .choose(work.config.model.as_deref(), work.effort)
        .await?;
    if let Some(found) = given.join_next().await {
        match found
            .map_err(|error| error.to_string())
            .and_then(|found| found)
        {
            Ok(tools) => session.is_given(tools),
            Err(why) => {
                let line = format!(
                    "zerohead could not list its own tools ({why}), so you are asked about each \
                     of them."
                );
                session.tell(vec![RunEvent::Stderr { line }]).await;
            }
        }
    }
    if asks {
        session.ask_first().await?;
    }
    let prompt = if instructions.is_some() {
        work.spec.prompt.clone()
    } else {
        prompt_text(&work.spec)
    };
    session.prompt(&prompt, new).await
}

/// How a run ended, in the owner's words. Only a clear end is a success. Nothing the tool wrote
/// beside its messages goes into these words: they decide whether another tool is tried.
fn verdict(label: &str, ended: Result<session::Ended, Trouble>) -> (RunOutcome, Option<String>) {
    let failed = |words: String| (RunOutcome::Failed, Some(words));
    match ended {
        Ok(ended) => match ended.reason.as_str() {
            "end_turn" => (RunOutcome::Succeeded, None),
            "max_tokens" => failed(format!(
                "{label} stopped in the middle, because the answer became too long."
            )),
            "max_turn_requests" => failed(format!(
                "{label} stopped in the middle, because it took more steps than it allows itself."
            )),
            "refusal" => failed(format!("{label} refused to do this.")),
            "cancelled" => failed(format!("{label} stopped by itself before it was done.")),
            _ => failed(format!(
                "{label} ended without saying whether it is done. Look at what it did before you \
                 start it again."
            )),
        },
        Err(Trouble::NotSignedIn) => failed(format!(
            "{label} is not signed in. Sign in to it under Agent tools."
        )),
        Err(Trouble::Waits { .. }) => (RunOutcome::Succeeded, None),
        Err(Trouble::Plain(words)) => failed(format!(
            "{label} did not finish. {}.",
            words.trim_end_matches('.')
        )),
    }
}

/// What a run says that ends because the owner has not answered yet.
fn waiting_words(label: &str, answer: Option<String>, cut: &[String]) -> String {
    let words = answer.unwrap_or_else(|| "I wait for your answer before I go on.".to_owned());
    if cut.is_empty() {
        return words;
    }
    format!(
        "{words}\n\n{label} was stopped in the middle of something you allowed: {}. Look at what \
         it did before you answer.",
        cut.join("; ")
    )
}

enum End {
    Done(Result<session::Ended, Trouble>),
    Cancelled,
    TimedOut,
}

async fn supervise(
    child: Child,
    events: mpsc::Sender<RunEvent>,
    cancel: CancelHandle,
    work: Work,
    file: Option<PrivateFile>,
) {
    let mut tree = Tree::new(child);
    let pid = tree.child.id().unwrap_or_default();
    let _ = events.send(RunEvent::Started { pid }).await;
    let link = Link::new(tree.child.stdin().take(), tree.child.stdout().take());
    let stderr = tokio::spawn(read_stderr(
        tree.child.stderr().take(),
        events.clone(),
        work.secrets.clone(),
    ));
    let mut session = Session::new(
        work.kind,
        work.config.name.as_deref(),
        link,
        Some(events.clone()),
        work.secrets.clone(),
        &work.spec.cwd,
        work.answers.clone(),
    );
    let timeout = work.spec.timeout;
    session.leaves_by =
        Some(tokio::time::Instant::now() + (timeout - LEAVE_BEFORE.min(timeout / 4)));
    let ended = tokio::select! {
        done = drive(&mut session, &work) => End::Done(done),
        () = cancel.cancelled() => End::Cancelled,
        // nobody is listening any more
        () = events.closed() => End::Cancelled,
        () = tokio::time::sleep(work.spec.timeout) => End::TimedOut,
    };
    match &ended {
        End::Done(Ok(_)) => session.leave(LEAVE_GRACE).await,
        _ => session.stop(STOP_GRACE).await,
    }
    // Always, so nothing the tool started outlives the run.
    tree.kill();
    let _ = reap_or_give_up(&mut tree.child, REAP_DEADLINE).await;
    let _ = finish_task(stderr, DRAIN).await;

    let label = session.label.clone();
    let mut answer = session.stream.answer();
    if let End::Done(Err(Trouble::Waits { cut })) = &ended {
        answer = Some(waiting_words(&label, answer, cut));
    }
    let (outcome, error) = match ended {
        // What it said last can be what nobody had allowed.
        End::Done(Ok(_) | Err(Trouble::Waits { .. })) if !session.did.is_empty() => {
            verdict(&label, Err(session::before_you_answered()))
        }
        End::Done(done) => verdict(&label, done),
        End::Cancelled => (RunOutcome::Cancelled, Some("cancelled".to_owned())),
        End::TimedOut => (
            RunOutcome::TimedOut,
            Some(format!("timed out after {} s", work.spec.timeout.as_secs())),
        ),
    };
    if !session.did.is_empty() {
        // Only here, and never in the error, which decides whether another tool is tried.
        let did = format!(
            "{label} did this before you answered: {}. Look at it before you allow it.",
            session.did.join("; ")
        );
        answer = Some(match answer {
            Some(answer) => format!("{answer}\n\n{did}"),
            None => did,
        });
    }
    // Also for a run that did not end well: what it cost, it cost.
    if let Some(cost) = session.stream.cost() {
        let _ = events.send(cost).await;
    }
    let mut finished = RunEvent::Finished {
        outcome,
        exit_code: None,
        result_text: answer,
        error,
    };
    redact_event(&mut finished, &work.secrets);
    // Gone before anybody hears that the run ended.
    drop(file);
    drop(session);
    let _ = events.send(finished).await;
}

/// A folder of its own for a check or a sign-in, so a tool reads no project's settings.
fn own_folder() -> Result<tempfile::TempDir, String> {
    tempfile::Builder::new()
        .prefix("zerohead-tool-")
        .tempdir()
        .map_err(|error| format!("zerohead could not make a folder for it: {error}"))
}

fn in_folder(command: &mut Command, folder: &Path, home: Option<&Path>) {
    command.current_dir(folder);
    command.env_remove(SESSION_VAR).env_remove(BIN_VAR);
    if let Some(home) = home {
        command.env("HOME", home);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_clear_end_is_a_success() {
        let end = |reason: &str| {
            verdict(
                "goose",
                Ok(session::Ended {
                    reason: reason.into(),
                }),
            )
        };
        assert_eq!(end("end_turn"), (RunOutcome::Succeeded, None));
        for reason in [
            "max_tokens",
            "max_turn_requests",
            "refusal",
            "cancelled",
            "",
            "brand_new",
        ] {
            let (outcome, words) = end(reason);
            assert_eq!(outcome, RunOutcome::Failed, "{reason}");
            assert!(words.unwrap().starts_with("goose "), "{reason}");
        }
        let (outcome, words) = verdict("goose", Err(Trouble::NotSignedIn));
        assert_eq!(outcome, RunOutcome::Failed);
        assert_eq!(
            words.unwrap(),
            "goose is not signed in. Sign in to it under Agent tools."
        );
    }

    #[test]
    fn an_agent_that_should_ask_never_works_without_asking() {
        let config: Config = serde_json::from_value(json!({"permission": "ask"})).unwrap();
        assert_eq!(config.permission, Permission::Ask);
        assert_eq!(Config::default().permission, Permission::Allow);
        assert!(serde_json::from_value::<Config>(json!({"permission": "always"})).is_err());
        assert!(serde_json::from_value::<Config>(json!({"yolo": true})).is_err());
    }
}
