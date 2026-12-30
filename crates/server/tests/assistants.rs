//! Thread lifecycle, promotion and MCP guards for company chat tasks.

mod common;

use common::{Client, HoldingAdapter, TestServer, next_run, post};
use serde_json::{Value, json};

async fn mcp_tool(
    server: &TestServer,
    token: &str,
    name: &str,
    arguments: Value,
) -> Result<String, String> {
    let (status, body) = post(
        &server.url("/mcp"),
        Some(token),
        json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": name, "arguments": arguments}
        }),
    )
    .await;
    assert_eq!(status, 200, "{body}");
    let result = &body["result"];
    let text = result["content"][0]["text"].as_str().unwrap().to_owned();
    if result["isError"] == true {
        Err(text)
    } else {
        Ok(text)
    }
}

async fn setup_company(client: &mut Client) -> String {
    let company = client.ok("companies.create", json!({"name": "Acme"})).await;
    let company_id = company["company"]["id"].as_str().unwrap().to_owned();
    client
        .ok("events.subscribe", json!({"company_id": company_id}))
        .await;
    company_id
}

#[tokio::test]
async fn bot_thread_lifecycle_and_promotion() {
    let server = TestServer::start().await;
    let mut client = server.client().await;
    let company_id = setup_company(&mut client).await;

    let assistant = client
        .ok(
            "agents.create",
            json!({
                "company_id": company_id,
                "name": "Bo",
                "title": "Personal assistant",
                "adapter": "claude_code",
                "adapter_config": {"env": {"ZEROHEAD_FAKE_SCENARIO": "text_only"}},
                "independent": true,
            }),
        )
        .await["agent"]
        .clone();
    let assistant_id = assistant["id"].as_str().unwrap().to_owned();

    // The owner's own script takes tasks and does not chat.
    let script = client
        .ok(
            "agents.create",
            json!({
                "company_id": company_id,
                "name": "Script",
                "title": "Backup",
                "adapter": "process",
                "adapter_config": {"command": "true"},
            }),
        )
        .await["agent"]["id"]
        .clone();
    assert!(
        client
            .call(
                "bot_chats.create_thread",
                json!({"company_id":company_id,"agent_id":script,"key":"script"})
            )
            .await
            .is_err()
    );
    let words = "Plan my Thursday morning\nInclude a gym slot.";
    let created = client.thread(&company_id, &assistant_id, words).await;
    let thread_id = created["chat"]["task_id"].as_str().unwrap().to_owned();
    assert_eq!(created["entry"]["text"], words);

    // Wait for the assistant's reply run to finish.
    let finished = client.event_named("run.finished").await;
    assert_eq!(finished["data"]["run"]["status"], "succeeded");
    assert_eq!(finished["data"]["run"]["task_id"], thread_id);

    // Chat thread must NOT be auto-closed after the run finishes.
    let after_run = client
        .ok(
            "tasks.get",
            json!({"company_id": company_id, "task_id": thread_id}),
        )
        .await["task"]
        .clone();
    assert_eq!(after_run["status"], "in_progress");

    // Default tasks.list excludes chat threads; kind=chat or include_chat=true returns them.
    let work_tasks = client
        .ok("tasks.list", json!({"company_id": company_id}))
        .await["tasks"]
        .as_array()
        .unwrap()
        .clone();
    assert!(work_tasks.is_empty());
    let chat_tasks = client
        .ok(
            "tasks.list",
            json!({"company_id": company_id, "kind": "chat"}),
        )
        .await["tasks"]
        .as_array()
        .unwrap()
        .clone();
    // The thread, and the main chat it is under.
    assert_eq!(chat_tasks.len(), 2);
    assert!(chat_tasks.iter().any(|task| task["id"] == thread_id));

    let bot = client
        .ok(
            "bot_chats.open",
            json!({"company_id":company_id,"agent_id":assistant_id}),
        )
        .await;
    let listed = &bot["bot"]["threads"];
    assert_eq!(listed.as_array().unwrap().len(), 1);
    assert_eq!(listed[0]["task_id"], thread_id);
    assert!(listed[0]["title"].as_str().unwrap().contains("Thursday"));
    let sent=client.ok("bot_chats.send",json!({"company_id":company_id,"task_id":thread_id,"key":"follow-up","generation":created["chat"]["generation"],"body":"Move gym to 7am."})).await;
    assert_eq!(sent["entry"]["text"], "Move gym to 7am.");
    let finished2 = client.event_named("run.finished").await;
    assert_eq!(finished2["data"]["run"]["status"], "succeeded");

    let promoted=client.ok("bot_chats.make_task",json!({"company_id":company_id,"task_id":thread_id,"seq":sent["entry"]["seq"],"key":"promote"})).await["task"].clone();
    assert_eq!(promoted["kind"], "work");
    assert_eq!(promoted["title"], "Move gym to 7am.");
    assert!(promoted["assignee_agent_id"].is_null());

    // Chat thread stays open; work task now appears in default tasks.list.
    let work_tasks = client
        .ok("tasks.list", json!({"company_id": company_id}))
        .await["tasks"]
        .as_array()
        .unwrap()
        .clone();
    assert_eq!(work_tasks.len(), 1);
    assert_eq!(work_tasks[0]["id"], promoted["id"]);

    // Rename & archive thread, then reopen without waking.
    let at = json!({"company_id":company_id,"task_id":thread_id});
    let renamed = client
        .ok(
            "bot_chats.rename",
            json!({"company_id":company_id,"task_id":thread_id,"title":"Thursday schedule"}),
        )
        .await;
    assert_eq!(renamed["chat"]["title"], "Thursday schedule");
    assert_eq!(
        client.ok("bot_chats.archive", at.clone()).await["archived"],
        true
    );
    let archived = client
        .ok(
            "bot_chats.archived_threads",
            json!({"company_id":company_id,"agent_id":assistant_id}),
        )
        .await;
    assert_eq!(archived["threads"][0]["task_id"], thread_id);
    client.ok("bot_chats.restore", at.clone()).await;
    assert_eq!(
        client.ok("tasks.get", at).await["task"]["status"],
        "in_progress"
    );

    server.stop().await;
}

#[tokio::test]
async fn mcp_refuses_task_set_status_on_chat_and_task_list_mine_excludes_chats() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(HoldingAdapter::install(config));
        config.engine.max_runs = 2;
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;
    let company_id = setup_company(&mut client).await;

    let assistant = client
        .ok(
            "agents.create",
            json!({
                "company_id": company_id,
                "name": "Bo",
                "title": "Personal assistant",
                "adapter": "claude_code",
                "independent": true,
            }),
        )
        .await["agent"]
        .clone();
    let assistant_id = assistant["id"].as_str().unwrap().to_owned();

    // Create one chat thread; HoldingAdapter holds the run so we can inspect prompt & call MCP tools.
    let created = client
        .thread(&company_id, &assistant_id, "Check my tasks")
        .await;
    let thread_id = &created["chat"]["task_id"];
    let spec = next_run(&mut specs).await;
    assert!(
        spec.prompt
            .contains("This is a thread, one of your chats with the owner."),
        "{}",
        spec.prompt
    );
    assert!(spec.prompt.contains("Check my tasks"), "{}", spec.prompt);

    let token = spec.mcp.unwrap().token;

    // task_set_status must refuse chat threads.
    let err = mcp_tool(
        &server,
        &token,
        "task_set_status",
        json!({"task_id": thread_id, "status": "done"}),
    )
    .await
    .unwrap_err();
    assert!(
        err.contains("chat thread"),
        "expected chat thread refusal, got: {err}"
    );

    // task_list_mine must exclude chat threads.
    let mine = mcp_tool(&server, &token, "task_list_mine", json!({}))
        .await
        .unwrap();
    let parsed: Vec<Value> = serde_json::from_str(&mine).unwrap();
    assert!(
        parsed.is_empty(),
        "task_list_mine should exclude chat threads: {parsed:?}"
    );

    server.stop().await;
}

#[tokio::test]
async fn tasks_create_refuses_chat_kind_and_chat_preserves_indentation() {
    let server = TestServer::start().await;
    let mut client = server.client().await;
    let company_id = setup_company(&mut client).await;

    let assistant = client
        .ok(
            "agents.create",
            json!({
                "company_id": company_id,
                "name": "Bo",
                "title": "Assistant",
                "adapter": "claude_code",
                "independent": true,
                "paused": true,
            }),
        )
        .await;
    let agent_id = assistant["agent"]["id"].as_str().unwrap().to_owned();

    let err = client
        .call(
            "tasks.create",
            json!({
                "company_id": company_id,
                "title": "Bad chat",
                "kind": "chat",
                "assignee_agent_id": agent_id,
            }),
        )
        .await
        .unwrap_err();
    assert!(
        err.message.contains("bot_chats.create_thread"),
        "expected refusal pointing to bot_chats.create_thread, got: {err:?}"
    );

    let indented = "    fn main() {\n        println!(\"hi\");\n    }";
    let created = client.thread(&company_id, &agent_id, indented).await;
    assert_eq!(created["entry"]["text"], indented);
    let follow_up = "  - item 1\n    - nested";
    let sent=client.ok("bot_chats.send",json!({"company_id":company_id,"task_id":created["chat"]["task_id"],"generation":created["chat"]["generation"],"body":follow_up,"key":"follow-up"})).await;
    assert_eq!(sent["entry"]["text"], follow_up);

    server.stop().await;
}
