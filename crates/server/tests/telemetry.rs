//! Usage statistics (`plan/54`): when a message is sent, what is in it, and that off is off.

mod common;

use std::time::Duration;

use common::TestServer;
use serde_json::{Value, json};
use tokio::sync::mpsc;
use zerohead_server::telemetry::TelemetryOptions;

/// A stand-in for zerohead.app that hands on every message it gets.
async fn site() -> (String, mpsc::UnboundedReceiver<Value>) {
    let (sender, messages) = mpsc::unbounded_channel();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/api/telemetry", listener.local_addr().unwrap());
    let app = axum::Router::new().route(
        "/api/telemetry",
        axum::routing::post(async move |body: axum::Json<Value>| {
            sender.send(body.0).unwrap();
            axum::http::StatusCode::NO_CONTENT
        }),
    );
    tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    (url, messages)
}

async fn server(url: String) -> TestServer {
    TestServer::start_unconnected_with(|config| {
        config.telemetry = TelemetryOptions {
            url: Some(url),
            why_not: None,
            first: Duration::ZERO,
            every: Duration::from_millis(10),
        };
    })
    .await
}

/// Several looks of the sender, each of which would send if it might.
async fn nothing_sent(messages: &mut mpsc::UnboundedReceiver<Value>) {
    let sent = tokio::time::timeout(Duration::from_millis(200), messages.recv()).await;
    assert!(sent.is_err(), "{sent:?}");
}

#[tokio::test]
async fn one_message_a_day_and_only_after_the_notice() {
    let (url, mut messages) = site().await;
    let test = server(url).await;
    let mut client = test.client().await;

    let status = client.ok("telemetry.status", json!({})).await;
    assert_eq!(status, json!({"enabled": true, "notice": true}));
    nothing_sent(&mut messages).await;

    let status = client
        .ok("telemetry.update", json!({"notice": "shown"}))
        .await;
    assert_eq!(status["notice"], true, "it stays until it is closed");
    let sent = tokio::time::timeout(Duration::from_secs(10), messages.recv())
        .await
        .unwrap()
        .unwrap();
    let mut fields: Vec<_> = sent.as_object().unwrap().keys().cloned().collect();
    fields.sort();
    assert_eq!(
        fields,
        [
            "agents",
            "asked",
            "companies",
            "features",
            "install_id",
            "opened",
            "platform",
            "runs",
            "runs_failed",
            "tools",
            "version"
        ]
    );
    let id = sent["install_id"].as_str().unwrap();
    assert!(id.len() == 36 && id.as_bytes()[14] == b'4', "{id}");
    nothing_sent(&mut messages).await;

    let status = client
        .ok("telemetry.update", json!({"notice": "closed"}))
        .await;
    assert_eq!(status["notice"], false);
    test.stop().await;
}

#[tokio::test]
async fn the_preview_counts_and_names_nothing() {
    let (url, _messages) = site().await;
    let test = server(url).await;
    let mut client = test.client().await;
    client
        .ok("telemetry.update", json!({"notice": "shown"}))
        .await;
    let company = client
        .ok("companies.create", json!({"name": "Secret Bakery"}))
        .await;
    client
        .ok(
            "tasks.create",
            json!({"company_id": company["company"]["id"], "title": "Secret bread"}),
        )
        .await;
    let preview = client.ok("telemetry.preview", json!({})).await;
    let message = &preview["message"];
    assert_eq!(
        (&message["companies"], &message["asked"], &message["runs"]),
        (&json!(1), &json!(1), &json!(0))
    );
    assert!(!preview.to_string().contains("Secret"), "{preview}");
    test.stop().await;
}

#[tokio::test]
async fn off_sends_nothing_and_forgets_the_id() {
    let (url, mut messages) = site().await;
    let test = server(url).await;
    let mut client = test.client().await;
    let off = client
        .ok("telemetry.update", json!({"enabled": false}))
        .await;
    assert_eq!(off, json!({"enabled": false, "notice": false}));
    nothing_sent(&mut messages).await;
    let preview = client.ok("telemetry.preview", json!({})).await;
    assert_eq!(preview["message"], Value::Null);
    assert!(
        test.server
            .store()
            .telemetry()
            .unwrap()
            .install_id
            .is_none()
    );

    client
        .ok("telemetry.update", json!({"enabled": true}))
        .await;
    assert!(messages.recv().await.is_some());
    let first = test.server.store().telemetry().unwrap().install_id;
    client.ok("telemetry.update", json!({"new_id": true})).await;
    assert_ne!(first, test.server.store().telemetry().unwrap().install_id);
    test.stop().await;
}

#[tokio::test]
async fn a_build_from_source_says_why_it_sends_nothing() {
    let test = TestServer::start_unconnected().await;
    let mut client = test.client().await;
    let status = client.ok("telemetry.status", json!({})).await;
    assert_eq!(status["notice"], false);
    assert!(status["why_not"].as_str().unwrap().contains("from source"));
    test.stop().await;
}
