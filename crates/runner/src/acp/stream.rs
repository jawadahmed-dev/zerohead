//! What a tool reports while it works, as the run's events of today.

use std::collections::HashMap;

use serde_json::Value;

use crate::RunEvent;
use crate::summary::{one_line, tool_input};

/// A piece of text is sent on when it is this long, at a line's end, or after a moment
/// (`Stream::pause`).
const PIECE: usize = 600;
/// One text event. A longer message goes in several.
const TEXT_EVENT: usize = 32 * 1024;
/// The answer that is kept with the run.
const RESULT_CAP: usize = 256 * 1024;

/// The name zerohead's own tools have at the tool.
pub(super) const SERVER: &str = "zerohead";

/// One thing the tool does, as far as it has said.
#[derive(Debug, Default, Clone)]
pub(super) struct Call {
    /// What the tool wrote for people. A model may have written it, so nothing is decided by it.
    pub title: String,
    pub kind: String,
    /// The name of its function, where it says so.
    pub name: Option<String>,
    /// The server and the tool on it, when it is a tool from outside.
    pub server: Option<(String, String)>,
    pub input: Value,
    pub content: Vec<Value>,
    pub places: Vec<String>,
    output: Value,
    said: bool,
    over: bool,
}

impl Call {
    pub fn take(&mut self, update: &Value) {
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
        if let Some(name) = text("name") {
            self.name = Some(name);
        }
        for (key, kept) in [
            ("rawInput", &mut self.input),
            ("rawOutput", &mut self.output),
        ] {
            if let Some(value) = update.get(key).filter(|value| !value.is_null()) {
                *kept = value.clone();
            }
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
        if let Some(server) = server_in(&update["_meta"]) {
            self.server = Some(server);
        } else if self.server.is_none()
            && let Some(name) = &self.name
        {
            self.server = server_of(name);
        }
    }

    /// One of zerohead's own tools, by what the program says about it and never by its title. A
    /// command or a change of a file is none of them, whatever its name.
    pub fn is_ours(&self) -> bool {
        !matches!(self.kind.as_str(), "execute" | "edit" | "delete" | "move")
            && self
                .server
                .as_ref()
                .is_some_and(|(server, _)| server == SERVER)
    }

    /// The name the apps have words for, and what it is done to.
    fn shown(&self, label: &str) -> Option<(String, String)> {
        if let Some((server, tool)) = &self.server {
            return Some((
                format!("mcp__{server}__{tool}"),
                tool_input(tool, &self.input),
            ));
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
                    tool_input("", &self.input),
                ));
            }
        };
        if let Some(place) = place {
            return Some((name.to_owned(), one_line(&place)));
        }
        // The input only where it has the field that says it. Otherwise the title does.
        let input = self
            .input
            .is_object()
            .then(|| tool_input(name, &self.input))
            .filter(|text| !text.starts_with('{'));
        Some((
            name.to_owned(),
            input.unwrap_or_else(|| one_line(self.title.trim_matches('`'))),
        ))
    }

    fn result(&self) -> String {
        let mut text = String::new();
        for part in &self.content {
            if let Some(words) = part["content"]["text"].as_str() {
                text.push_str(words);
                text.push('\n');
            }
        }
        if text.trim().is_empty() {
            text = match &self.output {
                Value::Null => String::new(),
                Value::String(text) => text.clone(),
                other => other.to_string(),
            };
        }
        // Only its first line or so is shown.
        crate::process::truncate_to(&mut text, 4096);
        one_line(&text)
    }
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

/// `mcp__zerohead__memory_read`, `zerohead__memory_read` and the like. Only zerohead's own server
/// is looked for: the name of another one cannot be told from the tool's.
fn server_of(name: &str) -> Option<(String, String)> {
    let rest = name
        .strip_prefix("mcp__")
        .or_else(|| name.strip_prefix("mcp_"))
        .or_else(|| name.strip_prefix("mcp-"))
        .or_else(|| name.strip_prefix("mcp:"))
        .unwrap_or(name);
    let tool = rest.strip_prefix(SERVER)?;
    let tool = ["__", "--", "_", "-", ".", ":", "/"]
        .iter()
        .find_map(|between| tool.strip_prefix(between))?;
    (!tool.is_empty()).then(|| (SERVER.to_owned(), tool.to_owned()))
}

/// What the session has cost so far, as the tool said it last.
#[derive(Debug, Clone, PartialEq)]
struct Total {
    amount: f64,
    currency: String,
}

pub(super) struct Stream {
    label: &'static str,
    /// Text that was not sent on yet.
    piece: String,
    message: Option<String>,
    /// The last message, which is the answer when nothing comes after it.
    answer: String,
    after_answer: bool,
    calls: HashMap<String, Call>,
    /// False while a session of before is told again.
    live: bool,
    /// What the session had cost when this run began. `None`: not known.
    before: Option<f64>,
    total: Option<Total>,
    context_used: u64,
    tokens: (u64, u64),
}

impl Stream {
    pub fn new(label: &'static str) -> Self {
        Self {
            label,
            piece: String::new(),
            message: None,
            answer: String::new(),
            after_answer: false,
            calls: HashMap::new(),
            live: false,
            before: None,
            total: None,
            context_used: 0,
            tokens: (0, 0),
        }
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

    pub fn label(&self) -> &'static str {
        self.label
    }

    pub fn has_piece(&self) -> bool {
        !self.piece.is_empty()
    }

    pub fn answer(&self) -> Option<String> {
        let answer = self.answer.trim();
        (!answer.is_empty()).then(|| answer.to_owned())
    }

    /// What the call with this ID is, with what a question about it adds.
    pub fn call(&mut self, update: &Value) -> Call {
        let id = update["toolCallId"].as_str().unwrap_or_default();
        let call = self.calls.entry(id.to_owned()).or_default();
        call.take(update);
        call.clone()
    }

    /// Text waits a little, so that a reply of a thousand pieces is not a thousand events.
    pub fn pause(&mut self) -> Vec<RunEvent> {
        let mut out = Vec::new();
        self.flush(&mut out);
        out
    }

    fn flush(&mut self, out: &mut Vec<RunEvent>) {
        let mut rest = std::mem::take(&mut self.piece);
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
        if self.after_answer || other {
            if !self.after_answer && !self.answer.is_empty() {
                self.piece.push_str("\n\n");
            }
            self.answer.clear();
            self.after_answer = false;
        }
        self.message = message.map(str::to_owned);
        self.piece.push_str(text);
        if self.answer.len() < RESULT_CAP {
            self.answer.push_str(text);
            crate::process::truncate_to(&mut self.answer, RESULT_CAP);
        }
        if self.piece.len() >= PIECE || self.piece.ends_with('\n') {
            self.flush(out);
        }
    }

    fn tool(&mut self, update: &Value, out: &mut Vec<RunEvent>) {
        let Some(id) = update["toolCallId"].as_str() else {
            return;
        };
        let status = update["status"].as_str().unwrap_or_default();
        let call = self.calls.entry(id.to_owned()).or_default();
        call.take(update);
        if call.over {
            return;
        }
        let ended = matches!(status, "completed" | "failed" | "cancelled");
        let Some((name, summary)) = call.shown(self.label) else {
            return;
        };
        let mut found = Vec::new();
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
            call.over = true;
            found.push(RunEvent::ToolResult {
                name,
                ok: status == "completed",
                summary: call.result(),
            });
            // Its content can be a whole file, and nothing asks for it again.
            call.content = Vec::new();
            call.input = Value::Null;
            call.output = Value::Null;
        }
        if !found.is_empty() {
            self.flush(out);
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
        let mut stream = Stream::new("Gemini CLI");
        stream.begin(new);
        stream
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
            call.is_ours()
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
    }

    #[test]
    fn unknown_reports_and_a_session_told_again_say_nothing() {
        let mut stream = Stream::new("goose");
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

        let mut again = Stream::new("goose");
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
        let mut stream = Stream::new("goose");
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
