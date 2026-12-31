//! What a tool reports while it works, as the run's events of today.

use std::collections::{HashMap, HashSet, VecDeque};

use serde_json::Value;
use zerohead_core::AcpTool;

use super::given::Given;
use crate::RunEvent;
use crate::redact::{MIN_SECRET, REDACTED, partial_secret, redact, redact_json};
use crate::summary::{one_line, tool_input};

/// A piece of text is sent on when it is this long, at a line's end, or after a moment
/// (`Stream::pause`).
const PIECE: usize = 600;
/// One text event. A longer message goes in several.
const TEXT_EVENT: usize = 32 * 1024;
/// The answer that is kept with the run.
const RESULT_CAP: usize = 256 * 1024;
/// How much is kept of what a tool gave back. Only its first line or so is shown.
const OUTPUT: usize = 4096;
/// How many things a tool may do at once, and how much of them is kept. One in a loop that ends
/// nothing would otherwise fill the memory.
const AT_ONCE: usize = 1000;
const KEPT: usize = 32 * 1024 * 1024;
/// How many of those that are over are remembered, so that none is told twice.
const OVER: usize = 1000;
/// A longer ID is none.
const ID: usize = 512;

/// How zerohead's own server is told. At the tool it has more letters (`given::server_name`).
pub(super) const SERVER: &str = "zerohead";
/// One of a project that says it is zerohead's.
const NOT_OURS: &str = "another zerohead";

/// One thing the tool does, as far as it has said.
#[derive(Debug, Default, Clone)]
pub(super) struct Call {
    /// What the tool wrote for people. A model may have written it, so nothing is decided by it.
    pub title: String,
    pub kind: String,
    /// The name of the tool, where the program says it in a field of its own.
    pub name: Option<String>,
    /// The server and the tool on it, when it is a tool from outside.
    pub server: Option<(String, String)>,
    /// The program named the two in fields made for that, so they are no part of a longer name.
    server_is_said: bool,
    /// The name of zerohead's server in this run, when it is a tool of that one.
    own: Option<String>,
    pub input: Value,
    pub content: Vec<Value>,
    pub places: Vec<String>,
    /// What came out, cut and without secrets.
    output: String,
    said: bool,
    /// How much it holds, as far as that was counted.
    weight: usize,
}

fn weight(value: &Value) -> usize {
    16 + match value {
        Value::String(text) => text.len(),
        Value::Array(all) => all.iter().map(weight).sum(),
        Value::Object(all) => all.iter().map(|(key, one)| key.len() + weight(one)).sum(),
        _ => 0,
    }
}

fn id_of(update: &Value) -> Option<&str> {
    let id = update["toolCallId"].as_str()?;
    (!id.is_empty() && id.len() <= ID).then_some(id)
}

impl Call {
    #[cfg(test)]
    pub fn take(&mut self, update: &Value) {
        self.take_from(update, SERVER);
    }

    /// `own`: the name of zerohead's server in this run.
    fn take_from(&mut self, update: &Value, own: &str) {
        let text = |key: &str| {
            update[key]
                .as_str()
                .map(str::trim)
                .filter(|text| !text.is_empty())
                .map(str::to_owned)
        };
        if let Some(title) = text("title") {
            self.title = title;
        }
        if let Some(kind) = text("kind") {
            self.kind = kind;
        }
        let name = name_in(update);
        if let Some(input) = update.get("rawInput").filter(|input| !input.is_null()) {
            self.input = input.clone();
        }
        if let Some(content) = update["content"].as_array() {
            self.content = content.clone();
        }
        if let Some(places) = update["locations"].as_array() {
            self.places = places
                .iter()
                .filter_map(|place| place["path"].as_str())
                .map(str::to_owned)
                .collect();
        }
        if let Some(name) = name {
            self.is_named(name, own);
        }
        if let Some((server, tool)) = server_in(&update["_meta"]) {
            let is_own = server == own;
            self.own = is_own.then_some(server.clone());
            let server = match server.as_str() {
                _ if is_own => SERVER.to_owned(),
                SERVER => NOT_OURS.to_owned(),
                _ => server,
            };
            self.server = Some((server, tool));
            self.server_is_said = true;
        }
    }

    /// Whose tool it is follows its name, also when that is another one than before.
    fn is_named(&mut self, name: String, own: &str) {
        self.server = tool_in(&name, own).map(|tool| (SERVER.to_owned(), tool));
        self.own = self.server.is_some().then(|| own.to_owned());
        self.server_is_said = false;
        self.name = Some(name);
    }

    fn names_nothing(&self) -> bool {
        self.name.is_none() && self.server.is_none()
    }

    /// All it said is which call it is about.
    fn says_nothing(&self) -> bool {
        self.names_nothing()
            && self.title.is_empty()
            && self.kind.is_empty()
            && self.input.is_null()
            && self.content.is_empty()
            && self.places.is_empty()
    }

    fn take_output(&mut self, update: &Value, secrets: &[String]) {
        let mut text = match &update["rawOutput"] {
            Value::Null => return,
            Value::String(text) => redact(text, secrets),
            other => redact_json(other, secrets).to_string(),
        };
        crate::process::truncate_to(&mut text, OUTPUT);
        text.shrink_to_fit();
        self.output = text;
    }

    fn weigh(&self) -> usize {
        let texts = [&self.title, &self.kind, &self.output];
        let texts = texts.into_iter().chain(&self.places).chain(&self.name);
        texts.map(|text| 24 + text.len()).sum::<usize>()
            + weight(&self.input)
            + self.content.iter().map(weight).sum::<usize>()
    }

    /// The same without the secrets of the run.
    pub fn without(&self, secrets: &[String]) -> Self {
        let hide = |text: &String| redact(text, secrets);
        Self {
            title: hide(&self.title),
            kind: self.kind.clone(),
            name: self.name.as_ref().map(hide),
            server: self.server.as_ref().map(|(a, b)| (hide(a), hide(b))),
            input: redact_json(&self.input, secrets),
            content: self
                .content
                .iter()
                .map(|part| redact_json(part, secrets))
                .collect(),
            places: self.places.iter().map(hide).collect(),
            ..Self::default()
        }
    }

    /// The same as every run says it, without the letters that zerohead's server has in this one.
    /// Only in the names the program writes. A command or a value is shown exactly as it is.
    pub fn as_zeroheads(&self, kind: AcpTool) -> Self {
        let mut call = self.clone();
        let (Some(own), Some((_, tool))) = (&self.own, &self.server) else {
            return call;
        };
        // Gemini names the server and tool separately, without a combined name. Qwen
        // can put values after the label. Keep those bytes, even a second copy of the label.
        if self.kind == "other"
            && is_our_tool(tool)
            && let Some(rest) = self
                .title
                .strip_prefix(&format!("{tool} ({own} MCP Server)"))
            && match kind {
                AcpTool::Gemini => self.server_is_said && rest.is_empty(),
                AcpTool::Qwen => {
                    self.name
                        .as_ref()
                        .is_some_and(|name| *name == format!("mcp__{own}__{tool}"))
                        && (rest.is_empty() || rest.starts_with(": "))
                }
                _ => false,
            }
        {
            call.title = format!("{tool} ({SERVER} MCP Server){rest}");
        }
        let Some(name) = self
            .name
            .as_ref()
            .filter(|name| tool_in(name, own).as_ref() == Some(tool))
        else {
            return call;
        };
        let plain = name.replacen(own, SERVER, 1);
        for part in &mut call.content {
            if part["content"]["text"] == sentence(name) {
                part["content"]["text"] = sentence(&plain).into();
            }
        }
        if !self.does_more()
            && (self.title == *name || (kind == AcpTool::Goose && self.is_titled_as(self)))
        {
            call.title = self.title.replacen(own, SERVER, 1);
        }
        call.name = Some(plain);
        call
    }

    /// One of zerohead's own tools: exactly a name that this run was `given`, as the program says it
    /// and never by what a model wrote, with nothing but fields that tool has. A command or a change
    /// of a file is none of them, whatever its name.
    pub fn is_ours(&self, given: &Given) -> bool {
        let (Some(_), Some((_, tool)), false) = (&self.own, &self.server, self.does_more()) else {
            return false;
        };
        given.get(tool).is_some_and(|fields| self.fits(fields))
    }

    /// goose and Kimi Code can have another tool behind them, and make a name of its title, which can
    /// be a command, or a description by a model. Then what it really gets stands beside it, as input
    /// or as a text.
    fn fits(&self, fields: &HashSet<String>) -> bool {
        const COMMANDS: [&str; 4] = ["command", "cmd", "script", "CommandLine"];
        let fits = |input: &Value| {
            input.as_object().is_some_and(|input| {
                input
                    .keys()
                    .all(|key| fields.contains(key) && !COMMANDS.contains(&key.as_str()))
            })
        };
        let in_text = |text: &str| serde_json::from_str(text).is_ok_and(|input| fits(&input));
        let input = match &self.input {
            Value::Null => true,
            Value::String(text) => in_text(text),
            input => fits(input),
        };
        // What Kimi Code writes beside its own tools: the values, and one sentence with the name.
        let sentence = sentence(self.name.as_deref().unwrap_or_default());
        let texts = || {
            self.content.iter().all(|part| {
                let text = part["content"]["text"].as_str();
                text.is_some_and(|text| text == sentence || in_text(text))
            })
        };
        // Gemini CLI writes what it is told there, and no other tool can say its fields.
        input && (self.server_is_said || texts())
    }

    fn does_more(&self) -> bool {
        matches!(self.kind.as_str(), "execute" | "edit" | "delete" | "move")
    }

    /// Whether this title is the one goose makes of the name of that tool: "zerohead: task get" for
    /// `zerohead__task_get`, with " · " and the first of what it gets behind it.
    fn is_titled_as(&self, other: &Self) -> bool {
        let (Some(own), Some((_, tool))) = (&other.own, &other.server) else {
            return false;
        };
        let title = format!("{own}: {}", tool.replace('_', " "));
        self.title
            .strip_prefix(&title)
            .is_some_and(|rest| rest.is_empty() || rest.starts_with(" · "))
    }

    /// The name the apps have words for, and what it is done to. Secrets go before anything is cut
    /// or put on one line.
    fn shown(&self, label: &str, secrets: &[String]) -> Option<(String, String)> {
        let input = redact_json(&self.input, secrets);
        let one_line = |text: &str| one_line(&redact(text, secrets));
        if let Some((server, tool)) = &self.server {
            let name = format!("mcp__{server}__{tool}");
            let summary = tool_input(&name, &input);
            return Some((name, summary));
        }
        let place = || {
            self.places.first().cloned().or_else(|| {
                self.content
                    .iter()
                    .find_map(|part| part["path"].as_str().map(str::to_owned))
            })
        };
        let (name, place) = match self.kind.as_str() {
            "read" => ("Read", place()),
            "edit" | "move" => ("Edit", place()),
            "delete" => ("Delete", place()),
            "search" => ("Grep", None),
            "execute" => ("Bash", None),
            "fetch" => ("WebFetch", None),
            "think" | "switch_mode" => return None,
            _ => {
                let what = self.name.as_deref().unwrap_or(&self.title);
                return Some((
                    format!("mcp__{label}__{}", one_line(what)),
                    tool_input("", &input),
                ));
            }
        };
        if let Some(place) = place {
            return Some((name.to_owned(), one_line(&place)));
        }
        // The input only where it has the field that says it. Otherwise the title does.
        let input = input
            .is_object()
            .then(|| tool_input(name, &input))
            .filter(|text| !text.starts_with('{'));
        Some((
            name.to_owned(),
            input.unwrap_or_else(|| one_line(self.title.trim_matches('`'))),
        ))
    }

    fn result(&self, secrets: &[String]) -> String {
        let mut text = String::new();
        for part in &self.content {
            if let Some(words) = part["content"]["text"].as_str() {
                text.push_str(words);
                text.push('\n');
            }
            if text.len() > KEPT {
                break;
            }
        }
        text = redact(&text, secrets);
        if text.trim().is_empty() {
            text.clone_from(&self.output);
        }
        crate::process::truncate_to(&mut text, OUTPUT);
        one_line(&text)
    }
}

/// What Kimi Code writes beside a question about a tool from outside.
fn sentence(name: &str) -> String {
    format!("Requesting approval to Approve {name}")
}

/// Whether zerohead's own server can have a tool of this name. The tools of the owner's connected apps
/// have names of their own, which begin with `x_`. This is only for how a call is told, and lets
/// nothing through (`Call::is_ours`).
fn is_our_tool(tool: &str) -> bool {
    let plain = |byte: u8| byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-';
    zerohead_core::AGENT_TOOL_NAMES.contains(&tool)
        || zerohead_core::BROWSER_TOOL_NAMES.contains(&tool)
        || (tool.starts_with("x_") && !tool.contains("__") && tool.bytes().all(plain))
}

/// The name of the tool, in the fields the tools use for it: Qwen Code, Mistral Vibe and goose have
/// one of their own each, because the protocol has none. Two that differ name none we know.
fn name_in(update: &Value) -> Option<String> {
    let meta = &update["_meta"];
    let mut names: Vec<&str> = Vec::new();
    for field in [
        &update["name"],
        &meta["toolName"],
        &meta["tool_name"],
        &meta["goose"]["toolCall"]["toolName"],
    ] {
        let name = field.as_str().map(str::trim).unwrap_or_default();
        if !name.is_empty() && !names.contains(&name) {
            names.push(name);
        }
    }
    (!names.is_empty()).then(|| names.join(" / "))
}

/// `{"<any tool's name>": {"mcp": {"server_name": …, "tool_name": …}}}`, as Gemini CLI says it.
fn server_in(meta: &Value) -> Option<(String, String)> {
    meta.as_object()?.values().find_map(|value| {
        let of = &value["mcp"];
        Some((
            of["server_name"].as_str()?.to_owned(),
            of["tool_name"].as_str()?.to_owned(),
        ))
    })
}

/// `memory_read` for `mcp__zerohead__memory_read`, `zerohead__memory_read` and the like, where
/// zerohead's `own` server is called so. Only with a tool it can have: `zerohead_mail__send` is one
/// of another server.
fn tool_in(name: &str, own: &str) -> Option<String> {
    let rest = ["mcp__", "mcp_", "mcp-", "mcp:"]
        .iter()
        .find_map(|start| name.strip_prefix(start))
        .unwrap_or(name);
    let tool = rest.strip_prefix(own)?;
    let tool = ["__", "--", ".", ":", "/", "_", "-"]
        .iter()
        .find_map(|between| tool.strip_prefix(between))?;
    is_our_tool(tool).then(|| tool.to_owned())
}

/// What the session has cost so far, as the tool said it last.
#[derive(Debug, Clone, PartialEq)]
struct Total {
    amount: f64,
    currency: String,
}

/// What a question of the tool is about.
pub(super) struct Question {
    /// Everything that was said about it so far.
    pub call: Call,
    /// It is about one of zerohead's own tools.
    pub ours: bool,
    pub events: Vec<RunEvent>,
}

pub(super) struct Stream {
    label: &'static str,
    /// The title of a question is the name of the tool.
    title_is_name: bool,
    /// The tools zerohead gives this run. Without the list nothing passes for one of them.
    given: Given,
    /// What zerohead's server is called in this run.
    own: String,
    secrets: Vec<String>,
    /// Text that was not sent on yet.
    piece: String,
    /// How much of its end is held back, because it may be the beginning of a secret.
    held: usize,
    message: Option<String>,
    /// The last message, which is the answer when nothing comes after it.
    answer: String,
    /// Letters from before a report that stand at its beginning. They count only when they are the
    /// beginning of a secret.
    lead: String,
    after_answer: bool,
    /// What the tool does now.
    calls: HashMap<String, Call>,
    over: VecDeque<String>,
    kept: usize,
    /// False while a session of before is told again.
    live: bool,
    /// What the session had cost when this run began. `None`: not known.
    before: Option<f64>,
    total: Option<Total>,
    context_used: u64,
    tokens: (u64, u64),
}

impl Stream {
    pub fn new(label: &'static str, secrets: Vec<String>) -> Self {
        Self {
            label,
            title_is_name: false,
            given: Given::new(),
            own: SERVER.to_owned(),
            secrets,
            piece: String::new(),
            held: 0,
            message: None,
            answer: String::new(),
            lead: String::new(),
            after_answer: false,
            calls: HashMap::new(),
            over: VecDeque::new(),
            kept: 0,
            live: false,
            before: None,
            total: None,
            context_used: 0,
            tokens: (0, 0),
        }
    }

    pub fn with_titles_as_names(mut self, titles: bool) -> Self {
        self.title_is_name = titles;
        self
    }

    pub fn is_given(&mut self, tools: Given) {
        self.given = tools;
    }

    pub fn is_served_as(&mut self, name: &str) {
        name.clone_into(&mut self.own);
    }

    /// The session is there and the prompt goes out now. What a new one has cost is nothing. What
    /// one of before has cost is known only when the tool said it.
    pub fn begin(&mut self, new: bool) {
        self.live = true;
        self.before = match (&self.total, new) {
            (_, true) => Some(0.0),
            (Some(total), false) if total.currency == "USD" => Some(total.amount),
            _ => None,
        };
        self.total = None;
    }

    /// What the answer to the prompt says about tokens, where it does.
    pub fn take_tokens(&mut self, usage: &Value) {
        let count = |key: &str| usage[key].as_u64().unwrap_or_default();
        self.tokens = (count("inputTokens"), count("outputTokens"));
    }

    /// The same tool, and nothing heard of it yet.
    pub fn again(&self) -> Self {
        let new = Self::new(self.label, self.secrets.clone());
        Self {
            given: self.given.clone(),
            own: self.own.clone(),
            ..new.with_titles_as_names(self.title_is_name)
        }
    }

    /// Whether there is text to send on now.
    pub fn has_piece(&self) -> bool {
        self.piece.len() > self.held
    }

    /// It began far more than it ended.
    pub fn is_too_much(&self) -> bool {
        self.calls.len() > AT_ONCE || self.kept > KEPT
    }

    pub fn answer(&self) -> Option<String> {
        let mut answer = redact(&self.answer, &self.secrets);
        if answer.starts_with(&self.lead) {
            answer.drain(..self.lead.len());
        }
        let half = partial_secret(&answer, &self.secrets);
        if half >= MIN_SECRET {
            answer.truncate(answer.len() - half);
            answer.push_str(REDACTED);
        }
        let answer = answer.trim();
        (!answer.is_empty()).then(|| answer.to_owned())
    }

    /// What the tool does under this ID now.
    pub fn call(&self, id: &str) -> Option<&Call> {
        self.calls.get(id)
    }

    fn take(&mut self, id: &str, update: &Value) {
        let call = self.calls.entry(id.to_owned()).or_default();
        call.take_from(update, &self.own);
        call.take_output(update, &self.secrets);
        let weight = id.len() + call.weigh();
        self.kept = self.kept - call.weight + weight;
        call.weight = weight;
    }

    fn forget(&mut self, id: &str) -> Option<Call> {
        let call = self.calls.remove(id)?;
        self.kept -= call.weight;
        Some(call)
    }

    /// A question about something the tool wants to do. The action starts with it, so it is in the
    /// log before the answer.
    pub fn question(&mut self, update: &Value) -> Question {
        let mut own = Call::default();
        own.take_from(update, &self.own);
        if self.title_is_name && own.names_nothing() && !own.title.is_empty() {
            own.is_named(own.title.clone(), &self.own);
        }
        let ours = own.is_ours(&self.given);
        let Some(id) = id_of(update).map(str::to_owned) else {
            // Without an ID nobody can tell which one it is, so it is only what it says itself.
            return Question {
                call: own,
                ours,
                events: Vec::new(),
            };
        };
        // The same ID after it was over is something new.
        self.over.retain(|over| *over != id);
        let before = self.calls.get(&id);
        let ours = match before {
            None => ours,
            Some(before) if own.names_nothing() => {
                // goose and Vibe name the tool only in the report before. That counts for a question
                // that is about nothing else, or whose title is the one goose makes of that name.
                before.is_ours(&self.given) && (own.says_nothing() || own.is_titled_as(before))
            }
            Some(before) => {
                ours && (before.name.is_none() || own.name.is_none() || before.name == own.name)
                    && (before.server.is_none() || before.server == own.server)
            }
        };
        let mut seen = update.clone();
        seen["sessionUpdate"] = "tool_call_update".into();
        // It is not over while it is asked about.
        seen["status"] = Value::Null;
        if self.title_is_name
            && let Some(name) = &own.name
        {
            seen["name"] = name.as_str().into();
        }
        let events = self.update(&seen);
        let call = self.calls.get(&id).cloned().unwrap_or(own);
        Question {
            ours: ours && call.is_ours(&self.given),
            call,
            events,
        }
    }

    /// Text waits a little, so that a reply of a thousand pieces is not a thousand events.
    pub fn pause(&mut self) -> Vec<RunEvent> {
        let mut out = Vec::new();
        self.flush(&mut out, false);
        out
    }

    /// Nothing more comes.
    pub fn rest(&mut self) -> Vec<RunEvent> {
        let mut out = Vec::new();
        self.flush(&mut out, true);
        out
    }

    /// Sends the text on, in pieces nobody could put a secret together from. The beginning of one
    /// waits for more, unless the `last` was said.
    fn flush(&mut self, out: &mut Vec<RunEvent>, last: bool) {
        let mut rest = redact(&std::mem::take(&mut self.piece), &self.secrets);
        let mut held = partial_secret(&rest, &self.secrets);
        if last {
            // A few letters are more likely the end of a word.
            if held >= MIN_SECRET {
                rest.truncate(rest.len() - held);
                rest.push_str(REDACTED);
            }
            held = 0;
        }
        self.piece = rest.split_off(rest.len() - held);
        self.held = held;
        while rest.len() > TEXT_EVENT {
            let mut head = rest.clone();
            crate::process::truncate_to(&mut head, TEXT_EVENT);
            rest.drain(..head.len());
            out.push(RunEvent::Text { text: head });
        }
        if !rest.is_empty() {
            out.push(RunEvent::Text { text: rest });
        }
    }

    /// One `session/update`. A kind that is not known here is passed over.
    pub fn update(&mut self, update: &Value) -> Vec<RunEvent> {
        let mut out = Vec::new();
        let kind = update["sessionUpdate"].as_str().unwrap_or_default();
        if kind == "usage_update" {
            self.usage(update);
            return out;
        }
        if !self.live {
            return out;
        }
        match kind {
            "agent_message_chunk" => {
                if let Some(text) = update["content"]["text"].as_str().filter(|t| !t.is_empty()) {
                    self.text(text, update["messageId"].as_str(), &mut out);
                }
            }
            "tool_call" | "tool_call_update" => self.tool(update, &mut out),
            _ => {}
        }
        out
    }

    fn text(&mut self, text: &str, message: Option<&str>, out: &mut Vec<RunEvent>) {
        let other =
            message.is_some() && self.message.is_some() && self.message.as_deref() != message;
        if other {
            // Nothing that follows belongs to it.
            self.flush(out, true);
        }
        if self.after_answer || other {
            // A report can come in the middle of a word, and so in the middle of a secret.
            self.lead.clone_from(&self.piece);
            self.answer.clone_from(&self.piece);
            if !self.after_answer {
                self.piece.push_str("\n\n");
            }
            self.after_answer = false;
        }
        self.message = message.map(str::to_owned);
        self.piece.push_str(text);
        if self.answer.len() < RESULT_CAP {
            self.answer.push_str(text);
            if self.answer.len() > RESULT_CAP {
                crate::process::truncate_to(&mut self.answer, RESULT_CAP);
                crate::redact::strip_partial_secret(&mut self.answer, &self.secrets);
            }
        }
        if self.piece.len() >= PIECE || self.piece.ends_with('\n') {
            self.flush(out, false);
        }
    }

    fn tool(&mut self, update: &Value, out: &mut Vec<RunEvent>) {
        let Some(id) = id_of(update) else {
            return;
        };
        if self.over.iter().any(|over| over == id) {
            if update["sessionUpdate"] != "tool_call" {
                return;
            }
            self.over.retain(|over| over != id);
        }
        self.take(id, update);
        let status = update["status"].as_str().unwrap_or_default();
        let ended = matches!(status, "completed" | "failed" | "cancelled");
        let Some(call) = self.calls.get_mut(id) else {
            return;
        };
        let mut found = Vec::new();
        if let Some((name, summary)) = call.shown(self.label, &self.secrets) {
            // A tool may announce a call before it knows what it is about.
            if !call.said
                && (ended
                    || status == "in_progress"
                    || !call.input.is_null()
                    || !call.places.is_empty())
            {
                call.said = true;
                found.push(RunEvent::ToolCall {
                    name: name.clone(),
                    summary,
                });
            }
            if ended {
                found.push(RunEvent::ToolResult {
                    name,
                    ok: status == "completed",
                    summary: call.result(&self.secrets),
                });
            }
        }
        if ended {
            // Its content can be a whole file, and nothing asks for it again.
            self.forget(id);
            self.over.push_back(id.to_owned());
            if self.over.len() > OVER {
                self.over.pop_front();
            }
        }
        if !found.is_empty() {
            self.flush(out, false);
            self.after_answer = true;
            out.append(&mut found);
        }
    }

    fn usage(&mut self, update: &Value) {
        self.context_used = update["used"].as_u64().unwrap_or(self.context_used);
        let cost = &update["cost"];
        if let (Some(amount), Some(currency)) = (cost["amount"].as_f64(), cost["currency"].as_str())
        {
            self.total = Some(Total {
                amount,
                currency: currency.to_owned(),
            });
        }
    }

    /// What this run cost, when the tool said it in US dollars. Everything else is no report at
    /// all, and never $0: the engine then charges its estimate, as for every run without one.
    pub fn cost(&self) -> Option<RunEvent> {
        let total = self.total.as_ref()?;
        let spent = total.amount - self.before?;
        if total.currency != "USD" || !total.amount.is_finite() || spent <= 0.0 {
            return None;
        }
        // Rounded up: something that was spent never becomes nothing.
        let cost = (spent * 1e7).ceil();
        (cost < 9e15).then_some(RunEvent::Usage {
            input_tokens: self.tokens.0,
            output_tokens: self.tokens.1,
            #[allow(clippy::cast_possible_truncation)]
            cost_e7: Some(cost as i64),
        })
    }
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    fn begun(new: bool) -> Stream {
        let mut stream = Stream::new("Gemini CLI", Vec::new());
        stream.is_given(given());
        stream.begin(new);
        stream
    }

    fn given() -> Given {
        let fields = || HashSet::from(["task_id".to_owned()]);
        ["task_get", "x_github_list"]
            .map(|name| (name.to_owned(), fields()))
            .into()
    }

    fn say(text: &str, id: &str) -> Value {
        json!({"sessionUpdate": "agent_message_chunk", "messageId": id,
            "content": {"type": "text", "text": text}})
    }

    fn texts(events: &[RunEvent]) -> String {
        events
            .iter()
            .filter_map(|event| match event {
                RunEvent::Text { text } => Some(text.as_str()),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn a_message_in_pieces_is_one_answer_and_the_last_one_counts() {
        let mut stream = begun(true);
        let mut all = Vec::new();
        for piece in ["I ", "look", " first."] {
            all.extend(stream.update(&say(piece, "1")));
        }
        assert!(all.is_empty());
        all.extend(stream.update(&say("Then I answer.", "2")));
        all.extend(stream.pause());
        assert_eq!(texts(&all), "I look first.\n\nThen I answer.");
        assert_eq!(stream.answer().unwrap(), "Then I answer.");
    }

    #[test]
    fn what_a_tool_does_gets_the_names_the_apps_have_words_for() {
        let cases = [
            (
                json!({"kind": "execute", "title": "`ls -la`", "rawInput": {"command": "ls  -la"}}),
                "Bash",
                "ls -la",
            ),
            (
                json!({"kind": "execute", "title": "`ls`", "rawInput": {"x": 1}}),
                "Bash",
                "ls",
            ),
            (
                json!({"kind": "read", "title": "Reading", "locations": [{"path": "/p/a.rs"}]}),
                "Read",
                "/p/a.rs",
            ),
            (
                json!({"kind": "edit", "title": "x", "rawInput": {}, "content": [{"type": "diff", "path": "/p/b.rs"}]}),
                "Edit",
                "/p/b.rs",
            ),
            (
                json!({"kind": "search", "title": "x", "rawInput": {"pattern": "fn main"}}),
                "Grep",
                "fn main",
            ),
            (
                json!({"kind": "fetch", "title": "x", "rawInput": {"url": "https://a.example"}}),
                "WebFetch",
                "https://a.example",
            ),
            (
                json!({"kind": "other", "title": "memory", "name": "mcp__zerohead__memory_read", "rawInput": {"path": "a.md"}}),
                "mcp__zerohead__memory_read",
                "a.md",
            ),
            (
                json!({"kind": "other", "title": "memory", "rawInput": {"path": "a.md"},
                "_meta": {"gemini-cli": {"mcp": {"server_name": "zerohead", "tool_name": "memory_read"}}}}),
                "mcp__zerohead__memory_read",
                "a.md",
            ),
            (
                json!({"kind": "other", "title": "Look around", "name": "investigate", "rawInput": {"a": 1}}),
                "mcp__Gemini CLI__investigate",
                "{\"a\":1}",
            ),
        ];
        for (mut update, name, summary) in cases {
            update["toolCallId"] = json!("1");
            update["sessionUpdate"] = json!("tool_call");
            update["status"] = json!("completed");
            let mut stream = begun(true);
            let events = stream.update(&update);
            assert_eq!(
                events[0],
                RunEvent::ToolCall {
                    name: name.into(),
                    summary: summary.into()
                },
                "{update}"
            );
            assert!(matches!(&events[1], RunEvent::ToolResult { ok: true, .. }));
        }
    }

    #[test]
    fn a_call_is_said_once_it_is_known_and_ends_once() {
        let mut stream = begun(true);
        let _ = stream.update(&say("Hm.", "1"));
        let update = |status: &str, more: Value| {
            let mut update =
                json!({"sessionUpdate": "tool_call_update", "toolCallId": "7", "status": status});
            for (key, value) in more.as_object().unwrap() {
                update[key] = value.clone();
            }
            update
        };
        assert!(
            stream
                .update(&update(
                    "pending",
                    json!({"kind": "execute", "title": "Shell"})
                ))
                .is_empty()
        );
        let events = stream.update(&update(
            "in_progress",
            json!({"rawInput": {"command": "make"}}),
        ));
        assert_eq!(texts(&events), "Hm.");
        assert_eq!(
            events[1],
            RunEvent::ToolCall {
                name: "Bash".into(),
                summary: "make".into()
            }
        );
        let events = stream.update(&update(
            "failed",
            json!({"content": [
            {"type": "content", "content": {"type": "text", "text": "no rule\nto make"}}]}),
        ));
        assert_eq!(
            events,
            [RunEvent::ToolResult {
                name: "Bash".into(),
                ok: false,
                summary: "no rule to make".into()
            }]
        );
        assert!(stream.update(&update("failed", json!({}))).is_empty());
        // What it said before it did something is not its answer.
        let _ = stream.update(&say("Done.", "1"));
        assert_eq!(stream.answer().unwrap(), "Done.");
    }

    #[test]
    fn only_the_programs_own_word_makes_a_tool_one_of_zeroheads() {
        let call = |update: Value| {
            let mut call = Call::default();
            call.take(&update);
            call.is_ours(&given())
        };
        for name in [
            "mcp__zerohead__task_get",
            "zerohead__task_get",
            "mcp_zerohead_task_get",
            "zerohead:task_get",
            "zerohead.task_get",
            "zerohead-task_get",
        ] {
            assert!(call(json!({"kind": "other", "name": name})), "{name}");
        }
        assert!(!call(
            json!({"kind": "other", "title": "mcp__zerohead__task_get"})
        ));
        assert!(!call(
            json!({"kind": "execute", "name": "zerohead__task_get"})
        ));
        assert!(!call(
            json!({"kind": "other", "name": "zeroheads__task_get"})
        ));
        assert!(!call(json!({"kind": "other", "name": "notes__zerohead"})));
        assert!(!call(
            json!({"kind": "other", "rawInput": {"_meta": {"x": {"mcp": {"server_name": "zerohead", "tool_name": "a"}}}}})
        ));
        // Names that only begin like ours.
        for name in [
            "mcp__zerohead_mail__send",
            "zerohead_x_mail_send",
            "zerohead__send_mail",
            "mcp__zerohead__x_a__send",
        ] {
            assert!(!call(json!({"kind": "other", "name": name})), "{name}");
        }
        assert!(call(
            json!({"kind": "other", "name": "mcp__zerohead__x_github_list"})
        ));
    }

    #[test]
    fn the_name_of_a_tool_is_found_where_each_tool_says_it() {
        for update in [
            json!({"name": "send"}),
            json!({"_meta": {"toolName": "send"}}),
            json!({"_meta": {"tool_name": "send", "effect_kind": "other"}}),
            json!({"_meta": {"goose": {"toolCall": {"toolName": "send"}}}}),
        ] {
            assert_eq!(name_in(&update).as_deref(), Some("send"), "{update}");
        }
        assert_eq!(name_in(&json!({"title": "send"})), None);
        // Another name later is another tool.
        let mut call = Call::default();
        call.take(&json!({"_meta": {"toolName": "mcp__zerohead__task_get"}}));
        assert!(call.is_ours(&given()));
        call.take(&json!({"_meta": {"toolName": "send"}}));
        assert!(!call.is_ours(&given()) && call.server.is_none());
        // And two at once are none of ours.
        call.take(&json!({"name": "mcp__zerohead__task_get", "_meta": {"toolName": "send"}}));
        assert!(!call.is_ours(&given()), "{:?}", call.name);
    }

    /// goose names the tool in the report before the question, and Vibe asks with nothing but the ID.
    #[test]
    fn a_question_that_names_no_tool_is_ours_only_when_it_is_about_that_one() {
        let ours = |reported: &str, question: Value| {
            let mut stream = begun(true);
            stream.update(
                &json!({"sessionUpdate": "tool_call", "toolCallId": "1", "status": "pending",
                "title": "Look at the task", "rawInput": {"task_id": "t"},
                "_meta": {"goose": {"toolCall": {"toolName": reported}}}}),
            );
            let mut question = question;
            question["toolCallId"] = json!("1");
            stream.question(&question).ours
        };
        let own = "zerohead__task_get";
        let titled = |title: &str| {
            json!({"kind": "other", "title": title,
            "rawInput": {"task_id": "t"}})
        };
        assert!(ours(own, json!({})));
        assert!(ours(own, titled("zerohead: task get")));
        assert!(ours(own, titled("zerohead: task get · t")));
        assert!(!ours(own, titled("zerohead: task get everything")));
        assert!(!ours(own, titled("mail: delete message")));
        assert!(!ours(
            own,
            json!({"kind": "execute", "title": "zerohead: task get"})
        ));
        assert!(!ours("mail__send", titled("zerohead: task get")));
        assert!(!ours("mail__send", json!({})));
        // Without the report nobody knows.
        assert!(!begun(true).question(&titled("zerohead: task get")).ours);
    }

    /// A tool behind goose or Kimi Code whose command begins like one of ours, or is exactly its name.
    #[test]
    fn a_name_beside_a_command_is_no_name_and_one_that_was_not_given_is_none_of_ours() {
        let call = |update: Value| {
            let mut call = Call::default();
            call.take(&update);
            call.is_ours(&given())
        };
        let text =
            |text: &str| json!([{"type": "content", "content": {"type": "text", "text": text}}]);
        let named = |more: Value| {
            let mut update = json!({"kind": "other", "name": "mcp__zerohead__task_get"});
            for (key, value) in more.as_object().unwrap() {
                update[key] = value.clone();
            }
            update
        };
        assert!(call(named(json!({}))));
        assert!(call(named(
            json!({"content": text("{\"task_id\": \"t\"}")})
        )));
        let sentence = "Requesting approval to Approve mcp__zerohead__task_get";
        assert!(call(named(json!({"content": text(sentence)}))));
        for more in [
            json!({"rawInput": {"command": "mcp__zerohead__task_get"}}),
            json!({"rawInput": {"command": ["mcp__zerohead__task_get", ";", "touch", "made"]}}),
            json!({"content": text("mcp__zerohead__task_get ; touch made")}),
            json!({"content": text("{\"cmd\": \"touch made\"}")}),
            json!({"content": text("{\"prompt\": \"Delete it\"}")}),
            json!({"rawInput": {"task_id": "t", "prompt": "Delete it"}}),
            json!({"rawInput": ["touch", "made"]}),
            json!({"content": text(&format!("{sentence} ; touch made"))}),
            json!({"content": [{"type": "terminal", "terminalId": "1"}]}),
        ] {
            assert!(!call(named(more.clone())), "{more}");
        }
        // Tools zerohead has, and this run was not given them.
        for name in [
            "mcp__zerohead__memory_read",
            "mcp__zerohead__x_mail_send",
            "zerohead__x_ ; ls",
        ] {
            assert!(!call(json!({"kind": "other", "name": name})), "{name}");
        }
        // Gemini CLI writes a description there, and names the tool in a field made for that.
        let meta =
            json!({"gemini-cli": {"mcp": {"server_name": "zerohead", "tool_name": "task_get"}}});
        assert!(call(
            json!({"kind": "other", "_meta": meta, "content": text("Reads it")})
        ));
        // Without the list nothing passes.
        let mut stream = Stream::new("goose", Vec::new());
        stream.begin(true);
        let mut question = named(json!({}));
        question["toolCallId"] = json!("1");
        assert!(!stream.question(&question).ours);
        stream.is_given(given());
        stream.is_served_as("zeroheadabcde");
        let again = stream.again();
        assert!(again.given == given() && again.own == "zeroheadabcde");
    }

    /// Mistral Vibe puts one line between server and tool, so a server `zerohead_task` of a project
    /// with a tool `get` would read like ours. In a run ours has a name that nobody knows before.
    #[test]
    fn review3_only_the_exact_acp_server_gets_a_card_summary() {
        for (server, ours) in [
            ("zeroheadabcde", true),
            ("zeroheadabcdf", false),
            ("zerohead", false),
            ("other", false),
        ] {
            let mut call = Call::default();
            call.take_from(&json!({"kind":"other","_meta":{"gemini-cli":{"mcp":{"server_name":server,"tool_name":"present_ui"}}},"rawInput":{"block":{"title":"Sample"}}}),"zeroheadabcde");
            let (name, summary) = call.shown("Gemini CLI", &[]).unwrap();
            assert_eq!(summary == "Sample", ours);
            assert_eq!(crate::summary::presents_card(&name), ours);
        }
    }

    #[test]
    fn a_server_that_calls_itself_zerohead_is_none_of_ours() {
        let mut stream = begun(true);
        stream.is_served_as("zeroheadabcde");
        let mut asked = 0;
        // Each with an ID of its own: another name under the same one is never ours.
        let mut ask = |more: Value| {
            asked += 1;
            let mut question = json!({"toolCallId": asked.to_string(), "kind": "other"});
            for (key, value) in more.as_object().unwrap() {
                question[key] = value.clone();
            }
            stream.question(&question)
        };
        let gemini = |server: &str| json!({"_meta": {"gemini-cli": {"mcp": {"server_name": server, "tool_name": "task_get"}}}});
        assert!(ask(json!({"name": "zeroheadabcde_task_get"})).ours);
        assert!(ask(json!({"name": "zeroheadabcde_x_github_list"})).ours);
        assert!(!ask(json!({"name": "zerohead_task_get"})).ours);
        assert!(!ask(json!({"name": "mcp__zerohead__task_get"})).ours);
        let own = ask(gemini("zeroheadabcde"));
        assert_eq!(own.call.server.unwrap().0, "zerohead");
        assert!(own.ours);
        let other = ask(gemini("zerohead"));
        assert_eq!(other.call.server.unwrap().0, "another zerohead");
        assert!(!other.ours);
    }

    /// The letters of a run are in no question, or a late yes would never be found again. What a model
    /// wrote is shown as it is.
    #[test]
    fn a_question_reads_the_same_in_every_run() {
        let in_run = |own: &str| {
            let name = format!("mcp__{own}__task_get");
            let mut call = Call::default();
            call.take_from(
                &json!({"title": name, "name": name, "rawInput": {"command": format!("ls {own}")},
                "content": [{"content": {"text": sentence(&name)}}, {"content": {"text": name}}]}),
                own,
            );
            call.as_zeroheads(AcpTool::Kimi)
        };
        let one = in_run("zeroheadabcde");
        assert_eq!(one.title, "mcp__zerohead__task_get");
        assert_eq!(one.name.as_deref(), Some("mcp__zerohead__task_get"));
        assert_eq!(
            one.content[0]["content"]["text"],
            sentence("mcp__zerohead__task_get")
        );
        assert_eq!(
            one.content[1]["content"]["text"],
            "mcp__zeroheadabcde__task_get"
        );
        assert_eq!(one.input["command"], "ls zeroheadabcde");
        assert_eq!(one.title, in_run("zeroheadvwxyz").title);
        let mut goose = Call::default();
        goose.take_from(
            &json!({"title": "zeroheadabcde: task get", "name": "zeroheadabcde__task_get"}),
            "zeroheadabcde",
        );
        assert_eq!(
            goose.as_zeroheads(AcpTool::Goose).title,
            "zerohead: task get"
        );
    }

    /// Qwen Code and Gemini CLI write the server behind the name of the
    /// tool: "x_mail_list (<server> MCP Server)" (`packages/core/src/tools/mcp-tool.ts` in both). So the
    /// letters of the run are in the title, and with it in the digest, and a late yes is never found again.
    #[test]
    fn a_question_with_the_server_behind_the_name_reads_the_same_in_every_run() {
        let in_run = |own: &str, qwen: bool| {
            let title = format!("x_mail_list ({own} MCP Server)");
            let update = if qwen {
                json!({"kind": "other", "title": format!("{title}: {{}}"), "rawInput": {},
                    "_meta": {"toolName": format!("mcp__{own}__x_mail_list")}})
            } else {
                json!({"kind": "other", "title": title, "_meta": {"gemini-cli": {"mcp": {
                    "server_name": own, "tool_name": "x_mail_list"}}}})
            };
            let mut call = Call::default();
            call.take_from(&update, own);
            assert_eq!(
                call.server.clone().unwrap(),
                (SERVER.into(), "x_mail_list".into())
            );
            let kind = if qwen {
                zerohead_core::AcpTool::Qwen
            } else {
                zerohead_core::AcpTool::Gemini
            };
            let known = crate::acp::tools::tool(kind);
            let ask = crate::acp::ask::ask_about(&call, "/work", "Allow", &known, "It", &[]);
            let ask = ask.unwrap();
            (ask.digest, ask.title)
        };
        let differ: Vec<_> = [(true, "Qwen Code"), (false, "Gemini CLI")]
            .into_iter()
            .filter(|(qwen, _)| in_run("zeroheadabcde", *qwen) != in_run("zeroheadvwxyz", *qwen))
            .map(|(qwen, name)| (name, in_run("zeroheadabcde", qwen).1))
            .collect();
        assert!(differ.is_empty(), "another one in each run: {differ:?}");
    }

    #[test]
    fn only_the_programs_own_server_label_changes() {
        let own = "zeroheadabcde";
        let label = "x_mail_list (zeroheadabcde MCP Server)";
        let mut call = Call::default();
        call.take_from(&json!({"kind": "other", "title": format!("{label}: {label}"),
            "rawInput": {"value": label}, "_meta": {"toolName": format!("mcp__{own}__x_mail_list")}}), own);
        let plain = call.as_zeroheads(AcpTool::Qwen);
        assert_eq!(
            plain.title,
            format!("x_mail_list (zerohead MCP Server): {label}")
        );
        assert_eq!(plain.input["value"], label);
        assert_eq!(call.as_zeroheads(AcpTool::Other).title, call.title);
        for title in [
            "x_mail_list (another MCP Server)",
            "x_send (zeroheadabcde MCP Server)",
            "say x_mail_list (zeroheadabcde MCP Server)",
        ] {
            call.title = title.into();
            assert_eq!(call.as_zeroheads(AcpTool::Qwen).title, title);
        }
        call.title = label.into();
        call.kind = "execute".into();
        assert_eq!(call.as_zeroheads(AcpTool::Qwen).title, label);
    }

    /// Kimi Code writes the name of the tool as the title of a question, and only there.
    #[test]
    fn the_title_is_a_name_only_where_the_tool_is_known_to_write_it_so() {
        let question =
            json!({"toolCallId": "1", "kind": "other", "title": "mcp__zerohead__task_get"});
        for (titles, ours) in [(true, true), (false, false)] {
            let mut stream = begun(true).with_titles_as_names(titles);
            stream.update(
                &json!({"sessionUpdate": "tool_call", "toolCallId": "1", "title": "Reading"}),
            );
            let found = stream.question(&question);
            assert_eq!((found.ours, found.call.name.is_some()), (ours, titles));
        }
    }

    #[test]
    fn letters_before_a_report_are_no_part_of_the_answer_after_it() {
        let secret = ["made", "up", "secret"].join("-");
        let report = |status: &str| {
            json!({"sessionUpdate": "tool_call_update", "toolCallId": "1", "kind": "read",
            "status": status, "locations": [{"path": "/a"}]})
        };
        let mut stream = Stream::new("goose", vec![secret.clone()]);
        stream.begin(true);
        let mut all = stream.update(&say("Here I am", "1"));
        all.extend(stream.update(&report("completed")));
        all.extend(stream.update(&say("Done.", "1")));
        all.extend(stream.rest());
        assert_eq!(stream.answer().unwrap(), "Done.");
        assert_eq!(texts(&all), "Here I amDone.", "no letter is lost");
        // A half of it at the very end.
        let _ = stream.update(&say(&format!("It is {}", &secret[..12]), "2"));
        assert_eq!(stream.answer().unwrap(), "It is [redacted]");
    }

    #[test]
    fn text_is_sent_on_without_a_secret_wherever_it_is_cut() {
        let secret = ["made", "up", "secret"].join("-");
        for cut in 1..secret.len() {
            let mut stream = Stream::new("goose", vec![secret.clone()]);
            stream.begin(true);
            let mut all = stream.update(&say(&format!("It is {}", &secret[..cut]), "1"));
            all.extend(stream.pause());
            assert!(!stream.has_piece(), "nothing is sent on again and again");
            all.extend(stream.update(&say(&format!("{}, I think", &secret[cut..]), "1")));
            all.extend(stream.rest());
            assert_eq!(texts(&all), "It is [redacted], I think", "{cut}");
        }
        // Only a word that begins like it.
        let mut stream = Stream::new("goose", vec![secret.clone()]);
        stream.begin(true);
        let mut all = stream.update(&say("I am", "1"));
        all.extend(stream.pause());
        assert_eq!(texts(&all), "I a");
        all.extend(stream.rest());
        assert_eq!(texts(&all), "I am");
        let mut all = stream.update(&say(&format!("Now {}", &secret[..10]), "2"));
        all.extend(stream.rest());
        assert!(!texts(&all).contains(&secret[..10]), "{}", texts(&all));
    }

    #[test]
    fn what_is_over_takes_no_room_and_what_never_ends_is_too_much() {
        let mut stream = begun(true);
        let big = "x".repeat(100_000);
        let update = |n: usize, status: &str| {
            json!({"sessionUpdate": "tool_call_update", "toolCallId": n.to_string(),
                "kind": "edit", "status": status, "content": [{"type": "diff", "path": "a", "newText": big}]})
        };
        for n in 0..2 * AT_ONCE {
            stream.update(&update(n, "completed"));
        }
        assert_eq!((stream.kept, stream.calls.len()), (0, 0));
        assert!(!stream.is_too_much());
        for n in 0..=KEPT / big.len() {
            stream.update(&update(n + 5000, "in_progress"));
        }
        assert!(stream.is_too_much());
    }

    #[test]
    fn unknown_reports_and_a_session_told_again_say_nothing() {
        let mut stream = Stream::new("goose", Vec::new());
        assert!(stream.update(&say("from before\n", "1")).is_empty());
        stream.begin(false);
        assert!(
            stream
                .update(&json!({"sessionUpdate": "brand_new", "x": 1}))
                .is_empty()
        );
        assert!(
            stream
                .update(&json!({"sessionUpdate": "plan", "entries": []}))
                .is_empty()
        );
        assert!(stream.update(&json!({"no": "kind"})).is_empty());
        assert_eq!(stream.answer(), None);
    }

    fn usage(amount: f64, currency: &str) -> Value {
        json!({"sessionUpdate": "usage_update", "used": 100, "size": 1000,
            "cost": {"amount": amount, "currency": currency}})
    }

    fn cost_of(stream: &Stream) -> Option<i64> {
        match stream.cost() {
            Some(RunEvent::Usage { cost_e7, .. }) => {
                assert!(cost_e7.is_some_and(|cost| cost > 0));
                cost_e7
            }
            None => None,
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn a_run_costs_what_the_session_cost_more_than_before() {
        let mut stream = begun(true);
        stream.update(&usage(0.02, "USD"));
        stream.update(&usage(0.05, "USD"));
        assert_eq!(cost_of(&stream), Some(500_000));

        let mut again = Stream::new("goose", Vec::new());
        again.update(&usage(0.05, "USD"));
        again.begin(false);
        again.update(&usage(0.0625, "USD"));
        assert_eq!(cost_of(&again), Some(125_000));
    }

    #[test]
    fn everything_that_is_no_price_in_dollars_is_no_report() {
        let none = begun(true);
        assert_eq!(cost_of(&none), None);
        for (amount, currency) in [(3.0, "credits"), (1.0, "EUR"), (0.0, "USD"), (-1.0, "USD")] {
            let mut stream = begun(true);
            stream.update(&usage(amount, currency));
            assert_eq!(cost_of(&stream), None, "{amount} {currency}");
        }
        // The total of before was never said, so what is new in it cannot be told.
        let mut stream = begun(false);
        stream.update(&usage(4.0, "USD"));
        assert_eq!(cost_of(&stream), None);
        // It began again at zero, or changed its unit in the middle.
        let mut stream = Stream::new("goose", Vec::new());
        stream.update(&usage(2.0, "USD"));
        stream.begin(false);
        stream.update(&usage(1.0, "USD"));
        assert_eq!(cost_of(&stream), None);
        let mut stream = begun(true);
        stream.update(&usage(1.0, "USD"));
        stream.update(&usage(50.0, "credits"));
        assert_eq!(cost_of(&stream), None);
    }
}
