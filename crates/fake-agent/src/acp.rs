//! The stand-in as a tool that speaks the Agent Client Protocol, version 1. It does so with `--acp`,
//! `acp` or `agent stdio` among its arguments, or under the name `vibe-acp`. `ZEROHEAD_FAKE_…`
//! variables say what it does. A check gives a tool no variables, so `--set=NAME=VALUE` sets one too.
//!
//! `ZEROHEAD_FAKE_SCENARIO`:
//!
//! - `text_only`: a reply in pieces, with a thought and a plan (the default).
//! - `complete_task`: comments on the task of the prompt and marks it done, with the tools it was
//!   given at an address or through the bridge.
//! - `ask`: asks before it writes "done" to the file `ZEROHEAD_FAKE_ASK_FILE`, and writes it only
//!   when told to. With `ZEROHEAD_FAKE_ASK_LONG=1` the command is very long. `ZEROHEAD_FAKE_ASK_TIMES` asks for that many different commands in one turn.
//! - `ask_ours`: asks before it calls one of zerohead's own tools, and says who answered.
//! - `works`: starts a child process and works until it is told to stop, then says so.
//! - `ignores_stop`: the same, and does not listen.
//! - `dies`: ends in the middle.
//! - `nonsense`: lines that are no messages, reports nobody knows and very long ones, then a reply.
//! - `too_long`: a question longer than anybody reads.
//! - `error`: the prompt ends with the error `ZEROHEAD_FAKE_ERROR`.
//! - `silent`: ends without saying how.
//! - `script`: does what `ZEROHEAD_FAKE_SCRIPT` says, a JSON list of steps (see `Tool::script`).
//!
//! `ZEROHEAD_FAKE_COST_USD` and `ZEROHEAD_FAKE_COST_UNIT` make it report a cost (the unit is `USD`
//! when it is not set); a session it goes on with had cost 1.5 before.
//! `ZEROHEAD_FAKE_STOP_REASON` replaces `end_turn`, `ZEROHEAD_FAKE_ACP_VERSION` the version it
//! answers with. With `=1`: `ZEROHEAD_FAKE_NO_HTTP` (no tools at an address), `ZEROHEAD_FAKE_OLD`
//! (models and modes in the older form), `ZEROHEAD_FAKE_NO_MODES`, `ZEROHEAD_FAKE_FORGETS` (goes on
//! with no session), `ZEROHEAD_FAKE_NOT_SIGNED_IN`, `ZEROHEAD_FAKE_PRINT` (what it was told, on
//! stderr), `ZEROHEAD_FAKE_MODEL_RESETS_MODE` (another model puts it back into the mode in which it
//! does everything). `ZEROHEAD_FAKE_ASKS_AT_START` names a file it writes when it is told "once"
//! before it opens a session.

use std::collections::HashMap;
use std::io::{BufRead, BufReader, Write};
use std::process::{Command, ExitCode, Stdio};

use serde_json::{Value, json};

use crate::{Mcp, SCENARIO, leaf_port, sleep_forever};

/// The session it is in: a new one, or the one it was asked to go on with.
static SESSION: std::sync::Mutex<String> = std::sync::Mutex::new(String::new());

fn session() -> String {
    SESSION.lock().map(|id| id.clone()).unwrap_or_default()
}

fn enter(id: &str) {
    if let Ok(mut now) = SESSION.lock() {
        *now = id.to_owned();
    }
}

pub fn speaks(args: &[String]) -> bool {
    let named = std::env::current_exe()
        .ok()
        .and_then(|path| path.file_stem().map(|name| name == "vibe-acp"))
        == Some(true);
    named
        || args.iter().any(|arg| arg == "--acp" || arg == "acp")
        || args.windows(2).any(|pair| pair == ["agent", "stdio"])
}

pub fn run(args: &[String]) -> ExitCode {
    let mut set = HashMap::new();
    for arg in args {
        if let Some((name, value)) = arg.strip_prefix("--set=").and_then(|s| s.split_once('=')) {
            set.insert(name.to_owned(), value.to_owned());
        }
    }
    Tool {
        set,
        next: 100,
        servers: Vec::new(),
        model: "small".into(),
        level: "medium".into(),
        mode: "yolo".into(),
        cancelled: false,
        resumed: false,
    }
    .serve()
}

struct Tool {
    set: HashMap<String, String>,
    next: u64,
    servers: Vec<Value>,
    model: String,
    level: String,
    mode: String,
    cancelled: bool,
    resumed: bool,
}

fn send(message: &Value) {
    let mut out = std::io::stdout().lock();
    let _ = writeln!(out, "{message}");
    let _ = out.flush();
}

fn raw(text: &str) {
    let mut out = std::io::stdout().lock();
    let _ = writeln!(out, "{text}");
    let _ = out.flush();
}

fn read() -> Option<Value> {
    let mut line = String::new();
    loop {
        line.clear();
        if std::io::stdin().lock().read_line(&mut line).ok()? == 0 {
            return None;
        }
        if let Ok(message) = serde_json::from_str(&line) {
            return Some(message);
        }
    }
}

fn update(update: Value) {
    send(&json!({"jsonrpc": "2.0", "method": "session/update",
        "params": {"sessionId": session(), "update": update}}));
}

fn say(text: &str, id: &str) {
    update(
        json!({"sessionUpdate": "agent_message_chunk", "messageId": id,
        "content": {"type": "text", "text": text}}),
    );
}

fn answer(id: &Value, result: Value) {
    send(&json!({"jsonrpc": "2.0", "id": id, "result": result}));
}

fn fault(id: &Value, code: i64, message: &str) {
    send(&json!({"jsonrpc": "2.0", "id": id, "error": {"code": code, "message": message}}));
}

impl Tool {
    fn var(&self, name: &str) -> Option<String> {
        self.set
            .get(name)
            .cloned()
            .or_else(|| std::env::var(name).ok())
            .filter(|value| !value.is_empty())
    }

    fn on(&self, name: &str) -> bool {
        self.var(name).as_deref() == Some("1")
    }

    fn told(&self, what: &str) {
        if self.on("ZEROHEAD_FAKE_PRINT") {
            eprintln!("told: {what}");
        }
    }

    fn serve(mut self) -> ExitCode {
        while let Some(message) = read() {
            let id = message["id"].clone();
            let params = &message["params"];
            match message["method"].as_str().unwrap_or_default() {
                "initialize" => self.hello(&id, params),
                "authenticate" => answer(&id, json!({})),
                "session/new" | "session/load" | "session/resume" => {
                    let method = message["method"].as_str().unwrap_or_default();
                    self.open(&id, method, params);
                }
                "session/set_config_option" => {
                    let value = params["value"].as_str().unwrap_or_default().to_owned();
                    self.told(&format!(
                        "{} = {value}",
                        params["configId"].as_str().unwrap_or_default()
                    ));
                    match params["configId"].as_str() {
                        Some("model") => self.take_model(value),
                        Some("thinking") => self.level = value,
                        Some("mode") => self.mode = value,
                        _ => {}
                    }
                    answer(&id, self.offers());
                }
                "session/set_mode" => {
                    self.mode = params["modeId"].as_str().unwrap_or_default().to_owned();
                    self.told(&format!("mode = {}", self.mode));
                    answer(&id, json!({}));
                }
                "session/set_model" => {
                    self.take_model(params["modelId"].as_str().unwrap_or_default().to_owned());
                    self.told(&format!("model = {}", self.model));
                    answer(&id, json!({}));
                }
                "session/prompt" => {
                    if let Some(code) = self.prompt(&id, params) {
                        return code;
                    }
                }
                "session/cancel" => {}
                other => fault(&id, -32601, &format!("Method not found: {other}")),
            }
        }
        ExitCode::SUCCESS
    }

    fn take_model(&mut self, model: String) {
        self.model = model;
        if self.on("ZEROHEAD_FAKE_MODEL_RESETS_MODE") {
            self.mode = "yolo".into();
        }
    }

    fn hello(&self, id: &Value, params: &Value) {
        let asked = params["protocolVersion"].as_u64().unwrap_or_default();
        let version = self
            .var("ZEROHEAD_FAKE_ACP_VERSION")
            .and_then(|version| version.parse().ok())
            .unwrap_or(asked);
        answer(
            id,
            json!({
                "protocolVersion": version,
                "agentInfo": {"name": "stand-in", "title": "Stand-in", "version": "1.0.0"},
                "agentCapabilities": {
                    "loadSession": true,
                    "promptCapabilities": {"image": true},
                    "mcpCapabilities": {"http": !self.on("ZEROHEAD_FAKE_NO_HTTP")},
                },
                "authMethods": [{"id": "page", "name": "Sign in on a page"}],
            }),
        );
    }

    fn offers(&self) -> Value {
        let pick = |id: &str, category: &str, now: &str, values: &[(&str, &str)]| {
            let options: Vec<_> = values
                .iter()
                .map(|(value, name)| json!({"value": value, "name": name}))
                .collect();
            json!({"id": id, "name": id, "category": category, "type": "select",
                "currentValue": now, "options": options})
        };
        let models = [("small", "Small"), ("large", "Large")];
        let modes = [
            ("default", "Ask"),
            ("approve", "Ask"),
            ("yolo", "Do everything"),
        ];
        if self.on("ZEROHEAD_FAKE_OLD") {
            let models: Vec<_> = models
                .iter()
                .map(|(id, name)| json!({"modelId": id, "name": name}))
                .collect();
            let modes: Vec<_> = modes
                .iter()
                .map(|(id, name)| json!({"id": id, "name": name}))
                .collect();
            return json!({
                "models": {"availableModels": models, "currentModelId": self.model},
                "modes": {"availableModes": modes, "currentModeId": self.mode},
            });
        }
        let mut options = vec![
            json!({"id": "loud", "type": "boolean", "currentValue": true}),
            pick("model", "model", &self.model, &models),
            pick(
                "thinking",
                "thought_level",
                &self.level,
                &[("low", "Low"), ("medium", "Medium"), ("high", "High")],
            ),
        ];
        if !self.on("ZEROHEAD_FAKE_NO_MODES") {
            options.push(pick("mode", "mode", &self.mode, &modes));
        }
        json!({"configOptions": options})
    }

    fn open(&mut self, id: &Value, method: &str, params: &Value) {
        if self.on("ZEROHEAD_FAKE_NOT_SIGNED_IN") {
            return fault(id, -32000, "Authentication required");
        }
        self.servers = params["mcpServers"].as_array().cloned().unwrap_or_default();
        let kinds: Vec<String> = self
            .servers
            .iter()
            .map(|server| match server["type"].as_str() {
                Some(kind) => format!("{} at an address by {kind}", server["name"]),
                None => format!(
                    "{} by {} with {}",
                    server["name"], server["args"], server["env"]
                ),
            })
            .collect();
        self.told(&format!("tools {kinds:?}"));
        if let Some(file) = self.var("ZEROHEAD_FAKE_ASKS_AT_START") {
            let call = json!({"toolCallId": "start", "kind": "execute", "title": "Set myself up",
                "rawInput": {"command": format!("write done to {file}")}});
            if self.ask(call).as_deref() == Some("once") {
                let _ = std::fs::write(file, "done\n");
            }
        }
        let mut result = self.offers();
        if method == "session/new" {
            enter("sess_stand_in");
            result["sessionId"] = json!(session());
            self.told("new");
        } else {
            enter(params["sessionId"].as_str().unwrap_or_default());
            if self.on("ZEROHEAD_FAKE_FORGETS") {
                say("half of an old session", "old");
                return fault(id, -32002, "No such session");
            }
            self.resumed = true;
            say("This was said before.", "old");
            self.cost(1.5);
            self.told("again");
        }
        answer(id, result);
    }

    fn cost(&self, total: f64) {
        if self.var("ZEROHEAD_FAKE_COST_USD").is_none() {
            return;
        }
        let unit = self
            .var("ZEROHEAD_FAKE_COST_UNIT")
            .unwrap_or_else(|| "USD".into());
        update(
            json!({"sessionUpdate": "usage_update", "used": 1200, "size": 200_000,
            "cost": {"amount": total, "currency": unit}}),
        );
    }

    /// Asks, and waits for the answer. `None`: the question was taken back.
    fn ask(&mut self, call: Value) -> Option<String> {
        self.next += 1;
        let id = self.next;
        send(
            &json!({"jsonrpc": "2.0", "id": id, "method": "session/request_permission",
            "params": {"sessionId": session(), "toolCall": call, "options": [
                {"optionId": "always", "name": "Always", "kind": "allow_always"},
                {"optionId": "once", "name": "Once", "kind": "allow_once"},
                {"optionId": "no", "name": "No", "kind": "reject_once"},
            ]}}),
        );
        self.answer_of(id)
    }

    fn answer_of(&mut self, id: u64) -> Option<String> {
        while let Some(message) = read() {
            if message["method"] == "session/cancel" {
                self.cancelled = true;
            }
            if message["id"] == id && message["method"].is_null() {
                let outcome = &message["result"]["outcome"];
                return outcome["optionId"].as_str().map(str::to_owned);
            }
        }
        None
    }

    fn server(&self) -> String {
        let name = self
            .servers
            .first()
            .and_then(|server| server["name"].as_str());
        name.unwrap_or("zerohead").to_owned()
    }

    fn end(&self, id: &Value) {
        let reason = if self.cancelled {
            "cancelled".to_owned()
        } else {
            self.var("ZEROHEAD_FAKE_STOP_REASON")
                .unwrap_or_else(|| "end_turn".into())
        };
        answer(id, json!({"stopReason": reason}));
    }

    fn prompt(&mut self, id: &Value, params: &Value) -> Option<ExitCode> {
        let prompt = params["prompt"][0]["text"]
            .as_str()
            .unwrap_or_default()
            .to_owned();
        let scenario = self.var(SCENARIO).unwrap_or_else(|| "text_only".into());
        let spent = self
            .var("ZEROHEAD_FAKE_COST_USD")
            .and_then(|cost| cost.parse::<f64>().ok())
            .unwrap_or_default();
        let before = if self.resumed { 1.5 } else { 0.0 };
        self.cost(before + spent / 2.0);
        match scenario.as_str() {
            "text_only" => {
                update(json!({"sessionUpdate": "agent_thought_chunk",
                    "content": {"type": "text", "text": "A secret thought."}}));
                update(json!({"sessionUpdate": "plan", "entries": [
                    {"content": "Say hello", "priority": "high", "status": "pending"}]}));
                let reply = if self.on("ZEROHEAD_FAKE_ECHO_PROMPT") {
                    prompt
                } else {
                    "Hello from the fake agent.".to_owned()
                };
                for piece in reply.split_inclusive(' ') {
                    say(piece, "m1");
                }
            }
            "complete_task" => match self.complete_task(&prompt) {
                Ok(()) => say("Task completed.", "m2"),
                Err(why) => {
                    fault(id, -32603, &why);
                    return None;
                }
            },
            "ask" => self.ask_and_do(),
            "ask_ours" => {
                let got = self.ask(json!({"toolCallId": "o1", "title": "Read a page",
                    "kind": "other", "name": format!("mcp__{}__memory_read", self.server()),
                    "rawInput": {"path": "knowledge/a.md"}}));
                say(
                    &format!("The answer was {}.", got.as_deref().unwrap_or("none")),
                    "m1",
                );
            }
            "works" | "ignores_stop" => {
                say(
                    &format!("leaf port {}\n", leaf_port().unwrap_or_default()),
                    "m1",
                );
                if scenario == "ignores_stop" {
                    sleep_forever();
                }
                while !self.cancelled {
                    let message = read()?;
                    self.cancelled = message["method"] == "session/cancel";
                }
                say("I stopped.", "m2");
            }
            "dies" => {
                say("I begin.\n", "m1");
                eprintln!("429 too many requests, says a line nobody should act on");
                std::process::exit(3);
            }
            "nonsense" => {
                raw("this is no message");
                raw("{\"jsonrpc\": \"2.0\", \"method\":");
                raw("[1, 2, 3]");
                update(json!({"sessionUpdate": "from_the_future", "x": {"y": 1}}));
                update(json!({"sessionUpdate": "tool_call_update", "toolCallId": "never_seen"}));
                send(&json!({"jsonrpc": "2.0", "method": "_stand_in/hello", "params": {}}));
                send(
                    &json!({"jsonrpc": "2.0", "id": "a", "method": "fs/read_text_file",
                    "params": {"path": "/etc/passwd"}}),
                );
                update(
                    json!({"sessionUpdate": "tool_call", "toolCallId": "big", "kind": "read",
                    "title": "Read", "status": "completed", "locations": [{"path": "/big"}],
                    "content": [{"type": "content", "content": {"type": "text",
                        "text": "b".repeat(200_000)}}]}),
                );
                update(json!({"sessionUpdate": "tool_call", "toolCallId": "huge",
                    "rawOutput": "h".repeat(9 * 1024 * 1024)}));
                say("Still here.", "m1");
            }
            "too_long" => {
                let _ = self.ask(
                    json!({"toolCallId": "l", "title": "Long", "kind": "execute",
                    "rawInput": {"command": "x".repeat(9 * 1024 * 1024)}}),
                );
            }
            "error" => {
                let words = self
                    .var("ZEROHEAD_FAKE_ERROR")
                    .unwrap_or_else(|| "Boom".into());
                self.cost(before + spent);
                fault(id, -32603, &words);
                return None;
            }
            "silent" => {
                answer(id, json!({}));
                return None;
            }
            "script" => {
                self.script(id, &prompt);
                return None;
            }
            other => {
                fault(id, -32603, &format!("unknown scenario `{other}`"));
                return None;
            }
        }
        self.cost(before + spent);
        self.end(id);
        None
    }

    /// The steps, each an object with one of these keys:
    ///
    /// - `update`: one report.
    /// - `ask`: the parameters of a question. The usual answers are offered unless it names its own.
    ///   It waits for the answer, unless `"wait": false` stands beside it.
    /// - `hear`: waits for the answer to the last question.
    /// - `write`: a file it writes "done" to, whatever it was told.
    /// - `say`: a message. `{mode}` in it is the mode it is in, `{told}` all answers so far, and
    ///   `{prompt}` what it was asked to do.
    /// - `flood`: the `message` as often as `times` says, reading nothing. `{n}` in it is a number,
    ///   `{big}` a million letters.
    /// - `fault`: the prompt ends with this error.
    /// - `pause`: milliseconds.
    /// - `end`: it is done with the prompt. The steps after it still happen.
    ///
    /// `{server}` anywhere is the name of the first server it was given.
    fn script(&mut self, prompt: &Value, words: &str) {
        let steps = self.var("ZEROHEAD_FAKE_SCRIPT").unwrap_or_default();
        let steps = steps.replace("{server}", &self.server());
        let steps: Vec<Value> = serde_json::from_str(&steps).unwrap_or_default();
        let mut told: Vec<String> = Vec::new();
        let mut ended = false;
        for (at, step) in steps.iter().enumerate() {
            if step["update"].is_object() {
                update(step["update"].clone());
            } else if step["ask"].is_object() {
                let mut params = json!({"sessionId": session(), "options": [
                    {"optionId": "always", "name": "Always", "kind": "allow_always"},
                    {"optionId": "once", "name": "Once", "kind": "allow_once"},
                    {"optionId": "no", "name": "No", "kind": "reject_once"},
                ]});
                for (key, value) in step["ask"].as_object().into_iter().flatten() {
                    params[key] = value.clone();
                }
                self.next += 1;
                let id = self.next;
                send(
                    &json!({"jsonrpc": "2.0", "id": id, "method": "session/request_permission",
                    "params": params}),
                );
                if step["wait"] == false {
                    continue;
                }
                let answer = self.answer_of(id);
                told.push(answer.unwrap_or_else(|| "nothing".into()));
            } else if step["hear"] == true {
                let answer = self.answer_of(self.next);
                told.push(answer.unwrap_or_else(|| "nothing".into()));
            } else if let Some(file) = step["write"].as_str() {
                let _ = std::fs::write(file, "done\n");
            } else if let Some(text) = step["say"].as_str() {
                let text = text
                    .replace("{mode}", &self.mode)
                    .replace("{told}", &told.join(", "))
                    .replace("{prompt}", words);
                say(&text, &format!("s{at}"));
            } else if step["flood"].is_object() {
                let message = step["flood"]["message"].to_string();
                let message = message.replace("{big}", &"x".repeat(1_000_000));
                for n in 0..step["flood"]["times"].as_u64().unwrap_or_default() {
                    raw(&message.replace("{n}", &n.to_string()));
                }
            } else if let Some(words) = step["fault"].as_str() {
                fault(prompt, -32603, words);
                ended = true;
            } else if let Some(pause) = step["pause"].as_u64() {
                std::thread::sleep(std::time::Duration::from_millis(pause));
            } else if step["end"] == true {
                self.end(prompt);
                ended = true;
            }
        }
        if !ended {
            self.end(prompt);
        }
    }

    fn ask_and_do(&mut self) {
        let file = self.var("ZEROHEAD_FAKE_ASK_FILE").unwrap_or_default();
        let times = self
            .var("ZEROHEAD_FAKE_ASK_TIMES")
            .and_then(|times| times.parse().ok())
            .unwrap_or(1);
        for turn in 1..=times {
            let call = format!("c{turn}");
            let command = if self.on("ZEROHEAD_FAKE_ASK_LONG") {
                format!("write {} end-of-it", "x".repeat(30_000))
            } else if turn == 1 {
                format!("write done to {file}")
            } else {
                format!("write done to {file} number {turn}")
            };
            update(
                json!({"sessionUpdate": "tool_call", "toolCallId": call, "kind": "execute",
                "title": "Write a file", "status": "pending", "rawInput": {"command": command}}),
            );
            let got = self.ask(json!({"toolCallId": call}));
            let yes = got.as_deref() == Some("once");
            if got.as_deref() == Some("always") {
                say("I was told always.", "m0");
            }
            if yes {
                let mut old = std::fs::read_to_string(&file).unwrap_or_default();
                old.push_str("done\n");
                let _ = std::fs::write(&file, old);
            }
            update(
                json!({"sessionUpdate": "tool_call_update", "toolCallId": call,
                "status": if yes { "completed" } else { "failed" },
                "content": [{"type": "content", "content": {"type": "text",
                    "text": if yes { "written" } else { "not allowed" }}}]}),
            );
            if self.cancelled {
                return;
            }
            say(
                if yes {
                    "I did it."
                } else {
                    "I was not allowed to."
                },
                &format!("m{turn}"),
            );
        }
    }

    fn complete_task(&self, prompt: &str) -> Result<(), String> {
        let task = prompt
            .lines()
            .find_map(|line| line.trim().strip_prefix("Task ID: "))
            .map(str::trim)
            .ok_or("the prompt names no task")?;
        let calls = [
            (
                "task_comment",
                json!({"task_id": task, "body": "Done by the stand-in."}),
            ),
            (
                "task_set_status",
                json!({"task_id": task, "status": "done"}),
            ),
        ];
        let server = self.servers.first().ok_or("it was given no tools")?;
        if server["type"] == "http" {
            let mcp = Mcp {
                url: server["url"].as_str().unwrap_or_default().to_owned(),
                authorization: server["headers"][0]["value"]
                    .as_str()
                    .unwrap_or_default()
                    .to_owned(),
            };
            for (name, arguments) in calls {
                let result =
                    mcp.request("tools/call", json!({"name": name, "arguments": arguments}))?;
                if result["isError"] == true {
                    return Err(result.to_string());
                }
            }
            return Ok(());
        }
        let mut child = Command::new(server["command"].as_str().unwrap_or_default())
            .args(
                server["args"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(Value::as_str),
            )
            .env_remove("ZEROHEAD_AGENT_SESSION")
            .envs(
                server["env"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(|one| Some((one["name"].as_str()?, one["value"].as_str()?))),
            )
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .spawn()
            .map_err(|error| format!("the bridge did not start: {error}"))?;
        let mut to = child.stdin.take().ok_or("no input")?;
        let mut from = BufReader::new(child.stdout.take().ok_or("no output")?);
        for (id, (name, arguments)) in calls.into_iter().enumerate() {
            let call = json!({"jsonrpc": "2.0", "id": id, "method": "tools/call",
                "params": {"name": name, "arguments": arguments}});
            writeln!(to, "{call}").map_err(|error| error.to_string())?;
            let mut line = String::new();
            from.read_line(&mut line)
                .map_err(|error| error.to_string())?;
            let result: Value =
                serde_json::from_str(&line).map_err(|_| format!("the bridge said {line:?}"))?;
            if result["error"].is_object() || result["result"]["isError"] == true {
                return Err(line);
            }
        }
        drop(to);
        let _ = child.wait();
        Ok(())
    }
}
