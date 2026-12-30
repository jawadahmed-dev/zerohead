//! The keys of the commands (`zerohead_server::command_device`) against a service that answers wrongly.

use std::sync::{Arc, Mutex};

use axum::Json;
use axum::Router;
use axum::http::StatusCode;
use axum::routing::post;
use serde_json::{Value, json};
use zerohead_link::ConnectConfig;
use zerohead_link::account::from_base64url;
use zerohead_link::testing::TestApp;
use zerohead_server::command_device::{Change, CommandDevice};
use zerohead_trust::{Body, Entry, TrustList};

/// Sixth review, finding E. It fails. "Too many tries" and a plain "I do not know you" say nothing about
/// what was sent, and the apps keep it for those (`ServiceError.definite`). The commands forget it, so the
/// next one signs another entry for the same place, and both are good there (PROTOCOL.md §17.3).
#[tokio::test]
async fn an_answer_that_says_nothing_about_an_entry_does_not_free_its_place() {
    let mut wrong = Vec::new();
    for (status, code) in [(429, "rate_limited"), (401, "unauthenticated")] {
        let sent: Arc<Mutex<Vec<Vec<u8>>>> = Arc::default();
        let kept = sent.clone();
        let entries = move |Json(asked): Json<Value>| async move {
            let entry = from_base64url(asked["entries"][0].as_str().unwrap()).unwrap();
            let mut sent = kept.lock().unwrap();
            sent.push(entry);
            if sent.len() == 1 {
                let error = json!({"error": {"code": code, "message": "No", "details": {}}});
                return (StatusCode::from_u16(status).unwrap(), Json(error));
            }
            let zeros = "0".repeat(64);
            let list = json!({"list": {"id": zeros, "head": zeros, "count": 2}});
            (StatusCode::OK, Json(list))
        };
        let app = Router::new()
            .route(
                "/v1/trust/check",
                post(|| async { Json(json!({"ok": true})) }),
            )
            .route("/v1/trust/entries", post(entries));
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move { axum::serve(listener, app).await });

        let home = tempfile::tempdir().unwrap();
        let cfg = ConnectConfig::new(address.parse().unwrap()).unwrap();
        let mut device = CommandDevice::new(address.clone(), "u".into());
        let record = device.keys.record("Commands", "linux").unwrap();
        let start = Entry {
            number: 0,
            previous: [0; 32],
            at: 1,
            signer: record.id(),
            body: Body::Start {
                account_id: "u".into(),
                service: address,
                device: record,
                recovery_key: TestApp::new("Code").record().sign_key,
            },
        };
        let start = device.keys.sign(&start).unwrap();
        device.set_start(Some(&start));
        let list = TrustList::start(&start).unwrap();
        let body = || {
            let recovery_key = TestApp::new("Code").record().sign_key;
            vec![Body::Recovery { recovery_key }]
        };
        let first = device.publish(home.path(), &cfg, Change::Entries, &list, body());
        assert!(first.await.is_err());
        let forgotten = device.is_settled();
        let next = device.publish(home.path(), &cfg, Change::Entries, &list, body());
        let _ = next.await;
        let sent = sent.lock().unwrap();
        let read: Vec<_> = sent.iter().map(|one| Entry::parse(one).unwrap()).collect();
        let good = sent.iter().all(|one| list.clone().add(one).is_ok());
        if forgotten && read.len() == 2 && read[0].hash != read[1].hash && good {
            wrong.push(code);
        }
    }
    assert!(
        wrong.is_empty(),
        "two entries were signed for place 1 after: {wrong:?}"
    );
}
