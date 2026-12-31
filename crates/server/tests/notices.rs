//! Notices over `/ws` (`plan/55` §13): what push sends, for a program on this computer with no
//! push subscription. Nothing about them starts a run.

mod common;

use std::time::Duration;

use common::relay::Relayed;
use common::{Client, HoldingAdapter, TestServer, next_run};
use serde_json::{Value, json};
use zerohead_core::{CompanyId, NOTICES_API_LEVEL};

async fn create(client: &mut Client, method: &str, kind: &str, params: Value) -> String {
    client.ok(method, params).await[kind]["id"]
        .as_str()
        .unwrap()
        .to_owned()
}

async fn company(client: &mut Client, name: &str) -> String {
    create(client, "companies.create", "company", json!({"name": name})).await
}

/// The next notice of `kind`, its data only.
async fn notice(client: &mut Client, kind: &str) -> Value {
    loop {
        let frame = client.event_named("notice.posted").await;
        assert!(frame.get("company_id").is_none(), "an install event");
        if frame["data"]["kind"] == kind {
            return frame["data"].clone();
        }
    }
}

fn pending(server: &TestServer, company: &str) -> usize {
    let db = server.server.store().company(&CompanyId::from(company));
    db.unwrap().pending_wakeups().unwrap().len()
}

/// An agent asks the owner on its task, which is an alert.
fn ask(server: &TestServer, company: &str, agent: &str, task: &str, words: &str) {
    let id = CompanyId::from(company);
    let db = server.server.store().company(&id).unwrap();
    let agent = zerohead_core::Actor::Agent(zerohead_core::AgentId::from(agent));
    let task = zerohead_core::TaskId::from(task);
    db.add_comment(&task, &agent, words).unwrap();
    let blocked = zerohead_store::TaskPatch {
        status: Some(zerohead_core::TaskStatus::Blocked),
        ..Default::default()
    };
    let (_, task) = db
        .update_task_with_side_effects(&task, blocked, &agent)
        .unwrap();
    let event = zerohead_core::Event::TaskUpdated { task };
    server.server.engine().publish(&id, event);
}

/// A paused agent with a task.
async fn asker(client: &mut Client, company: &str) -> (String, String) {
    let ada = create(
        client,
        "agents.create",
        "agent",
        json!({"company_id": company, "name": "Ada", "title": "Writer", "adapter": "claude_code", "paused": true}),
    )
    .await;
    let task = json!({"company_id": company, "title": "The refund page", "assignee_agent_id": ada});
    let task = create(client, "tasks.create", "task", task).await;
    (ada, task)
}

#[tokio::test]
async fn a_listener_gets_the_state_of_each_company_then_what_changes() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;
    let first = company(&mut client, "First").await;
    let second = company(&mut client, "Second").await;

    let mut app = server.client().await;
    assert_eq!(app.ok("notices.listen", json!({})).await, json!({}));
    let mut seen = Vec::new();
    for _ in 0..2 {
        let live = notice(&mut app, "live").await;
        assert_eq!(live["state"], "quiet");
        assert_eq!((&live["title"], &live["body"]), (&json!(""), &json!("")));
        assert_eq!(live["navigate"], "/");
        seen.push(live["company_id"].as_str().unwrap().to_owned());
    }
    seen.sort();
    let mut both = vec![first.clone(), second];
    both.sort();
    assert_eq!(seen, both);
    // Asked again, nothing is said twice.
    app.ok("notices.listen", json!({})).await;

    let ada = create(
        &mut client,
        "agents.create",
        "agent",
        json!({"company_id": first, "name": "Ada", "title": "Writer", "adapter": "claude_code"}),
    )
    .await;
    let task = create(
        &mut client,
        "tasks.create",
        "task",
        json!({"company_id": first, "title": "Edit the page", "assignee_agent_id": ada}),
    )
    .await;
    next_run(&mut specs).await;
    let live = notice(&mut app, "live").await;
    assert_eq!(
        (&live["company_id"], &live["state"]),
        (&json!(first), &json!("working"))
    );
    assert_eq!(live["title"], "One agent is at work");
    assert!(
        live["body"].as_str().unwrap().starts_with("Ada · "),
        "{live}"
    );
    assert_eq!(live["navigate"], format!("/tasks/{task}"));
    server.stop().await;
}

#[tokio::test]
async fn an_alert_reaches_a_listener_without_any_push_subscription_and_wakes_nothing() {
    let server = TestServer::start().await;
    let mut client = server.client().await;
    assert!(
        server
            .server
            .store()
            .list_push_subscriptions()
            .unwrap()
            .is_empty()
    );
    let company = company(&mut client, "Asks").await;
    let mut app = server.client().await;
    app.ok("notices.listen", json!({})).await;
    let mut other = server.client().await;

    let (ada, task) = asker(&mut client, &company).await;
    let wakeups = pending(&server, &company);
    ask(
        &server,
        &company,
        &ada,
        &task,
        "Should we refund annual plans?",
    );

    assert_eq!(
        notice(&mut app, "alert").await,
        json!({
            "kind": "alert",
            "title": "Question",
            "body": "Ada asks: Should we refund annual plans?",
            // The card of the task, which was the first thing in Ada's chat.
            "navigate": format!("/chats/{ada}?at=1"),
        })
    );
    assert_eq!(
        pending(&server, &company),
        wakeups,
        "the alert woke nothing"
    );
    assert!(
        client.ok("runs.list", json!({"company_id": company})).await["runs"]
            .as_array()
            .unwrap()
            .is_empty()
    );
    // Only a connection that asked gets them.
    other.ok("companies.list", json!({})).await;
    assert!(other.no_event_within(Duration::ZERO).await);
    server.stop().await;
}

#[tokio::test]
async fn alerts_are_turned_off_for_one_device_and_tested_there_only() {
    let server = TestServer::start().await;
    // The app and its page are the same device, on two connections.
    let token = server.pair("Desktop app").await;
    let mut app = server.connect().await;
    app.ok("auth.login", json!({"token": token})).await;
    let mut page = server.connect().await;
    page.ok("auth.login", json!({"token": token})).await;
    let mut other = server.client().await;

    assert_eq!(
        page.ok("notices.status", json!({})).await,
        json!({"alerts": true, "listening": false})
    );
    page.fails("notices.test", json!({})).await;
    app.ok("notices.listen", json!({})).await;
    other.ok("notices.listen", json!({})).await;
    assert_eq!(
        page.ok("notices.status", json!({})).await["listening"],
        true
    );

    page.ok("notices.test", json!({})).await;
    let test = notice(&mut app, "alert").await;
    assert!(test["body"].as_str().unwrap().contains("test"), "{test}");

    assert_eq!(
        page.ok("notices.update", json!({"alerts": false})).await,
        json!({"alerts": false, "listening": true})
    );
    let company = company(&mut other, "Asks").await;
    let (ada, task) = asker(&mut other, &company).await;
    ask(&server, &company, &ada, &task, "While it is off?");
    notice(&mut other, "alert").await;
    page.ok("notices.update", json!({"alerts": true})).await;
    let (ada, task) = asker(&mut other, &company).await;
    ask(&server, &company, &ada, &task, "On again?");
    // The live status came all the time, the first alert never.
    let alert = notice(&mut app, "alert").await;
    assert_eq!(alert["body"], "Ada asks: On again?");
    server.stop().await;
}

#[tokio::test]
async fn a_session_through_the_relay_is_refused() {
    let server = TestServer::start().await;
    let mut relayed = Relayed::open(&server).await;
    for (method, params) in [
        ("notices.listen", json!({})),
        ("notices.status", json!({})),
        ("notices.update", json!({"alerts": false})),
        ("notices.test", json!({})),
    ] {
        let error = relayed.call(method, params).await.unwrap_err();
        assert_eq!(error.code, zerohead_core::ErrorCode::Conflict, "{error:?}");
    }
    server.stop().await;
}

#[tokio::test]
async fn an_app_can_tell_that_the_computer_has_notices() {
    const { assert!(zerohead_core::API_LEVEL >= NOTICES_API_LEVEL) };
    let server = TestServer::start().await;
    let mut socket = server.connect().await;
    socket.fails("notices.listen", json!({})).await;
    server.stop().await;
}
