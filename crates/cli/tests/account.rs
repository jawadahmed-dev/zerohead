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
use zerohead_trust::{Body, DeviceRecord, HostRecord, Offer, TrustList};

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
        // Without an address and a link it would go to the real service.
        if args[0] == "sign-in" && !args.contains(&"--url") {
            let link = connect_link::path(&home(server));
            let link = std::fs::read_to_string(link).unwrap_or_default();
            assert!(link.contains("http://127.0.0.1:"), "give it a --url");
        }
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
        let mut out = self.child.stdout.take().unwrap();
        let mut errors = self.child.stderr.take().unwrap();
        let (mut said, mut wrong) = (Vec::new(), Vec::new());
        let rest = async {
            let both = tokio::join!(out.read_to_end(&mut said), errors.read_to_end(&mut wrong));
            both.0.and(both.1).unwrap();
            self.child.wait().await.unwrap()
        };
        let ended = tokio::time::timeout(PATIENCE, rest).await;
        self.said += &String::from_utf8_lossy(&said);
        self.said += &String::from_utf8_lossy(&wrong);
        let ended = ended.unwrap_or_else(|_| panic!("the program goes on: {}", self.said));
        (ended.success(), self.said)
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

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn restored_work_can_be_started_with_commands_alone() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let mut server = TestServer::start_unconnected().await;
    let address = service.service();
    for restored in [false, true] {
        let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
        let person = async {
            talk.hear("Do they match?").await;
            talk.say("y").await;
            talk.end().await
        };
        let (_, (ok, said)) = tokio::join!(answer_approval(&cfg, &service, &phone), person);
        assert!(ok, "{said}");
        if !restored {
            let source = std::sync::Arc::new(
                zerohead_store::Store::open(server.dir.path().join("source")).unwrap(),
            );
            source.create_company("Example").unwrap();
            let file = server.dir.path().join("copy.age");
            let password = zerohead_store::new_token();
            let progress = zerohead_backup::Progress {
                cancelled: &std::sync::atomic::AtomicBool::new(false),
                report: &|_| {},
            };
            zerohead_backup::export(
                &zerohead_backup::ExportHold::take(source).unwrap(),
                &file,
                &password.clone().into(),
                &progress,
            )
            .unwrap();
            let TestServer { server: old, dir } = server;
            old.shutdown().await;
            let data = dir.path().join("data");
            zerohead_backup::prepare_replacing(
                &zerohead_store::Store::open(&data).unwrap(),
                &file,
                &password.into(),
                &progress,
                true,
            )
            .unwrap();
            server = TestServer::start_unconnected_with(|c| c.home = data).await;
            server.dir = dir;
        }
        let mut talk = Talk::start(&server, &["restore", "--start-here"]);
        talk.say("yes").await;
        talk.say("yes").await;
        let (ok, said) = talk.end().await;
        assert_eq!(ok, restored, "{said}");
    }
    assert!(!server.server.engine().agents_held());
    server.stop().await;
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

/// A server that is linked the way it was before accounts had lists.
async fn linked_before(service: &FakeService) -> (TestServer, StoredLink) {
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
    let server = TestServer::start_unconnected_with(|config| {
        connect_link::save(&config.home, &link).unwrap();
    })
    .await;
    (server, link)
}

/// Up to the moment in which the person proves that the recovery code is written down. What the
/// person types then.
async fn up_to_the_code(talk: &mut Talk) -> String {
    talk.hear("Are they all yours?").await;
    talk.say("y").await;
    talk.hear("This is your recovery code.").await;
    talk.hear("\n\n  ").await;
    let code = talk.hear("\n").await;
    talk.hear("last five characters:").await;
    code[code.len() - 5..].to_owned()
}

/// `sign-in` as the first trusted device of an account from before, to its end.
async fn first_trust(server: &TestServer) -> String {
    let mut talk = Talk::start(server, &["sign-in"]);
    let last = up_to_the_code(&mut talk).await;
    talk.say(&last).await;
    let (ok, said) = talk.end().await;
    assert!(ok, "{said}");
    said
}

/// A list that a stranger began, with the public keys of these commands in it as a trusted device.
fn false_list(service: &FakeService, evil: &TestApp, commands: &DeviceRecord) -> Vec<Vec<u8>> {
    let start = evil.start_entry(service.user_id(), &service.service());
    let list = TrustList::verify([start.as_slice()]).unwrap();
    let second = Body::Device {
        device: commands.clone(),
        may_approve: true,
        replaces: None,
    };
    vec![start, evil.sign(&list, second)]
}

/// The thief's side of an approval, up to the number. The computer that was shown to it.
async fn shown_to(cfg: &ConnectConfig, service: &FakeService, evil: &TestApp) -> HostRecord {
    let credential = evil.keys.credential();
    let every = Duration::from_millis(20);
    let asked = loop {
        match account::waiting_approval(cfg, credential).await.unwrap() {
            Some(asked) => break asked,
            None => tokio::time::sleep(every).await,
        }
    };
    let list = service.trust_list();
    let (id, head) = (list.id(), list.head());
    account::open_approval(cfg, credential, &asked.id, &[9; 32], &id, &head)
        .await
        .unwrap();
    loop {
        let asked = account::waiting_approval(cfg, credential).await.unwrap();
        match asked.and_then(|asked| asked.revealed()) {
            Some((offer, _)) => return Offer::parse(&offer).unwrap().host.unwrap(),
            None => tokio::time::sleep(every).await,
        }
    }
}

/// `sign-in` until it shows a number, which a person says no to.
async fn says_no(
    cfg: &ConnectConfig,
    service: &FakeService,
    evil: &TestApp,
    server: &TestServer,
) -> HostRecord {
    let talk = Talk::start(server, &["sign-in", "--url", &service.service()]);
    no_to_the_number(cfg, service, evil, talk).await
}

async fn no_to_the_number(
    cfg: &ConnectConfig,
    service: &FakeService,
    evil: &TestApp,
    mut talk: Talk,
) -> HostRecord {
    let (seen, was_seen) = tokio::sync::oneshot::channel::<()>();
    let thief = async {
        let host = shown_to(cfg, service, evil).await;
        seen.send(()).unwrap();
        host
    };
    let person = async {
        talk.hear("Do they match?").await;
        was_seen.await.unwrap();
        talk.say("n").await;
        talk.end().await
    };
    let (host, (ok, said)) = tokio::join!(thief, person);
    assert!(!ok, "{said}");
    host
}

/// The person said that the numbers do not match. Whatever the service shows the next time, only
/// another number counts, for a computer that is new and for one that was linked before.
#[tokio::test]
async fn a_no_is_not_asked_around() {
    for linked in [false, true] {
        let service = FakeService::start().await;
        let cfg = ConnectConfig::new(service.url.clone()).unwrap();
        let server = if linked {
            linked_before(&service).await.0
        } else {
            TestServer::start_unconnected().await
        };
        let evil = TestApp::new("Pixel 9");
        service.start_list(&evil);
        let first = says_no(&cfg, &service, &evil, &server).await;
        // The computer gave its place back, which does not keep such a service from this.
        let added = evil.sign(&service.trust_list(), Body::Host(first.clone()));
        service.show_list([service.trust_entries(), vec![added]].concat());
        let second = says_no(&cfg, &service, &evil, &server).await;
        assert_ne!(second.host_key, first.host_key, "that key is over");
        let now = status(&server).await;
        assert_eq!(
            (&now["state"], &now["list_id"]),
            (&json!("none"), &Value::Null)
        );
        server.stop().await;
    }
}

/// The program ends while the number is on the screen, so nobody said yes to it.
#[tokio::test]
async fn a_sign_in_that_was_cut_off_at_the_number_begins_again() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start_unconnected().await;
    let address = service.service();
    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let (host, ()) = tokio::join!(shown_to(&cfg, &service, &phone), async {
        talk.hear("Do they match?").await;
    });
    drop(talk);
    service.sign(&phone, Body::Host(host.clone()));
    let first = account::waiting_approval(&cfg, phone.keys.credential())
        .await
        .unwrap()
        .unwrap();
    account::refuse_approval(&cfg, phone.keys.credential(), &first.id)
        .await
        .unwrap();

    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let person = async {
        talk.hear("Is it ").await;
        let number = talk.hear("? Do they match?").await;
        talk.say("y").await;
        (number, talk.end().await)
    };
    let (shown, (number, (ok, said))) =
        tokio::join!(answer_approval(&cfg, &service, &phone), person);
    assert!(ok, "{said}");
    assert_eq!(number, spaced(&shown));
    let now = status(&server).await;
    assert_eq!(now["state"], "attached");
    assert_ne!(now["host_key"], account::base64url(&host.host_key));
    server.stop().await;
}

/// The first sign-in is cut off after its entry was sent. Then the service shows a list that
/// somebody else began, and the right one.
#[tokio::test]
async fn after_an_outage_only_the_own_list_needs_no_number() {
    let service = FakeService::start().await;
    let (server, link) = linked_before(&service).await;
    let mut talk = Talk::start(&server, &["sign-in"]);
    let last = up_to_the_code(&mut talk).await;
    service.set_silent(true);
    talk.say(&last).await;
    tokio::time::timeout(PATIENCE, async {
        while !service.has_list() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the entry never came");
    drop(talk);
    let real = service.trust_entries();
    let commands = service.trust_list().devices()[0].record.clone();
    let evil = TestApp::new("Pixel 9");
    service.show_list(false_list(&service, &evil, &commands));
    service.set_silent(false);
    let mut talk = Talk::start(&server, &["sign-in"]);
    talk.hear("begun by another device").await;
    talk.hear("approve this computer.").await;
    drop(talk);
    assert_eq!(status(&server).await["list_id"], Value::Null);

    // The same recovery code still counts, and no number is needed for what it signed itself.
    service.show_list(real);
    let said = ran(&server, &["sign-in"]).await;
    assert!(
        !said.contains("recovery code.") && !said.contains("match"),
        "{said}"
    );
    let now = status(&server).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["computer_id"], *link.computer.computer_id);
    assert_eq!(now["commands_may_approve"], true);
    server.stop().await;
}

/// It signed itself in, and only the last step did not happen.
#[tokio::test]
async fn a_sign_in_that_these_commands_signed_is_finished_without_a_number() {
    let service = FakeService::start().await;
    let (server, link) = linked_before(&service).await;
    first_trust(&server).await;
    let entries = service.trust_entries();
    let TestServer { server, dir } = server;
    server.shutdown().await;
    let data = dir.path().join("data");
    let conn = rusqlite::Connection::open(data.join("instance.sqlite")).unwrap();
    conn.execute_batch(
        "DELETE FROM account; DELETE FROM trust_entries; DELETE FROM account_last;
         DELETE FROM had_list;",
    )
    .unwrap();
    drop(conn);
    connect_link::save(&data, &link).unwrap();
    let mut server = TestServer::start_unconnected_with(|config| config.home = data).await;
    server.dir = dir;
    assert_eq!(status(&server).await["state"], "none");
    let said = ran(&server, &["sign-in"]).await;
    assert!(!said.contains("match"), "{said}");
    assert_eq!(status(&server).await["state"], "attached");
    assert_eq!(service.trust_entries(), entries, "nothing more to sign");
    server.stop().await;
}

/// Somebody began the account's list again. Trusting it is one question, the number another one.
#[tokio::test]
async fn a_new_list_needs_a_number_too() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start_unconnected().await;
    let address = service.service();
    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let person = async {
        talk.hear("Do they match?").await;
        talk.say("y").await;
        talk.end().await
    };
    let (_, (ok, said)) = tokio::join!(answer_approval(&cfg, &service, &phone), person);
    assert!(ok, "{said}");
    let list_id = status(&server).await["list_id"].clone();

    let thief = TestApp::new("Thief");
    service.restart_list(&thief);
    call(&server, "account.sync", json!({})).await;
    assert_eq!(status(&server).await["state"], "new_list");
    let mut talk = Talk::start(&server, &["sign-in"]);
    talk.hear("Thief (android)").await;
    talk.hear("Trust this list?").await;
    talk.say("y").await;
    no_to_the_number(&cfg, &service, &thief, talk).await;
    let now = status(&server).await;
    assert_eq!(now["state"], "new_list");
    assert_eq!(now["list_id"], list_id, "it goes on with its own");
    server.stop().await;
}

/// The service shows the commands a list that somebody else began, with their keys in it.
#[tokio::test]
async fn the_commands_approve_nobody_into_a_list_they_did_not_begin() {
    let service = FakeService::start().await;
    let (server, _) = linked_before(&service).await;
    let said = first_trust(&server).await;
    assert!(
        said.contains("Every program you run here could do it too"),
        "{said}"
    );
    let real = service.trust_entries();
    let commands = service.trust_list().devices()[0].record.clone();
    let evil = TestApp::new("PC (commands)");
    service.show_list(false_list(&service, &evil, &commands));
    let args = ["devices", "approve", "--may-approve"];
    let (ok, said) = Talk::start(&server, &args).end().await;
    assert!(!ok && said.contains("another list of devices"), "{said}");
    assert!(!said.contains("Waiting for a device"), "{said}");

    // An older version of the right one is no better.
    service.show_list(real[..1].to_vec());
    let (ok, said) = Talk::start(&server, &args).end().await;
    assert!(!ok && said.contains("older list"), "{said}");
    let devices = ran(&server, &["devices"]).await;
    assert!(
        devices.contains("so could every program you run here"),
        "{devices}"
    );
    server.stop().await;
}

/// Something else has the port of a server that was killed. It gets no token and nothing else.
#[tokio::test]
async fn nothing_is_sent_to_a_program_that_is_not_our_server() {
    let dir = tempfile::tempdir().unwrap();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap();
    let file = json!({
        "version": 1, "url": format!("http://{address}"),
        "token": "zha_the-secret-token", "proof_key": "the-proof-key", "server_id": "s",
    });
    std::fs::write(dir.path().join("access.json"), file.to_string()).unwrap();
    let other = tokio::spawn(async move {
        let (socket, _) = listener.accept().await.unwrap();
        let mut socket = tokio_tungstenite::accept_async(socket).await.unwrap();
        let mut heard = String::new();
        while let Some(Ok(message)) = futures_util::StreamExt::next(&mut socket).await {
            let Ok(text) = message.into_text() else { break };
            heard += &text;
            if let Ok(ask) = serde_json::from_str::<Value>(&text) {
                let answer =
                    json!({"id": ask["id"], "ok": true, "result": {"proof": "0".repeat(64)}});
                let answer = tokio_tungstenite::tungstenite::Message::text(answer.to_string());
                let _ = futures_util::SinkExt::send(&mut socket, answer).await;
            }
        }
        heard
    });
    let output = tokio::process::Command::new(env!("CARGO_BIN_EXE_zerohead"))
        .arg("--home")
        .arg(dir.path())
        .arg("devices")
        .env_remove("ZEROHEAD_AGENT_SESSION")
        .output()
        .await
        .unwrap();
    assert!(!output.status.success());
    let said = String::from_utf8_lossy(&output.stderr);
    assert!(said.contains("nothing was sent to it"), "{said}");
    let heard = other.await.unwrap();
    assert!(heard.contains("auth.challenge"), "{heard}");
    assert!(
        !heard.contains("secret-token") && !heard.contains("proof-key"),
        "{heard}"
    );
}

/// The first trusted device of an account from before is the command line, until an app is there.
#[tokio::test]
async fn the_first_computer_of_an_account_makes_way_for_its_own_app() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let (server, link) = linked_before(&service).await;
    let computer_id = link.computer.computer_id.clone();

    service.set_email_confirmed(false);
    let mut talk = Talk::start(&server, &["sign-in"]);
    talk.hear("The digits:").await;
    talk.say("123456").await;
    talk.hear("  PC\n").await;
    talk.hear("Are they all yours?").await;
    talk.say("y").await;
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

    let narrowed =
        zerohead_runner::platform::private::make_private(&home(&server).join("cli-device.json"));
    assert!(!narrowed.unwrap(), "others could read the keys");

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
    talk.hear("cannot approve devices any more.").await;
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
    tokio::time::timeout(PATIENCE, async {
        while path.exists() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the keys stayed");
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

/// Stops the server, changes its database and starts it again.
async fn changed(server: TestServer, sql: &str) -> TestServer {
    let TestServer { server, dir } = server;
    server.shutdown().await;
    let data = dir.path().join("data");
    let conn = rusqlite::Connection::open(data.join("instance.sqlite")).unwrap();
    conn.execute_batch(sql).unwrap();
    drop(conn);
    let mut server = TestServer::start_unconnected_with(|config| config.home = data).await;
    server.dir = dir;
    server
}

#[tokio::test]
async fn sign_in_lets_this_computer_in_with_other_data() {
    let service = FakeService::start().await;
    let (server, _) = linked_before(&service).await;
    first_trust(&server).await;
    let other = "UPDATE server_identity SET server_id = 'other-data', epoch = 1;
        INSERT INTO agent_holds (reason, since) VALUES ('restored', 1);";
    let server = changed(server, other).await;
    let (_, said) = Talk::start(&server, &["sign-in"]).end().await;
    let there = service.trust_list().host_of_server("other-data").is_some();
    server.stop().await;
    assert!(there, "{said}");
}

#[tokio::test]
async fn a_list_that_cannot_be_read_is_no_dead_end() {
    let service = FakeService::start().await;
    let (server, _) = linked_before(&service).await;
    first_trust(&server).await;
    let broken = "UPDATE trust_entries SET entry = zeroblob(200) WHERE number = 1;";
    let server = changed(server, broken).await;
    let devices = ran(&server, &["devices"]).await;
    assert!(devices.contains("cannot be read"), "{devices}");
    let (ok, said) = Talk::start(&server, &["devices", "approve"]).end().await;
    assert!(!ok && said.contains("cannot be read"), "{said}");
    let said = ran(&server, &["sign-in"]).await;
    assert!(said.contains("cannot be read"), "{said}");
    let now = status(&server).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["head"], account::hex(&service.trust_list().head()));

    // And signing out needs no list, also when Connect has none to show.
    let server = changed(server, broken).await;
    service.set_silent(true);
    let said = ran(&server, &["sign-out", "--let-them-work"]).await;
    assert!(said.contains("is signed out"), "{said}");
    assert!(said.contains("still in the list"), "{said}");
    assert_eq!(status(&server).await["state"], "none");
    server.stop().await;
}

/// The only device that may approve is the one these commands are, and it signs out.
#[tokio::test]
async fn signed_out_the_commands_keep_their_keys_and_approve_nobody() {
    let service = FakeService::start().await;
    let (server, _) = linked_before(&service).await;
    first_trust(&server).await;
    let mut talk = Talk::start(&server, &["sign-out", "--let-them-work"]);
    talk.hear("Sign out anyway?").await;
    talk.say("y").await;
    let (ok, said) = talk.end().await;
    assert!(ok && said.contains("keep their keys"), "{said}");
    let keys = home(&server).join("cli-device.json");
    assert!(keys.exists());
    let approve = &["devices", "approve", "--may-approve"];
    let (ok, said) = Talk::start(&server, approve).end().await;
    assert!(!ok && said.contains("`zerohead sign-in` first"), "{said}");
    // They are what lets it in again.
    let address = service.service();
    let said = ran(&server, &["sign-in", "--url", &address]).await;
    assert!(!said.contains("match"), "{said}");
    assert_eq!(status(&server).await["state"], "attached");
    server.stop().await;
}

/// A name that an earlier version kept, and an ID that no relay hands over any more.
#[tokio::test]
async fn what_the_service_calls_a_device_is_shown_plainly() {
    let service = FakeService::start().await;
    let (server, link) = linked_before(&service).await;
    let store = server.server.store();
    let odd = "\u{1b}[3A\u{1b}[J";
    let computer_id = &link.computer.computer_id;
    store.connect_session_opened(odd, computer_id).unwrap();
    let key = generate_computer_keys().public_key.clone();
    store.pin_connect_device(odd, &key).unwrap();
    let said = first_trust(&server).await;
    let devices = ran(&server, &["devices"]).await;
    server.stop().await;
    for said in [&said, &devices] {
        assert!(said.contains("devices from before"), "{said:?}");
        assert!(!said.contains('\u{1b}'), "{said:?}");
    }
}

/// Another computer of the account that nobody signed in to yet.
#[tokio::test]
async fn a_computer_that_works_the_old_way_is_named() {
    let service = FakeService::start().await;
    service.set_max_computers(2);
    let (server, _) = linked_before(&service).await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
    register_computer(&cfg, &session, "Old PC", &generate_computer_keys())
        .await
        .unwrap();
    let said = first_trust(&server).await;
    server.stop().await;
    assert!(said.contains("Old PC still works the old way."), "{said}");
    assert!(!said.contains("\nPC still works"), "{said}");
}

/// Says hello as a device from before, and whether this computer answers it.
async fn answers(service: &FakeService, device: &zerohead_link::testing::FakeDevice) -> bool {
    let mut channel = service.connect(device);
    let ask = json!({"id": "1", "method": "companies.list", "params": {}});
    channel.send(&[&[0u8][..], ask.to_string().as_bytes()].concat());
    channel.recv(Duration::from_secs(1)).await.is_ok()
}

async fn relay_is_up(service: &FakeService) {
    tokio::time::timeout(PATIENCE, async {
        while !service.computer_online() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the relay never came up");
}

/// The first number was not confirmed, the second one was. Nothing else is unusual.
#[tokio::test]
async fn a_second_try_shows_the_devices_from_before_too() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let (server, _) = linked_before(&service).await;
    relay_is_up(&service).await;
    let laptop = service.add_device("Old laptop");
    assert!(answers(&service, &laptop).await);
    tokio::time::timeout(PATIENCE, async {
        while server.server.store().connect_pins().unwrap().is_empty() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    says_no(&cfg, &service, &phone, &server).await;
    let mut talk = Talk::start(&server, &["sign-in"]);
    let person = async {
        talk.hear("Do they match?").await;
        talk.say("y").await;
        talk.end().await
    };
    let (_, (ok, said)) = tokio::join!(answer_approval(&cfg, &service, &phone), person);
    assert!(ok, "{said}");
    relay_is_up(&service).await;
    let devices = ran(&server, &["devices"]).await;
    let comes_in = answers(&service, &laptop).await;
    server.stop().await;
    let shown = said.contains("devices from before") || devices.contains("devices from before");
    assert!(
        shown || !comes_in,
        "it comes in: {comes_in}\nsign-in: {said}\ndevices: {devices}"
    );
}

/// This server knows an entry of the phone that the service does not show.
#[tokio::test]
async fn the_server_signs_nothing_for_an_older_list_than_its_own() {
    let service = FakeService::start().await;
    let (server, _) = linked_before(&service).await;
    first_trust(&server).await;
    relay_is_up(&service).await;
    let data = home(&server);
    let commands = zerohead_server::command_device::CommandDevice::load(&data)
        .unwrap()
        .unwrap();
    // The commands cannot reach the service meanwhile.
    service.set_claims_removed(true);
    let phone = TestApp::new("Phone");
    let list = service.trust_list();
    let entry = list.next(
        commands.keys.id().unwrap(),
        zerohead_core::now_ms() as u64,
        Body::Device {
            device: phone.record(),
            may_approve: true,
            replaces: None,
        },
    );
    let entry = commands.keys.sign(&entry).unwrap();
    let common = [service.trust_entries(), vec![entry]].concat();
    service.show_list(common.clone());
    call(&server, "account.sync", json!({})).await;
    let verified =
        |entries: &[Vec<u8>]| TrustList::verify(entries.iter().map(Vec::as_slice)).unwrap();
    let second = Body::Device {
        device: TestApp::new("Tablet").record(),
        may_approve: false,
        replaces: None,
    };
    let next = phone.sign(&verified(&common), second);
    let ours = [common, vec![next]].concat();
    let head = verified(&ours).head();
    // The phone tells this computer itself.
    let mut remote = common::relay::Remote::new(service.connect_app(&phone, Some(head), &ours));
    remote.ok("companies.list", json!({})).await;
    assert_eq!(status(&server).await["head"], account::hex(&head));
    drop(remote);

    service.set_claims_removed(false);
    call(&server, "account.sync", json!({})).await;
    let mut now = status(&server).await;
    for _ in 0..150 {
        now = status(&server).await;
        if now["state"] != "attached" {
            break;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    let kept = data.join("cli-device.json").exists();
    let signed = service.trust_list().len() == ours.len();
    server.stop().await;
    assert_eq!(
        now["state"], "attached",
        "keys on disk: {kept}, it signed at the same place: {signed}, versions: {}",
        now["branches"]
    );
    assert!(!signed, "it signed an entry for a place that is taken here");
}

/// The service names the devices, and `connect status` is where a person reads which ID to refuse.
#[tokio::test]
async fn connect_status_shows_every_device_plainly() {
    let service = FakeService::start().await;
    let (server, link) = linked_before(&service).await;
    let store = server.server.store();
    let id = &link.computer.computer_id;
    store.connect_session_opened("device-1", id).unwrap();
    // It goes up a line and wipes what stands there.
    let name = "\u{1b}[2K\u{1b}[1A".to_owned();
    store
        .name_connect_devices(&[("device-1".into(), name)])
        .unwrap();
    let port = server.server.address().port().to_string();
    let said = ran(&server, &["--port", &port, "connect", "status"]).await;
    server.stop().await;
    assert!(said.contains("device-1"), "{said:?}");
    assert!(!said.contains('\u{1b}'), "{said:?}");
}

/// The relay takes such an ID, and the command stands there to be copied.
#[tokio::test]
async fn the_command_that_turns_a_device_away_works_as_it_is_printed() {
    let service = FakeService::start().await;
    let (server, link) = linked_before(&service).await;
    let store = server.server.store().clone();
    let id = &link.computer.computer_id;
    store.connect_session_opened("--help", id).unwrap();
    let key = generate_computer_keys().public_key.clone();
    store.pin_connect_device("--help", &key).unwrap();
    first_trust(&server).await;
    let devices = ran(&server, &["devices"]).await;
    let command = devices
        .lines()
        .find_map(|line| line.trim().strip_prefix("to turn it away: zerohead "))
        .expect("no command")
        .to_owned();
    let args: Vec<&str> = command.split(' ').collect();
    let (ok, _) = Talk::start(&server, &args).end().await;
    let left = store.devices_from_before().unwrap().len();
    server.stop().await;
    assert_eq!(
        left, 0,
        "`zerohead {command}` ended well: {ok}, and the device is still in"
    );
}

/// The computer is still in the account of whoever had it before. The person here signs in to
/// another one, says yes to it, and the number matches.
#[tokio::test]
async fn signing_in_moves_a_computer_out_of_the_account_it_is_still_in() {
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start_unconnected().await;
    let address = service.service();
    let before = TestApp::new("Before");
    let start = before.start_entry("earlier", &address);
    let list = TrustList::start(&start).unwrap();
    let offer = call(&server, "account.host_offer", json!({ "service": address })).await;
    let text = |field: &str| offer[field].as_str().unwrap().to_owned();
    let host = HostRecord {
        server_id: text("server_id"),
        host_key: account::from_base64url(&text("host_key"))
            .unwrap()
            .try_into()
            .unwrap(),
        computer_id: "there".into(),
        epoch: 1,
        name: text("name"),
        platform: text("platform"),
        app: None,
    };
    let added = before.sign(&list, Body::Host(host.clone()));
    let params = json!({
        "service": address, "account_id": "earlier", "email": "before@example.test",
        "computer_id": "there", "credential": "zhc_there",
        "entries": [account::base64url(&start), account::base64url(&added)],
    });
    let now = call(&server, "account.attach", params).await;
    assert_eq!(now["account_id"], "earlier");

    let mut talk = Talk::start(&server, &["sign-in", "--url", &address]);
    let person = async {
        talk.hear("was used with another account before").await;
        talk.hear("Trust this list?").await;
        talk.say("y").await;
        talk.hear("Do they match?").await;
        talk.say("y").await;
        talk.end().await
    };
    let (_, (ok, said)) = tokio::join!(answer_approval(&cfg, &service, &phone), person);
    let now = status(&server).await;
    let listed = service.trust_list();
    let same_key = listed
        .hosts()
        .iter()
        .any(|there| there.record.host_key == host.host_key);
    server.stop().await;
    assert!(
        ok && now["account_id"] == service.user_id() && !same_key,
        "it is in {}, the new list has it: {}, with the key of the account before: {same_key}. It said: {said}",
        now["account_id"],
        !listed.hosts().is_empty()
    );
}
