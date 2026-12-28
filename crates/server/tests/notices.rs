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

    let ada = create(
        &mut client,
        "agents.create",
        "agent",
        json!({"company_id": company, "name": "Ada", "title": "Writer", "adapter": "claude_code", "paused": true}),
    )
    .await;
    let task = create(
        &mut client,
        "tasks.create",
        "task",
        json!({"company_id": company, "title": "The refund page", "assignee_agent_id": ada}),
    )
    .await;
    let wakeups = pending(&server, &company);
    let id = CompanyId::from(company.as_str());
    let db = server.server.store().company(&id).unwrap();
    let agent = zerohead_core::Actor::Agent(zerohead_core::AgentId::from(ada.as_str()));
    let task_id = zerohead_core::TaskId::from(task.as_str());
    db.add_comment(&task_id, &agent, "Should we refund annual plans?")
        .unwrap();
    let blocked = zerohead_store::TaskPatch {
        status: Some(zerohead_core::TaskStatus::Blocked),
        ..Default::default()
    };
    let (_, updated) = db
        .update_task_with_side_effects(&task_id, blocked, &agent)
        .unwrap();
    let event = zerohead_core::Event::TaskUpdated { task: updated };
    server.server.engine().publish(&id, event);

    assert_eq!(
        notice(&mut app, "alert").await,
        json!({
            "kind": "alert",
            "title": "Question",
            "body": "Ada asks: Should we refund annual plans?",
            "navigate": format!("/tasks/{task}"),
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
async fn a_session_through_the_relay_is_refused() {
    let server = TestServer::start().await;
    let mut relayed = Relayed::open(&server).await;
    let error = relayed.call("notices.listen", json!({})).await.unwrap_err();
    assert_eq!(error.code, zerohead_core::ErrorCode::Conflict, "{error:?}");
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
