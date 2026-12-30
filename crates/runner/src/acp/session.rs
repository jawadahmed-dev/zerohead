//! One session with a tool: the handshake, what the tool offers, the prompt, its questions and the
//! end.

use std::path::Path;
use std::time::Duration;

use serde_json::{Map, Value, json};
use tokio::sync::mpsc::Sender;
use tokio::sync::oneshot;
use tokio::task::{AbortHandle, Id, JoinError, JoinSet};
use tokio::time::Instant;
use zerohead_core::{AcpTool, EffortLevel, ModelOption, ToolAbilities};

use super::ask::{self, DeskAnswer, OwnerDesk, Replies, ToolAsk};
use super::given::{self, Given};
use super::stream::Stream;
use super::tools::{Tool, tool};
use super::wire::{Fault, Incoming, Link, NOT_SIGNED_IN};
use crate::models::scrub_secrets;
use crate::process::redact_event;
use crate::{McpEndpoint, RunEvent};

/// The version of the protocol zerohead speaks.
const VERSION: u64 = 1;

/// How long a tool has to say who it is. A tool that installs itself first needs a while.
const HELLO: Duration = Duration::from_secs(60);
/// It starts its session and zerohead's tools with it.
const OPEN: Duration = Duration::from_secs(120);
const SET: Duration = Duration::from_secs(30);
/// Text waits this long for more of it.
const PAUSE: Duration = Duration::from_millis(250);
/// How many questions of one tool wait at once, and how often one may change while it waits.
const QUESTIONS: usize = 20;
const CHANGES: u8 = 3;
/// How many questions a tool may take back in one run, or change. Each was a notification.
const TAKEN_BACK: usize = 10;

/// Why the work with a tool ended early.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) enum Trouble {
    NotSignedIn,
    /// The owner is asked, and the run ends until he has answered. `cut`: what he allowed before
    /// and what was still going on, each in one line.
    Waits {
        cut: Vec<String>,
    },
    /// In words, without the tool's name in front.
    Plain(String),
}

fn plain(words: impl Into<String>) -> Trouble {
    Trouble::Plain(words.into())
}

/// The tool did something it had asked about and got no answer to.
pub(super) fn before_you_answered() -> Trouble {
    plain("It did something before you answered. Look at what it did before you start it again")
}

/// How a prompt ended.
#[derive(Debug)]
pub(super) struct Ended {
    pub reason: String,
}

/// How an agent answers its tool's questions.
#[derive(Clone)]
pub(super) enum Answers {
    /// The owner lets the tool do its work, as with the other tools. Each question is answered
    /// with yes, for that one time.
    Yes,
    Ask(std::sync::Arc<dyn OwnerDesk>),
    /// Nobody gave it anything to do, as in a check or a sign-in, so the answer is no.
    No,
}

/// What a tool offers in its session: models, levels and modes, in either of the two forms the
/// tools use.
#[derive(Debug, Default, Clone)]
pub(super) struct Offers {
    options: Vec<Value>,
    models: Value,
    modes: Value,
}

/// A choice of a value, and how it is made.
struct Choice {
    values: Vec<(String, String, Option<String>)>,
    now: Option<String>,
    /// The option to set, or none: then the tool has a message of its own for it.
    option: Option<String>,
}

impl Offers {
    fn take(&mut self, answer: &Value) {
        if let Some(options) = answer["configOptions"].as_array() {
            self.options = options.clone();
        }
        for (key, kept) in [("models", &mut self.models), ("modes", &mut self.modes)] {
            if answer[key].is_object() {
                *kept = answer[key].clone();
            }
        }
    }

    fn option(&self, category: &str) -> Option<Choice> {
        let option = self.options.iter().find(|option| {
            option["type"] == "select"
                && (option["category"] == category
                    || (option["category"].is_null() && option["id"] == category))
        })?;
        let mut values = Vec::new();
        for value in option["options"].as_array()? {
            // Either the values, or groups of them.
            match value["options"].as_array() {
                Some(group) => values.extend(group.iter().filter_map(named)),
                None => values.extend(named(value)),
            }
        }
        Some(Choice {
            values,
            now: option["currentValue"].as_str().map(str::to_owned),
            option: option["id"].as_str().map(str::to_owned),
        })
    }

    fn older(list: &Value, id: &str, now: &Value) -> Option<Choice> {
        let values: Vec<_> = list
            .as_array()?
            .iter()
            .filter_map(|value| {
                let id = value[id].as_str()?.to_owned();
                let name = value["name"].as_str().unwrap_or(&id).to_owned();
                Some((id, name, value["description"].as_str().map(str::to_owned)))
            })
            .collect();
        Some(Choice {
            values,
            now: now.as_str().map(str::to_owned),
            option: None,
        })
    }

    fn model(&self) -> Option<Choice> {
        self.option("model").or_else(|| {
            Self::older(
                &self.models["availableModels"],
                "modelId",
                &self.models["currentModelId"],
            )
        })
    }

    /// The tool said which mode it is in now.
    fn is_in_mode(&mut self, mode: &str) {
        for option in &mut self.options {
            if option["category"] == "mode"
                || (option["category"].is_null() && option["id"] == "mode")
            {
                option["currentValue"] = json!(mode);
            }
        }
        if self.modes.is_object() {
            self.modes["currentModeId"] = json!(mode);
        }
    }

    fn mode(&self) -> Option<Choice> {
        self.option("mode").or_else(|| {
            Self::older(
                &self.modes["availableModes"],
                "id",
                &self.modes["currentModeId"],
            )
        })
    }

    fn level(&self) -> Option<Choice> {
        self.option("thought_level")
    }

    fn levels(&self) -> Vec<EffortLevel> {
        let offered: Vec<_> = self
            .level()
            .map(|choice| choice.values)
            .unwrap_or_default()
            .iter()
            .filter_map(|(value, _, _)| EffortLevel::from_name(value))
            .collect();
        EffortLevel::ALL
            .into_iter()
            .filter(|level| offered.contains(level))
            .collect()
    }

    /// The models it offers. The levels are those of the model that is set now: the standard has
    /// no list for each model.
    pub fn catalog(&self) -> Vec<ModelOption> {
        let Some(choice) = self.model() else {
            return Vec::new();
        };
        let levels = self.levels();
        choice
            .values
            .into_iter()
            .filter(|(id, _, _)| !id.trim().is_empty() && id.len() <= 200)
            .take(500)
            .map(|(id, name, description)| ModelOption {
                is_default: choice.now.as_deref() == Some(&id),
                effort_levels: levels.clone(),
                label: name,
                description: description.map(|text| crate::summary::one_line(&text)),
                id,
                resolved_id: None,
                context_window: None,
                default_effort: None,
                effort_model_ids: Default::default(),
                secondary: false,
                subscription_note: None,
                source: zerohead_core::CatalogModelSource::Discovered,
            })
            .collect()
    }
}

/// Gives the call an ID that no call of another session has.
fn in_session(update: &mut Value, helper: Option<&str>) {
    if let Some(helper) = helper
        && let Some(id) = update.get_mut("toolCallId")
        && let Some(own) = id.as_str()
    {
        *id = format!("{}:{helper}:{own}", helper.len()).into();
    }
}

fn named(value: &Value) -> Option<(String, String, Option<String>)> {
    let id = value["value"].as_str()?.to_owned();
    let name = value["name"].as_str().unwrap_or(&id).to_owned();
    Some((id, name, value["description"].as_str().map(str::to_owned)))
}

/// Which call it is. The same ID in the session of a helper is another one.
#[derive(Debug, Clone, PartialEq, Eq)]
struct CallId {
    helper: bool,
    id: String,
}

impl CallId {
    fn of(update: &Value, helper: bool) -> Option<Self> {
        let id = update["toolCallId"].as_str()?.to_owned();
        Some(Self { helper, id })
    }
}

/// A question the owner is asked now.
struct Open {
    task: Id,
    stop: AbortHandle,
    /// Ends when nobody waits for the answer any more.
    gone: oneshot::Receiver<()>,
    /// The request of the tool, which gets one answer.
    id: Value,
    call: Option<CallId>,
    replies: Replies,
    /// Exactly what he reads.
    ask: ToolAsk,
    changed: u8,
}

pub(super) struct Session {
    pub label: String,
    known: Tool,
    link: Link,
    /// `None`: nobody hears what happens, as in a check.
    events: Option<Sender<RunEvent>>,
    secrets: Vec<String>,
    folder: String,
    pub stream: Stream,
    /// What the tool's helpers do, each in a session of its own. Nothing of it is told. It is here
    /// because a helper asks too.
    helpers: Stream,
    answers: Answers,
    asked: JoinSet<(DeskAnswer, ToolAsk)>,
    open: Vec<Open>,
    /// How many the tool took back or changed.
    taken_back: usize,
    /// A yes that is on its way to the tool.
    unheard: Option<ToolAsk>,
    /// What the owner allowed and what is not over yet, with its line.
    allowed: Vec<(CallId, String)>,
    /// A question waited too long, so the run ends once nothing he allowed goes on, or at this time.
    leaves: Option<Instant>,
    /// Questions that came after that, each with its line. They get no answer.
    too_late: Vec<(Value, Option<CallId>, String)>,
    /// What had no answer when the run was stopped. The tool may still say that it did it.
    unanswered: Vec<(CallId, String)>,
    /// What it did without an answer, each in one line.
    pub did: Vec<String>,
    /// The time at which it leaves at the latest.
    pub leaves_by: Option<Instant>,
    /// The agent asks first, so the tool has to stay in a mode in which it does.
    must_ask: bool,
    /// An answer that came in while something else was looked at.
    early: Option<(u64, Result<Value, Fault>)>,
    session: Option<String>,
    pub abilities: ToolAbilities,
    capabilities: Value,
    /// What the tool calls itself, and its version.
    pub name: Option<String>,
    pub version: Option<String>,
    pub offers: Offers,
    /// The prompt that is going.
    prompt: Option<u64>,
    stopping: bool,
}

impl Session {
    pub fn new(
        kind: AcpTool,
        name: Option<&str>,
        link: Link,
        events: Option<Sender<RunEvent>>,
        secrets: Vec<String>,
        folder: &Path,
        answers: Answers,
    ) -> Self {
        let known = tool(kind);
        let stream =
            || Stream::new(kind.label(), secrets.clone()).with_titles_as_names(known.title_is_name);
        let mut helpers = stream();
        helpers.begin(true);
        Self {
            label: name.unwrap_or(kind.label()).to_owned(),
            stream: stream(),
            helpers,
            known,
            link,
            events,
            folder: folder.to_string_lossy().into_owned(),
            secrets,
            answers,
            asked: JoinSet::new(),
            open: Vec::new(),
            taken_back: 0,
            unheard: None,
            allowed: Vec::new(),
            leaves: None,
            too_late: Vec::new(),
            unanswered: Vec::new(),
            did: Vec::new(),
            leaves_by: None,
            must_ask: false,
            early: None,
            session: None,
            abilities: ToolAbilities::default(),
            capabilities: Value::Null,
            name: None,
            version: None,
            offers: Offers::default(),
            prompt: None,
            stopping: false,
        }
    }

    /// The tools zerohead gives this run (`given`). Only these are used without a question.
    pub fn is_given(&mut self, tools: Given) {
        self.stream.is_given(tools.clone());
        self.helpers.is_given(tools);
    }

    pub async fn tell(&self, events: Vec<RunEvent>) {
        let Some(sender) = &self.events else { return };
        for mut event in events {
            redact_event(&mut event, &self.secrets);
            let _ = sender.send(event).await;
        }
    }

    /// Sends one request and works through what comes until its answer is there.
    async fn call(
        &mut self,
        method: &str,
        params: Value,
        limit: Option<Duration>,
    ) -> Result<Result<Value, Fault>, Trouble> {
        let id = self.link.request(method, params);
        self.answer_to(id, limit).await
    }

    async fn answer_to(
        &mut self,
        id: u64,
        limit: Option<Duration>,
    ) -> Result<Result<Value, Fault>, Trouble> {
        let deadline = limit.map(|limit| Instant::now() + limit);
        let mut flush_at: Option<Instant> = None;
        loop {
            if self.early.as_ref().is_some_and(|(of, _)| *of == id)
                && let Some((_, result)) = self.early.take()
            {
                return Ok(result);
            }
            if !self.stream.has_piece() {
                flush_at = None;
            } else if flush_at.is_none() {
                flush_at = Some(Instant::now() + PAUSE);
            }
            let leaves = self.leaves;
            tokio::select! {
                message = self.link.incoming.recv() => match message {
                    None => return Err(plain("It ended before it was done")),
                    Some(Incoming::Answer { id: of, result }) if of == id => return Ok(result),
                    Some(message) => self.hear(message).await?,
                },
                Some(done) = self.asked.join_next_with_id(), if !self.asked.is_empty() => {
                    self.answered(done).await?;
                }
                () = tokio::time::sleep_until(flush_at.unwrap_or_else(Instant::now)), if flush_at.is_some() => {
                    let events = self.stream.pause();
                    self.tell(events).await;
                }
                () = tokio::time::sleep_until(leaves.unwrap_or_else(Instant::now)), if leaves.is_some() => {
                    let cut = self.allowed.drain(..).map(|(_, line)| line).collect();
                    return Err(Trouble::Waits { cut });
                }
                () = tokio::time::sleep_until(deadline.unwrap_or_else(Instant::now)), if deadline.is_some() => {
                    return Err(plain(format!(
                        "It did not answer within {} seconds",
                        limit.unwrap_or_default().as_secs()
                    )));
                }
            }
        }
    }

    async fn hear(&mut self, message: Incoming) -> Result<(), Trouble> {
        match message {
            Incoming::Note { method, mut params } if method == "session/update" => {
                let helper = self.helper_of(&params);
                let update = params.get_mut("update").map(Value::take);
                let mut update = update.unwrap_or_default();
                in_session(&mut update, helper.as_deref());
                self.update(&update, helper.is_some()).await?;
            }
            Incoming::Request { id, method, params } => {
                if method == "session/request_permission" {
                    self.question(id, &params).await?;
                } else {
                    self.link.refuse(&id, &method);
                }
            }
            Incoming::TooLong => {
                return Err(plain("It sent something that is too long to read"));
            }
            Incoming::Answer { id, result } => self.early = Some((id, result)),
            Incoming::Note { .. } => {}
        }
        if self.link.is_full() {
            return Err(plain(
                "It asked for more and more and read no answer, so it was stopped",
            ));
        }
        if self.stream.is_too_much() || self.helpers.is_too_much() {
            return Err(plain(
                "It began more and more and ended nothing, so it was stopped",
            ));
        }
        Ok(())
    }

    /// The session of a helper of the tool, when this comes from one.
    fn helper_of(&self, params: &Value) -> Option<String> {
        let own = self.session.as_deref()?;
        let of = params["sessionId"].as_str().unwrap_or_default();
        (of != own).then(|| of.to_owned())
    }

    fn stream_of(&self, call: &CallId) -> &Stream {
        if call.helper {
            &self.helpers
        } else {
            &self.stream
        }
    }

    async fn update(&mut self, update: &Value, helper: bool) -> Result<(), Trouble> {
        let kind = update["sessionUpdate"].as_str().unwrap_or_default();
        if helper {
            // What a helper does is not what the agent says.
            self.helpers.update(update);
        } else {
            match kind {
                "config_option_update" => self.offers.take(update),
                "current_mode_update" => {
                    if let Some(mode) = update["currentModeId"].as_str() {
                        self.offers.is_in_mode(mode);
                    }
                }
                _ => {}
            }
            self.still_asks()?;
            let events = self.stream.update(update);
            self.tell(events).await;
        }
        let of =
            CallId::of(update, helper).filter(|_| matches!(kind, "tool_call" | "tool_call_update"));
        let Some(of) = of else { return Ok(()) };
        match update["status"].as_str() {
            Some("completed") => {
                if let Some(line) = self.without_answer(&of) {
                    if self.did.len() < QUESTIONS && !self.did.contains(&line) {
                        self.did.push(line);
                    }
                    if !self.stopping {
                        return Err(before_you_answered());
                    }
                }
                self.is_over(&of)
            }
            // It is over, so there is nothing left to allow.
            Some("failed" | "cancelled") => {
                for open in self.about(&of) {
                    open.stop.abort();
                    self.reply(&open.id, None);
                    self.took_one_back()?;
                }
                // What it does under the same ID after this is something else.
                let given_up =
                    |(_, call, _): &mut (_, Option<CallId>, _)| *call == Some(of.clone());
                let given_up: Vec<_> = self.too_late.extract_if(.., given_up).collect();
                for (id, _, _) in given_up {
                    self.reply(&id, None);
                }
                self.unanswered.retain(|(call, _)| *call != of);
                self.is_over(&of)
            }
            _ => self.ask_again(&of).await,
        }
    }

    /// The line of the question about this call, when it got no answer.
    fn without_answer(&mut self, of: &CallId) -> Option<String> {
        let open = self.open.iter().map(|open| (&open.call, &open.ask.title));
        let too_late = self.too_late.iter().map(|(_, call, line)| (call, line));
        let found = open
            .chain(too_late)
            .find(|(call, _)| call.as_ref() == Some(of))
            .map(|(_, line)| line.clone());
        found.or_else(|| {
            let at = self.unanswered.iter().position(|(call, _)| call == of)?;
            Some(self.unanswered.remove(at).1)
        })
    }

    /// Something that he may have allowed is over.
    fn is_over(&mut self, call: &CallId) -> Result<(), Trouble> {
        self.allowed.retain(|(of, _)| of != call);
        self.leave_when_free()
    }

    fn leave_when_free(&self) -> Result<(), Trouble> {
        if self.leaves.is_some() && self.allowed.is_empty() {
            return Err(Trouble::Waits { cut: Vec::new() });
        }
        Ok(())
    }

    /// The tool took a question back, or changed it.
    fn took_one_back(&mut self) -> Result<(), Trouble> {
        self.taken_back += 1;
        if self.taken_back > TAKEN_BACK {
            return Err(plain(format!(
                "It took back or changed more than {TAKEN_BACK} of its questions to you, so it \
                 was stopped"
            )));
        }
        Ok(())
    }

    /// The questions about this call. They are not open any more.
    fn about(&mut self, call: &CallId) -> Vec<Open> {
        self.open
            .extract_if(.., |open| open.call.as_ref() == Some(call))
            .collect()
    }

    /// The tool said something new about what it wants to do. A question that reads in another way
    /// now is taken back and asked anew: an answer is only for what the owner has read.
    async fn ask_again(&mut self, of: &CallId) -> Result<(), Trouble> {
        if self.leaves.is_some() {
            // Nobody waits for an answer here any more.
            return Ok(());
        }
        for open in self.about(of) {
            let now = match self.stream_of(of).call(&of.id) {
                Some(call) => self.words(call, &open.replies),
                None => Err("It did not say what it wants to do.".to_owned()),
            };
            if now.as_ref() == Ok(&open.ask) {
                self.open.push(open);
                continue;
            }
            open.stop.abort();
            // Gone for the owner before the next one is there.
            let _ = open.gone.await;
            if let Err(trouble) = self.took_one_back() {
                self.reply(&open.id, None);
                return Err(trouble);
            }
            let asked = match now {
                Ok(_) if open.changed >= CHANGES => {
                    Err("It keeps changing what it wants to do.".to_owned())
                }
                Ok(ask) => self.ask_owner(
                    open.id.clone(),
                    open.call,
                    open.replies.clone(),
                    ask,
                    Some((open.ask.digest, open.changed + 1)),
                ),
                Err(why) => Err(why),
            };
            if let Err(why) = asked {
                self.say_no(&open.id, &open.replies, &why).await;
            }
        }
        Ok(())
    }

    fn words(&self, call: &super::stream::Call, replies: &Replies) -> Result<ToolAsk, String> {
        let (_, yes) = replies.yes.as_ref().map_err(Clone::clone)?;
        ask::ask_about(
            call,
            &self.folder,
            yes,
            &self.known,
            &self.label,
            &self.secrets,
        )
    }

    /// What it wants to do, in one line.
    fn line_of(&self, call: &super::stream::Call, replies: &Replies) -> String {
        self.words(call, replies)
            .map_or_else(|_| "something it did not name".to_owned(), |ask| ask.title)
    }

    async fn question(&mut self, id: Value, params: &Value) -> Result<(), Trouble> {
        let replies = ask::replies(&params["options"], &self.secrets);
        if matches!(self.answers, Answers::No) {
            self.reply(&id, replies.no);
            return Ok(());
        }
        let mut told = params["toolCall"].clone();
        if !told.is_object() {
            let why = "It did not say what it wants to do.";
            if self.stopping {
                self.reply(&id, None);
            } else {
                self.say_no(&id, &replies, why).await;
            }
            return Ok(());
        }
        let helper = self.helper_of(params);
        in_session(&mut told, helper.as_deref());
        let of = CallId::of(&told, helper.is_some());
        let stream = if helper.is_some() {
            &mut self.helpers
        } else {
            &mut self.stream
        };
        let about = stream.question(&told);
        self.tell(about.events).await;
        if self.stopping {
            self.reply(&id, None);
            if let (Answers::Ask(_), false, Some(of)) = (&self.answers, about.ours, of)
                && self.unanswered.len() < QUESTIONS
            {
                let line = self.line_of(&about.call, &replies);
                self.unanswered.push((of, line));
            }
            return Ok(());
        }
        // It may have said something new about what an earlier question is about.
        if let Some(of) = &of {
            self.ask_again(of).await?;
        }
        // zerohead's own tools have their own rules at `/mcp`.
        if matches!(self.answers, Answers::Yes) || about.ours {
            match &replies.yes {
                Ok((yes, _)) => self.reply(&id, Some(yes.clone())),
                Err(why) => self.say_no(&id, &replies, why).await,
            }
            return Ok(());
        }
        if self.leaves.is_some() {
            // The run is about to end. A no now could stop what he allowed.
            let line = self.line_of(&about.call, &replies);
            self.too_late.push((id, of, line));
            if self.too_late.len() >= QUESTIONS {
                self.leaves = Some(Instant::now());
            }
            return Ok(());
        }
        let asked = self
            .words(&about.call, &replies)
            .and_then(|ask| self.ask_owner(id.clone(), of, replies.clone(), ask, None));
        if let Err(why) = asked {
            self.say_no(&id, &replies, &why).await;
        }
        Ok(())
    }

    /// `before`: the digest of the question this one stands for, and how often it changed so far.
    fn ask_owner(
        &mut self,
        id: Value,
        call: Option<CallId>,
        replies: Replies,
        ask: ToolAsk,
        before: Option<(String, u8)>,
    ) -> Result<(), String> {
        let Answers::Ask(desk) = &self.answers else {
            return Err("There is no way to ask you here.".to_owned());
        };
        if self.open.len() >= QUESTIONS {
            return Err("Too many of its questions wait already.".to_owned());
        }
        let (instead_of, changed) = before.unzip();
        let (desk, about) = (
            desk.clone(),
            ToolAsk {
                instead_of,
                ..ask.clone()
            },
        );
        let (here, gone) = oneshot::channel::<()>();
        let stop = self.asked.spawn(async move {
            // Dropped after everything the question holds.
            let _here = here;
            (desk.ask(about.clone()).await, about)
        });
        self.open.push(Open {
            task: stop.id(),
            stop,
            gone,
            id,
            call,
            replies,
            ask,
            changed: changed.unwrap_or_default(),
        });
        Ok(())
    }

    async fn answered(
        &mut self,
        done: Result<(Id, (DeskAnswer, ToolAsk)), JoinError>,
    ) -> Result<(), Trouble> {
        let (task, answer) = match done {
            Ok((task, (answer, ask))) => {
                if answer == DeskAnswer::Yes {
                    self.unheard = Some(ask);
                }
                (task, answer)
            }
            Err(error) if error.is_cancelled() => return Ok(()),
            Err(error) => {
                let why = "zerohead could not ask you.".to_owned();
                (error.id(), DeskAnswer::CannotAsk(why))
            }
        };
        if answer == DeskAnswer::Yes {
            // What it said meanwhile comes first. It may want to do something else by now.
            while self.early.is_none()
                && let Ok(message) = self.link.incoming.try_recv()
            {
                self.hear(message).await?;
            }
        }
        let at = self.open.iter().position(|open| open.task == task);
        let Some(at) = at.filter(|_| self.leaves.is_none()) else {
            // It asks something else by now, or the run is about to end.
            self.give_back().await;
            return Ok(());
        };
        if answer == DeskAnswer::Later {
            // Nobody would hear the answers to the others.
            for open in &self.open {
                open.stop.abort();
            }
            self.leaves = Some(self.leaves_by.unwrap_or_else(Instant::now));
            return self.leave_when_free();
        }
        let open = self.open.remove(at);
        match answer {
            DeskAnswer::Yes => {
                let yes = open.replies.yes.ok().map(|(yes, _)| yes);
                self.reply(&open.id, yes);
                self.unheard = None;
                if let Some(call) = open.call {
                    self.allowed.push((call, open.ask.title));
                }
            }
            DeskAnswer::CannotAsk(why) => self.say_no(&open.id, &open.replies, &why).await,
            _ => self.reply(&open.id, open.replies.no),
        }
        Ok(())
    }

    /// The tool never heard of this yes, so it is not used up.
    async fn give_back(&mut self) {
        if let Some(ask) = self.unheard.take()
            && let Answers::Ask(desk) = &self.answers
        {
            desk.give_back(&ask).await;
        }
    }

    /// A no nobody gave but zerohead, so the run says why.
    async fn say_no(&self, id: &Value, replies: &Replies, why: &str) {
        let line = format!("zerohead said no for you. {why}");
        self.tell(vec![RunEvent::Stderr { line }]).await;
        self.reply(id, replies.no.clone());
    }

    fn reply(&self, id: &Value, option: Option<String>) {
        let outcome = match option {
            Some(option) => json!({"outcome": "selected", "optionId": option}),
            // Without the right answer to pick, the question is taken back. That is a no.
            None => json!({"outcome": "cancelled"}),
        };
        self.link.answer(id, json!({"outcome": outcome}));
    }

    /// An agent that asks first goes on only in a mode in which its tool asks.
    fn still_asks(&self) -> Result<(), Trouble> {
        if !self.must_ask {
            return Ok(());
        }
        let now = self.offers.mode().and_then(|choice| choice.now);
        if now.is_some_and(|now| self.known.ask_modes.contains(&now.as_str())) {
            return Ok(());
        }
        Err(plain(
            "It left the setting in which it asks you first, so it was stopped. Look at what it \
             did before you start it again",
        ))
    }

    fn fault(&self, fault: &Fault) -> Trouble {
        if fault.code == NOT_SIGNED_IN {
            return Trouble::NotSignedIn;
        }
        let words = scrub_secrets(&crate::redact::redact(&fault.message, &self.secrets));
        plain(format!("It said: {}", crate::summary::one_line(&words)))
    }

    /// Who are you, and what can you do.
    pub async fn hello(&mut self) -> Result<(), Trouble> {
        let params = json!({
            "protocolVersion": VERSION,
            "clientInfo": {
                "name": "zerohead",
                "title": "zerohead",
                "version": zerohead_core::version(),
            },
            "clientCapabilities": {
                "fs": {"readTextFile": false, "writeTextFile": false},
                "terminal": false,
                // Mistral Vibe gives the address of its sign-in page only to who says this.
                "_meta": {"browser-auth-delegated": true},
            },
        });
        let answer = match self.call("initialize", params, Some(HELLO)).await? {
            Ok(answer) => answer,
            Err(fault) => return Err(self.fault(&fault)),
        };
        match answer["protocolVersion"].as_u64() {
            Some(VERSION) => {}
            Some(newer) if newer > VERSION => return Err(plain("It needs a newer zerohead")),
            Some(_) => return Err(plain("zerohead needs a newer version of it")),
            None => return Err(plain("It did not answer as an AI tool does")),
        }
        let can = &answer["agentCapabilities"];
        let sessions = &can["sessionCapabilities"];
        self.abilities = ToolAbilities {
            pictures: can["promptCapabilities"]["image"] == true,
            goes_on: can["loadSession"] == true || !sessions["resume"].is_null(),
            tools_by_address: can["mcpCapabilities"]["http"] == true,
            instructions_apart: !sessions["systemPrompt"].is_null(),
            sign_in_ways: answer["authMethods"]
                .as_array()
                .map(Vec::as_slice)
                .unwrap_or_default()
                .iter()
                .filter_map(|way| way["name"].as_str().or_else(|| way["id"].as_str()))
                .map(crate::summary::one_line)
                .take(10)
                .collect(),
        };
        self.capabilities = answer.clone();
        let info = &answer["agentInfo"];
        let word = |key: &str| {
            info[key]
                .as_str()
                .map(crate::summary::one_line)
                .filter(|word| !word.is_empty())
        };
        self.name = word("title").or_else(|| word("name"));
        self.version = word("version");
        Ok(())
    }

    /// Whether it offers this way to sign in.
    pub fn has_way(&self, id: &str) -> bool {
        self.capabilities["authMethods"]
            .as_array()
            .is_some_and(|ways| ways.iter().any(|way| way["id"] == id))
    }

    /// Takes up a sign-in of before, where the tool wants to hear that. Opens nothing.
    async fn sign_in_again(
        &mut self,
        is_set: &(dyn Fn(&str) -> bool + Sync),
    ) -> Result<(), Trouble> {
        let way = self
            .known
            .quiet_sign_in
            .iter()
            .find(|(id, needs)| self.has_way(id) && needs.is_none_or(is_set));
        let Some((way, _)) = way else { return Ok(()) };
        let params = json!({"methodId": way, "_meta": {"headless": true}});
        match self.call("authenticate", params, Some(OPEN)).await? {
            Ok(_) => Ok(()),
            Err(_) => Err(Trouble::NotSignedIn),
        }
    }

    /// A way to sign in, until it is over. The answer can hold an address to open.
    pub async fn authenticate(&mut self, params: Value) -> Result<Value, Trouble> {
        match self.call("authenticate", params, None).await? {
            Ok(answer) => Ok(answer),
            Err(fault) => Err(self.fault(&fault)),
        }
    }

    /// Starts a session, or goes on with one of before where the tool can. Returns whether it is a
    /// new one.
    pub async fn open(
        &mut self,
        mcp: Option<&McpEndpoint>,
        bridge: Option<Value>,
        instructions: Option<&str>,
        before: Option<&str>,
        is_set: &(dyn Fn(&str) -> bool + Sync),
    ) -> Result<bool, Trouble> {
        self.sign_in_again(is_set).await?;
        let mut params = json!({"cwd": self.folder, "mcpServers": []});
        if let Some(mcp) = mcp {
            let name = given::server_name(mcp);
            self.stream.is_served_as(&name);
            self.helpers.is_served_as(&name);
            let server = if self.abilities.tools_by_address {
                Some(json!({
                    "type": "http",
                    "name": name,
                    "url": mcp.url,
                    "headers": [{
                        "name": "Authorization",
                        "value": format!("Bearer {}", mcp.token),
                    }],
                }))
            } else {
                bridge
            };
            params["mcpServers"] = Value::Array(server.into_iter().collect());
        }
        if let Some(instructions) = instructions {
            params["systemPrompt"] = json!({
                "mode": "append",
                "content": [{"type": "text", "text": instructions}],
            });
        }
        if let Some(before) = before {
            let resume =
                !self.capabilities["agentCapabilities"]["sessionCapabilities"]["resume"].is_null();
            let method = if resume {
                "session/resume"
            } else {
                "session/load"
            };
            if self.abilities.goes_on {
                let mut params = params.clone();
                params["sessionId"] = json!(before);
                self.session = Some(before.to_owned());
                // One it no longer has is no trouble: the prompt carries the history.
                match self.call(method, params, Some(OPEN)).await? {
                    Ok(answer) => {
                        self.offers.take(&answer);
                        return Ok(false);
                    }
                    Err(fault) if fault.code == NOT_SIGNED_IN => return Err(self.fault(&fault)),
                    Err(_) => self.session = None,
                }
                // Nothing the failed one said counts.
                self.stream = self.stream.again();
            }
        }
        match self.call("session/new", params, Some(OPEN)).await? {
            Ok(answer) => {
                let id = answer["sessionId"].as_str().filter(|id| !id.is_empty());
                let Some(id) = id else {
                    return Err(plain("It gave no session"));
                };
                self.session = Some(id.to_owned());
                self.offers.take(&answer);
                Ok(true)
            }
            Err(fault) => Err(self.fault(&fault)),
        }
    }

    pub fn session_id(&self) -> Option<&str> {
        self.session.as_deref()
    }

    async fn set(
        &mut self,
        choice: Choice,
        method: &str,
        key: &str,
        value: &str,
    ) -> Result<(), Trouble> {
        let mut params = Map::new();
        params.insert("sessionId".into(), json!(self.session));
        let method = match &choice.option {
            Some(option) => {
                params.insert("configId".into(), json!(option));
                params.insert("value".into(), json!(value));
                "session/set_config_option"
            }
            None => {
                params.insert(key.into(), json!(value));
                method
            }
        };
        match self.call(method, Value::Object(params), Some(SET)).await? {
            Ok(answer) => {
                self.offers.take(&answer);
                Ok(())
            }
            Err(fault) => Err(self.fault(&fault)),
        }
    }

    /// The model and the level of the agent. One the tool does not offer ends the run: it never
    /// goes on with another one in silence.
    pub async fn choose(
        &mut self,
        model: Option<&str>,
        effort: Option<EffortLevel>,
    ) -> Result<(), Trouble> {
        if let Some(model) = model {
            let choice = self.offers.model();
            match choice {
                Some(choice) if choice.values.iter().any(|(id, _, _)| id == model) => {
                    if choice.now.as_deref() != Some(model) {
                        self.set(choice, "session/set_model", "modelId", model)
                            .await?;
                    }
                }
                _ => {
                    return Err(plain(format!(
                        "It does not offer the model {model} now. Choose another one for this agent"
                    )));
                }
            }
        }
        if let Some(effort) = effort {
            let level = self.offers.level().and_then(|choice| {
                let value = choice
                    .values
                    .iter()
                    .find(|(value, _, _)| EffortLevel::from_name(value) == Some(effort))
                    .map(|(value, _, _)| value.clone())?;
                Some((choice, value))
            });
            match level {
                Some((choice, value)) if choice.now.as_deref() != Some(&value) => {
                    self.set(choice, "", "", &value).await?;
                }
                Some(_) => {}
                None => {
                    return Err(plain(format!(
                        "It does not offer the thinking level \"{}\" for this model. Choose another \
                         one for this agent",
                        zerohead_core::enum_str(&effort)
                    )));
                }
            }
        }
        Ok(())
    }

    /// Puts the tool into the mode in which it asks. The last thing before the prompt: another model
    /// can bring another mode with it. It is set also when the tool says that it is there already,
    /// and what the tool says afterwards counts. One whose docs name such a mode and that does not
    /// offer it now is not started: it might ask nothing.
    pub async fn ask_first(&mut self) -> Result<(), Trouble> {
        if self.known.ask_modes.is_empty() {
            return Ok(());
        }
        let found = self.offers.mode().and_then(|choice| {
            let mode = self
                .known
                .ask_modes
                .iter()
                .find(|mode| choice.values.iter().any(|(id, _, _)| id == *mode))?;
            Some((choice, *mode))
        });
        let Some((choice, mode)) = found else {
            return Err(plain(
                "It has no setting any more that makes it ask you first, so it was not started. \
                 Let it work without asking, or choose another tool for this agent",
            ));
        };
        // Forgotten first, so that only what it says from here on counts.
        let says_nothing = choice.option.is_none();
        self.offers.is_in_mode("");
        self.set(choice, "session/set_mode", "modeId", mode).await?;
        let now = self.offers.mode().and_then(|choice| choice.now);
        // The older form answers with nothing but that it was done.
        if says_nothing && now.is_none_or(|now| now.is_empty()) {
            self.offers.is_in_mode(mode);
        }
        self.must_ask = true;
        self.still_asks().map_err(|_| {
            plain(
                "It did not go into the setting in which it asks you first, so it was not started",
            )
        })
    }

    /// Sends the prompt and stays until the tool is done with it.
    pub async fn prompt(&mut self, text: &str, new: bool) -> Result<Ended, Trouble> {
        self.stream.begin(new);
        let params = json!({
            "sessionId": self.session,
            "prompt": [{"type": "text", "text": text}],
        });
        let id = self.link.request("session/prompt", params);
        self.prompt = Some(id);
        let answer = self.answer_to(id, None).await;
        let events = self.stream.rest();
        self.tell(events).await;
        if answer.is_ok() && self.leaves.is_some() {
            // It ended while the run waited for what he allowed, which is over with it.
            self.prompt = None;
            return Err(Trouble::Waits { cut: Vec::new() });
        }
        match answer? {
            Ok(answer) => {
                self.prompt = None;
                self.stream.take_tokens(&answer["usage"]);
                if !self.open.is_empty() {
                    return Err(plain(
                        "It ended without waiting for your answer. Look at what it did before \
                         you start it again",
                    ));
                }
                Ok(Ended {
                    reason: answer["stopReason"].as_str().unwrap_or_default().to_owned(),
                })
            }
            Err(fault) => {
                self.prompt = None;
                Err(self.fault(&fault))
            }
        }
    }

    /// Asks the tool to stop, takes every open question back, and gives it this long to end by
    /// itself. What it still reports counts, also that it did something without an answer.
    pub async fn stop(&mut self, grace: Duration) {
        self.stopping = true;
        self.leaves = None;
        self.allowed.clear();
        self.give_back().await;
        self.asked.abort_all();
        while let Some(done) = self.asked.join_next().await {
            if let Ok((DeskAnswer::Yes, ask)) = done {
                self.unheard = Some(ask);
                self.give_back().await;
            }
        }
        if let Some(session) = &self.session {
            self.link
                .notify("session/cancel", json!({"sessionId": session}));
        }
        let open = std::mem::take(&mut self.open).into_iter();
        let open = open.map(|open| (open.id, open.call, open.ask.title));
        for (id, call, line) in open.chain(std::mem::take(&mut self.too_late)) {
            self.reply(&id, None);
            self.unanswered.extend(call.map(|call| (call, line)));
        }
        self.must_ask = false;
        if let Some(prompt) = self.prompt.take() {
            let _ = tokio::time::timeout(grace, self.answer_to(prompt, None)).await;
        }
        let events = self.stream.rest();
        self.tell(events).await;
    }

    /// Closes the tool's input, which ends most of them, and hears what they still say until they
    /// have closed their output.
    pub async fn leave(&mut self, grace: Duration) {
        // It said that it is done, so there is nothing left to ask about.
        self.stopping = true;
        self.must_ask = false;
        self.link.close();
        let last = async {
            while let Some(message) = self.link.incoming.recv().await {
                if self.hear(message).await.is_err() {
                    break;
                }
            }
        };
        let _ = tokio::time::timeout(grace, last).await;
        let events = self.stream.rest();
        self.tell(events).await;
    }
}
