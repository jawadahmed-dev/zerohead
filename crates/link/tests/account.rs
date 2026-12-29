//! Accounts with a trust list, against the stand-in service (PROTOCOL.md §17, §18).

use std::sync::{Arc, Mutex};
use std::time::Duration;

use tokio::sync::Notify;
use zerohead_link::account::{self, AccountError, AppKeys, ApprovalKind, ApprovalState};
use zerohead_link::testing::{FakeService, TestApp, answer_approval};
use zerohead_link::{
    AccountSession, ConnectConfig, DEVICE_NOT_APPROVED, DeviceHello, DevicePins, Judgement, Link,
    LinkStatus, generate_computer_keys, register_computer,
};
use zerohead_trust::{Body, HostRecord, Offer, TrustList};

const SESSION: &str = "account-session-secret";
const PATIENCE: Duration = Duration::from_secs(5);

async fn service() -> (FakeService, ConnectConfig) {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    (service, cfg)
}

#[tokio::test]
async fn a_list_begins_once_and_is_read_from_any_place() {
    let (service, cfg) = service().await;
    service.set_email_confirmed(false);
    let app = TestApp::new("Phone");
    let me = account::me(&cfg, SESSION).await.unwrap();
    assert!(!me.email_confirmed);
    let entry = app.start_entry(&me.id, &service.service());
    let start = |entry: Vec<u8>| {
        let (cfg, hash) = (cfg.clone(), app.keys.credential_hash());
        async move { account::start_trust(&cfg, SESSION, &entry, &hash, None).await }
    };
    let refused = start(entry.clone()).await.unwrap_err();
    assert_eq!(refused.code(), Some("email_not_confirmed"));
    assert!(account::send_email_code(&cfg, SESSION).await.unwrap());
    account::confirm_email(&cfg, SESSION, "123456")
        .await
        .unwrap();
    start(entry).await.unwrap();

    // The device's own credential works from here on, and only its hash was ever sent.
    let credential = app.keys.credential();
    assert_eq!(account::me(&cfg, credential).await.unwrap().id, me.id);
    for number in 0..205 {
        let other = TestApp::new(&format!("Phone {number}"));
        service.let_in(&app, &other, false);
    }
    let (head, entries) = account::read_whole_trust(&cfg, credential)
        .await
        .unwrap()
        .unwrap();
    let list = TrustList::verify(entries.iter().map(Vec::as_slice)).unwrap();
    assert_eq!((list.head(), list.len() as u32), (head.head, head.count));
    assert_eq!(list.len(), 206, "more than one answer holds");

    service.set_down(true);
    assert_eq!(
        account::read_trust(&cfg, credential, None).await,
        Err(AccountError::Unreachable)
    );
}

#[tokio::test]
async fn a_computer_is_let_in_with_the_same_number_on_both_sides() {
    let (service, cfg) = service().await;
    let app = TestApp::new("Phone");
    service.start_list(&app);
    let keys = generate_computer_keys();
    let computer = account::reserve_computer(&cfg, SESSION, "NAS", &keys.public_key, "server-1")
        .await
        .unwrap();
    assert_eq!(computer.state, "waiting");
    let offer = Offer {
        device: None,
        host: Some(HostRecord {
            server_id: "server-1".into(),
            host_key: keys.public_key.clone().try_into().unwrap(),
            computer_id: computer.computer_id.clone(),
            epoch: 4,
            name: "NAS".into(),
            platform: "linux".into(),
            app: None,
        }),
    }
    .encode();
    let random = [7; 32];
    let asked = account::ask_approval(
        &cfg,
        &computer.credential,
        &zerohead_trust::commitment(&offer, &random),
        ApprovalKind::Host,
        "NAS",
        "linux",
    )
    .await
    .unwrap();
    let asker = async {
        let approval = loop {
            let mine = account::my_approval(&cfg, asked.ticket()).await.unwrap();
            if let Some(approval) = mine.approval {
                break approval;
            }
            tokio::time::sleep(Duration::from_millis(10)).await;
        };
        account::reveal_approval(&cfg, asked.ticket(), &offer, &random, None)
            .await
            .unwrap();
        let number = zerohead_trust::approval_number(&offer, &random, &approval);
        account::confirm_approval(&cfg, asked.ticket())
            .await
            .unwrap();
        while account::my_approval(&cfg, asked.ticket())
            .await
            .unwrap()
            .state
            != ApprovalState::Approved
        {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
        number
    };
    let (theirs, ours) = tokio::join!(answer_approval(&cfg, &service, &app), asker);
    assert_eq!(theirs, ours);
    let list = service.trust_list();
    assert_eq!(list.host(&computer.computer_id).unwrap().record.epoch, 4);
}

/// Thinks about each device until it is told to go on, and takes only the one it knows.
struct Slow {
    known: Vec<u8>,
    go: Arc<Notify>,
    seen: Mutex<Vec<DeviceHello>>,
    told: Notify,
}

impl DevicePins for Slow {
    fn judge(self: Arc<Self>, hello: DeviceHello) -> Judgement {
        Box::pin(async move {
            self.go.notified().await;
            let known = self.known == hello.public_key;
            self.seen.lock().unwrap().push(hello);
            if known {
                Ok(())
            } else {
                Err(DEVICE_NOT_APPROVED)
            }
        })
    }
    fn account_changed(&self) {
        self.told.notify_one();
    }
    fn get(&self, _: &str) -> Option<Vec<u8>> {
        None
    }
    fn pin(&self, _: &str, _: &[u8]) {}
    fn is_refused(&self, _: &str) -> bool {
        false
    }
}

#[tokio::test]
async fn a_device_waits_for_the_answer_and_loses_nothing_it_sent() {
    let (service, cfg) = service().await;
    let (known, stranger) = (TestApp::new("Known"), TestApp::new("Stranger"));
    let keys = generate_computer_keys();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
    let computer = register_computer(&cfg, &session, "PC", &keys)
        .await
        .unwrap();
    service.start_list(&known);
    let pins = Arc::new(Slow {
        known: known.keys.agreement_keys().public_key.clone(),
        go: Arc::new(Notify::new()),
        seen: Mutex::default(),
        told: Notify::new(),
    });
    let (link, mut sessions) = Link::start(cfg, computer.clone(), keys.clone(), pins.clone());
    tokio::time::timeout(PATIENCE, async {
        while link.status() != LinkStatus::Online || !service.computer_online() {
            tokio::time::sleep(Duration::from_millis(5)).await;
        }
    })
    .await
    .unwrap();

    let entries = service.trust_entries();
    let head = service.trust_list().head();
    let mut channel = service.connect_app(&known, Some(head), &entries);
    channel.send(b"one");
    channel.send(b"two");
    pins.go.notify_one();
    let mut session = tokio::time::timeout(PATIENCE, sessions.recv())
        .await
        .unwrap()
        .unwrap();
    assert_eq!(session.public_key, known.keys.agreement_keys().public_key);
    assert_eq!(session.incoming.recv().await.unwrap(), b"one");
    assert_eq!(session.incoming.recv().await.unwrap(), b"two");
    session.outgoing.send(b"three".to_vec()).await.unwrap();
    assert_eq!(channel.recv(PATIENCE).await.unwrap(), b"three");
    {
        let seen = pins.seen.lock().unwrap();
        assert_eq!(seen[0].trust_head, Some(head));
        assert_eq!(seen[0].trust_entries, entries);
    }

    let mut channel = service.connect_app(&stranger, None, &[]);
    pins.go.notify_one();
    assert_eq!(
        channel.closed_with(PATIENCE).await,
        Some((4401, DEVICE_NOT_APPROVED.into()))
    );

    // The service says that something changed, and nothing about what.
    service.sign(
        &known,
        Body::Host(HostRecord {
            server_id: "server-1".into(),
            host_key: keys.public_key.clone().try_into().unwrap(),
            computer_id: computer.computer_id.clone(),
            epoch: 1,
            name: "PC".into(),
            platform: "linux".into(),
            app: None,
        }),
    );
    tokio::time::timeout(PATIENCE, pins.told.notified())
        .await
        .unwrap();
    link.shutdown().await;
}

#[test]
fn the_keys_of_an_app_make_the_record_that_a_list_keeps() {
    let keys = AppKeys::generate();
    let record = keys.record("This computer", "linux").unwrap();
    assert_eq!(Some(record.id()), keys.id());
    assert_eq!(record.agree_key[..], keys.agreement_keys().public_key[..]);
}
