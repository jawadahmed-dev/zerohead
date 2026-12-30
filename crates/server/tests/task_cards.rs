//! Tasks in the chat of their agent, through the server (`plan/63` §3 to §3b): made there with a
//! press, handed on with the agents' own tools, read in one place and read everywhere.

mod common;

use std::sync::Arc;

use async_trait::async_trait;
use common::{Client, PATIENCE, TestServer, post};
use serde_json::{Value, json};
use tokio::sync::{mpsc, oneshot};
use zerohead_core::AdapterKind;
use zerohead_runner::{
    AgentAdapter, CancelHandle, RunEvent, RunHandle, RunOutcome, RunSpec, RunnerError,
};

/// Each run reports itself and goes on until the test ends it. `None` lets it fail.
struct Stage(mpsc::UnboundedSender<Held>);

struct Held {
    task: String,
    prompt: String,
    token: String,
    end: oneshot::Sender<Option<String>>,
}

#[async_trait]
impl AgentAdapter for Stage {
    fn kind(&self) -> AdapterKind {
        AdapterKind::ClaudeCode
    }

    async fn start(&self, spec: RunSpec) -> Result<RunHandle, RunnerError> {
        let (end, ended) = oneshot::channel();
        let _ = self.0.send(Held {
            task: spec.task_id.unwrap_or_default(),
            prompt: spec.prompt,
            token: spec.mcp.map(|mcp| mcp.token).unwrap_or_default(),
            end,
        });
        let (events, received) = mpsc::channel(4);
        let cancel = CancelHandle::new();
        let cancelled = cancel.clone();
        tokio::spawn(async move {
            let _ = events.send(RunEvent::Started { pid: 1 }).await;
            let (outcome, text) = tokio::select! {
                Ok(answer) = ended => match answer {
                    Some(answer) => (RunOutcome::Succeeded, Some(answer)),
                    None => (RunOutcome::Failed, None),
                },
                () = cancelled.cancelled() => (RunOutcome::Cancelled, None),
            };
            let finished = RunEvent::Finished {
                outcome,
                exit_code: None,
                error: text.is_none().then(|| "it broke".into()),
                result_text: text,
            };
            let _ = events.send(finished).await;
        });
        Ok(RunHandle {
            events: received,
            cancel,
        })
    }
}

struct World {
    server: TestServer,
    client: Client,
    started: mpsc::UnboundedReceiver<Held>,
    waiting: Vec<Held>,
    company: Value,
}

impl World {
    async fn new() -> Self {
        let mut started = None;
        let server = TestServer::start_with(|config| {
            let (sender, receiver) = mpsc::unbounded_channel();
            started = Some(receiver);
            let stage = Arc::new(Stage(sender));
            config.engine.adapters = Arc::new(move |_| Ok(stage.clone() as Arc<dyn AgentAdapter>));
            config.engine.max_runs = 16;
            config.engine.runs_per_hour = 200;
        })
        .await;
        let mut client = server.client().await;
        let company = client.ok("companies.create", json!({"name": "Acme"})).await;
        Self {
            server,
            client,
            started: started.unwrap(),
            waiting: Vec::new(),
            company: company["company"]["id"].clone(),
        }
    }

    async fn ok(&mut self, method: &str, mut params: Value) -> Value {
        params["company_id"] = self.company.clone();
        self.client.ok(method, params).await
    }

    async fn fails(&mut self, method: &str, mut params: Value) -> String {
        params["company_id"] = self.company.clone();
        self.client.fails(method, params).await
    }

    async fn agent(&mut self, name: &str, above: Option<&str>) -> String {
        let params = json!({"name": name, "title": "Helper", "adapter": "claude_code",
                            "reports_to": above});
        let made = self.ok("agents.create", params).await;
        made["agent"]["id"].as_str().unwrap().to_owned()
    }

    async fn chat(&mut self, agent: &str) -> String {
        let open = self.ok("bot_chats.open", json!({"agent_id": agent})).await;
        open["chat"]["task_id"].as_str().unwrap().to_owned()
    }

    async fn entries(&mut self, chat: &str) -> Vec<Value> {
        let page = self.ok("bot_chats.entries", json!({"task_id": chat})).await;
        page["entries"].as_array().unwrap().clone()
    }

    async fn unread(&mut self, agent: &str) -> i64 {
        let list = self
            .ok("bot_chats.list", json!({"agent_ids": [agent]}))
            .await;
        list["bots"][0]["unread"].as_i64().unwrap()
    }

    /// The next run of a task.
    async fn run(&mut self, task: &str) -> Held {
        loop {
            if let Some(at) = self.waiting.iter().position(|held| held.task == task) {
                return self.waiting.remove(at);
            }
            let held = tokio::time::timeout(PATIENCE, self.started.recv())
                .await
                .unwrap_or_else(|_| panic!("no run of {task}"))
                .unwrap();
            self.waiting.push(held);
        }
    }

    /// A part an agent hands on with its own tool.
    async fn hand(&self, held: &Held, title: &str, to: &str) -> String {
        let part = json!({"title": title, "description": title, "assignee_agent_id": to,
                          "parent_task_id": held.task});
        let body = json!({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                          "params": {"name": "task_create", "arguments": part}});
        let answer = post(&self.server.url("/mcp"), Some(&held.token), body)
            .await
            .1;
        let text = answer["result"]["content"][0]["text"].as_str().unwrap();
        let made: Value = serde_json::from_str(text).unwrap_or_else(|_| panic!("{text}"));
        made["id"].as_str().unwrap().to_owned()
    }

    async fn until(&mut self, chat: &str, what: &str, check: impl Fn(&[Value]) -> bool) {
        for _ in 0..2_000 {
            let entries = self.entries(chat).await;
            if check(&entries) {
                return;
            }
            tokio::time::sleep(std::time::Duration::from_millis(5)).await;
        }
        panic!("never happened: {what}: {:?}", self.entries(chat).await);
    }

    async fn runs(&mut self) -> usize {
        let runs = self.ok("runs.list", json!({"limit": 100})).await;
        runs["runs"].as_array().unwrap().len()
    }
}

fn results(entries: &[Value]) -> Vec<&Value> {
    let of = |entry: &&Value| entry["kind"] == "result";
    entries.iter().filter(of).collect()
}

#[tokio::test]
async fn a_task_from_a_chat_is_handed_on_and_its_result_comes_back_once() {
    let mut w = World::new().await;
    let ada = w.agent("Ada", None).await;
    let milo = w.agent("Milo", Some(&ada)).await;
    let nia = w.agent("Nia", Some(&ada)).await;
    let tom = w.agent("Tom", Some(&nia)).await;
    let chat = w.chat(&ada).await;
    // Every new agent introduces itself in its chat, which is no part of this.
    let before = w.runs().await;
    let press = json!({"title": "Launch", "assignee_agent_id": ada, "chat_task_id": chat,
                       "key": "press-1"});
    let task = w.ok("tasks.create", press.clone()).await["task"].clone();
    // The answer was lost, and the app sends it again.
    assert_eq!(w.ok("tasks.create", press).await["task"]["id"], task["id"]);
    let task = task["id"].as_str().unwrap().to_owned();
    let card = w.entries(&chat).await.pop().unwrap();
    assert_eq!(card["kind"], "work");
    assert_eq!(card["task"]["id"], json!(task));

    let run = w.run(&task).await;
    let text = w.hand(&run, "Text", &milo).await;
    let pictures = w.hand(&run, "Pictures", &nia).await;
    run.end.send(Some("Handed on.".into())).unwrap();
    let run = w.run(&pictures).await;
    let photo = w.hand(&run, "Photo", &tom).await;
    run.end.send(Some("Tom does the photo.".into())).unwrap();
    // Everything is in the one card, live.
    w.until(&chat, "Tom works", |entries| {
        let card = &entries.last().unwrap()["task_card"];
        let nia = &card["parts"][1];
        card["parts_count"] == 2
            && nia["parts"][0]["state"] == "working"
            && nia["parts"][0]["agent_id"] == json!(tom)
    })
    .await;
    for (part, answer) in [(&text, "The text."), (&photo, "The photo.")] {
        w.run(part).await.end.send(Some(answer.into())).unwrap();
    }
    let run = w.run(&pictures).await;
    run.end.send(Some("The pictures.".into())).unwrap();
    let run = w.run(&task).await;
    run.end.send(Some("It is out.".into())).unwrap();
    w.until(&chat, "the result", |entries| !results(entries).is_empty())
        .await;

    let entries = w.entries(&chat).await;
    let told = results(&entries);
    assert_eq!(told.len(), 1);
    assert_eq!(told[0]["text"], "It is out.");
    assert_eq!(told[0]["task_card"]["ended"], "done");
    assert_eq!(told[0]["task_card"]["parts_done"], 2);
    assert_eq!(told[0]["task_card"]["parts"][1]["parts_done"], 1);
    assert_eq!(
        w.runs().await - before,
        6,
        "everybody once, Ada and Nia twice"
    );
    for (agent, from) in [(&milo, &ada), (&tom, &nia)] {
        let own = w.chat(agent).await;
        let entries = w.entries(&own).await;
        let told = results(&entries);
        assert_eq!(told.len(), 1);
        assert_eq!(told[0]["task_card"]["from_agent_id"], json!(from));
        assert_eq!(w.unread(agent).await, 0, "he hears it from Ada");
    }
    w.server.stop().await;
}

#[tokio::test]
async fn the_agent_tries_a_failed_task_again_from_its_chat() {
    let mut w = World::new().await;
    let ada = w.agent("Ada", None).await;
    let chat = w.chat(&ada).await;
    let task = w
        .ok(
            "tasks.create",
            json!({"title":"Mail","assignee_agent_id":ada,"model_override":"opus"}),
        )
        .await["task"]["id"]
        .clone();
    let id = task.as_str().unwrap();
    w.run(id).await.end.send(None).unwrap();
    let reply = w.run(&chat).await;
    assert!(
        reply.prompt.contains("opus") && reply.prompt.contains("> it broke"),
        "{}",
        reply.prompt
    );
    let call = |effort: &str| json!({"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"task_try_again","arguments":{"task_id":task,"note":"Read yesterday's mail","effort":effort,"model":"sonnet"}}});
    for (effort, bad) in [("wrong", true), ("high", false), ("high", true)] {
        let answer = post(&w.server.url("/mcp"), Some(&reply.token), call(effort))
            .await
            .1;
        assert_eq!(answer["result"]["isError"] == true, bad, "{answer}");
    }
    reply.end.send(Some("Trying".into())).unwrap();
    let second = w.run(id).await;
    assert!(second.prompt.contains("> Read yesterday's mail"));
    second.end.send(Some("Found it".into())).unwrap();
    w.until(&chat, "second result", |entries| {
        results(entries).len() == 2
    })
    .await;
    assert_eq!(w.runs().await, 3);
    w.server.stop().await;
}

#[tokio::test]
async fn what_is_read_in_one_place_is_read_everywhere() {
    let mut w = World::new().await;
    let ada = w.agent("Ada", None).await;
    let chat = w.chat(&ada).await;
    let mut failed = Vec::new();
    for key in ["one", "two", "three"] {
        let task =
            json!({"title": key, "assignee_agent_id": ada, "chat_task_id": chat, "key": key});
        let task = w.ok("tasks.create", task).await["task"]["id"].clone();
        let task = task.as_str().unwrap().to_owned();
        w.run(&task).await.end.send(None).unwrap();
        w.until(&chat, "it failed", |entries| {
            let last = entries.last().unwrap();
            last["kind"] == "result" && last["task"]["id"] == json!(task)
        })
        .await;
        failed.push(task);
        // One is read before the next one ends, each in another place.
        assert_eq!(w.unread(&ada).await, 1, "{key}");
        let inbox = w.ok("inbox.list", json!({"include_earlier": false})).await;
        let items = inbox["items"].as_array().unwrap().clone();
        assert_eq!(items.len(), 1, "{items:?}");
        match key {
            "one" => {
                let through = w.entries(&chat).await.last().unwrap()["seq"].clone();
                let read = json!({"task_id": chat, "through_seq": through});
                let read = w.ok("bot_chats.read", read).await;
                assert_eq!(read["unread"], 0);
            }
            "two" => {
                w.ok("inbox.mark_read", json!({"item_id": items[0]["id"]}))
                    .await;
            }
            _ => {
                w.ok("runs.mark_seen", json!({"run_id": items[0]["run_id"]}))
                    .await;
            }
        }
        assert_eq!(w.unread(&ada).await, 0, "{key}");
        let inbox = w.ok("inbox.list", json!({"include_earlier": false})).await;
        assert_eq!(inbox["items"], json!([]), "{key}");
    }
    w.server.stop().await;
}

#[tokio::test]
async fn a_task_is_only_made_in_an_open_chat_of_its_agent() {
    let mut w = World::new().await;
    let ada = w.agent("Ada", None).await;
    let milo = w.agent("Milo", None).await;
    let chat = w.chat(&ada).await;
    let base = json!({"title": "Launch", "assignee_agent_id": ada, "chat_task_id": chat,
                      "key": "press"});
    let with = |field: &str, value: Value| {
        let mut params = base.clone();
        params[field] = value;
        params
    };
    for (what, params, code) in [
        (
            "another agent",
            with("assignee_agent_id", json!(milo)),
            "invalid",
        ),
        ("nobody", with("assignee_agent_id", Value::Null), "invalid"),
        ("a todo", with("kind", json!("personal")), "invalid"),
        ("no key", with("key", Value::Null), "invalid"),
        ("no chat", with("chat_task_id", Value::Null), "invalid"),
        (
            "a strange chat",
            with("chat_task_id", json!("nowhere")),
            "not_found",
        ),
    ] {
        assert_eq!(w.fails("tasks.create", params).await, code, "{what}");
    }
    let made = w.ok("tasks.create", base.clone()).await;
    // The same key for something else.
    let other = with("title", json!("Another"));
    assert_eq!(w.fails("tasks.create", other).await, "conflict");
    let tasks = w.ok("tasks.list", json!({})).await;
    let tasks = tasks["tasks"].as_array().unwrap();
    let work: Vec<_> = tasks.iter().filter(|task| task["kind"] == "work").collect();
    assert_eq!(work.len(), 1);
    assert_eq!(work[0]["id"], made["task"]["id"]);
    w.server.stop().await;
}
