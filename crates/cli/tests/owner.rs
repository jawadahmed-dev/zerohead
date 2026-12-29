//! The installed command line, with an isolated local server and stand-in agents.
#[path = "../../server/tests/common/mod.rs"]
mod common;

use common::{Client, HoldingAdapter, PATIENCE, TestServer, fake_agent, next_run};
use serde_json::{Value, json};
use std::{path::Path, process::Stdio};
use tokio::{
    io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
    process::Command,
    time::timeout,
};
use unicode_width::UnicodeWidthStr;
use zerohead_core::{AgentFlagKind, AgentId, ApprovalStatus, CompanyId, now_ms};
use zerohead_store::{AgentNoticeParams, ApprovalRequest, ExternalRequest};

fn program(home: &Path, port: u16, args: &[&str]) -> Command {
    let mut cmd = Command::new(env!("CARGO_BIN_EXE_zerohead"));
    cmd.env_remove("ZEROHEAD_AGENT_SESSION")
        .env("NO_COLOR", "1")
        .arg("--home")
        .arg(home)
        .args(["--bind", "127.0.0.1", "--port", &port.to_string()])
        .args(args)
        .kill_on_drop(true)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    cmd
}

fn command(s: &TestServer, args: &[&str]) -> Command {
    program(s.server.store().root(), s.server.address().port(), args)
}

async fn run(s: &TestServer, args: &[&str], code: i32) -> String {
    let out = timeout(PATIENCE, command(s, args).output())
        .await
        .expect("command hung")
        .unwrap();
    let stdout = String::from_utf8(out.stdout).unwrap();
    let stderr = String::from_utf8(out.stderr).unwrap();
    assert_eq!(out.status.code(), Some(code), "{args:?}: {stdout} {stderr}");
    for text in [&stdout, &stderr] {
        assert!(
            !text
                .chars()
                .any(|c| (c.is_control() && c != '\n') || c == '\u{202e}'),
            "unsafe output: {text:?}"
        );
    }
    if code == 0 { stdout } else { stderr }
}

async fn data(s: &TestServer, args: &[&str]) -> Value {
    let mut args = args.to_vec();
    args.push("--json");
    serde_json::from_str(&run(s, &args, 0).await).unwrap()
}

async fn company(client: &mut Client, name: &str) -> CompanyId {
    let result = client.ok("companies.create", json!({"name":name})).await;
    CompanyId::from(result["company"]["id"].as_str().unwrap())
}

#[tokio::test]
async fn no_server_wrong_usage_and_run_guard() {
    let dir = tempfile::tempdir().unwrap();
    let socket = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = socket.local_addr().unwrap().port();
    drop(socket);
    let cmd = |args: &[&str]| program(dir.path(), port, args);
    for args in [
        &["tasks"][..],
        &["ask", "Ada", "go"],
        &["bridge", "status"],
        &["chat", "status"],
    ] {
        let out = cmd(args)
            .env("ZEROHEAD_AGENT_SESSION", "")
            .output()
            .await
            .unwrap();
        assert_eq!(out.status.code(), Some(1));
        assert!(String::from_utf8_lossy(&out.stderr).contains("inside an agent"));
        assert!(out.stdout.is_empty());
    }
    let out = cmd(&["tasks", "--json"]).output().await.unwrap();
    assert_eq!(out.status.code(), Some(3), "{out:?}");
    assert!(out.stdout.is_empty() && String::from_utf8_lossy(&out.stderr).contains("server"));
    assert_eq!(
        cmd(&["stop"]).output().await.unwrap().status.code(),
        Some(2)
    );
    assert_eq!(
        cmd(&["stop", "Ada", "--all"])
            .output()
            .await
            .unwrap()
            .status
            .code(),
        Some(2)
    );
    assert_eq!(dir.path().read_dir().unwrap().count(), 0);
}

#[tokio::test]
async fn work_and_company_selection_keep_names_safe_and_settings_private() {
    let s = TestServer::start_unconnected().await;
    let mut client = s.client().await;
    let c = company(&mut client, "Studio").await;
    let name = "A\x1b[31mB\u{009b}\u{202e}界";
    run(
        &s,
        &[
            "agent-new",
            name,
            "--title",
            "Review",
            "--process",
            zerohead_fake_agent::binary_path().to_str().unwrap(),
            "--paused",
        ],
        0,
    )
    .await;
    run(
        &s,
        &[
            "agent-new",
            "Bo",
            "--title",
            "Writes",
            "--http",
            "https://example.invalid/run",
            "--paused",
        ],
        0,
    )
    .await;
    let agents = data(&s, &["agents"]).await;
    assert_eq!(agents["company_id"], json!(c));
    let rows = agents["agents"].as_array().unwrap();
    assert!(
        rows.iter()
            .any(|r| r["name"] == name && r["adapter"] == "process")
    );
    assert!(rows.iter().any(|r| r["adapter"] == "http"));
    assert!(!agents.to_string().contains("adapter_config"));
    let t = client
        .ok(
            "tasks.create",
            json!({"company_id":c,"title":"界".repeat(50),"description":"First\nNext\r\x1b[2J"}),
        )
        .await;
    let n = t["task"]["number"].to_string();
    for args in [["agents"], ["tasks"]] {
        assert!(
            run(&s, &args, 0)
                .await
                .lines()
                .all(|line| line.width() <= 80)
        );
    }
    assert_eq!(
        data(&s, &["tasks"]).await["tasks"][0]["id"],
        t["task"]["id"]
    );
    assert_eq!(
        data(&s, &["task", &n]).await["task"]["description"],
        t["task"]["description"]
    );
    assert!(run(&s, &["task", &n], 0).await.contains("Next"));
    company(&mut client, "North").await;
    let err = run(&s, &["agents"], 2).await;
    assert!(err.contains("Studio") && err.contains("North") && err.contains("--company"));
    for selector in [c.as_str(), "Studio"] {
        assert_eq!(data(&s, &["agents", "--company", selector]).await, agents);
    }
    let bridge = run(&s, &["bridge", "status"], 0).await;
    assert!(bridge.contains("Telegram"));
    let old = command(&s, &["chat", "status"]).output().await.unwrap();
    assert!(
        old.status.success() && String::from_utf8_lossy(&old.stderr).contains("zerohead bridge")
    );
    assert_eq!(old.stdout, bridge.as_bytes());
    s.stop().await;
}

#[tokio::test]
async fn bridge_setup_pair_unpair_and_remove_through_the_server() {
    let s = TestServer::start_unconnected().await;
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let app = axum::Router::new().fallback(|uri: axum::http::Uri| async move {
        let result = if uri.path().ends_with("/getMe") {
            json!({"id":999,"is_bot":true,"username":"standin"})
        } else if uri.path().ends_with("/getUpdates") {
            std::future::pending::<Value>().await
        } else {
            json!(true)
        };
        axum::Json(json!({"ok":true,"result":result}))
    });
    let standin = tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    s.server.point_telegram_at(&base, 1);
    let mut child = command(&s, &["bridge", "telegram", "setup"])
        .stdin(Stdio::piped())
        .spawn()
        .unwrap();
    let token = format!("1234:{}", AgentId::new());
    child
        .stdin
        .take()
        .unwrap()
        .write_all(token.as_bytes())
        .await
        .unwrap();
    let output = timeout(PATIENCE, child.wait_with_output())
        .await
        .unwrap()
        .unwrap();
    let text = String::from_utf8(output.stdout).unwrap();
    assert!(output.status.success() && text.contains("/pair "));
    assert!(!text.contains(&token) && !String::from_utf8_lossy(&output.stderr).contains(&token));
    assert!(run(&s, &["bridge", "status"], 0).await.contains("standin"));
    assert!(
        run(&s, &["bridge", "pair", "telegram"], 0)
            .await
            .contains("/pair ")
    );
    run(&s, &["bridge", "unpair", "telegram"], 0).await;
    run(&s, &["bridge", "remove", "telegram"], 0).await;
    assert!(!run(&s, &["bridge", "status"], 0).await.contains("standin"));
    standin.abort();
    s.stop().await;
}

#[tokio::test]
async fn waiting_ends_when_the_owner_takes_the_message_back() {
    let mut specs = None;
    let s = TestServer::start_with(|cfg| specs = Some(HoldingAdapter::install(cfg))).await;
    let mut specs = specs.unwrap();
    let mut client = s.client().await;
    let c = company(&mut client, "Studio").await;
    client
        .ok(
            "agents.create",
            json!({"company_id":c,"adapter":"claude_code","name":"Ada","title":"Write"}),
        )
        .await;
    run(&s, &["ask", "Ada", "First"], 0).await;
    next_run(&mut specs).await;
    let mut child = command(&s, &["ask", "Ada", "Second", "--wait"])
        .spawn()
        .unwrap();
    let mut sent = String::new();
    timeout(
        PATIENCE,
        BufReader::new(child.stdout.take().unwrap()).read_line(&mut sent),
    )
    .await
    .unwrap()
    .unwrap();
    assert!(sent.contains("Message 2"), "{sent}");
    let list = client.ok("bot_chats.list", json!({"company_id":c})).await;
    client
        .ok(
            "bot_chats.take_back",
            json!({"company_id":c,"task_id":list["bots"][0]["task_id"],"seq":2}),
        )
        .await;
    let out = timeout(PATIENCE, child.wait_with_output())
        .await
        .unwrap()
        .unwrap();
    assert_eq!(out.status.code(), Some(1));
    let said = String::from_utf8_lossy(&out.stderr);
    assert!(said.contains("taken back"), "{said}");
    s.stop().await;
}

#[tokio::test]
async fn one_ask_one_reply_and_reads_leave_it_unread() {
    let s = TestServer::start().await;
    let mut client = s.client().await;
    let c = company(&mut client, "Studio").await;
    let a=client.ok("agents.create",json!({"company_id":c,"adapter":"claude_code","name":"Ada","title":"Write","adapter_config":fake_agent("text_only")})).await;
    assert_eq!(data(&s, &["replies"]).await["replies"], json!([]));
    let answer = run(&s, &["ask", "Ada", "Hello", "--wait"], 0).await;
    assert!(answer.contains("Hello from the fake agent."), "{answer}");
    let replies = data(&s, &["replies", "Ada"]).await;
    assert_eq!(replies["replies"][0]["text"], "Hello from the fake agent.");
    assert_eq!(replies["replies"][0]["agent_id"], a["agent"]["id"]);
    assert!(
        run(&s, &["replies"], 0)
            .await
            .contains("Hello from the fake agent.")
    );
    let list = client.ok("bot_chats.list", json!({"company_id":c})).await;
    assert_eq!(list["bots"][0]["unread"], 1);
    assert_eq!(list["bots"][0]["last_seq"], 2);
    s.stop().await;
}

#[tokio::test]
async fn read_reply_and_stop_one_task_then_the_chat_then_all() {
    let mut specs = None;
    let s = TestServer::start_with(|cfg| specs = Some(HoldingAdapter::install(cfg))).await;
    let mut specs = specs.unwrap();
    let mut client = s.client().await;
    let c = company(&mut client, "Studio").await;
    let a = client
        .ok(
            "agents.create",
            json!({"company_id":c,"adapter":"claude_code","name":"Ada","title":"Write"}),
        )
        .await;
    let id = AgentId::from(a["agent"]["id"].as_str().unwrap());
    let db = s.server.store().company(&c).unwrap();
    let task = client
        .ok(
            "tasks.create",
            json!({"company_id":c,"title":"A long job","assignee_agent_id":id}),
        )
        .await;
    let work = next_run(&mut specs).await;
    run(&s, &["ask", "Ada", "How is it going?"], 0).await;
    let chat = next_run(&mut specs).await;
    assert!(chat.prompt.contains("How is it going?"));
    let runs = data(&s, &["running"]).await;
    assert_eq!(runs["running"].as_array().unwrap().len(), 2);
    assert!(run(&s, &["running"], 0).await.contains("A long job"));
    let item = db
        .flag_for_owner(
            AgentNoticeParams {
                agent_id: id,
                run_id: Some(work.run_id.as_str().into()),
                kind: AgentFlagKind::Question,
                title: "When?".into(),
                body: "Pick a date".into(),
                task_id: None,
                options: vec![],
                wait: false,
            },
            now_ms(),
        )
        .unwrap()
        .item;
    assert!(run(&s, &["inbox"], 0).await.contains("Pick a date"));
    assert_eq!(
        data(&s, &["inbox"]).await["items"][0]["id"],
        item.id.as_str()
    );
    run(&s, &["reply", item.id.as_str(), "Monday"], 0).await;
    assert!(db.get_inbox_item(&item.id).unwrap().done_at.is_some());
    let n = task["task"]["number"].to_string();
    for (target, run_id) in [(&n[..], work.run_id), ("Ada", chat.run_id)] {
        assert!(run(&s, &["stop", target], 0).await.contains(": 1."));
        timeout(PATIENCE, async {
            while db
                .get_run(&run_id.as_str().into())
                .unwrap()
                .finished_at
                .is_none()
            {
                tokio::task::yield_now().await;
            }
        })
        .await
        .unwrap();
    }
    run(&s, &["ask", "Ada", "Another question"], 0).await;
    next_run(&mut specs).await;
    assert!(run(&s, &["stop", "--all"], 0).await.contains(": 1."));
    s.stop().await;
}

#[tokio::test]
async fn full_payload_before_yes_recheck_and_no_shortcut_for_deletion() {
    let s = TestServer::start_unconnected().await;
    let mut client = s.client().await;
    let c = company(&mut client, "Studio").await;
    let db = s.server.store().company(&c).unwrap();
    let a=client.ok("agents.create",json!({"company_id":c,"adapter":"claude_code","name":"Ada","title":"Write","paused":true})).await;
    let id = AgentId::from(a["agent"]["id"].as_str().unwrap());
    let b=client.ok("agents.create",json!({"company_id":c,"adapter":"claude_code","name":"Bo","title":"Edit","reports_to":id,"paused":true})).await;
    let held = s.seed_run(&db, &id, None, None).await;
    let request = |kind: &str| ApprovalRequest {
        kind: kind.into(),
        title: "Review this".into(),
        details: "Owner's copy".into(),
        actor: format!("agent:{id}"),
        agent_id: id.clone(),
        run_id: held.id.clone(),
        task_id: None,
    };
    let body = format!("{} last words", "all the details ".repeat(550));
    let (a, _) = db
        .request_external_approval(
            &request("external_action"),
            &ExternalRequest {
                source_note_path: None,
                agent_id: id.to_string(),
                connector_id: "__browser__".into(),
                connector_name: "Browser".into(),
                tool: "browser_type".into(),
                exposed_name: "browser_type".into(),
                arguments: json!({"text":body,"field":"Name\x1b[2J"}),
                arguments_digest: "sample".into(),
                arguments_summary: "short summary".into(),
            },
        )
        .unwrap();
    let inbox = data(&s, &["inbox"]).await;
    let key = inbox["items"][0]["id"].as_str().unwrap();
    assert!(
        run(&s, &["approve", &key[..30], "--yes"], 2)
            .await
            .contains("full item ID")
    );
    for (answer, change, code) in [("y", false, 1), ("yes", true, 1), ("yes", false, 0)] {
        let mut child = command(&s, &["approve", key])
            .stdin(Stdio::piped())
            .spawn()
            .unwrap();
        let mut output = BufReader::new(child.stdout.take().unwrap());
        let mut shown = String::new();
        timeout(PATIENCE, async {
            while !shown.contains("Type yes") {
                assert_ne!(output.read_line(&mut shown).await.unwrap(), 0, "{shown}");
            }
        })
        .await
        .unwrap();
        assert!(shown.split_once("Type yes").unwrap().0.contains(&body));
        assert!(!shown.contains('\x1b'));
        assert_eq!(
            db.get_approval(&a.id).unwrap().status,
            ApprovalStatus::Pending
        );
        if change {
            let conn = rusqlite::Connection::open(
                s.server
                    .store()
                    .root()
                    .join("companies")
                    .join(c.as_str())
                    .join("company.sqlite"),
            )
            .unwrap();
            assert_eq!(
                conn.execute(
                    "UPDATE approvals SET details='Something else' WHERE id=?",
                    [a.id.as_str()]
                )
                .unwrap(),
                1
            );
        }
        child
            .stdin
            .take()
            .unwrap()
            .write_all(format!("{answer}\n").as_bytes())
            .await
            .unwrap();
        let result = timeout(PATIENCE, child.wait_with_output())
            .await
            .unwrap()
            .unwrap();
        assert_eq!(result.status.code(), Some(code), "{result:?}");
        if change {
            assert!(String::from_utf8_lossy(&result.stderr).contains("changed"));
        }
    }
    assert_eq!(
        db.get_approval(&a.id).unwrap().status,
        ApprovalStatus::Approved
    );
    let other = db.request_approval(&request("approval")).unwrap();
    run(&s, &["refuse", other.id.as_str(), "--yes"], 0).await;
    assert_eq!(
        db.get_approval(&other.id).unwrap().status,
        ApprovalStatus::Rejected
    );
    let delete = db
        .request_delete(
            &request("delete_agent"),
            &AgentId::from(b["agent"]["id"].as_str().unwrap()),
            3,
        )
        .unwrap();
    for verb in ["approve", "refuse"] {
        run(&s, &[verb, delete.id.as_str(), "--yes"], 2).await;
    }
    assert_eq!(
        db.get_approval(&delete.id).unwrap().status,
        ApprovalStatus::Pending
    );
    s.stop().await;
}
