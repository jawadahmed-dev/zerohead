//! The keys of the commands (`zerohead_server::command_device`) against a service that answers wrongly.

use std::sync::{Arc, Mutex};

use axum::Json;
use axum::Router;
use axum::http::StatusCode;
use axum::routing::{get, post};
use serde_json::{Value, json};
use zerohead_link::ConnectConfig;
use zerohead_link::account::{AccountError, base64url, from_base64url};
use zerohead_link::testing::TestApp;
use zerohead_server::command_device::{Change, CommandDevice, CommandDeviceError};
use zerohead_trust::{Body, Entry, TrustList};

/// "Too many tries" and a plain "I do not know you" say nothing about what was sent. After reopening
/// there must still be only one signed entry for that place (PROTOCOL.md §17.3).
#[tokio::test]
async fn an_answer_that_says_nothing_about_an_entry_does_not_free_its_place() {
    for (status, code) in [
        (429, "rate_limited"),
        (408, "timeout"),
        (403, "forbidden"),
        (404, "missing"),
        (401, "unauthenticated"),
        (401, "device_removed"),
        (403, "plan_limit_exceeded"),
        (404, "approval_not_found"),
        (429, "approval_not_found"),
        (409, "list_moved"),
    ] {
        let sent: Arc<Mutex<Vec<Vec<u8>>>> = Arc::default();
        let kept = sent.clone();
        let entries = move |Json(asked): Json<Value>| async move {
            let entry = from_base64url(asked["entries"][0].as_str().unwrap()).unwrap();
            let mut sent = kept.lock().unwrap();
            sent.push(entry);
            if sent.len() == 1 || status == 401 {
                let error = json!({"error": {"code": code, "message": "No", "details": {}}});
                return (StatusCode::from_u16(status).unwrap(), Json(error));
            }
            let zeros = "0".repeat(64);
            let list = json!({"list": {"id": zeros, "head": zeros, "count": 2}});
            (StatusCode::OK, Json(list))
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());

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
        let zeros = "0".repeat(64);
        let page = json!({"list": {"id": zeros, "head": zeros, "count": 1}, "account_id": "u", "entries": [base64url(&start)]});
        let app = Router::new()
            .route("/v1/trust", get(move || async move { Json(page) }))
            .route(
                "/v1/trust/check",
                post(|| async { Json(json!({"ok": true})) }),
            )
            .route("/v1/trust/entries", post(entries));
        tokio::spawn(async move { axum::serve(listener, app).await });
        let body = || {
            let recovery_key = TestApp::new("Code").record().sign_key;
            vec![Body::Recovery { recovery_key }]
        };
        let first = device.publish(home.path(), &cfg, Change::Entries, &list, body());
        assert!(first.await.is_err());
        let mut device = CommandDevice::load(home.path()).unwrap().unwrap();
        if matches!(
            (status, code),
            (403, "plan_limit_exceeded") | (404, "approval_not_found")
        ) {
            assert!(device.is_settled(), "{code}");
            continue;
        }
        assert!(!device.is_settled(), "{status} {code}");
        assert!(
            device
                .publish(home.path(), &cfg, Change::Entries, &list, body())
                .await
                .is_err()
        );
        assert_eq!(sent.lock().unwrap().len(), 1);
        let settled = device.settle(home.path(), &cfg).await;
        match code {
            "device_removed" => assert!(matches!(settled, Err(CommandDeviceError::Removed))),
            "unauthenticated" => assert!(matches!(
                settled,
                Err(CommandDeviceError::Service(AccountError::Unauthenticated))
            )),
            _ => settled.unwrap(),
        }
        assert_eq!(device.is_settled(), status != 401);
        assert!(
            device
                .publish(home.path(), &cfg, Change::Entries, &list, body())
                .await
                .is_err()
        );
        let sent = sent.lock().unwrap();
        assert_eq!(sent.len(), 2);
        assert_eq!(sent[0], sent[1], "{status} {code}");
        list.clone().add(&sent[0]).unwrap();
    }
}
