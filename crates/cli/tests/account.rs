//! `zerohead sign-in`, `sign-out` and `devices`, the real program, beside a test server and with
//! the link crate's stand-in Connect service on loopback.

#[path = "../../server/tests/common/mod.rs"]
mod common;

use std::panic::AssertUnwindSafe;
use std::path::PathBuf;
use std::process::Stdio;
use std::time::Duration;

use common::{PATIENCE, TestServer};
use futures_util::FutureExt;
use serde_json::{Value, json};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use zerohead_link::account::{self, ApprovalKind, ApprovalState};
use zerohead_link::testing::{FakeService, TestApp, answer_approval};
use zerohead_link::{
    AccountInfo, AccountSession, ConnectConfig, generate_computer_keys, register_computer,
};
use zerohead_server::connect_link::{self, StoredLink};
use zerohead_trust::{HostRecord, Offer};

const SESSION: &str = "account-session-secret";

fn home(server: &TestServer) -> PathBuf {
    server.dir.path().join("data")
}

/// The program while it runs: what it said so far, and a person who answers it.
struct Talk {
    child: tokio::process::Child,
    said: String,
    read: usize,
}

impl Talk {
    fn start(server: &TestServer, args: &[&str]) -> Self {
        let child = tokio::process::Command::new(env!("CARGO_BIN_EXE_zerohead"))
            .arg("--home")
            .arg(home(server))
            .args(args)
            .env_remove("ZEROHEAD_AGENT_SESSION")
            .env_remove("ZEROHEAD_CONNECT_URL")
            .env("ZEROHEAD_COMPUTER_NAME", "PC")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()
            .unwrap();
        Self {
            child,
            said: String::new(),
            read: 0,
        }
    }

    /// Reads on until the program has said `words`, and returns what came before them since the
    /// last time.
    async fn hear(&mut self, words: &str) -> String {
        loop {
            if let Some(at) = self.said[self.read..].find(words) {
                let before = self.said[self.read..self.read + at].to_owned();
                self.read += at + words.len();
                return before;
            }
            let mut more = [0; 4096];
            let out = self.child.stdout.as_mut().unwrap();
            let count = tokio::time::timeout(PATIENCE, out.read(&mut more))
                .await
                .unwrap_or_else(|_| panic!("never said {words:?}: {}", self.said))
                .unwrap();
            if count == 0 {
                let mut error = String::new();
                let stderr = self.child.stderr.as_mut().unwrap();
                stderr.read_to_string(&mut error).await.unwrap();
                panic!("ended before {words:?}: {}\n{error}", self.said);
            }
            self.said += &String::from_utf8_lossy(&more[..count]);
        }
    }

    async fn say(&mut self, answer: &str) {
        let line = format!("{answer}\n");
        let stdin = self.child.stdin.as_mut().unwrap();
        stdin.write_all(line.as_bytes()).await.unwrap();
    }

    /// Everything it said, and whether it went well.
    async fn end(mut self) -> (bool, String) {
        drop(self.child.stdin.take());
        let rest = tokio::time::timeout(PATIENCE, self.child.wait_with_output())
            .await
            .expect("the program goes on")
            .unwrap();
        self.said += &String::from_utf8_lossy(&rest.stdout);
        self.said += &String::from_utf8_lossy(&rest.stderr);
        (rest.status.success(), self.said)
    }
}

async fn ran(server: &TestServer, args: &[&str]) -> String {
    let (ok, said) = Talk::start(server, args).end().await;
    assert!(ok, "{said}");
    said
}

async fn call(server: &TestServer, method: &str, params: Value) -> Value {
    let file = std::fs::read(home(server).join("access.json")).unwrap();
    let token = serde_json::from_slice::<Value>(&file).unwrap()["token"].clone();
    let mut client = server.connect().await;
    client.ok("auth.login", json!({ "token": token })).await;
    client.ok(method, params).await
}

async fn status(server: &TestServer) -> Value {
    call(server, "account.status", json!({})).await
}

fn spaced(number: &str) -> String {
    format!("{} {}", &number[..3], &number[3..])
}

#[tokio::test]
async fn a_phone_lets_this_computer_in_and_it_signs_out_again() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start_unconnected().await;

    let address = service.service();
    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let person = async {
        talk.hear("Phone approves this computer.").await;
        talk.hear("Is it ").await;
        let number = talk.hear("? Do they match?").await;
        talk.say("y").await;
        (number, talk.end().await)
    };
    let (shown, (number, (ok, said))) =
        tokio::join!(answer_approval(&cfg, &service, &phone), person);
    assert!(ok, "{said}");
    assert_eq!(number, spaced(&shown));
    assert!(!said.contains("zhc_") && !said.contains("zha_"), "{said}");
    let now = status(&server).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(service.sign_outs(), 1, "the session was only for this");
    assert!(!home(&server).join("cli-device.json").exists());

    let again = ran(&server, &["sign-in", "--url", &address]).await;
    assert!(again.contains(service.email()), "{again}");
    let devices = ran(&server, &["devices"]).await;
    assert!(
        devices.contains("Phone (android), may approve others"),
        "{devices}"
    );
    assert!(devices.contains("runs agents, this computer"), "{devices}");
    let (ok, said) = Talk::start(&server, &["devices", "approve"]).end().await;
    assert!(!ok && said.contains("on your phone"), "{said}");
    let (ok, said) = Talk::start(&server, &["disconnect"]).end().await;
    assert!(!ok && said.contains("zerohead sign-out"), "{said}");

    // The computer cannot sign the entry that takes it out: the phone has to.
    let out = ran(&server, &["sign-out", "--stop-agents"]).await;
    assert!(out.contains("Remove it on your phone"), "{out}");
    let now = status(&server).await;
    assert_eq!(now["state"], "none");
    assert_eq!(now["agents_held"], true);
    server.stop().await;
}

#[tokio::test]
async fn a_number_that_does_not_match_changes_nothing() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start_unconnected().await;
    let address = service.service();
    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let person = async {
        talk.hear("Do they match?").await;
        talk.say("n").await;
        talk.end().await
    };
    // The phone's side fails, because the request was taken back.
    let phones = AssertUnwindSafe(answer_approval(&cfg, &service, &phone)).catch_unwind();
    let (let_in, (ok, said)) = tokio::join!(phones, person);
    assert!(let_in.is_err() && !ok, "{said}");
    assert!(service.trust_list().hosts().is_empty());
    assert_eq!(service.computer_id(), None, "the place was given back");
    assert_eq!(status(&server).await["state"], "none");
    server.stop().await;
}

/// The first trusted device of an account from before is the command line, until an app is there.
#[tokio::test]
async fn the_first_computer_of_an_account_makes_way_for_its_own_app() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
    let keys = generate_computer_keys();
    let link = StoredLink {
        service_url: service.service(),
        computer: register_computer(&cfg, &session, "PC", &keys)
            .await
            .unwrap(),
        keys,
        account: AccountInfo {
            id: service.user_id().into(),
            email: service.email().into(),
            name: "Owner".into(),
        },
        linked_at: 1,
        list_id: None,
    };
    let computer_id = link.computer.computer_id.clone();
    let server = TestServer::start_unconnected_with(|config| {
        connect_link::save(&config.home, &link).unwrap();
    })
    .await;

    service.set_email_confirmed(false);
    let mut talk = Talk::start(&server, &["sign-in"]);
    talk.hear("The digits:").await;
    talk.say("123456").await;
    talk.hear("This is your recovery code.").await;
    talk.hear("\n\n  ").await;
    let code = talk.hear("\n").await;
    talk.hear("last five characters:").await;
    talk.say("wrong").await;
    talk.hear("Try again?").await;
    talk.say("y").await;
    talk.hear("last five characters:").await;
    talk.say(&code[code.len() - 5..]).await;
    let (ok, said) = talk.end().await;
    assert!(ok, "{said}");
    assert!(said.contains("devices approve --may-approve"), "{said}");
    let now = status(&server).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["computer_id"], *computer_id);
    let list = service.trust_list();
    assert_eq!((list.devices().len(), list.hosts().len()), (1, 1));
    let commands = list.devices()[0].record.clone();
    assert!(commands.name.contains("(commands)"));
    let file = std::fs::read_to_string(home(&server).join("cli-device.json")).unwrap();
    assert!(
        !file.contains(code.trim()),
        "the recovery code is kept nowhere"
    );

    // The service says without a signature that this device is gone, also while an entry of it is
    // on the way. Its keys stay.
    let path = home(&server).join("cli-device.json");
    let mut waits: Value = serde_json::from_str(&file).unwrap();
    waits["signed"] = json!({ "what": "entries", "entries": [waits["start"]] });
    service.set_claims_removed(true);
    for kept in [file.clone(), waits.to_string()] {
        std::fs::write(&path, &kept).unwrap();
        ran(&server, &["devices"]).await;
        assert_eq!(std::fs::read_to_string(&path).unwrap(), kept);
    }
    service.set_claims_removed(false);
    std::fs::write(&path, &file).unwrap();

    // The desktop app of this PC: it asks as a device that joins the computer that is there.
    let app = TestApp::new("PC");
    let record = app.keys.record("PC", "linux").unwrap();
    let ask = json!({ "service": service.service(), "app": account::hex(&record.id()) });
    let offered = call(&server, "account.host_offer", ask).await;
    assert_eq!(offered["computer_id"], *computer_id);
    let host = list.hosts()[0].record.clone();
    let offer = Offer {
        device: Some(record.clone()),
        host: Some(HostRecord {
            app: Some(record.id()),
            ..host.clone()
        }),
    }
    .encode();
    let mut talk = Talk::start(&server, &["devices", "approve", "--may-approve"]);
    talk.hear("Sign in on it now.").await;
    let random = [7; 32];
    let asked = account::ask_approval(
        &cfg,
        SESSION,
        &zerohead_trust::commitment(&offer, &random),
        ApprovalKind::Device,
        "PC",
        "linux",
    )
    .await
    .unwrap();
    talk.hear("Did you just start that?").await;
    talk.say("y").await;
    let every = Duration::from_millis(10);
    let approval = loop {
        let mine = account::my_approval(&cfg, asked.ticket()).await.unwrap();
        if let Some(approval) = mine.approval {
            break approval;
        }
        tokio::time::sleep(every).await;
    };
    let hash = app.keys.credential_hash();
    account::reveal_approval(&cfg, asked.ticket(), &offer, &random, Some(&hash))
        .await
        .unwrap();
    talk.hear("It is the app of ").await;
    talk.hear("Is it ").await;
    let number = talk.hear("? Do they match?").await;
    let ours = zerohead_trust::approval_number(&offer, &random, &approval);
    assert_eq!(number, spaced(&ours));
    talk.say("y").await;
    account::confirm_approval(&cfg, asked.ticket())
        .await
        .unwrap();
    talk.hear("Your app does it now.").await;
    let (ok, said) = talk.end().await;
    assert!(ok, "{said}");
    let mine = account::my_approval(&cfg, asked.ticket()).await.unwrap();
    assert_eq!(mine.state, ApprovalState::Approved);

    // One PC, one device.
    let list = service.trust_list();
    assert_eq!(list.devices().len(), 1);
    assert_eq!(list.devices()[0].record.id(), record.id());
    assert!(list.devices()[0].may_approve);
    let joined = &list.host(&computer_id).unwrap().record;
    assert_eq!(joined.app, Some(record.id()));
    assert_eq!((joined.epoch, joined.host_key), (host.epoch, host.host_key));
    assert!(!path.exists());

    // The list says that they were removed, so a copy of the keys goes too.
    std::fs::write(&path, &file).unwrap();
    call(&server, "account.sync", json!({})).await;
    ran(&server, &["devices"]).await;
    assert!(!path.exists());
    server.stop().await;
}

#[tokio::test]
async fn an_agent_may_use_none_of_it() {
    let server = TestServer::start_unconnected().await;
    for args in [
        &["sign-in"][..],
        &["sign-out"],
        &["devices"],
        &["devices", "approve"],
        &["devices", "choose"],
        &["access", "--json"],
    ] {
        let output = tokio::process::Command::new(env!("CARGO_BIN_EXE_zerohead"))
            .arg("--home")
            .arg(home(&server))
            .args(args)
            .env("ZEROHEAD_AGENT_SESSION", "session.json")
            .output()
            .await
            .unwrap();
        let said = String::from_utf8_lossy(&output.stderr);
        assert!(!output.status.success(), "{args:?}");
        assert!(said.contains("an agent cannot"), "{args:?}: {said}");
        assert!(output.stdout.is_empty());
    }
    server.stop().await;
}
