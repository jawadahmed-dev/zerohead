//! The account of a server and its list of trusted devices (`plan/61`, PROTOCOL.md §17.6),
//! against the link crate's stand-in service. The stand-in can lie, be silent or be gone, as a
//! service that somebody broke into could.

mod common;
#[path = "common/move_install.rs"]
mod move_install;

use std::path::PathBuf;
use std::time::Duration;

use common::relay::Remote;
use common::{Client, HoldingAdapter, PATIENCE, TestServer, fake_agent, next_run};
use serde_json::{Value, json};
use zerohead_core::ErrorCode;
use zerohead_link::account::{self, base64url, from_base64url, hex};
use zerohead_link::testing::{FakeDevice, FakeService, TestApp};
use zerohead_link::{
    AccountInfo, AccountSession, ConnectConfig, generate_computer_keys, register_computer,
};
use zerohead_server::connect_link::{self, StoredLink};
use zerohead_trust::{Body, HostRecord, Target, TrustList};

const SESSION: &str = "account-session-secret";
const BEHIND: &str = "trust_behind";
const NOT_APPROVED: &str = "device_not_approved";

fn home(server: &TestServer) -> PathBuf {
    server.dir.path().join("data")
}

fn access(server: &TestServer) -> Value {
    serde_json::from_slice(&std::fs::read(home(server).join("access.json")).unwrap()).unwrap()
}

/// Signed in with the access file, as the app beside the server.
async fn local(server: &TestServer) -> Client {
    let mut client = server.connect().await;
    let token = access(server)["token"].clone();
    client.ok("auth.login", json!({ "token": token })).await;
    client
}

async fn status(client: &mut Client) -> Value {
    client.ok("account.status", json!({})).await
}

/// Asks again until `field` of `account.status` is `wanted`.
async fn until(client: &mut Client, field: &str, wanted: Value) {
    let deadline = tokio::time::Instant::now() + PATIENCE;
    loop {
        let now = status(client).await;
        if now[field] == wanted {
            return;
        }
        assert!(
            tokio::time::Instant::now() < deadline,
            "{field} stayed {}, not {wanted}",
            now[field]
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

async fn until_online(service: &FakeService, client: &mut Client) {
    let deadline = tokio::time::Instant::now() + PATIENCE;
    loop {
        let relay = client.ok("connect.status", json!({})).await["status"]["relay"].clone();
        if relay == "online" && service.computer_online() {
            return;
        }
        assert!(
            tokio::time::Instant::now() < deadline,
            "the relay stayed {relay}"
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

async fn host_offer(service: &FakeService, client: &mut Client) -> Value {
    let params = json!({ "service": service.service() });
    client.ok("account.host_offer", params).await
}

fn record(offer: &Value, computer_id: &str) -> HostRecord {
    let text = |field: &str| offer[field].as_str().unwrap().to_owned();
    HostRecord {
        server_id: text("server_id"),
        host_key: from_base64url(&text("host_key"))
            .unwrap()
            .try_into()
            .unwrap(),
        computer_id: computer_id.into(),
        epoch: offer["epoch"].as_u64().unwrap() as u32,
        name: text("name"),
        platform: text("platform"),
        app: None,
    }
}

/// What the app beside the server does before the trusted device signs: the host that is offered,
/// and the credential of the place it was given at the service.
async fn reserve(service: &FakeService, client: &mut Client) -> (HostRecord, String) {
    let host = record(&host_offer(service, client).await, "");
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let computer =
        account::reserve_computer(&cfg, SESSION, &host.name, &host.host_key, &host.server_id)
            .await
            .unwrap();
    let computer_id = computer.computer_id.clone();
    (
        HostRecord {
            computer_id,
            ..host
        },
        computer.credential.clone(),
    )
}

fn texts(entries: &[Vec<u8>]) -> Vec<String> {
    entries.iter().map(|entry| base64url(entry)).collect()
}

fn attach_params(service: &FakeService, computer_id: &str, credential: &str) -> Value {
    json!({
        "service": service.service(),
        "account_id": service.user_id(),
        "email": service.email(),
        "computer_id": computer_id,
        "credential": credential,
        "entries": texts(&service.trust_entries()),
    })
}

/// Lets the server in, signed by `app`, and waits until it is there. Returns its computer ID.
async fn attach(service: &FakeService, client: &mut Client, app: &TestApp) -> String {
    let (host, credential) = reserve(service, client).await;
    let computer_id = host.computer_id.clone();
    service.sign(app, Body::Host(host));
    let params = attach_params(service, &computer_id, &credential);
    let now = client.ok("account.attach", params).await;
    assert_eq!(now["state"], "attached");
    until_online(service, client).await;
    computer_id
}

/// A server in an account whose one trusted device is `phone`.
struct Account {
    service: FakeService,
    server: TestServer,
    client: Client,
    phone: TestApp,
    computer_id: String,
}

impl Account {
    async fn new() -> Self {
        Self::with(TestServer::start().await).await
    }

    async fn with(server: TestServer) -> Self {
        let service = FakeService::start().await;
        let phone = TestApp::new("Phone");
        service.start_list(&phone);
        let mut client = local(&server).await;
        let computer_id = attach(&service, &mut client, &phone).await;
        Self {
            service,
            server,
            client,
            phone,
            computer_id,
        }
    }

    async fn is(&mut self, field: &str, wanted: impl Into<Value>) {
        until(&mut self.client, field, wanted.into()).await;
    }

    /// Waits until the computer has the newest entry of the service.
    async fn catches_up(&mut self) {
        let head = hex(&self.service.trust_list().head());
        self.is("head", head).await;
    }

    async fn holds(&mut self) -> Vec<String> {
        let held = self.client.ok("agents.hold_status", json!({})).await;
        let holds = held["holds"].as_array().unwrap().iter();
        holds
            .map(|hold| hold["reason"].as_str().unwrap().to_owned())
            .collect()
    }
}

/// A session of an app that says nothing about its list.
async fn open(service: &FakeService, app: &TestApp) -> Remote {
    let mut remote = Remote::new(service.connect_app(app, None, &[]));
    remote.ok("companies.list", json!({})).await;
    remote
}

async fn open_old(service: &FakeService, device: &FakeDevice) -> Remote {
    let mut remote = Remote::new(service.connect(device));
    remote.ok("companies.list", json!({})).await;
    remote
}

/// The reason with which the computer turns the app away.
async fn refusal(service: &FakeService, app: &TestApp, entries: &[Vec<u8>]) -> String {
    let mut channel = service.connect_app(app, None, entries);
    let (code, reason) = channel.closed_with(PATIENCE).await.expect("it stayed open");
    assert_eq!(code, 4401);
    reason
}

async fn ended(remote: &mut Remote) -> (u16, String) {
    let closed = remote.channel.closed_with(PATIENCE).await;
    closed.expect("the session stayed open")
}

fn list_of(entries: &[Vec<u8>]) -> TrustList {
    TrustList::verify(entries.iter().map(Vec::as_slice)).unwrap()
}

fn head_of(entries: &[Vec<u8>]) -> String {
    hex(&list_of(entries).head())
}

/// The entries with one more, signed by `app`.
fn grown(entries: &[Vec<u8>], app: &TestApp, body: Body) -> Vec<Vec<u8>> {
    [entries, &[app.sign(&list_of(entries), body)]].concat()
}

fn device(app: &TestApp, may_approve: bool) -> Body {
    Body::Device {
        device: app.record(),
        may_approve,
        replaces: None,
    }
}

fn remove(app: &TestApp) -> Body {
    Body::Remove(Target::Device(app.id()))
}

/// The same data directory in a new server.
async fn restart(server: TestServer) -> (TestServer, Client) {
    let TestServer { server, dir } = server;
    tokio::time::timeout(PATIENCE, server.shutdown())
        .await
        .expect("shutdown hung");
    let next = start_in(dir).await;
    let client = local(&next).await;
    (next, client)
}

async fn start_in(dir: tempfile::TempDir) -> TestServer {
    let home = dir.path().join("data");
    let mut server = TestServer::start_with(|config| config.home = home).await;
    // The one it was started with is empty and may go.
    server.dir = dir;
    server
}

/// A company with an agent that runs until something ends it.
async fn working_agent(client: &mut Client) -> (String, String) {
    let company = client.ok("companies.create", json!({"name": "Acme"})).await;
    let company = company["company"]["id"].as_str().unwrap().to_owned();
    let params = json!({
        "company_id": company, "name": "Ada", "title": "Engineer",
        "adapter": "claude_code", "adapter_config": fake_agent("text_only"),
    });
    let agent = client.ok("agents.create", params).await;
    (company, agent["agent"]["id"].as_str().unwrap().to_owned())
}

async fn give_task(client: &mut Client, company: &str, agent: &str) {
    let params = json!({"company_id": company, "title": "Work", "assignee_agent_id": agent});
    client.ok("tasks.create", params).await;
}

async fn runs(client: &mut Client, company: &str) -> Vec<String> {
    let runs = client
        .ok("runs.list", json!({ "company_id": company }))
        .await;
    let runs = runs["runs"].as_array().unwrap().iter();
    runs.map(|run| run["status"].as_str().unwrap().to_owned())
        .collect()
}

/// A server whose runs go on until they are stopped, in an account, with one run going.
async fn with_a_run() -> (Account, String, String) {
    let mut specs = None;
    let server =
        TestServer::start_with(|config| specs = Some(HoldingAdapter::install(config))).await;
    let mut a = Account::with(server).await;
    let (company, agent) = working_agent(&mut a.client).await;
    give_task(&mut a.client, &company, &agent).await;
    next_run(&mut specs.unwrap()).await;
    (a, company, agent)
}

#[tokio::test]
async fn only_the_access_file_may_change_the_account() {
    let mut a = Account::new().await;
    let file = access(&a.server);
    assert_eq!(file["version"], 1);
    assert_eq!(file["url"], format!("http://{}", a.server.server.address()));
    assert_eq!(file["server_id"], status(&mut a.client).await["server_id"]);
    let path = home(&a.server).join("access.json");
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mode = std::fs::metadata(&path).unwrap().permissions().mode();
        assert_eq!(mode & 0o777, 0o600);
    }

    // On every system: `false` means that nothing had to be narrowed.
    for file in [&path, &connect_link::path(&home(&a.server))] {
        let narrowed = zerohead_runner::platform::private::make_private(file).unwrap();
        assert!(!narrowed, "{}", file.display());
    }

    let mut paired = a.server.client().await;
    let mut phone = open(&a.service, &a.phone).await;
    for method in [
        "account.host_offer",
        "account.withdraw_offer",
        "account.attach",
        "account.detach",
        "account.trust_new_list",
        "account.choose_branch",
        "account.link_credential",
        "agents.release_hold",
    ] {
        for refused in [
            paired.call(method, json!({})).await,
            phone.call(method, json!({})).await,
        ] {
            assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict, "{method}");
        }
    }
    let seen = phone.ok("account.status", json!({})).await;
    assert_eq!(seen["state"], "attached");
    let after = phone.ok("trust.entries", json!({ "after": 0 })).await;
    assert_eq!(after["entries"].as_array().unwrap().len(), 1);

    // The credential is in no answer and not in the database.
    let link = connect_link::load(&home(&a.server)).unwrap().unwrap();
    let secret = &link.computer.credential;
    assert!(!seen.to_string().contains(secret.as_str()));
    for file in ["instance.sqlite", "instance.sqlite-wal"] {
        let bytes = std::fs::read(home(&a.server).join(file)).unwrap_or_default();
        let found = bytes
            .windows(secret.len())
            .any(|part| part == secret.as_bytes());
        assert!(!found, "{file}");
    }

    let token = file["token"].clone();
    let (server, _client) = restart(a.server).await;
    assert_ne!(access(&server)["token"], token, "a new one at each start");
    let mut old = server.connect().await;
    let refused = old.call("auth.login", json!({ "token": token })).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Unauthenticated);
    let TestServer { server, dir } = server;
    server.shutdown().await;
    assert!(!dir.path().join("data/access.json").exists());
}

#[tokio::test]
async fn a_server_takes_only_a_true_list_that_has_it() {
    let service = FakeService::start().await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start().await;
    let mut client = local(&server).await;
    let (host, credential) = reserve(&service, &mut client).await;
    let id = host.computer_id.clone();
    let without = attach_params(&service, &id, &credential);
    service.sign(&phone, Body::Host(host));
    let good = attach_params(&service, &id, &credential);

    let wrong = |field: &str, value: Value| {
        let mut params = good.clone();
        params[field] = value;
        params
    };
    let mut broken = service.trust_entries();
    *broken[1].last_mut().unwrap() ^= 1;
    let elsewhere = "https://connect.example";
    for (what, params) in [
        ("no host entry", without),
        ("another account", wrong("account_id", json!("someone"))),
        ("another service", wrong("service", json!(elsewhere))),
        ("a bad signature", wrong("entries", json!(texts(&broken)))),
        ("no entries", wrong("entries", json!([]))),
    ] {
        let refused = client.call("account.attach", params).await.unwrap_err();
        assert!(!refused.message.contains(&credential), "{what}");
        let now = status(&mut client).await;
        assert_eq!(now["state"], "none", "{what}");
        assert_eq!(now["list_id"], Value::Null, "{what}");
    }
    let another = wrong("computer_id", json!("c"));
    client.ok("account.attach", good).await;
    until_online(&service, &mut client).await;
    assert!(client.call("account.attach", another).await.is_err());
    assert_eq!(status(&mut client).await["computer_id"], *id);
    server.stop().await;
}

/// What a person at this computer said no to, or never said yes to, is over for good, whatever list
/// has it afterwards.
#[tokio::test]
async fn an_offer_that_was_taken_back_is_in_no_list_that_counts() {
    let service = FakeService::start().await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let server = TestServer::start().await;
    let mut client = local(&server).await;
    let (first, credential) = reserve(&service, &mut client).await;
    let over = json!({ "service": service.service() });
    client.ok("account.withdraw_offer", over.clone()).await;
    service.sign(&phone, Body::Host(first.clone()));
    let taken_back = attach_params(&service, &first.computer_id, &credential);
    let refused = client.call("account.attach", taken_back.clone()).await;
    assert!(refused.is_err());
    assert_eq!(status(&mut client).await["state"], "none");

    let (server, mut client) = restart(server).await;
    assert!(client.call("account.attach", taken_back).await.is_err());
    let (host, credential) = reserve(&service, &mut client).await;
    assert_ne!(host.host_key, first.host_key);
    let id = host.computer_id.clone();
    let epoch = service.trust_list().next_epoch(&host.server_id).unwrap();
    service.sign(&phone, Body::Host(HostRecord { epoch, ..host }));
    let params = attach_params(&service, &id, &credential);
    let now = client.ok("account.attach", params).await;
    assert_eq!(now["epoch"], epoch);
    until_online(&service, &mut client).await;
    let refused = client.call("account.withdraw_offer", over).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    server.stop().await;
}

/// A browser on the same computer comes over loopback too, and that is no access file.
#[tokio::test]
async fn a_paired_browser_on_this_computer_is_nobody_special() {
    let server = TestServer::start().await;
    let mut paired = server.client().await;
    for method in zerohead_core::rpc::METHODS {
        let guarded = method.starts_with("account.")
            || method.starts_with("backup.")
            || method.starts_with("restore.")
            || method == "agents.release_hold";
        if !guarded || matches!(method, "account.status" | "account.sync") {
            continue;
        }
        let refused = paired.call(method, json!({})).await;
        assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict, "{method}");
    }
    server.stop().await;
}

#[tokio::test]
async fn a_valid_pass_alone_opens_nothing() {
    let a = Account::new().await;
    let service = &a.service;
    // Somebody with the password, or the service itself, can register a device and get a pass.
    let stranger = TestApp::new("Stranger");
    let entries = service.trust_entries();
    assert_eq!(refusal(service, &stranger, &[]).await, BEHIND);
    assert_eq!(refusal(service, &stranger, &entries).await, NOT_APPROVED);

    // Nor does an entry that it signed itself, or a list of its own.
    let forged = stranger.sign(&service.trust_list(), device(&stranger, true));
    let forged = [entries, vec![forged]].concat();
    assert_eq!(refusal(service, &stranger, &forged).await, NOT_APPROVED);
    let own = [stranger.start_entry(service.user_id(), &service.service())];
    assert_eq!(refusal(service, &stranger, &own).await, NOT_APPROVED);

    let mut phone = open(service, &a.phone).await;
    let now = phone.ok("account.status", json!({})).await;
    assert_eq!(now["state"], "attached");
    let pass = service.access_pass(&a.phone.device);
    let hello = json!({ "access_pass": pass, "trust_head": "zz" });
    let mut odd = service.connect_with_hello(&a.phone.device, hello);
    assert_eq!(odd.closed(PATIENCE).await, Some(4401));
    a.server.stop().await;
}

#[tokio::test]
async fn the_service_cannot_hide_an_entry_from_a_computer_a_known_device_reaches() {
    let mut a = Account::new().await;
    let lost = TestApp::new("Lost phone");
    a.service.let_in(&a.phone, &lost, false);
    a.catches_up().await;
    let before = a.service.trust_entries();

    // The removal is signed, and the service keeps it to itself.
    a.service.hold_back(1);
    a.service.sign(&a.phone, remove(&lost));
    let entries = a.service.trust_entries();
    let head = a.service.trust_list().head();
    let mut old = open(&a.service, &lost).await;
    for silent in [false, true] {
        a.service.set_silent(silent);
        // The key is known and the head is not, so the computer says that it is behind.
        let mut channel = a.service.connect_app(&a.phone, Some(head), &[]);
        let closed = channel.closed_with(PATIENCE).await;
        assert_eq!(closed, Some((4401, BEHIND.into())), "silent: {silent}");
    }
    let mut phone = Remote::new(a.service.connect_app(&a.phone, Some(head), &entries));
    let now = phone.ok("account.status", json!({})).await;
    assert_eq!(now["head"], hex(&head));
    assert_eq!(ended(&mut old).await, (4401, NOT_APPROVED.into()));
    // The lost phone shows the list as it was.
    assert_eq!(refusal(&a.service, &lost, &before).await, NOT_APPROVED);

    // With an honest service, asking it once is enough. It did not tell the computer.
    a.service.set_silent(false);
    a.service.hold_back(0);
    let new = TestApp::new("New phone");
    let next = grown(&entries, &a.phone, device(&new, false));
    a.service.show_list(next);
    open(&a.service, &new).await;
    a.server.stop().await;
}

#[tokio::test]
async fn a_removed_device_loses_its_open_session_at_once() {
    let mut a = Account::new().await;
    let tablet = TestApp::new("Tablet");
    a.service.let_in(&a.phone, &tablet, false);
    a.catches_up().await;
    let mut phone = open(&a.service, &a.phone).await;
    let mut old = open(&a.service, &tablet).await;
    async fn has_tablet(client: &mut Client) -> bool {
        let devices = client.ok("devices.list", json!({})).await;
        let devices = devices["devices"].as_array().unwrap().clone();
        devices.iter().any(|device| device["name"] == "Tablet")
    }
    assert!(has_tablet(&mut a.client).await, "by its name in the list");

    // The remover tells the computer itself. The service does not even have it yet.
    let known = a.service.trust_entries();
    let entries = grown(&known, &a.phone, remove(&tablet));
    let new = json!({ "entries": texts(&entries[known.len()..]) });
    let taken = phone.ok("trust.follow", new).await;
    assert_eq!(taken["count"], entries.len());
    assert_eq!(taken["head"], head_of(&entries));
    assert_eq!(ended(&mut old).await, (4401, NOT_APPROVED.into()));
    phone.ok("companies.list", json!({})).await;
    assert!(!has_tablet(&mut a.client).await);

    // What it signs from now on is not true.
    let signed = tablet.sign(&list_of(&entries), remove(&a.phone));
    let signed = json!({ "entries": texts(&[signed]) });
    let refused = phone.call("trust.follow", signed).await.unwrap_err();
    assert_eq!(refused.code, ErrorCode::Invalid);
    assert_eq!(refusal(&a.service, &tablet, &known).await, NOT_APPROVED);
    a.server.stop().await;
}

#[tokio::test]
async fn two_versions_of_the_list_let_in_only_devices_of_both() {
    let mut a = Account::new().await;
    let (old, helper) = (TestApp::new("Old phone"), TestApp::new("Helper"));
    a.service.let_in(&a.phone, &old, true);
    let common = a.service.trust_entries();
    // The old phone was stolen. It lets in a helper while the phone removes it.
    let theirs = grown(&common, &old, device(&helper, false));
    let ours = grown(&common, &a.phone, remove(&old));
    a.service.show_list(theirs.clone());
    a.service.tell_account();
    a.is("head", head_of(&theirs)).await;
    let mut phone = open(&a.service, &a.phone).await;
    let mut old_open = open(&a.service, &old).await;
    let mut helper_open = open(&a.service, &helper).await;

    let removal = json!({ "entries": texts(&ours[common.len()..]) });
    let branch = phone.call("trust.follow", removal).await.unwrap_err();
    assert_eq!(branch.code, ErrorCode::Conflict);
    assert_eq!(branch.message, "branch");
    for gone in [&mut old_open, &mut helper_open] {
        assert_eq!(ended(gone).await, (4401, NOT_APPROVED.into()));
    }
    phone.ok("companies.list", json!({})).await;
    for app in [&old, &helper] {
        assert_eq!(refusal(&a.service, app, &theirs).await, NOT_APPROVED);
    }
    let now = status(&mut a.client).await;
    assert_eq!(now["state"], "branch");
    assert_eq!(now["agents_held"], false, "nothing else changes");
    assert_eq!(now["branches"][0]["head"], head_of(&theirs));
    assert_eq!(now["branches"][1]["head"], head_of(&ours));

    // It is there after a restart, and each version may go on.
    let Account {
        service,
        server,
        phone,
        ..
    } = a;
    let (server, mut client) = restart(server).await;
    until_online(&service, &mut client).await;
    assert_eq!(status(&mut client).await["state"], "branch");
    assert_eq!(refusal(&service, &old, &theirs).await, NOT_APPROVED);
    let tablet = TestApp::new("Tablet");
    let ours = grown(&ours, &phone, device(&tablet, false));
    let head = list_of(&ours).head();
    let mut session = Remote::new(service.connect_app(&phone, Some(head), &ours));
    session.ok("companies.list", json!({})).await;
    let now = status(&mut client).await;
    assert_eq!(now["state"], "branch");
    assert_eq!(now["branches"][1]["head"], head_of(&ours));

    let neither = json!({ "head": head_of(&common) });
    let refused = client.call("account.choose_branch", neither).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    let chosen = now["branches"][1]["head"].clone();
    let now = client
        .ok("account.choose_branch", json!({ "head": chosen }))
        .await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["head"], chosen);
    // The other version is over, and nobody has to choose because of it again.
    assert_eq!(refusal(&service, &old, &theirs).await, NOT_APPROVED);
    assert_eq!(refusal(&service, &helper, &theirs).await, NOT_APPROVED);
    assert_eq!(status(&mut client).await["state"], "attached");
    let mut tablet_open = Remote::new(service.connect_app(&tablet, None, &ours));
    tablet_open.ok("companies.list", json!({})).await;
    server.stop().await;
}

/// A server that is linked the way it was before accounts had lists.
async fn linked_before(service: &FakeService) -> (TestServer, Client, StoredLink) {
    let link = legacy_link(service).await;
    let server =
        TestServer::start_with(|config| connect_link::save(&config.home, &link).unwrap()).await;
    let mut client = local(&server).await;
    until_online(service, &mut client).await;
    (server, client, link)
}

async fn legacy_link(service: &FakeService) -> StoredLink {
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
    let keys = generate_computer_keys();
    StoredLink {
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
    }
}

#[tokio::test]
async fn devices_from_before_go_on_and_none_is_added_to_them() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    let phone_before = service.add_device("Old phone");
    let laptop_before = service.add_device("Old laptop");
    for device in [&phone_before, &laptop_before] {
        open_old(&service, device).await;
    }
    tokio::time::timeout(PATIENCE, async {
        while server.server.store().connect_pins().unwrap().len() < 2 {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .unwrap();

    // The first list, with the link this computer has (PROTOCOL.md §18.3).
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let offer = host_offer(&service, &mut client).await;
    assert_eq!(offer["host_key"], base64url(&link.keys.public_key));
    let proof = client.ok("account.link_credential", json!({})).await;
    let id = &link.computer.computer_id;
    service.sign(&phone, Body::Host(record(&offer, id)));
    let params = attach_params(&service, id, proof["credential"].as_str().unwrap());
    client.ok("account.attach", params).await;
    until_online(&service, &mut client).await;

    let mut laptop = open_old(&service, &laptop_before).await;
    open_old(&service, &phone_before).await;
    // One that the service registers now, and a known ID with another key.
    let new = service.add_device("New one");
    let same_id = FakeDevice {
        id: phone_before.id.clone(),
        ..service.add_device("Another key")
    };
    for device in [&new, &same_id] {
        let closed = service.connect(device).closed_with(PATIENCE).await;
        assert_eq!(closed, Some((4401, BEHIND.into())));
    }
    for method in ["connect.pair_start", "connect.account"] {
        let refused = client.call(method, json!({ "password": "x" })).await;
        assert_eq!(refused.unwrap_err().code, ErrorCode::Invalid, "{method}");
    }

    // Removed at the computer it is gone for good.
    let id = json!({ "connect_device_id": laptop_before.id });
    client.ok("connect.refuse", id.clone()).await;
    assert_eq!(ended(&mut laptop).await.0, 4401);
    client.ok("connect.allow", id).await;
    let closed = service.connect(&laptop_before).closed_with(PATIENCE).await;
    assert_eq!(closed, Some((4401, BEHIND.into())));
    open_old(&service, &phone_before).await;
    server.stop().await;
}

#[tokio::test]
async fn an_outage_and_a_claim_without_a_signature_change_nothing() {
    let (mut a, company, _) = with_a_run().await;
    a.service.set_down(true);
    let refused = a.client.call("account.sync", json!({})).await.unwrap_err();
    assert_eq!(refused.code, ErrorCode::Conflict);
    a.service.set_down(false);
    // The service says that the account is gone, and shows nobody's signature for it.
    a.service.close_account(None);
    assert!(a.client.call("account.sync", json!({})).await.is_err());
    let now = status(&mut a.client).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["agents_held"], false);
    assert_eq!(runs(&mut a.client, &company).await, ["running"]);
    a.server.stop().await;
}

/// A device that asks to be let in is in no list, so the list has nothing new when the service tells
/// the computer. The app beside it has to hear it all the same, or it only asks a minute later.
#[tokio::test]
async fn a_request_that_is_in_no_list_is_told_to_the_open_app_at_once() {
    let mut a = Account::new().await;
    a.catches_up().await;
    // A new connection gets nothing of what happened while the computer came into the account.
    let mut app = local(&a.server).await;
    while !app.no_event_within(Duration::from_millis(300)).await {
        app.event().await;
    }
    a.service.tell_account();
    tokio::time::timeout(PATIENCE, app.event_named("account.changed"))
        .await
        .expect("the app was told");
    a.server.stop().await;
}

/// The service answers `401` to everything this computer asks, as after a removal it made up.
#[tokio::test]
async fn a_plain_401_makes_the_server_forget_nothing() {
    let mut a = Account::new().await;
    let link = connect_link::load(&home(&a.server)).unwrap().unwrap();
    let before = status(&mut a.client).await;
    a.service.unlink();
    let deadline = tokio::time::Instant::now() + PATIENCE;
    while a.client.ok("connect.status", json!({})).await["status"]["relay"] != "offline" {
        assert!(tokio::time::Instant::now() < deadline, "never offline");
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    assert!(a.client.call("account.sync", json!({})).await.is_err());
    let app = json!({ "service": a.service.service(), "app": hex(&a.phone.id()) });
    assert!(a.client.call("account.host_offer", app).await.is_err());

    let (server, mut client) = restart(a.server).await;
    assert!(client.call("account.sync", json!({})).await.is_err());
    assert_eq!(status(&mut client).await, before);
    let kept = connect_link::load(&home(&server)).unwrap().unwrap();
    assert_eq!(kept.computer.credential, link.computer.credential);
    assert_eq!(kept.keys.public_key, link.keys.public_key);
    let entries = client.ok("trust.entries", json!({})).await;
    assert_eq!(entries["entries"].as_array().unwrap().len(), 2);
    server.stop().await;
}

#[tokio::test]
async fn a_removal_that_stops_the_agents_holds_them_until_a_person_here_starts_them() {
    let (mut a, company, agent) = with_a_run().await;
    a.service.sign(
        &a.phone,
        Body::Remove(Target::Host {
            computer_id: a.computer_id.clone(),
            stop_agents: true,
        }),
    );
    a.is("state", "removed").await;
    assert_eq!(a.holds().await, ["removed"]);
    tokio::time::timeout(PATIENCE, async {
        while runs(&mut a.client, &company)
            .await
            .iter()
            .any(|s| s == "running")
        {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the run went on");
    let now = json!({ "company_id": company, "agent_id": agent });
    let refused = a.client.call("agents.run_now", now).await.unwrap_err();
    assert_eq!(refused.code, ErrorCode::Conflict);
    give_task(&mut a.client, &company, &agent).await;

    // It outlives a restart, and the task waits.
    let (server, mut client) = restart(a.server).await;
    let now = status(&mut client).await;
    assert_eq!(now["state"], "removed");
    assert_eq!(now["agents_held"], true);
    let db = server
        .server
        .store()
        .company(&company.as_str().into())
        .unwrap();
    assert!(!db.pending_wakeups().unwrap().is_empty());
    let left = client
        .ok("agents.release_hold", json!({ "reason": "removed" }))
        .await;
    assert_eq!(left["holds"], json!([]));
    tokio::time::timeout(PATIENCE, async {
        while !db.pending_wakeups().unwrap().is_empty() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the waiting task never began");
    server.stop().await;
}

#[tokio::test]
async fn a_removal_can_leave_the_agents_working() {
    let (mut a, company, _) = with_a_run().await;
    a.service.sign(
        &a.phone,
        Body::Remove(Target::Host {
            computer_id: a.computer_id.clone(),
            stop_agents: false,
        }),
    );
    a.is("state", "removed").await;
    assert!(a.holds().await.is_empty());
    assert_eq!(runs(&mut a.client, &company).await, ["running"]);
    a.server.stop().await;
}

#[tokio::test]
async fn a_computer_that_is_far_behind_reads_the_end_of_the_account() {
    let mut a = Account::new().await;
    a.service.hold_back(3);
    for name in ["One", "Two", "Three"] {
        a.service.let_in(&a.phone, &TestApp::new(name), false);
    }
    let close = Body::Close { stop_agents: true };
    let close = a.phone.sign(&a.service.trust_list(), close);
    a.service.close_account(Some(close));
    a.is("state", "closed").await;
    assert_eq!(a.holds().await, ["closed"]);
    tokio::time::timeout(PATIENCE, async {
        while !a.service.end_was_seen() {
            let _ = a.client.call("account.sync", json!({})).await;
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the service never learned that it may forget the list");
    a.server.stop().await;
}

/// Also while this computer is still in the account before, once the person here accepted another.
#[tokio::test]
async fn another_account_never_gets_the_place_or_key_of_the_one_before() {
    let mut a = Account::new().await;
    let before = host_offer(&a.service, &mut a.client).await;
    let desk = TestApp::new("Desk");
    let start = desk.start_entry("another", &a.service.service());
    let list = TrustList::verify([start.as_slice()]).unwrap();
    let accepted = json!({ "account_id": "another", "list_id": hex(&list.id()) });
    a.client.ok("account.trust_new_list", accepted).await;
    let offer = host_offer(&a.service, &mut a.client).await;
    assert_eq!(offer["computer_id"], Value::Null);
    assert_ne!(offer["host_key"], before["host_key"]);

    let added = desk.sign(&list, Body::Host(record(&offer, "there")));
    let mut params = attach_params(&a.service, "there", "zhc_there");
    params["account_id"] = json!("another");
    params["entries"] = json!(texts(&[start, added]));
    let now = a.client.ok("account.attach", params).await;
    assert_eq!(now["account_id"], "another");
    assert_eq!(now["host_key"], offer["host_key"]);
    assert_eq!(now["epoch"], 2);
    a.server.stop().await;
}

/// A list that `desk` begins for another account of the same service.
fn other_account(service: &FakeService, desk: &TestApp) -> Vec<Vec<u8>> {
    vec![desk.start_entry("another", &service.service())]
}

/// `account.attach` to that account, with an entry for this server as it was offered.
fn attach_other(service: &FakeService, desk: &TestApp, offer: &Value, id: &str) -> Value {
    let entries = other_account(service, desk);
    let entries = grown(&entries, desk, Body::Host(record(offer, id)));
    let mut params = attach_params(service, id, "zhc_there");
    params["account_id"] = json!("another");
    params["entries"] = json!(texts(&entries));
    params
}

/// The person at the computer says that another account may use what is here. Until that account
/// has it nothing changes, wherever the person stops.
#[tokio::test]
async fn another_account_gets_an_offer_while_the_one_before_goes_on() {
    let mut a = Account::new().await;
    let before = host_offer(&a.service, &mut a.client).await;
    let status_before = status(&mut a.client).await;
    let mut phone = open(&a.service, &a.phone).await;
    let anew = json!({ "service": a.service.service(), "anew": true });
    let offer = a.client.ok("account.host_offer", anew.clone()).await;
    assert_eq!(offer["computer_id"], Value::Null);
    assert_ne!(offer["host_key"], before["host_key"]);
    assert_eq!(offer["server_id"], before["server_id"]);
    assert_eq!(offer["epoch"], status_before["epoch"]);
    // The answer was lost, or the app was closed: the same offer, also after a restart.
    let again = a.client.ok("account.host_offer", anew.clone()).await;
    assert_eq!(again, offer);
    let joins = json!({
        "service": a.service.service(), "anew": true, "app": account::hex(&a.phone.id()),
    });
    let refused = a.client.call("account.host_offer", joins).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Invalid);

    // The account before does not notice any of it.
    assert_eq!(host_offer(&a.service, &mut a.client).await, before);
    assert_eq!(status(&mut a.client).await, status_before);
    phone.ok("companies.list", json!({})).await;
    let (server, client) = restart(a.server).await;
    (a.server, a.client) = (server, client);
    until_online(&a.service, &mut a.client).await;
    open(&a.service, &a.phone).await;
    let again = a.client.ok("account.host_offer", anew.clone()).await;
    assert_eq!(again, offer);
    assert_eq!(host_offer(&a.service, &mut a.client).await, before);

    // The numbers did not match. That key is over, whatever list has it, and only that one.
    let service = json!({ "service": a.service.service() });
    let refused = a.client.call("account.withdraw_offer", service).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    let taken_back = anew.clone();
    a.client.ok("account.withdraw_offer", taken_back).await;
    let desk = TestApp::new("Desk");
    let wrong = attach_other(&a.service, &desk, &offer, "wrong");
    let list_id = |desk: &TestApp, params: &Value| {
        let entries = params["entries"].as_array().unwrap();
        let start = from_base64url(entries[0].as_str().unwrap()).unwrap();
        let list = TrustList::verify([start.as_slice()]).unwrap();
        assert_eq!(list.devices()[0].record.id(), desk.id());
        hex(&list.id())
    };
    let accept = |list_id: String| json!({ "account_id": "another", "list_id": list_id });
    let trusts = accept(list_id(&desk, &wrong));
    a.client.ok("account.trust_new_list", trusts).await;
    let refused = a.client.call("account.attach", wrong).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    let now = status(&mut a.client).await;
    assert_eq!(now["account_id"], status_before["account_id"]);
    assert_eq!(now["host_key"], before["host_key"]);
    open(&a.service, &a.phone).await;

    // The next one matches. The disk is full the first time, and the same key still counts.
    let offer = a.client.ok("account.host_offer", anew.clone()).await;
    assert_ne!(offer["host_key"], again["host_key"]);
    assert_ne!(offer["host_key"], before["host_key"]);
    let right = attach_other(&a.service, &desk, &offer, "there");
    let not_yet = a.client.call("account.attach", right.clone()).await;
    assert_eq!(not_yet.unwrap_err().code, ErrorCode::Conflict);
    let trusts = accept(list_id(&desk, &right));
    a.client.ok("account.trust_new_list", trusts).await;
    let conn = rusqlite::Connection::open(home(&a.server).join("instance.sqlite")).unwrap();
    conn.execute_batch(
        "CREATE TRIGGER full BEFORE INSERT ON trust_entries
         BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END;",
    )
    .unwrap();
    let failed = a.client.call("account.attach", right.clone()).await;
    assert_eq!(failed.unwrap_err().code, ErrorCode::Internal);
    conn.execute_batch("DROP TRIGGER full;").unwrap();
    let now = status(&mut a.client).await;
    assert_eq!(now["account_id"], status_before["account_id"]);
    until_online(&a.service, &mut a.client).await;
    open(&a.service, &a.phone).await;
    let again = a.client.ok("account.host_offer", anew.clone()).await;
    assert_eq!(again, offer);

    // The answer of the attachment may be lost too.
    for _ in 0..2 {
        let now = a.client.ok("account.attach", right.clone()).await;
        assert_eq!(now["account_id"], "another");
        assert_eq!(now["computer_id"], "there");
        assert_eq!(now["host_key"], offer["host_key"]);
        assert_eq!(now["epoch"], offer["epoch"]);
    }
    // What is in a list now is offered to nobody else.
    let next = a.client.ok("account.host_offer", anew).await;
    assert_ne!(next["host_key"], offer["host_key"]);
    a.server.stop().await;
}

/// The fifth review. Somebody has two accounts. This computer goes to the other one, is signed out
/// and in there twice, and comes back to the first one, whose list still knows it. The app signs the
/// number that comes next in that list (`hostEntry` in `mobile/`), because no list takes another one.
#[tokio::test]
async fn a_computer_can_come_back_to_an_account_that_still_knows_it() {
    let mut a = Account::new().await;
    let desk = TestApp::new("Desk");
    let anew = json!({ "service": a.service.service(), "anew": true });
    let mut theirs = other_account(&a.service, &desk);
    let trusts = json!({ "account_id": "another", "list_id": hex(&list_of(&theirs).id()) });
    a.client.ok("account.trust_new_list", trusts).await;
    for round in 1..=3 {
        let offer = if round == 1 {
            a.client.ok("account.host_offer", anew.clone()).await
        } else {
            let stop = json!({ "stop_agents": false });
            a.client.ok("account.detach", stop).await;
            host_offer(&a.service, &mut a.client).await
        };
        let id = format!("there-{round}");
        let host = HostRecord {
            epoch: round,
            ..record(&offer, &id)
        };
        theirs = grown(&theirs, &desk, Body::Host(host));
        let mut params = attach_params(&a.service, &id, "zhc_there");
        params["account_id"] = json!("another");
        params["entries"] = json!(texts(&theirs));
        let now = a.client.ok("account.attach", params).await;
        assert_eq!(
            (&now["account_id"], &now["epoch"]),
            (&json!("another"), &json!(round))
        );
    }

    let ours = a.service.trust_list();
    let offer = a.client.ok("account.host_offer", anew).await;
    let host = record(&offer, "");
    let cfg = ConnectConfig::new(a.service.url.clone()).unwrap();
    let (name, key, server_id) = (&host.name, &host.host_key, &host.server_id);
    let place = account::reserve_computer(&cfg, SESSION, name, key, server_id)
        .await
        .unwrap();
    let host = HostRecord {
        computer_id: place.computer_id.clone(),
        epoch: ours.next_epoch(server_id).unwrap(),
        ..host.clone()
    };
    a.service.sign(&a.phone, Body::Host(host));
    let user = a.service.user_id();
    let trusts = json!({ "account_id": user, "list_id": hex(&ours.id()) });
    a.client.ok("account.trust_new_list", trusts).await;
    let back = attach_params(&a.service, &place.computer_id, &place.credential);
    let now = a.client.call("account.attach", back).await;
    let now = now.expect("the person said yes, and it never comes back");
    assert_eq!(now["account_id"], user);
    a.server.stop().await;
}

/// The number of an entry counts within its list. Data from a saved file may still run where it
/// was saved, so there it counts in every list.
#[tokio::test]
async fn an_older_entry_is_refused_within_its_list_and_after_a_saved_file() {
    let mut a = Account::new().await;
    let leave = json!({ "stop_agents": false });
    a.client.ok("account.detach", leave).await;
    let store = a.server.server.store().clone();
    let (host, credential) = reserve(&a.service, &mut a.client).await;
    let id = host.computer_id.clone();
    let list = a.service.trust_list();
    let epoch = list.next_epoch(&host.server_id).unwrap();
    let host = HostRecord { epoch, ..host };
    a.service.sign(&a.phone, Body::Host(host));
    let same = attach_params(&a.service, &id, &credential);

    let desk = TestApp::new("Desk");
    let mut offer = host_offer(&a.service, &mut a.client).await;
    offer["epoch"] = json!(1);
    let other = attach_other(&a.service, &desk, &offer, "there");
    let start = from_base64url(other["entries"][0].as_str().unwrap()).unwrap();
    let list_id = hex(&list_of(&[start]).id());
    let trusts = json!({ "account_id": "another", "list_id": list_id });

    store.set_epoch(epoch + 1).unwrap();
    let refused = a.client.call("account.attach", same).await.unwrap_err();
    assert!(refused.message.contains("older record"), "{refused:?}");

    a.client.ok("account.trust_new_list", trusts).await;
    let restored = zerohead_core::HoldReason::Restored;
    store.hold_agents(restored, None).unwrap();
    let refused = a.client.call("account.attach", other.clone()).await;
    let refused = refused.unwrap_err();
    assert!(refused.message.contains("older record"), "{refused:?}");
    assert!(store.release_hold(restored).unwrap());
    let now = a.client.ok("account.attach", other).await;
    assert_eq!(now["account_id"], "another");
    assert_eq!(now["epoch"], 1);
    a.server.stop().await;
}

/// Its place and key in that list are over too, so the next account gets new ones.
#[tokio::test]
async fn a_computer_of_a_deleted_account_offers_itself_anew() {
    let mut a = Account::new().await;
    let before = host_offer(&a.service, &mut a.client).await;
    assert_eq!(before["computer_id"], *a.computer_id);
    let close = Body::Close { stop_agents: false };
    let close = a.phone.sign(&a.service.trust_list(), close);
    a.service.close_account(Some(close));
    a.is("state", "closed").await;
    let now = host_offer(&a.service, &mut a.client).await;
    assert_eq!(now["computer_id"], Value::Null);
    assert_ne!(now["host_key"], before["host_key"]);
    assert_eq!(now["server_id"], before["server_id"]);
    assert_eq!(now["epoch"], 2);
    let again = host_offer(&a.service, &mut a.client).await;
    assert_eq!(again["host_key"], now["host_key"]);
    a.server.stop().await;
}

#[tokio::test]
async fn the_data_runs_in_one_place() {
    let (mut a, company, _) = with_a_run().await;
    let host = a.service.trust_list().hosts()[0].record.clone();
    let keys = generate_computer_keys();
    let cfg = ConnectConfig::new(a.service.url.clone()).unwrap();
    let there =
        account::reserve_computer(&cfg, SESSION, "New PC", &keys.public_key, &host.server_id)
            .await
            .unwrap();
    let moved = HostRecord {
        host_key: keys.public_key.clone().try_into().unwrap(),
        computer_id: there.computer_id.clone(),
        epoch: host.epoch + 1,
        name: "New PC".into(),
        ..host.clone()
    };
    a.service.sign(&a.phone, Body::Host(moved));
    a.is("runs_elsewhere", true).await;
    let held = a.client.ok("agents.hold_status", json!({})).await["holds"][0].clone();
    assert_eq!(held["reason"], "elsewhere");
    assert_eq!(held["detail"], "New PC");
    let release = json!({ "reason": "elsewhere" });
    let refused = a.client.call("agents.release_hold", release).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    tokio::time::timeout(PATIENCE, async {
        while runs(&mut a.client, &company).await == ["running"] {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the run went on");

    // To come back it needs a new key and the epoch after that one.
    let offer = host_offer(&a.service, &mut a.client).await;
    assert_eq!(offer["computer_id"], Value::Null);
    assert_eq!(offer["epoch"], host.epoch + 2);
    assert_ne!(offer["host_key"], base64url(&host.host_key));
    a.server.stop().await;
}

#[tokio::test]
async fn an_app_joins_the_server_that_was_there_before_it() {
    let (mut a, company, _) = with_a_run().await;
    let offer = host_offer(&a.service, &mut a.client).await;
    let known = a.service.trust_list().hosts()[0].record.clone();
    assert_eq!(offer["computer_id"], a.computer_id.as_str());
    assert_eq!(record(&offer, &a.computer_id), known);

    let desktop = TestApp::new("Desktop app");
    a.service.let_in(&a.phone, &desktop, false);
    let mut phone = open(&a.service, &a.phone).await;
    let connects = a.service.relay_connects();
    // The computer has to say itself that the app is on it, and only somebody here can ask it to.
    let ask = json!({ "service": a.service.service(), "app": hex(&desktop.id()) });
    assert!(phone.call("account.host_offer", ask.clone()).await.is_err());
    let mut paired = a.server.client().await;
    assert!(
        paired
            .call("account.host_offer", ask.clone())
            .await
            .is_err()
    );
    let odd = json!({ "service": a.service.service(), "app": "app" });
    assert!(a.client.call("account.host_offer", odd).await.is_err());
    assert!(!a.service.agreed(&a.computer_id, &desktop.id()));
    assert_eq!(a.client.ok("account.host_offer", ask.clone()).await, offer);
    assert!(a.service.agreed(&a.computer_id, &desktop.id()));

    let joined = HostRecord {
        app: Some(desktop.id()),
        name: "My PC".into(),
        ..known.clone()
    };
    a.service.sign(&a.phone, Body::Host(joined));
    a.catches_up().await;

    // Only its name and app are new. The connection, the key, the holds and the runs stay.
    phone.ok("companies.list", json!({})).await;
    assert_eq!(a.service.relay_connects(), connects);
    let now = status(&mut a.client).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["runs_elsewhere"], false);
    assert_eq!(now["epoch"], known.epoch);
    assert_eq!(now["host_key"], base64url(&known.host_key));
    assert!(a.holds().await.is_empty());
    assert_eq!(runs(&mut a.client, &company).await, ["running"]);
    let offer = host_offer(&a.service, &mut a.client).await;
    assert_eq!(offer["name"], "My PC");

    a.service.set_down(true);
    let refused = a.client.call("account.host_offer", ask).await.unwrap_err();
    assert_eq!(refused.code, ErrorCode::Conflict);
    assert!(refused.message.contains("could not be reached"));
    a.server.stop().await;
}

#[tokio::test]
async fn restore_keeps_the_destination_sign_in_but_needs_a_host_for_the_restored_data() {
    let (mut a, identity) = restore_unlisted_data().await;
    let (host, credential) = reserve(&a.service, &mut a.client).await;
    assert_eq!(host.epoch, identity.epoch + 1);
    let id = host.computer_id.clone();
    a.service.sign(&a.phone, Body::Host(host));
    a.client
        .ok(
            "account.attach",
            attach_params(&a.service, &id, &credential),
        )
        .await;
    let result = a
        .client
        .ok("restore.start_here", json!({"confirmed":true}))
        .await;
    assert_eq!(result["held"], false);
    assert_eq!(result["epoch"], identity.epoch + 1);
    a.server.stop().await;
}

#[tokio::test]
async fn restore_and_sign_out_never_forget_the_destination_trust_list() {
    let (mut a, _) = restore_unlisted_data().await;
    let had = a.server.server.store().account_last().unwrap().had;
    assert!(had.is_some());
    a.client
        .ok("account.detach", json!({"stop_agents":false}))
        .await;
    (a.server, a.client) = restart(a.server).await;
    assert_eq!(a.server.server.store().account_last().unwrap().had, had);
    let other = FakeService::start().await;
    connect_link::save(&home(&a.server), &legacy_link(&other).await).unwrap();
    (a.server, a.client) = restart(a.server).await;
    let stranger = other.add_device("Unlisted");
    assert!(!other.computer_online() || !answers(&other, &stranger).await);
    assert!(
        a.client
            .call("connect.pair_start", json!({}))
            .await
            .is_err()
    );
    assert_eq!(a.server.server.store().account_last().unwrap().had, had);
    a.server.stop().await;
}

async fn restore_unlisted_data() -> (Account, zerohead_store::ServerIdentity) {
    let mut a = Account::new().await;
    let original = status(&mut a.client).await;
    let src = tempfile::tempdir().unwrap();
    let path = src.path().join("copy.age");
    let source = std::sync::Arc::new(zerohead_store::Store::open(src.path().join("from")).unwrap());
    source.create_company("Moved").unwrap();
    let identity = source.server_identity().unwrap();
    let password = zerohead_backup::suggest_password().unwrap();
    let output = path.clone();
    let secret = password.clone();
    tokio::task::spawn_blocking(move || {
        let p = zerohead_backup::Progress {
            cancelled: &std::sync::atomic::AtomicBool::new(false),
            report: &|_| {},
        };
        zerohead_backup::export(
            &zerohead_backup::ExportHold::take(source).unwrap(),
            &output,
            &secret.into(),
            &p,
        )
        .unwrap();
    })
    .await
    .unwrap();
    let target = home(&a.server);
    std::fs::create_dir_all(target.join("skills")).unwrap();
    std::fs::write(target.join("skills/page.md"), "previous").unwrap();
    let params = json!({"path":path,"password":password,"replace":true});
    a.client.ok("restore.start", params).await;
    let mut interval = tokio::time::interval(Duration::from_millis(100));
    tokio::time::timeout(Duration::from_secs(180), async {
        loop {
            interval.tick().await;
            let status = a.client.ok("backup.status", json!({})).await;
            assert_ne!(status["phase"], "failed", "{status}");
            if status["phase"] == "restart_needed" {
                break;
            }
        }
    })
    .await
    .unwrap();
    (a.server, a.client) = restart(a.server).await;
    let now = status(&mut a.client).await;
    for key in ["account_id", "list_id", "head", "computer_id", "email"] {
        assert_eq!(now[key], original[key], "{key}");
    }
    assert_eq!(now["server_id"], identity.server_id);
    assert!(
        a.client
            .call("restore.start_here", json!({"confirmed":true}))
            .await
            .is_err()
    );
    let list = a.client.ok("restore.checklist", json!({})).await;
    assert_eq!(list["held"], true);
    let old = target.join(list["previous"][0]["name"].as_str().unwrap());
    assert_eq!(
        std::fs::read_to_string(old.join("skills/page.md")).unwrap(),
        "previous"
    );
    (a, identity)
}

#[tokio::test]
async fn data_from_a_saved_file_comes_with_a_new_key_and_the_next_epoch() {
    let mut a = Account::new().await;
    let known = a.service.trust_list().hosts()[0].record.clone();
    let store = a.server.server.store().clone();
    store
        .hold_agents(zerohead_core::HoldReason::Restored, None)
        .unwrap();
    store
        .hold_agents(zerohead_core::HoldReason::Export, None)
        .unwrap();
    // Each ends in its own way only, and this method says how.
    for (reason, instead) in [
        ("restored", "Start the agents here"),
        ("export", "Stop saving"),
    ] {
        let release = json!({ "reason": reason });
        let refused = a.client.call("agents.release_hold", release).await;
        let refused = refused.unwrap_err();
        assert_eq!(refused.code, ErrorCode::Conflict);
        assert!(refused.message.contains(instead), "{}", refused.message);
    }
    store
        .release_hold(zerohead_core::HoldReason::Export)
        .unwrap();

    let offer = host_offer(&a.service, &mut a.client).await;
    assert_eq!(offer["computer_id"], Value::Null);
    assert_eq!(offer["epoch"], known.epoch + 1);
    assert_ne!(offer["host_key"], base64url(&known.host_key));

    let (host, credential) = reserve(&a.service, &mut a.client).await;
    let id = host.computer_id.clone();
    a.service.sign(&a.phone, Body::Host(host));
    let params = attach_params(&a.service, &id, &credential);
    let now = a.client.ok("account.attach", params).await;
    assert_eq!(now["epoch"], known.epoch + 1);
    let identity = store.server_identity().unwrap();
    assert_eq!(identity.epoch, known.epoch + 1);
    assert_eq!(a.holds().await, ["restored"], "attaching starts nothing");
    a.server.stop().await;
}

#[tokio::test]
async fn signing_out_keeps_the_data_and_another_list_needs_a_person_here() {
    let mut a = Account::new().await;
    a.client
        .ok("companies.create", json!({"name": "Acme"}))
        .await;
    let list_id = hex(&a.service.trust_list().id());

    // Somebody with the password and the email began the list again.
    let thief = TestApp::new("Thief");
    a.service.restart_list(&thief);
    a.is("state", "new_list").await;
    let now = status(&mut a.client).await;
    assert_eq!(now["list_id"], list_id, "it goes on with its own");
    let (host, credential) = reserve(&a.service, &mut a.client).await;
    let id = host.computer_id.clone();
    a.service.sign(&thief, Body::Host(host));
    let theirs = attach_params(&a.service, &id, &credential);
    let refused = a.client.call("account.attach", theirs.clone()).await;
    assert_eq!(refused.unwrap_err().code, ErrorCode::Conflict);
    assert_eq!(status(&mut a.client).await["list_id"], list_id);

    // Signing out does not open the door either.
    let stop = json!({ "stop_agents": true });
    let now = a.client.ok("account.detach", stop).await;
    assert_eq!(now["state"], "none");
    assert_eq!(now["belongs_to"]["list_id"], list_id);
    assert_eq!(a.holds().await, ["signed_out"]);
    assert!(connect_link::load(&home(&a.server)).unwrap().is_none());
    assert!(a.client.call("account.attach", theirs).await.is_err());
    let companies = a.client.ok("companies.list", json!({})).await;
    assert_eq!(companies["companies"].as_array().unwrap().len(), 1);

    // The person at the computer accepts it. The old key went with the link.
    let new_list = hex(&a.service.trust_list().id());
    let accept = json!({ "account_id": a.service.user_id(), "list_id": new_list });
    a.client.ok("account.trust_new_list", accept).await;
    let (host, credential) = reserve(&a.service, &mut a.client).await;
    let id = host.computer_id.clone();
    let list = a.service.trust_list();
    let epoch = list.next_epoch(&host.server_id).unwrap();
    a.service
        .sign(&thief, Body::Host(HostRecord { epoch, ..host }));
    let params = attach_params(&a.service, &id, &credential);
    let now = a.client.ok("account.attach", params).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["list_id"], new_list);
    assert_eq!(now["agents_held"], false);
    until_online(&a.service, &mut a.client).await;
    assert_eq!(refusal(&a.service, &a.phone, &[]).await, BEHIND);
    a.server.stop().await;
}

#[tokio::test]
async fn a_list_that_was_changed_on_disk_lets_nobody_in() {
    let a = Account::new().await;
    let TestServer { server, dir } = a.server;
    server.shutdown().await;
    let conn = rusqlite::Connection::open(dir.path().join("data/instance.sqlite")).unwrap();
    let broken = "UPDATE trust_entries SET entry = zeroblob(200) WHERE number = 1";
    assert_eq!(conn.execute(broken, []).unwrap(), 1);
    drop(conn);
    let server = start_in(dir).await;
    let mut client = local(&server).await;
    until_online(&a.service, &mut client).await;
    let entries = a.service.trust_entries();
    assert_eq!(refusal(&a.service, &a.phone, &entries).await, NOT_APPROVED);
    assert_eq!(status(&mut client).await["agents_held"], false);
    server.stop().await;
}

/// Whether anybody who sends `line` first gets an answer from this computer.
async fn answers(service: &FakeService, device: &FakeDevice) -> bool {
    let mut channel = service.connect(device);
    let ask = json!({"id": "1", "method": "companies.create", "params": {"name": "Owned"}});
    channel.send(&[&[0u8][..], ask.to_string().as_bytes()].concat());
    // Closed, or nothing at all when the computer is gone. The first company of a process takes a
    // while when many tests run at once.
    channel.recv(Duration::from_secs(3)).await.is_ok()
}

async fn companies(client: &mut Client) -> usize {
    let companies = client.ok("companies.list", json!({})).await;
    companies["companies"].as_array().unwrap().len()
}

/// Signing out is the moment in which there is no list, and somebody with a valid pass keeps
/// trying through all of it.
#[tokio::test]
async fn signing_out_lets_nobody_in() {
    let mut a = Account::new().await;
    let stranger = a.service.add_device("Stranger");
    let left = std::sync::atomic::AtomicBool::new(false);
    let tries = async {
        while !left.load(std::sync::atomic::Ordering::Relaxed) {
            if a.service.computer_online() {
                assert!(!answers(&a.service, &stranger).await, "it got in");
            }
            tokio::time::sleep(Duration::from_millis(1)).await;
        }
    };
    let out = async {
        let keep = json!({ "stop_agents": false });
        let now = a.client.ok("account.detach", keep).await;
        assert_eq!(now["state"], "none");
        assert_eq!(now["link_problem"], Value::Null);
        tokio::time::sleep(Duration::from_secs(1)).await;
        left.store(true, std::sync::atomic::Ordering::Relaxed);
    };
    tokio::join!(tries, out);
    assert!(!a.service.computer_online());
    assert_eq!(companies(&mut a.client).await, 0);
    a.server.stop().await;
}

/// The file cannot be deleted. It names a list that this computer does not have any more.
#[cfg(unix)]
#[tokio::test]
async fn a_link_file_that_stays_after_signing_out_opens_nothing() {
    use std::os::unix::fs::PermissionsExt;
    let mut a = Account::new().await;
    let folder = home(&a.server);
    let file = connect_link::path(&folder);
    let bytes = std::fs::read(&file).unwrap();
    // A folder in its place cannot be written or removed as a file.
    std::fs::remove_file(&file).unwrap();
    std::fs::create_dir(&file).unwrap();
    std::fs::write(file.join("kept"), b"").unwrap();
    let keep = json!({ "stop_agents": false });
    let now = a.client.ok("account.detach", keep.clone()).await;
    assert_eq!(now["state"], "none");
    assert_eq!(now["link_problem"], "left_over");
    std::fs::remove_dir_all(&file).unwrap();
    std::fs::write(&file, bytes).unwrap();
    std::fs::set_permissions(&file, std::fs::Permissions::from_mode(0o600)).unwrap();

    let TestServer { server, dir } = a.server;
    server.shutdown().await;
    let server = start_in(dir).await;
    let mut client = local(&server).await;
    assert_eq!(status(&mut client).await["link_problem"], "left_over");
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert!(!a.service.computer_online());
    // Signing out once more deletes it.
    let now = client.ok("account.detach", keep).await;
    assert_eq!(now["link_problem"], Value::Null);
    assert!(!file.exists());
    server.stop().await;
}

/// Once this server had a list, no link without one counts, wherever it comes from.
#[tokio::test]
async fn an_old_link_never_brings_the_old_rule_back() {
    let mut a = Account::new().await;
    let keep = json!({ "stop_agents": false });
    a.client.ok("account.detach", keep).await;
    let service = FakeService::start().await;
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let keys = generate_computer_keys();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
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
    connect_link::save(&home(&a.server), &link).unwrap();
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert!(!service.computer_online());
    let mut paired = a.server.client().await;
    for method in ["connect.pair_start", "connect.account"] {
        let refused = paired.call(method, json!({ "password": "x" })).await;
        assert_eq!(refused.unwrap_err().code, ErrorCode::Invalid, "{method}");
    }
    let (server, _client) = restart(a.server).await;
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert!(!service.computer_online());
    server.stop().await;
}

/// `instance.sqlite` is lost or put back from an older copy, and the link file stays.
#[tokio::test]
async fn a_link_with_a_list_needs_the_database_that_has_it() {
    let a = Account::new().await;
    let link = std::fs::read(connect_link::path(&home(&a.server))).unwrap();
    a.server.stop().await;
    let server = TestServer::start_with(|config| {
        std::fs::create_dir_all(&config.home).unwrap();
        std::fs::write(connect_link::path(&config.home), link).unwrap();
    })
    .await;
    let mut client = local(&server).await;
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert!(!a.service.computer_online());
    let now = status(&mut client).await;
    assert_eq!(now["state"], "none");
    assert_eq!(now["computer_id"], Value::Null, "nothing to go on from");
    // A program that knows nothing of lists cannot read that file either.
    let file: Value =
        serde_json::from_slice(&std::fs::read(connect_link::path(&home(&server))).unwrap())
            .unwrap();
    assert!(file.get("service_url").is_none() && file.get("computer").is_none());
    server.stop().await;
}

/// The service gives a device its ID, so the ID says nothing about who it is.
#[tokio::test]
async fn a_refused_device_stays_out_under_any_id() {
    let mut a = Account::new().await;
    drop(open(&a.service, &a.phone).await);
    let id = json!({ "connect_device_id": a.phone.device.id });
    a.client.ok("connect.refuse", id).await;
    let turned_away = a.service.connect_app(&a.phone, None, &[]);
    let mut turned_away = turned_away;
    assert_eq!(turned_away.closed(PATIENCE).await, Some(4401));
    let other = FakeDevice {
        id: a.service.add_device("Phone").id,
        name: "Phone".into(),
        key: a.phone.device.key.clone(),
    };
    let closed = a.service.connect(&other).closed_with(PATIENCE).await;
    assert_eq!(closed.unwrap().0, 4401);
    // Not after a restart either.
    let (server, mut client) = restart(a.server).await;
    until_online(&a.service, &mut client).await;
    let closed = a.service.connect(&other).closed_with(PATIENCE).await;
    assert_eq!(closed.unwrap().0, 4401);
    server.stop().await;
}

/// The one who brings the removal is gone before its answer, as when a time limit ends the call.
#[tokio::test]
async fn a_removal_is_carried_out_also_when_whoever_brought_it_is_gone() {
    let (mut a, company, _) = with_a_run().await;
    let known = a.service.trust_entries();
    let stop = Body::Remove(Target::Host {
        computer_id: a.computer_id.clone(),
        stop_agents: true,
    });
    let entries = grown(&known, &a.phone, stop);
    let params = json!({ "entries": texts(&entries[known.len()..]) });
    let ask = json!({"id": "1", "method": "trust.follow", "params": params}).to_string();
    let mut phone = open(&a.service, &a.phone).await;
    phone.channel.send(&[&[0u8][..], ask.as_bytes()].concat());
    drop(phone);
    a.is("state", "removed").await;
    assert_eq!(a.holds().await, ["removed"]);
    tokio::time::timeout(PATIENCE, async {
        while runs(&mut a.client, &company).await == ["running"] {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the run went on");
    a.server.stop().await;
}

/// The disk is full while a removal is stored.
#[tokio::test]
async fn a_removal_that_cannot_be_stored_still_keeps_the_device_out() {
    let mut a = Account::new().await;
    let tablet = TestApp::new("Tablet");
    a.service.let_in(&a.phone, &tablet, false);
    a.catches_up().await;
    let mut phone = open(&a.service, &a.phone).await;
    let mut old = open(&a.service, &tablet).await;
    let conn = rusqlite::Connection::open(home(&a.server).join("instance.sqlite")).unwrap();
    conn.execute_batch(
        "CREATE TRIGGER full BEFORE INSERT ON trust_entries
         BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END;",
    )
    .unwrap();
    let known = a.service.trust_entries();
    a.service.sign(&a.phone, remove(&tablet));
    assert_eq!(ended(&mut old).await.0, 4401);
    let entries = texts(&a.service.trust_entries()[known.len()..]);
    let follow = json!({ "entries": entries });
    let failed = phone.call("trust.follow", follow.clone()).await;
    assert_eq!(failed.unwrap_err().code, ErrorCode::Internal);
    // The list here is the old one still, and the tablet is in it.
    let head = status(&mut a.client).await["head"].clone();
    assert_eq!(head, head_of(&known));
    let closed = a.service.connect_app(&tablet, None, &[]);
    let mut closed = closed;
    assert_eq!(closed.closed(PATIENCE).await, Some(4401));
    phone.ok("companies.list", json!({})).await;

    conn.execute_batch("DROP TRIGGER full;").unwrap();
    phone.ok("trust.follow", follow).await;
    a.catches_up().await;
    a.server.stop().await;
}

/// Who lost the right to approve when a person chose cannot make him choose again and again, and a
/// version that was not chosen has taken nothing from anybody.
#[tokio::test]
async fn a_choice_is_made_once() {
    let mut a = Account::new().await;
    let (old, tablet) = (TestApp::new("Old phone"), TestApp::new("Tablet"));
    a.service.let_in(&a.phone, &old, true);
    a.service.let_in(&a.phone, &tablet, false);
    a.catches_up().await;
    let common = a.service.trust_entries();
    drop(open(&a.service, &tablet).await);
    let devices = |store: std::sync::Arc<zerohead_store::Store>| {
        let devices = store.list_devices().unwrap();
        devices.iter().any(|device| device.name == "Tablet")
    };
    let store = a.server.server.store().clone();
    assert!(devices(store.clone()));

    // The phone removes the old one, which removes the tablet at the same place.
    let ours = grown(&common, &a.phone, remove(&old));
    a.service.show_list(ours.clone());
    a.service.tell_account();
    a.is("head", head_of(&ours)).await;
    let fork = |number: u8| {
        let new = TestApp::new(&format!("Helper {number}"));
        let first = grown(&common, &old, remove(&tablet));
        grown(&first, &old, device(&new, true))
    };
    let mut phone = open(&a.service, &a.phone).await;
    let bring = |entries: Vec<Vec<u8>>| json!({ "entries": texts(&entries[common.len()..]) });
    let theirs = fork(0);
    let branch = phone.call("trust.follow", bring(theirs)).await;
    assert_eq!(branch.unwrap_err().message, "branch");
    assert_eq!(status(&mut a.client).await["state"], "branch");
    assert!(devices(store.clone()), "nobody chose that yet");
    let choice = json!({ "head": head_of(&ours) });
    a.client.ok("account.choose_branch", choice).await;
    assert!(devices(store.clone()));

    // Every other entry it signs for that place is another version, if anybody counts it.
    for number in 1..4 {
        let new = TestApp::new(&format!("Again {number}"));
        let again = grown(&common, &old, device(&new, true));
        let refused = phone.call("trust.follow", bring(again)).await;
        assert_eq!(refused.unwrap_err().code, ErrorCode::Invalid);
        assert_eq!(status(&mut a.client).await["state"], "attached");
    }
    open(&a.service, &tablet).await;
    a.server.stop().await;
}

/// A computer that was off for months: the list says that its agents have to stop, and none of them
/// starts before it has read that. An outage holds them for a moment only.
#[tokio::test]
async fn no_agent_starts_before_the_first_look_at_the_list() {
    let mut specs = None;
    let server =
        TestServer::start_with(|config| specs = Some(HoldingAdapter::install(config))).await;
    let mut a = Account::with(server).await;
    let (company, agent) = working_agent(&mut a.client).await;
    // A task that waits: the hold of an export ends when the server starts again.
    // Through the engine, which waits for a pass that looked before there was a hold.
    let engine = a.server.server.engine();
    let export = zerohead_core::HoldReason::Export;
    engine.hold_agents(export, None).await.unwrap();
    give_task(&mut a.client, &company, &agent).await;
    assert_eq!(runs(&mut a.client, &company).await, [""; 0]);
    let TestServer { server, dir } = a.server;
    server.shutdown().await;
    a.service.sign(
        &a.phone,
        Body::Remove(Target::Host {
            computer_id: a.computer_id.clone(),
            stop_agents: true,
        }),
    );
    let data = dir.path().join("data");
    let mut started = None;
    let mut server = TestServer::start_with(|config| {
        config.home = data;
        started = Some(HoldingAdapter::install(config));
    })
    .await;
    server.dir = dir;
    let mut client = local(&server).await;
    until(&mut client, "state", json!("removed")).await;
    tokio::time::sleep(Duration::from_millis(500)).await;
    assert_eq!(runs(&mut client, &company).await, [""; 0]);
    assert!(started.unwrap().try_recv().is_err());
    server.stop().await;
}

/// Waits a while for the computer at the relay, and says whether it came.
async fn comes_online(service: &FakeService) -> bool {
    for _ in 0..150 {
        if service.computer_online() {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    false
}

async fn plain_link(service: &FakeService) -> StoredLink {
    let cfg = ConnectConfig::new(service.url.clone()).unwrap();
    let session = AccountSession {
        token: SESSION.into(),
        expires_in: 60,
    };
    let keys = generate_computer_keys();
    StoredLink {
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
    }
}

async fn pinned(server: &TestServer, count: usize) {
    tokio::time::timeout(PATIENCE, async {
        while server.server.store().connect_pins().unwrap().len() < count {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("a device was not kept");
}

/// Like [`attach`], for a list that knows this server already.
async fn attach_again(service: &FakeService, client: &mut Client, app: &TestApp) -> Value {
    let (host, credential) = reserve(service, client).await;
    let id = host.computer_id.clone();
    let epoch = service.trust_list().next_epoch(&host.server_id).unwrap();
    let epoch = epoch.max(host.epoch);
    service.sign(app, Body::Host(HostRecord { epoch, ..host }));
    let params = attach_params(service, &id, &credential);
    let now = client.ok("account.attach", params).await;
    until_online(service, client).await;
    now
}

#[tokio::test]
async fn a_computer_that_never_had_a_list_is_linked_again_after_signing_out() {
    let service = FakeService::start().await;
    let (server, mut client, _) = linked_before(&service).await;
    let keep = json!({ "stop_agents": false });
    client.ok("account.detach", keep).await;
    tokio::time::timeout(PATIENCE, async {
        while service.computer_id().is_some() {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the place was not given back");
    let next = plain_link(&service).await;
    connect_link::save(&home(&server), &next).unwrap();
    let running = comes_online(&service).await;
    let said = client.ok("connect.status", json!({})).await["status"].clone();
    let (server, _client) = restart(server).await;
    let after = comes_online(&service).await;
    server.stop().await;
    assert!(
        running && after,
        "while it runs: {running} ({}: {}), after a start: {after}",
        said["relay"],
        said["detail"]
    );
}

#[tokio::test]
async fn another_version_is_kept_as_it_was_signed() {
    let mut wrong = Vec::new();
    for choose in [false, true] {
        let mut a = Account::new().await;
        let old = TestApp::new("Old phone");
        a.service.let_in(&a.phone, &old, true);
        a.catches_up().await;
        let common = a.service.trust_entries();
        let ours = grown(&common, &a.phone, remove(&old));
        a.service.show_list(ours.clone());
        a.service.tell_account();
        a.is("head", head_of(&ours)).await;
        let theirs = grown(&common, &old, device(&TestApp::new("One"), false));
        let theirs = grown(&theirs, &old, device(&TestApp::new("Two"), false));
        // Both entries for that place, one after the other, from a device that is in no list.
        let both = [&ours[..], &theirs[common.len()..]].concat();
        let stranger = TestApp::new("Stranger");
        assert_eq!(refusal(&a.service, &stranger, &both).await, NOT_APPROVED);
        let now = status(&mut a.client).await;
        assert_eq!(now["state"], "branch");
        assert_eq!(now["branches"][1]["head"], head_of(&theirs));
        let mut wanted = "branch";
        if choose {
            let head = json!({ "head": head_of(&theirs) });
            let now = a.client.ok("account.choose_branch", head).await;
            assert_eq!(now["head"], head_of(&theirs));
            wanted = "attached";
        }
        let (server, mut client) = restart(a.server).await;
        until_online(&a.service, &mut client).await;
        let now = status(&mut client).await;
        let comes_in = answers(&a.service, &a.phone.device).await;
        server.stop().await;
        if now["state"] != wanted || now["head"].is_null() || !comes_in {
            wrong.push(format!(
                "chosen: {choose}, state: {}, head: {}, a device of both comes in: {comes_in}",
                now["state"], now["head"]
            ));
        }
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}

#[tokio::test]
async fn the_version_with_this_computer_ends_the_hold_of_the_other_one() {
    let mut a = Account::new().await;
    let old = TestApp::new("Old phone");
    a.service.let_in(&a.phone, &old, true);
    a.catches_up().await;
    let common = a.service.trust_entries();
    let host = a.service.trust_list().hosts()[0].record.clone();
    let moved = HostRecord {
        host_key: generate_computer_keys()
            .public_key
            .clone()
            .try_into()
            .unwrap(),
        computer_id: "another".into(),
        epoch: host.epoch + 1,
        name: "Another PC".into(),
        ..host
    };
    let theirs = grown(&common, &old, Body::Host(moved));
    let ours = grown(&common, &a.phone, remove(&old));
    a.service.show_list(theirs);
    a.service.tell_account();
    a.is("runs_elsewhere", true).await;
    assert_eq!(a.holds().await, ["elsewhere"]);
    let mut phone = open(&a.service, &a.phone).await;
    let removal = json!({ "entries": texts(&ours[common.len()..]) });
    let branch = phone.call("trust.follow", removal).await.unwrap_err();
    assert_eq!(branch.message, "branch");
    let choice = json!({ "head": head_of(&ours) });
    let now = a.client.ok("account.choose_branch", choice).await;
    assert_eq!(now["state"], "attached");
    assert_eq!(now["runs_elsewhere"], false);
    let release = json!({ "reason": "elsewhere" });
    let release = a.client.call("agents.release_hold", release).await;
    let holds = a.holds().await;
    a.server.stop().await;
    assert!(
        holds.is_empty(),
        "{holds:?}, and ending it says {release:?}"
    );
}

#[tokio::test]
async fn a_device_from_before_is_shown_as_long_as_it_comes_in() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    let laptop = service.add_device("Old laptop");
    drop(open_old(&service, &laptop).await);
    pinned(&server, 1).await;
    // Its first offer was taken back, so this computer comes in with a new key and a new ID.
    let over = json!({ "service": service.service() });
    client.ok("account.withdraw_offer", over).await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let now = attach_again(&service, &mut client, &phone).await;
    assert_ne!(now["computer_id"], *link.computer.computer_id);
    let first = now["devices_from_before"].as_array().unwrap().len();
    let first_in = answers(&service, &laptop).await;

    // Signed out and let in again.
    let keep = json!({ "stop_agents": false });
    client.ok("account.detach", keep).await;
    let now = attach_again(&service, &mut client, &phone).await;
    let second = now["devices_from_before"].as_array().unwrap().len();
    let second_in = answers(&service, &laptop).await;
    server.stop().await;
    assert!(
        (first == 1 || !first_in) && (second == 1 || !second_in),
        "with a new ID: shown {first}, comes in {first_in}. After signing out and in: shown {second}, comes in {second_in}"
    );
}

#[tokio::test]
async fn every_device_from_before_can_be_turned_away() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    // The relay hands over no such ID any more. An earlier version kept what came.
    let store = server.server.store();
    let key = generate_computer_keys().public_key.clone();
    let id = &link.computer.computer_id;
    store.connect_session_opened(" laptop", id).unwrap();
    store.pin_connect_device(" laptop", &key).unwrap();
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let offer = host_offer(&service, &mut client).await;
    service.sign(&phone, Body::Host(record(&offer, id)));
    let params = attach_params(&service, id, &link.computer.credential);
    let now = client.ok("account.attach", params).await;
    let shown = now["devices_from_before"][0]["connect_device_id"].clone();
    assert_eq!(shown, " laptop");
    let away = json!({ "connect_device_id": shown });
    client.ok("connect.refuse", away).await;
    assert!(store.devices_from_before().unwrap().is_empty());
    let now = status(&mut client).await;
    assert_eq!(now["devices_from_before"], json!([]));
    server.stop().await;
}

#[tokio::test]
async fn a_stop_while_a_list_is_taken_costs_nobody_his_place() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    let laptop = service.add_device("Old laptop");
    drop(open_old(&service, &laptop).await);
    pinned(&server, 1).await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let offer = host_offer(&service, &mut client).await;
    let id = &link.computer.computer_id;
    service.sign(&phone, Body::Host(record(&offer, id)));
    // The file is written, and the database is not.
    let TestServer { server, dir } = server;
    server.shutdown().await;
    let taken = StoredLink {
        list_id: Some(hex(&service.trust_list().id())),
        ..link
    };
    let data = dir.path().join("data");
    connect_link::save(&data, &taken).unwrap();
    let path = connect_link::path(&data);
    let mut file: Value = serde_json::from_slice(&std::fs::read(&path).unwrap()).unwrap();
    file["before"] = json!(*taken.computer.computer_id);
    std::fs::write(&path, file.to_string()).unwrap();
    let server = start_in(dir).await;
    let mut client = local(&server).await;
    let between = status(&mut client).await;
    assert_eq!(between["link_problem"], "left_over");
    assert!(!service.computer_online(), "nobody comes in between");
    let now = attach_again(&service, &mut client, &phone).await;
    assert_eq!(now["devices_from_before"][0]["name"], "Old laptop");
    assert!(answers(&service, &laptop).await);
    let file = std::fs::read(&path).unwrap();
    let file: Value = serde_json::from_slice(&file).unwrap();
    assert!(file.get("before").is_none(), "only until then");
    server.stop().await;
}

#[tokio::test]
async fn restored_data_does_not_forget_that_there_was_a_list() {
    let mut a = Account::new().await;
    let src = tempfile::tempdir().unwrap();
    let path = src.path().join("copy.age");
    let source = std::sync::Arc::new(zerohead_store::Store::open(src.path().join("from")).unwrap());
    source.create_company("Moved").unwrap();
    let password = zerohead_backup::suggest_password().unwrap();
    let (output, secret) = (path.clone(), password.clone());
    tokio::task::spawn_blocking(move || {
        let p = zerohead_backup::Progress {
            cancelled: &std::sync::atomic::AtomicBool::new(false),
            report: &|_| {},
        };
        let hold = zerohead_backup::ExportHold::take(source).unwrap();
        zerohead_backup::export(&hold, &output, &secret.into(), &p).unwrap();
    })
    .await
    .unwrap();
    let params = json!({ "path": path, "password": password, "replace": true });
    a.client.ok("restore.start", params).await;
    tokio::time::timeout(Duration::from_secs(180), async {
        loop {
            tokio::time::sleep(Duration::from_millis(100)).await;
            let status = a.client.ok("backup.status", json!({})).await;
            assert_ne!(status["phase"], "failed", "{status}");
            if status["phase"] == "restart_needed" {
                break;
            }
        }
    })
    .await
    .unwrap();
    (a.server, a.client) = restart(a.server).await;
    assert_eq!(status(&mut a.client).await["state"], "attached");
    let had = a.server.server.store().account_last().unwrap().had;
    let keep = json!({ "stop_agents": false });
    a.client.ok("account.detach", keep).await;
    (a.server, a.client) = restart(a.server).await;
    let other = FakeService::start().await;
    let link = plain_link(&other).await;
    connect_link::save(&home(&a.server), &link).unwrap();
    let online = comes_online(&other).await;
    let stranger = other.add_device("Stranger");
    let got_in = online && answers(&other, &stranger).await;
    a.server.stop().await;
    assert!(
        had.is_some() && !got_in,
        "the list it had: {had:?}, a valid pass alone opened it: {got_in}"
    );
}

/// A list that somebody else began, behind an entry that is true here. As a version of this list it
/// has none of the person's devices, so it would keep every one of them out.
#[tokio::test]
async fn another_list_is_no_version_of_this_one_wherever_it_begins() {
    let mut a = Account::new().await;
    let known = a.service.trust_entries()[1].clone();
    let stranger = TestApp::new("Stranger");
    let start = stranger.start_entry(a.service.user_id(), &a.service.service());
    // Alone it is refused, and so it has to be after an entry that this computer has.
    refusal(&a.service, &stranger, std::slice::from_ref(&start)).await;
    assert_eq!(status(&mut a.client).await["state"], "attached");
    refusal(&a.service, &stranger, &[known, start]).await;
    let now = status(&mut a.client).await;
    let comes_in = answers(&a.service, &a.phone.device).await;
    // Whoever takes it for the right one then opens this computer for the stranger, without a number.
    let mut chosen = Value::Null;
    if let Some(other) = now["branches"].get(1) {
        let head = json!({ "head": other["head"] });
        let _ = a.client.call("account.choose_branch", head).await;
        chosen = json!(answers(&a.service, &stranger.device).await);
    }
    a.server.stop().await;
    assert!(
        now["state"] == "attached" && comes_in,
        "state: {}, the phone comes in: {comes_in}, after choosing the other one the stranger does: {chosen}",
        now["state"]
    );
}

/// The service gives out the IDs. It hands over the person's own phone under the one that a device
/// from before has.
#[tokio::test]
async fn a_device_from_before_never_gets_the_name_or_key_of_another_one() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    let laptop = service.add_device("Old laptop");
    drop(open_old(&service, &laptop).await);
    pinned(&server, 1).await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let offer = host_offer(&service, &mut client).await;
    let id = &link.computer.computer_id;
    service.sign(&phone, Body::Host(record(&offer, id)));
    let params = attach_params(&service, id, &link.computer.credential);
    client.ok("account.attach", params).await;
    until_online(&service, &mut client).await;
    let disguised = FakeDevice {
        id: laptop.id.clone(),
        name: "Phone".into(),
        key: phone.device.key.clone(),
    };
    drop(open_old(&service, &disguised).await);
    let shown = status(&mut client).await["devices_from_before"][0]["name"].clone();
    let away = json!({ "connect_device_id": laptop.id });
    client.ok("connect.refuse", away).await;
    let laptop_in = answers(&service, &laptop).await;
    let phone_in = answers(&service, &phone.device).await;
    server.stop().await;
    assert!(
        shown != "Phone" && !laptop_in && phone_in,
        "the old laptop is shown as {shown}. After it was turned away it comes in: {laptop_in}, and the phone does: {phone_in}"
    );
}

/// `zerohead connect refuse` and `allow` write to the database, and the server reads it later.
#[tokio::test]
async fn a_device_that_is_allowed_again_is_not_in_unseen() {
    let service = FakeService::start().await;
    let (server, mut client, link) = linked_before(&service).await;
    let laptop = service.add_device("Old laptop");
    drop(open_old(&service, &laptop).await);
    pinned(&server, 1).await;
    let phone = TestApp::new("Phone");
    service.start_list(&phone);
    let offer = host_offer(&service, &mut client).await;
    let id = &link.computer.computer_id;
    service.sign(&phone, Body::Host(record(&offer, id)));
    let params = attach_params(&service, id, &link.computer.credential);
    client.ok("account.attach", params).await;
    until_online(&service, &mut client).await;
    let store = server.server.store();
    store.refuse_connect_device(&laptop.id).unwrap();
    store.allow_connect_device(&laptop.id).unwrap();
    let shown = status(&mut client).await["devices_from_before"].clone();
    let comes_in = answers(&service, &laptop).await;
    server.stop().await;
    assert!(
        shown != json!([]) || !comes_in,
        "nobody is shown it, and it comes in"
    );
}

/// "The other list is then never taken again", as the app says when a person chooses.
#[tokio::test]
async fn a_choice_outlives_signing_out_and_in() {
    let mut a = Account::new().await;
    let old = TestApp::new("Old phone");
    a.service.let_in(&a.phone, &old, true);
    a.catches_up().await;
    let common = a.service.trust_entries();
    let ours = grown(&common, &a.phone, remove(&old));
    let theirs = grown(&common, &old, device(&TestApp::new("Helper"), true));
    a.service.show_list(ours.clone());
    a.service.tell_account();
    a.is("head", head_of(&ours)).await;
    let bring = json!({ "entries": texts(&theirs[common.len()..]) });
    let mut phone = open(&a.service, &a.phone).await;
    let branch = phone.call("trust.follow", bring.clone()).await;
    assert_eq!(branch.unwrap_err().message, "branch");
    let choice = json!({ "head": head_of(&ours) });
    a.client.ok("account.choose_branch", choice).await;
    let _ = phone.call("trust.follow", bring.clone()).await;
    assert_eq!(status(&mut a.client).await["state"], "attached");

    let keep = json!({ "stop_agents": false });
    a.client.ok("account.detach", keep).await;
    attach_again(&a.service, &mut a.client, &a.phone).await;
    let mut phone = open(&a.service, &a.phone).await;
    let _ = phone.call("trust.follow", bring).await;
    let now = status(&mut a.client).await;
    a.server.stop().await;
    assert_eq!(now["state"], "attached", "the person has to choose again");
}

/// A database that got somebody else's list as a second version, before that was refused. The list
/// of this computer is as true as it was.
#[tokio::test]
async fn another_list_in_an_older_database_is_dropped() {
    let a = Account::new().await;
    let stranger = TestApp::new("Stranger");
    let start = stranger.start_entry(a.service.user_id(), &a.service.service());
    let store = a.server.server.store().clone();
    store.keep_branch(0, &[start]).unwrap();
    drop(store);
    let Account {
        service,
        server,
        phone,
        ..
    } = a;
    let (server, mut client) = restart(server).await;
    until_online(&service, &mut client).await;
    let now = status(&mut client).await;
    let comes_in = answers(&service, &phone.device).await;
    let stranger_in = answers(&service, &stranger.device).await;
    server.stop().await;
    assert!(comes_in && !stranger_in);
    assert_eq!(now["state"], "attached");
    assert_eq!(now["branches"], json!([]));
}

/// A version that is real is one also when it is long, comes in parts and begins far back.
#[tokio::test]
async fn a_long_version_that_comes_in_parts_is_still_one() {
    let mut a = Account::new().await;
    let tablet = TestApp::new("Tablet");
    a.service.let_in(&a.phone, &tablet, false);
    a.catches_up().await;
    let common = a.service.trust_entries();
    let longer = |mut entries: Vec<Vec<u8>>, first: bool, count: usize| {
        let mut list = list_of(&entries);
        let mut may = first;
        for number in 0..count {
            // The first one makes the difference, and the rest is only long.
            let body = if number == 0 && !first {
                device(&TestApp::new("Helper"), false)
            } else {
                Body::Right {
                    device: tablet.id(),
                    may_approve: may,
                }
            };
            if number > 0 || first {
                may = !may;
            } else {
                may = true;
            }
            let entry = a.phone.sign(&list, body);
            list.add(&entry).unwrap();
            entries.push(entry);
        }
        entries
    };
    let ours = longer(common.clone(), true, 60);
    let theirs = longer(common.clone(), false, 260);
    a.service.show_list(ours.clone());
    a.service.tell_account();
    a.is("head", head_of(&ours)).await;
    a.service.show_list(theirs.clone());
    a.service.tell_account();
    a.is("state", "branch").await;
    a.is("head", head_of(&ours)).await;
    let count = |now: &Value| now["branches"][1]["count"].clone();
    tokio::time::timeout(PATIENCE, async {
        while count(&status(&mut a.client).await) != json!(theirs.len()) {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("only a part of it is here");
    // Both have the phone, and that stays so when the server begins again.
    assert!(answers(&a.service, &a.phone.device).await);
    let (server, mut client) = restart(a.server).await;
    until_online(&a.service, &mut client).await;
    assert_eq!(status(&mut client).await["state"], "branch");
    assert!(answers(&a.service, &a.phone.device).await);
    let choice = json!({ "head": head_of(&theirs) });
    let now = client.ok("account.choose_branch", choice).await;
    assert_eq!(
        (&now["state"], &now["head"]),
        (&json!("attached"), &json!(head_of(&theirs)))
    );
    let (server, mut client) = restart(server).await;
    until_online(&a.service, &mut client).await;
    assert_eq!(status(&mut client).await["head"], head_of(&theirs));
    assert!(answers(&a.service, &a.phone.device).await);
    server.stop().await;
}
