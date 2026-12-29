//! One session with a tool: the handshake, what the tool offers, the prompt, its questions and the
//! end.

use std::path::Path;
use std::time::Duration;

use serde_json::{Map, Value, json};
use tokio::sync::mpsc::Sender;
use tokio::task::JoinSet;
use tokio::time::Instant;
use zerohead_core::{AcpTool, EffortLevel, ModelOption, ToolAbilities};

use super::ask::{self, DeskAnswer, OwnerDesk};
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

/// Why the work with a tool ended early.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) enum Trouble {
    NotSignedIn,
    /// The owner is asked, and the run ends until he has answered.
    Waits,
    /// In words, without the tool's name in front.
    Plain(String),
}

fn plain(words: impl Into<String>) -> Trouble {
    Trouble::Plain(words.into())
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

fn named(value: &Value) -> Option<(String, String, Option<String>)> {
    let id = value["value"].as_str()?.to_owned();
    let name = value["name"].as_str().unwrap_or(&id).to_owned();
    Some((id, name, value["description"].as_str().map(str::to_owned)))
}

/// A question the owner is asked now.
struct Asked {
    id: Value,
    options: Value,
    answer: DeskAnswer,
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
    answers: Answers,
    asked: JoinSet<Asked>,
    /// The questions that wait for an answer, so that a stop can answer them.
    open: Vec<Value>,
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
        Self {
            label: name.unwrap_or(kind.label()).to_owned(),
            known: tool(kind),
            link,
            events,
            secrets,
            folder: folder.to_string_lossy().into_owned(),
            stream: Stream::new(kind.label()),
            answers,
            asked: JoinSet::new(),
            open: Vec::new(),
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
            if !self.stream.has_piece() {
                flush_at = None;
            } else if flush_at.is_none() {
                flush_at = Some(Instant::now() + PAUSE);
            }
            tokio::select! {
                message = self.link.incoming.recv() => match message {
                    None => return Err(plain("It ended before it was done")),
                    Some(Incoming::Answer { id: of, result }) if of == id => return Ok(result),
                    Some(message) => self.hear(message).await?,
                },
                Some(done) = self.asked.join_next(), if !self.asked.is_empty() => {
                    if let Ok(done) = done {
                        self.answered(done).await?;
                    }
                }
                () = tokio::time::sleep_until(flush_at.unwrap_or_else(Instant::now)), if flush_at.is_some() => {
                    let events = self.stream.pause();
                    self.tell(events).await;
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
            Incoming::Note { method, params } if method == "session/update" => {
                // What a helper of the tool does is not what the agent says.
                let ours = self.session.is_none()
                    || params["sessionId"].as_str() == self.session.as_deref();
                if ours {
                    let update = &params["update"];
                    if update["sessionUpdate"] == "config_option_update" {
                        self.offers.take(update);
                    }
                    let events = self.stream.update(update);
                    self.tell(events).await;
                }
            }
            Incoming::Request { id, method, params } => {
                if method == "session/request_permission" {
                    self.question(id, &params).await;
                } else {
                    self.link.refuse(&id, &method);
                }
            }
            Incoming::TooLong => {
                return Err(plain("It sent something that is too long to read"));
            }
            Incoming::Note { .. } | Incoming::Answer { .. } => {}
        }
        Ok(())
    }

    async fn question(&mut self, id: Value, params: &Value) {
        let options = params["options"].clone();
        let mut call = self.stream.call(&params["toolCall"]);
        // The action starts with its question, so it is in the log before the answer.
        let mut seen = params["toolCall"].clone();
        seen["sessionUpdate"] = json!("tool_call_update");
        let events = self.stream.update(&seen);
        self.tell(events).await;
        if self.stopping {
            self.reply(&id, None);
            return;
        }
        if let Some((server, _)) = &call.server
            && server == super::stream::SERVER
            && !call.is_ours()
        {
            call.server = None;
        }
        let desk = match &self.answers {
            Answers::Yes => return self.decide(&id, &options, DeskAnswer::Yes).await,
            // zerohead's own tools have their own rules at `/mcp`.
            Answers::Ask(_) if call.is_ours() => {
                return self.decide(&id, &options, DeskAnswer::Yes).await;
            }
            Answers::Ask(desk) => desk.clone(),
        };
        if ask::option(&options, "allow_once").is_none() {
            let why = "It offers no answer for this one time.".to_owned();
            return self.decide(&id, &options, DeskAnswer::CannotAsk(why)).await;
        }
        match ask::ask_about(&call, &self.folder, &self.secrets) {
            Err(why) => self.decide(&id, &options, DeskAnswer::CannotAsk(why)).await,
            Ok(about) => {
                self.open.push(id.clone());
                self.asked.spawn(async move {
                    let answer = desk.ask(about).await;
                    Asked {
                        id,
                        options,
                        answer,
                    }
                });
            }
        }
    }

    async fn answered(&mut self, asked: Asked) -> Result<(), Trouble> {
        if asked.answer == DeskAnswer::Later {
            return Err(Trouble::Waits);
        }
        self.open.retain(|id| *id != asked.id);
        self.decide(&asked.id, &asked.options, asked.answer).await;
        Ok(())
    }

    async fn decide(&mut self, id: &Value, options: &Value, answer: DeskAnswer) {
        let wanted = match &answer {
            DeskAnswer::Yes => "allow_once",
            _ => "reject_once",
        };
        if let DeskAnswer::CannotAsk(why) = &answer {
            self.tell(vec![RunEvent::Stderr {
                line: format!("zerohead said no for you. {why}"),
            }])
            .await;
        }
        // Without the right answer to pick, the question is taken back. That is a no.
        self.reply(id, ask::option(options, wanted));
    }

    fn reply(&self, id: &Value, option: Option<String>) {
        let outcome = match option {
            Some(option) => json!({"outcome": "selected", "optionId": option}),
            None => json!({"outcome": "cancelled"}),
        };
        self.link.answer(id, json!({"outcome": outcome}));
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
            let server = if self.abilities.tools_by_address {
                Some(json!({
                    "type": "http",
                    "name": super::stream::SERVER,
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
                self.stream = Stream::new(self.stream.label());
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
        if choice.now.as_deref() == Some(value) {
            return Ok(());
        }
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
                    self.set(choice, "session/set_model", "modelId", model)
                        .await?;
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
                Some((choice, value)) => self.set(choice, "", "", &value).await?,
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

    /// Puts the tool into the mode in which it asks. One whose docs name such a mode and that does
    /// not offer it now is not started: it might ask nothing.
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
        match found {
            Some((choice, mode)) => self.set(choice, "session/set_mode", "modeId", mode).await,
            None => Err(plain(
                "It has no setting any more that makes it ask you first, so it was not started. \
                 Let it work without asking, or choose another tool for this agent",
            )),
        }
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
        let events = self.stream.pause();
        self.tell(events).await;
        match answer? {
            Ok(answer) => {
                self.prompt = None;
                self.stream.take_tokens(&answer["usage"]);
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
    /// itself. What it still reports counts.
    pub async fn stop(&mut self, grace: Duration) {
        self.stopping = true;
        self.asked.abort_all();
        while self.asked.join_next().await.is_some() {}
        if let Some(session) = &self.session {
            self.link
                .notify("session/cancel", json!({"sessionId": session}));
        }
        for id in std::mem::take(&mut self.open) {
            self.reply(&id, None);
        }
        if let Some(prompt) = self.prompt.take() {
            let _ = tokio::time::timeout(grace, self.answer_to(prompt, None)).await;
        }
        let events = self.stream.pause();
        self.tell(events).await;
    }

    /// Closes the tool's input, which ends most of them, and hears what they still say until they
    /// have closed their output.
    pub async fn leave(&mut self, grace: Duration) {
        self.link.close();
        let last = async {
            while let Some(message) = self.link.incoming.recv().await {
                if self.hear(message).await.is_err() {
                    break;
                }
            }
        };
        let _ = tokio::time::timeout(grace, last).await;
        let events = self.stream.pause();
        self.tell(events).await;
    }
}
