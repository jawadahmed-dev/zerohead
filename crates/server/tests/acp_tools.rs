//! Tools that speak the Agent Client Protocol, from Agent tools to a finished task (`plan/61` §16),
//! with the stand-in. No real tool is looked for or started.

mod common;

use common::{PATIENCE, TestServer};
use serde_json::{Value, json};

fn fake() -> String {
    zerohead_fake_agent::binary_path()
        .to_string_lossy()
        .into_owned()
}

async fn why(client: &mut common::Client, method: &str, params: Value) -> String {
    client.call(method, params).await.unwrap_err().message
}

async fn tools(client: &mut common::Client) -> Vec<Value> {
    client.ok("harness.list", json!({})).await["harnesses"]
        .as_array()
        .unwrap()
        .clone()
}

async fn agent(client: &mut common::Client, adapter: &str, config: Value) -> (Value, Value) {
    let company = client.ok("companies.create", json!({"name": "Acme"})).await["company"].clone();
    let agent = client
        .ok(
            "agents.create",
            json!({"company_id": company["id"], "name": "Ada", "title": "Engineer",
                "adapter": adapter, "adapter_config": config}),
        )
        .await["agent"]
        .clone();
    (company, agent)
}

#[tokio::test]
async fn the_list_says_what_each_tool_needs_before_it_is_chosen() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let list = tools(&mut client).await;
    let names: Vec<_> = list[6..]
        .iter()
        .map(|tool| tool["label"].as_str().unwrap())
        .collect();
    assert_eq!(
        names,
        [
            "Gemini CLI",
            "Grok Build",
            "GitHub Copilot",
            "goose",
            "Qwen Code",
            "Kimi Code",
            "Mistral Vibe",
            "Another program"
        ]
    );
    for tool in &list[6..] {
        assert_eq!(tool["state"], "not_installed");
        assert!(!tool["notes"].as_array().unwrap().is_empty(), "{tool}");
        assert!(
            tool["install"]["vendor_url"]
                .as_str()
                .unwrap()
                .starts_with("https://")
        );
    }
    assert_eq!(list[13]["install"]["supported"], false);
}

#[tokio::test]
async fn a_connected_tool_works_on_a_task_with_zeroheads_tools() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let connected = client
        .ok(
            "harness.connect",
            json!({"harness": "acp_gemini", "path": fake()}),
        )
        .await["harness"]
        .clone();
    assert_eq!(connected["state"], "connected");
    assert_eq!(connected["version"], "1.0.0");
    assert_eq!(connected["check"]["sign_in"], "signed_in");
    assert_eq!(connected["abilities"]["pictures"], true);
    // Still known when nobody looked since.
    let models = client
        .ok(
            "harness.models",
            json!({"harness": "acp_gemini", "refresh": true}),
        )
        .await["catalogs"][0]
        .clone();
    assert_eq!(models["models"][1]["id"], "large");
    assert_eq!(
        models["models"][1]["effort_levels"],
        json!(["low", "medium", "high"])
    );

    let config = json!({"model": "large", "env": {"ZEROHEAD_FAKE_SCENARIO": "complete_task"}});
    let (company, agent) = agent(&mut client, "acp_gemini", config).await;
    let task = client
        .ok(
            "tasks.create",
            json!({"company_id": company["id"], "title": "Ship it", "assignee_agent_id": agent["id"]}),
        )
        .await["task"]
        .clone();
    let deadline = tokio::time::Instant::now() + PATIENCE;
    loop {
        let now = client
            .ok(
                "tasks.get",
                json!({"company_id": company["id"], "task_id": task["id"]}),
            )
            .await;
        if now["task"]["status"] == "done" {
            break;
        }
        assert!(tokio::time::Instant::now() < deadline, "{now}");
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    }
}

#[tokio::test]
async fn a_program_nobody_knows_is_connected_by_its_path_and_goes_by_its_own_name() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let other = |more: Value| {
        let mut params = json!({"harness": "acp_other", "path": fake()});
        for (key, value) in more.as_object().unwrap() {
            params[key] = value.clone();
        }
        params
    };
    let refused = why(
        &mut client,
        "harness.connect",
        json!({"harness": "acp_other"}),
    )
    .await;
    assert!(refused.contains("Say where the program is"), "{}", refused);
    why(
        &mut client,
        "harness.connect",
        other(json!({"args": ["two\nlines"]})),
    )
    .await;
    let refused = why(
        &mut client,
        "harness.connect",
        json!({"harness": "acp_gemini", "path": fake(), "args": ["x"]}),
    )
    .await;
    assert!(refused.contains("zerohead knows how"), "{}", refused);
    let newer = why(
        &mut client,
        "harness.connect",
        other(json!({"args": ["acp", "--set=ZEROHEAD_FAKE_ACP_VERSION=2"]})),
    )
    .await;
    assert!(newer.contains("it needs a newer zerohead"), "{}", newer);

    let tool = client
        .ok("harness.connect", other(json!({"args": ["acp"]})))
        .await["harness"]
        .clone();
    assert_eq!(tool["label"], "Stand-in");
    assert!(
        tool["notes"][0]
            .as_str()
            .unwrap()
            .starts_with("zerohead does not know this program")
    );

    // It is started with the same words, also after it was disconnected in between.
    client
        .ok("harness.disconnect", json!({"harness": "acp_other"}))
        .await;
    client.ok("harness.connect", other(json!({}))).await;
    let (company, agent) = agent(&mut client, "acp_other", json!({})).await;
    client
        .ok(
            "agents.run_now",
            json!({"company_id": company["id"], "agent_id": agent["id"]}),
        )
        .await;
    let deadline = tokio::time::Instant::now() + PATIENCE;
    loop {
        let runs = client
            .ok("runs.list", json!({"company_id": company["id"]}))
            .await;
        let run = &runs["runs"][0];
        if run["status"] == "succeeded" {
            break;
        }
        assert_ne!(run["status"], "failed", "{run}");
        assert!(tokio::time::Instant::now() < deadline, "{runs}");
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    }
}

/// The names come from the server itself, so a run that asks is not asked about zerohead's own tools.
#[tokio::test]
async fn an_agent_that_asks_uses_the_tools_it_was_given_without_a_question() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    client
        .ok(
            "harness.connect",
            json!({"harness": "acp_qwen", "path": fake()}),
        )
        .await;
    let config = json!({"permission": "ask", "env": {"ZEROHEAD_FAKE_SCENARIO": "ask_ours"}});
    let (company, agent) = agent(&mut client, "acp_qwen", config).await;
    client
        .ok(
            "agents.run_now",
            json!({"company_id": company["id"], "agent_id": agent["id"]}),
        )
        .await;
    let deadline = tokio::time::Instant::now() + PATIENCE;
    let run = loop {
        let runs = client
            .ok("runs.list", json!({"company_id": company["id"]}))
            .await;
        let run = runs["runs"][0].clone();
        if !run["finished_at"].is_null() {
            break run;
        }
        assert!(tokio::time::Instant::now() < deadline, "{runs}");
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    };
    assert_eq!(run["result_text"], "The answer was once.", "{run}");
    let asked = client
        .ok("approvals.list", json!({"company_id": company["id"]}))
        .await;
    assert_eq!(asked["approvals"], json!([]));
}

#[tokio::test]
async fn the_owner_reads_every_word_and_no_agent_may_change_that_it_asks() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    client
        .ok(
            "harness.connect",
            json!({"harness": "acp_gemini", "path": fake()}),
        )
        .await;
    let config = json!({"permission": "ask", "env": {"ZEROHEAD_FAKE_SCENARIO": "ask",
        "ZEROHEAD_FAKE_ASK_LONG": "1"}});
    let (company, agent) = agent(&mut client, "acp_gemini", config).await;
    assert_eq!(agent["adapter_config"]["permission"], "ask");
    client
        .ok(
            "agents.run_now",
            json!({"company_id": company["id"], "agent_id": agent["id"]}),
        )
        .await;
    let deadline = tokio::time::Instant::now() + PATIENCE;
    let asked = loop {
        let list = client
            .ok(
                "approvals.list",
                json!({"company_id": company["id"], "status": "pending"}),
            )
            .await;
        if let Some(asked) = list["approvals"].get(0) {
            break asked.clone();
        }
        assert!(tokio::time::Instant::now() < deadline);
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    };
    let payload = client
        .ok(
            "approvals.payload",
            json!({"company_id": company["id"], "approval_id": asked["id"], "whole": true}),
        )
        .await;
    assert_eq!(payload["more"], false);
    assert_eq!(payload["parts"][0]["label"], "Command");
    let command = payload["parts"][0]["text"].as_str().unwrap();
    assert!(command.starts_with("write xx") && command.ends_with("x end-of-it"));
    assert!(command.len() > 30_000);
    client
        .ok(
            "approvals.decide",
            json!({"company_id": company["id"], "approval_id": asked["id"], "decision": "rejected"}),
        )
        .await;

    let bad = why(
        &mut client,
        "agents.update",
        json!({"company_id": company["id"], "agent_id": agent["id"],
                "adapter_config": {"permission": "never"}}),
    )
    .await;
    assert!(bad.contains("permission"), "{}", bad);
}

#[tokio::test]
async fn a_sign_in_that_opens_on_the_computer_says_so() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    // The stand-in is signed in, so the sign-in is over at once and nothing is opened.
    let list = tools(&mut client).await;
    let can: Vec<_> = list
        .iter()
        .filter(|tool| tool["can_sign_in"] == true)
        .map(|tool| tool["harness"].as_str().unwrap().to_owned())
        .collect();
    assert_eq!(
        can,
        [
            "claude_code",
            "codex",
            "cursor",
            "antigravity",
            "acp_gemini",
            "acp_grok",
            "acp_copilot",
            "acp_kimi",
            "acp_vibe"
        ]
    );
    let refused = why(
        &mut client,
        "harness.sign_in_start",
        json!({"harness": "acp_goose"}),
    )
    .await;
    assert!(refused.contains("need a terminal"), "{}", refused);
}
