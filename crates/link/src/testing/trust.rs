//! The stand-in's accounts with a trust list (PROTOCOL.md §18), and an app in one. It checks what
//! the real service checks only as far as the computer's side meets it. With
//! [`FakeService::hold_back`] it hides entries, which is what a broken service could do.

use super::*;
use crate::account::{self, AppKeys, base64url, from_base64url, hash_from_hex, hex};
use zerohead_trust::{Approval, Body, Entry, Hash, KeyId, Offer, Target, TrustList};

pub(super) struct Trust {
    list: Option<(TrustList, Vec<Vec<u8>>)>,
    /// How many of the newest entries the service keeps to itself.
    held_back: usize,
    apps: Vec<App>,
    approval: Option<Asked>,
    /// Credentials of computers that were removed: they may only read the list.
    removed_computers: Vec<String>,
    /// The chain up to its `close`, or nothing when only the service says that it is over.
    closed: Option<Vec<Vec<u8>>>,
    /// Whether a computer has read to the end of it.
    end_seen: bool,
    /// Nobody gets an answer about the list.
    silent: bool,
    /// Apps are told that they were removed, although nobody signed that.
    claims_removed: bool,
    /// The computers that said which app is on them.
    agreed: Vec<(String, KeyId)>,
    pub email_confirmed: bool,
}

impl Default for Trust {
    fn default() -> Self {
        Self {
            list: None,
            held_back: 0,
            apps: Vec::new(),
            approval: None,
            removed_computers: Vec::new(),
            closed: None,
            end_seen: false,
            silent: false,
            claims_removed: false,
            agreed: Vec::new(),
            email_confirmed: true,
        }
    }
}

impl Trust {
    pub fn has_list(&self) -> bool {
        self.list.is_some()
    }
}

#[derive(Clone)]
pub(super) struct App {
    id: String,
    key_id: KeyId,
    credential_hash: String,
}

struct Asked {
    id: String,
    ticket: String,
    kind: String,
    name: String,
    platform: String,
    state: &'static str,
    commitment: Hash,
    /// An app of the list that adds its host asks with its own credential.
    known: Option<App>,
    opened: Option<(Approval, String)>,
    shown: Option<(Vec<u8>, Hash)>,
    credential_hash: Option<String>,
    computer_id: Option<String>,
}

/// An app of the account: its keys, and the device the stand-in relay knows it as.
pub struct TestApp {
    pub keys: AppKeys,
    pub name: String,
    pub device: FakeDevice,
}

impl TestApp {
    pub fn new(name: &str) -> Self {
        let keys = AppKeys::generate();
        Self {
            device: FakeDevice {
                id: uuid_like(),
                name: name.into(),
                key: Arc::new(TestDevice::from_keys(keys.agreement_keys())),
            },
            name: name.into(),
            keys,
        }
    }

    pub fn record(&self) -> zerohead_trust::DeviceRecord {
        self.keys.record(&self.name, "android").expect("record")
    }

    pub fn id(&self) -> KeyId {
        self.record().id()
    }

    /// Signs the entry after the newest one of `list`.
    pub fn sign(&self, list: &TrustList, body: Body) -> Vec<u8> {
        let entry = list.next(self.id(), now_ms() as u64, body);
        self.keys.sign(&entry).expect("sign")
    }

    /// The first entry of a new list.
    pub fn start_entry(&self, account_id: &str, service: &str) -> Vec<u8> {
        let recovery = AppKeys::generate().record("r", "r").expect("record");
        let entry = Entry {
            number: 0,
            previous: [0; 32],
            at: now_ms() as u64,
            signer: self.id(),
            body: Body::Start {
                account_id: account_id.into(),
                service: service.into(),
                device: self.record(),
                recovery_key: recovery.sign_key,
            },
        };
        self.keys.sign(&entry).expect("sign")
    }
}

impl FakeService {
    /// As the service writes it in a list, with no slash at the end.
    pub fn service(&self) -> String {
        self.url.as_str().trim_end_matches('/').to_owned()
    }

    fn trust(&self) -> std::sync::MutexGuard<'_, Trust> {
        self.inner.trust.lock().unwrap()
    }

    /// Begins the account's list with this app as its first device.
    pub fn start_list(&self, app: &TestApp) {
        let entry = app.start_entry(self.user_id(), &self.service());
        self.inner
            .start(&entry, app.keys.credential_hash(), &app.device.id)
            .expect("a good start");
    }

    /// The list begins again: its computers have to be let in anew.
    pub fn restart_list(&self, app: &TestApp) {
        self.trust().list = None;
        self.trust().apps.clear();
        self.start_list(app);
        for computer in self.inner.computers.lock().unwrap().values_mut() {
            computer.state = "rejoin";
            if let Some(socket) = computer.socket.take() {
                let _ = socket.out.send(Message::Close(None));
            }
            end_computer_channels(computer, 4002, "computer_offline");
        }
    }

    pub fn has_list(&self) -> bool {
        self.trust().has_list()
    }

    /// Every entry, also those the service keeps to itself.
    pub fn trust_entries(&self) -> Vec<Vec<u8>> {
        let trust = self.trust();
        trust.list.as_ref().expect("no list").1.clone()
    }

    pub fn trust_list(&self) -> TrustList {
        self.trust().list.as_ref().expect("no list").0.clone()
    }

    /// `app` signs the next entry and the service takes it.
    pub fn sign(&self, app: &TestApp, body: Body) {
        let entry = app.sign(&self.trust_list(), body);
        self.inner.add(&[entry]).expect("a good entry");
        self.tell_account();
    }

    /// `by` lets `app` in.
    pub fn let_in(&self, by: &TestApp, app: &TestApp, may_approve: bool) {
        self.trust().apps.push(App {
            id: app.device.id.clone(),
            key_id: app.id(),
            credential_hash: app.keys.credential_hash(),
        });
        self.sign(
            by,
            Body::Device {
                device: app.record(),
                may_approve,
                replaces: None,
            },
        );
    }

    /// From now on the service does not show its newest `count` entries.
    pub fn hold_back(&self, count: usize) {
        self.trust().held_back = count;
    }

    /// The account is gone. Without `close`, as a service that only claims it would say it.
    pub fn close_account(&self, close: Option<Vec<u8>>) {
        let mut chain = Vec::new();
        if let Some(close) = close {
            chain = self.trust_entries();
            chain.push(close);
        }
        let credentials: Vec<String> = {
            let computers = self.inner.computers.lock().unwrap();
            computers.values().map(|c| c.credential.clone()).collect()
        };
        {
            let mut trust = self.trust();
            trust.closed = Some(chain);
            trust.removed_computers.extend(credentials);
        }
        self.unlink();
    }

    /// Whether a computer has said that it read the end of the account (PROTOCOL.md §18.2).
    pub fn end_was_seen(&self) -> bool {
        self.trust().end_seen
    }

    /// Requests about the list get no answer.
    pub fn set_silent(&self, silent: bool) {
        self.trust().silent = silent;
    }

    /// The service shows this chain from now on, whatever it showed before.
    pub fn show_list(&self, entries: Vec<Vec<u8>>) {
        let list = TrustList::verify(entries.iter().map(Vec::as_slice)).expect("a good list");
        self.trust().list = Some((list, entries));
    }

    /// The service tells every app that it was removed, with nobody's signature for it.
    pub fn set_claims_removed(&self, claims: bool) {
        self.trust().claims_removed = claims;
    }

    /// Whether the computer said that this app is on it.
    pub fn agreed(&self, computer_id: &str, app: &KeyId) -> bool {
        let known = (computer_id.to_owned(), *app);
        self.trust().agreed.contains(&known)
    }

    pub fn set_email_confirmed(&self, confirmed: bool) {
        self.trust().email_confirmed = confirmed;
    }

    /// The `ACCOUNT` frame (PROTOCOL.md §18.8), to every computer.
    pub fn tell_account(&self) {
        let frame = Frame {
            kind: FrameType::Account,
            conn_id: 1,
            payload: Vec::new(),
        };
        for computer in self.inner.computers.lock().unwrap().values() {
            if let Some(socket) = &computer.socket {
                let _ = socket
                    .out
                    .send(Message::Binary(frame.encode().expect("frame").into()));
            }
        }
    }

    /// Opens a channel for an app that says this about its list.
    pub fn connect_app(
        &self,
        app: &TestApp,
        head: Option<Hash>,
        entries: &[Vec<u8>],
    ) -> FakeChannel {
        let mut hello = json!({ "access_pass": self.access_pass(&app.device) });
        if let Some(head) = head {
            hello["trust_head"] = hex(&head).into();
        }
        if !entries.is_empty() {
            hello["trust_entries"] = entries.iter().map(|entry| base64url(entry)).collect();
        }
        self.connect_with_hello(&app.device, hello)
    }
}

/// Plays the device that approves, through the service's routes: opens the one request that
/// waits, checks what it shows, and lets it in once the other side has confirmed. `entries` makes
/// what is signed from the offer. Returns the number it showed.
pub async fn answer_approval(
    cfg: &crate::ConnectConfig,
    service: &FakeService,
    app: &TestApp,
) -> String {
    let credential = app.keys.credential();
    let wait = Duration::from_millis(20);
    let asked = loop {
        match account::waiting_approval(cfg, credential).await.unwrap() {
            Some(asked) => break asked,
            None => tokio::time::sleep(wait).await,
        }
    };
    let commitment = asked.commitment().expect("a commitment");
    let list = service.trust_list();
    let approval = Approval {
        random: rand::random(),
        list_id: list.id(),
        head: list.head(),
        approver: app.id(),
    };
    account::open_approval(
        cfg,
        credential,
        &asked.id,
        &approval.random,
        &approval.list_id,
        &approval.head,
    )
    .await
    .unwrap();
    let (offer, random) = loop {
        let asked = account::waiting_approval(cfg, credential).await.unwrap();
        let asked = asked.expect("the request");
        assert!(!asked.state.is_over(), "the request was taken back");
        match asked.revealed() {
            Some(shown) => break shown,
            None => tokio::time::sleep(wait).await,
        }
    };
    assert_eq!(zerohead_trust::commitment(&offer, &random), commitment);
    let number = zerohead_trust::approval_number(&offer, &random, &approval);
    let offer = Offer::parse(&offer).unwrap();
    let mut list = list;
    let mut entries = Vec::new();
    if let Some(device) = offer.device.filter(|new| list.device(&new.id()).is_none()) {
        let body = Body::Device {
            device,
            may_approve: false,
            replaces: None,
        };
        entries.push(app.sign(&list, body));
        list.add(entries.last().unwrap()).unwrap();
    }
    if let Some(mut host) = offer.host {
        // An app that joins a computer of the list names it again with the epoch it has.
        let known = list.host(&host.computer_id).is_some();
        if !known && list.next_epoch(&host.server_id) != Some(1) {
            host.epoch = list.next_epoch(&host.server_id).unwrap();
        }
        entries.push(app.sign(&list, Body::Host(host)));
    }
    loop {
        match account::approve(cfg, credential, &asked.id, &entries).await {
            Ok(_) => return number,
            Err(error) if error.code() == Some("not_confirmed") => {
                tokio::time::sleep(wait).await;
            }
            Err(error) => panic!("the approval was refused: {error}"),
        }
    }
}

type Refused = (StatusCode, &'static str, Value);

fn refused(code: &'static str) -> Refused {
    (StatusCode::CONFLICT, code, Value::Null)
}

fn answer(result: Result<Value, Refused>) -> Response {
    match result {
        Ok(value) => Json(value).into_response(),
        Err((status, code, details)) => (
            status,
            Json(json!({"error": {"code": code, "message": code, "details": details}})),
        )
            .into_response(),
    }
}

const UNKNOWN: Refused = (StatusCode::UNAUTHORIZED, "unauthenticated", Value::Null);

impl Inner {
    pub(super) fn trusted_app(&self, headers: &HeaderMap) -> Option<App> {
        let hash = account::credential_hash(&bearer(headers)?);
        let trust = self.trust.lock().unwrap();
        let app = trust.apps.iter().find(|app| app.credential_hash == hash)?;
        let (list, _) = trust.list.as_ref()?;
        list.device(&app.key_id).map(|_| app.clone())
    }

    /// A computer that only a signed entry can take away.
    pub(super) fn is_listed(&self, computer_id: &str) -> bool {
        let trust = self.trust.lock().unwrap();
        let list = trust.list.as_ref();
        list.is_some_and(|(list, _)| list.host(computer_id).is_some())
    }

    fn list_json(&self) -> Value {
        let trust = self.trust.lock().unwrap();
        let Some((list, entries)) = &trust.list else {
            return Value::Null;
        };
        let shown = entries.len() - trust.held_back.min(entries.len() - 1);
        let head = TrustList::verify(entries[..shown].iter().map(Vec::as_slice))
            .expect("a good list")
            .head();
        json!({ "id": hex(&list.id()), "head": hex(&head), "count": shown })
    }

    fn start(&self, entry: &[u8], credential_hash: String, id: &str) -> Result<(), Refused> {
        let mut trust = self.trust.lock().unwrap();
        if trust.list.is_some() {
            return Err(refused("list_exists"));
        }
        let list = TrustList::start(entry).map_err(|_| refused("entry_refused"))?;
        trust.apps.push(App {
            id: id.to_owned(),
            key_id: list.devices()[0].record.id(),
            credential_hash,
        });
        trust.list = Some((list, vec![entry.to_vec()]));
        Ok(())
    }

    /// All or none, and what they mean for the computers. A device that was removed keeps its
    /// open sockets here, so that a test sees what the computer does by itself.
    fn add(&self, new: &[Vec<u8>]) -> Result<(), Refused> {
        let mut removed = Vec::new();
        {
            let mut trust = self.trust.lock().unwrap();
            let agreed = trust.agreed.clone();
            let Some((list, entries)) = &mut trust.list else {
                return Err(refused("no_list"));
            };
            let mut next = list.clone();
            let mut computers = self.computers.lock().unwrap();
            for bytes in new {
                let entry = next.add(bytes).map_err(|refusal| {
                    if refusal == zerohead_trust::Refusal::NotNext {
                        refused("list_moved")
                    } else {
                        let details = json!({ "reason": refusal.code() });
                        (StatusCode::BAD_REQUEST, "entry_refused", details)
                    }
                })?;
                match entry.body {
                    Body::Host(host) => {
                        let known = list.host(&host.computer_id).map(|known| known.record.app);
                        if let (Some(known), Some(app)) = (known, host.app)
                            && known != Some(app)
                            && !agreed.contains(&(host.computer_id.clone(), app))
                        {
                            let details = json!({ "reason": "computer_did_not_agree" });
                            return Err((StatusCode::BAD_REQUEST, "entry_refused", details));
                        }
                        let Some(computer) = computers.get_mut(&host.computer_id) else {
                            return Err(refused("computer_not_found"));
                        };
                        assert_eq!(computer.public_key, host.host_key);
                        computer.server_id = Some(host.server_id);
                        computer.state = "active";
                    }
                    Body::Remove(Target::Host { computer_id, .. }) => removed.push(computer_id),
                    _ => {}
                }
            }
            *list = next;
            entries.extend(new.iter().cloned());
            for id in &removed {
                if let Some(computer) = computers.get(id) {
                    trust.removed_computers.push(computer.credential.clone());
                }
            }
        }
        for id in removed {
            self.unlink_computer(&id);
        }
        Ok(())
    }

    fn asked_json(&self, asked: &Asked) -> Value {
        let mut approval = json!({
            "id": asked.id, "kind": asked.kind, "state": asked.state,
            "name": asked.name, "platform": asked.platform, "expires_at": now_ms() + 600_000,
        });
        if let Some((opened, approver)) = &asked.opened {
            approval["list_id"] = hex(&opened.list_id).into();
            approval["head"] = hex(&opened.head).into();
            approval["approver"] = hex(&opened.approver).into();
            approval["approver_name"] = approver.clone().into();
        }
        approval
    }
}

pub(super) fn routes() -> Router<Arc<Inner>> {
    Router::new()
        .route("/v1/trust", get(read))
        .route("/v1/trust/start", post(start))
        .route("/v1/trust/entries", post(entries))
        .route("/v1/trust/check", post(check))
        .route("/v1/devices", get(devices))
        .route("/v1/computers/me/app", post(agree))
        .route("/v1/me/email/code", post(email_code))
        .route("/v1/me/email/confirm", post(email_confirm))
        .route("/v1/approvals", post(ask).get(waiting))
        .route("/v1/approvals/mine", get(mine).delete(give_up))
        .route("/v1/approvals/mine/reveal", post(reveal))
        .route("/v1/approvals/mine/confirm", post(confirm))
        .route("/v1/approvals/{id}/open", post(open))
        .route("/v1/approvals/{id}/approve", post(approve))
        .route("/v1/approvals/{id}/refuse", post(refuse))
}

async fn read(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Query(query): Query<HashMap<String, usize>>,
) -> Response {
    if inner.trust.lock().unwrap().silent {
        std::future::pending::<()>().await;
    }
    if inner.trust.lock().unwrap().claims_removed && inner.trusted_app(&headers).is_some() {
        return answer(Err((
            StatusCode::UNAUTHORIZED,
            "device_removed",
            Value::Null,
        )));
    }
    let from = query.get("after").map_or(0, |after| after + 1);
    let removed = {
        let mut trust = inner.trust.lock().unwrap();
        let removed = bearer(&headers).is_some_and(|c| trust.removed_computers.contains(&c));
        if removed && let Some(chain) = trust.closed.clone() {
            trust.end_seen |= !chain.is_empty() && from == chain.len();
            // Small pages, so that a computer that is far behind has to read on.
            let page: Vec<String> = chain
                .iter()
                .skip(from)
                .take(2)
                .map(|e| base64url(e))
                .collect();
            let details = json!({ "entries": page, "more": from + 2 < chain.len() });
            return answer(Err((StatusCode::GONE, "account_closed", details)));
        }
        removed
    };
    if !removed
        && !session_ok(&headers)
        && inner.trusted_app(&headers).is_none()
        && inner.computer_id_for_headers(&headers).is_none()
    {
        return answer(Err(UNKNOWN));
    }
    let list = inner.list_json();
    let shown = list["count"].as_u64().unwrap_or(0) as usize;
    let trust = inner.trust.lock().unwrap();
    let all = trust
        .list
        .as_ref()
        .map_or(&[][..], |(_, all)| &all[..shown]);
    let page: Vec<String> = all
        .iter()
        .skip(from)
        .take(200)
        .map(|e| base64url(e))
        .collect();
    let more = from + page.len() < shown;
    answer(Ok(json!({
        "list": list, "entries": page, "more": more, "account_id": inner.user_id,
        "restart": null, "deletion": null,
    })))
}

fn entries_of(body: &Value) -> Vec<Vec<u8>> {
    let entries = body["entries"].as_array().into_iter().flatten();
    entries
        .filter_map(|entry| from_base64url(entry.as_str()?))
        .collect()
}

async fn start(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    if !session_ok(&headers) {
        return answer(Err(UNKNOWN));
    }
    if !inner.trust.lock().unwrap().email_confirmed {
        return answer(Err((
            StatusCode::FORBIDDEN,
            "email_not_confirmed",
            Value::Null,
        )));
    }
    let proven = {
        let computers = inner.computers.lock().unwrap();
        computers.is_empty()
            || computers
                .values()
                .any(|c| body["computer_credential"].as_str() == Some(&c.credential))
    };
    if !proven {
        let code = "computer_credential_needed";
        return answer(Err((StatusCode::FORBIDDEN, code, Value::Null)));
    }
    let entry = from_base64url(body["entry"].as_str().unwrap_or_default()).unwrap_or_default();
    let hash = body["credential_hash"].as_str().unwrap_or_default();
    let id = uuid_like();
    answer(
        inner
            .start(&entry, hash.to_owned(), &id)
            .map(|()| json!({ "device": { "id": id }, "list": inner.list_json() })),
    )
}

async fn entries(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    if inner.trusted_app(&headers).is_none() {
        return answer(Err(UNKNOWN));
    }
    answer(
        inner
            .add(&entries_of(&body))
            .map(|()| json!({ "list": inner.list_json() })),
    )
}

/// Only what the checks of a list can say without a signature: that the entry comes next.
async fn check(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    let Some(app) = inner.trusted_app(&headers) else {
        return answer(Err(UNKNOWN));
    };
    let payloads = body["payloads"].as_array().into_iter().flatten();
    let first = payloads
        .filter_map(|payload| from_base64url(payload.as_str()?))
        .next()
        .expect("a payload");
    let unsigned = [first.as_slice(), &[1; 64]].concat();
    let entry = Entry::parse(&unsigned).expect("an entry").entry;
    let trust = inner.trust.lock().unwrap();
    let (list, _) = trust.list.as_ref().expect("an app has a list");
    if entry.previous != list.head() {
        return answer(Err(refused("list_moved")));
    }
    assert_eq!(entry.signer, app.key_id);
    answer(Ok(json!({ "ok": true })))
}

/// A computer says which app is on it.
async fn agree(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    let Some(computer_id) = inner.computer_id_for_headers(&headers) else {
        return answer(Err(UNKNOWN));
    };
    if !inner.is_listed(&computer_id) {
        return answer(Err((StatusCode::FORBIDDEN, "approval_needed", Value::Null)));
    }
    let app = body["app"].as_str().and_then(hash_from_hex);
    let app = app.expect("the key ID of an app");
    let mut trust = inner.trust.lock().unwrap();
    // The newest one counts.
    trust.agreed.retain(|(known, _)| *known != computer_id);
    trust.agreed.push((computer_id, app));
    StatusCode::NO_CONTENT.into_response()
}

async fn devices(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    if inner.trusted_app(&headers).is_none() {
        return answer(Err(UNKNOWN));
    }
    let trust = inner.trust.lock().unwrap();
    let (list, _) = trust.list.as_ref().expect("an app has a list");
    let devices: Vec<Value> = (trust.apps.iter())
        .filter_map(|app| {
            let device = list.device(&app.key_id)?;
            Some(json!({
                "id": app.id, "key_id": hex(&app.key_id), "name": device.record.name,
                "from_before": false, "may_approve": device.may_approve,
            }))
        })
        .collect();
    answer(Ok(json!({ "devices": devices })))
}

async fn email_code(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    if !session_ok(&headers) {
        return answer(Err(UNKNOWN));
    }
    let confirmed = inner.trust.lock().unwrap().email_confirmed;
    answer(Ok(json!({ "sent": !confirmed, "confirmed": confirmed })))
}

/// The right code is `123456`.
async fn email_confirm(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    if !session_ok(&headers) {
        return answer(Err(UNKNOWN));
    }
    if body["code"] != "123456" {
        return answer(Err((StatusCode::BAD_REQUEST, "invalid_code", Value::Null)));
    }
    inner.trust.lock().unwrap().email_confirmed = true;
    answer(Ok(json!({ "confirmed": true })))
}

fn text(body: &Value, field: &str) -> String {
    body[field].as_str().unwrap_or_default().to_owned()
}

fn thirty_two(body: &Value, field: &str) -> Hash {
    from_base64url(&text(body, field))
        .and_then(|bytes| bytes.try_into().ok())
        .unwrap_or_default()
}

async fn ask(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    let known = inner.trusted_app(&headers);
    if known.is_none() && !session_ok(&headers) && inner.computer_id_for_headers(&headers).is_none()
    {
        return answer(Err(UNKNOWN));
    }
    let asked = Asked {
        id: uuid_like(),
        ticket: format!("zhr_{}", uuid_like()),
        kind: text(&body, "kind"),
        name: text(&body, "name"),
        platform: text(&body, "platform"),
        state: "waiting",
        commitment: hash_from_hex(&text(&body, "commitment")).expect("a commitment in hex"),
        known,
        opened: None,
        shown: None,
        credential_hash: None,
        computer_id: None,
    };
    let created = json!({
        "approval": { "id": asked.id, "expires_at": now_ms() + 600_000 },
        "ticket": asked.ticket,
    });
    inner.trust.lock().unwrap().approval = Some(asked);
    (StatusCode::CREATED, Json(created)).into_response()
}

impl Inner {
    fn on_mine(
        &self,
        headers: &HeaderMap,
        change: impl FnOnce(&mut Asked) -> Result<(), Refused>,
    ) -> Response {
        let list = self.list_json();
        let mut trust = self.trust.lock().unwrap();
        let Some(asked) = (trust.approval.as_mut())
            .filter(|asked| Some(&asked.ticket) == bearer(headers).as_ref())
        else {
            return answer(Err(UNKNOWN));
        };
        if let Err(refused) = change(asked) {
            return answer(Err(refused));
        }
        let mut approval = self.asked_json(asked);
        if let Some((opened, _)) = &asked.opened {
            approval["random"] = base64url(&opened.random).into();
        }
        if asked.state == "approved" {
            approval["computer_id"] = asked.computer_id.clone().into();
            approval["list"] = list;
        }
        answer(Ok(json!({ "approval": approval })))
    }

    fn on_theirs(
        &self,
        headers: &HeaderMap,
        id: Option<&str>,
        change: impl FnOnce(&mut Asked, &App, &TrustList) -> Result<(), Refused>,
    ) -> Response {
        let Some(app) = self.trusted_app(headers) else {
            return answer(Err(UNKNOWN));
        };
        let mut trust = self.trust.lock().unwrap();
        let list = trust.list.as_ref().expect("an app has a list").0.clone();
        if !list.device(&app.key_id).is_some_and(|d| d.may_approve) {
            return answer(Err((StatusCode::FORBIDDEN, "forbidden", Value::Null)));
        }
        let asked = trust.approval.as_mut().filter(|asked| match id {
            Some(id) => asked.id == id,
            None => !matches!(asked.state, "approved" | "refused" | "cancelled"),
        });
        let Some(asked) = asked else {
            return answer(if id.is_some() {
                Err((StatusCode::NOT_FOUND, "approval_not_found", Value::Null))
            } else {
                Ok(json!({ "approval": null }))
            });
        };
        if let Err(refused) = change(asked, &app, &list) {
            return answer(Err(refused));
        }
        let mut approval = self.asked_json(asked);
        approval["commitment"] = hex(&asked.commitment).into();
        if let Some((opened, _)) = &asked.opened {
            approval["approver_random"] = base64url(&opened.random).into();
        }
        if let Some((offer, random)) = &asked.shown {
            approval["offer"] = base64url(offer).into();
            approval["random"] = base64url(random).into();
        }
        answer(Ok(json!({ "approval": approval })))
    }
}

async fn mine(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    inner.on_mine(&headers, |_| Ok(()))
}

async fn give_up(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    inner.on_mine(&headers, |asked| {
        asked.state = "cancelled";
        Ok(())
    })
}

async fn reveal(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    inner.on_mine(&headers, |asked| {
        if asked.state != "opened" {
            return Err(refused("approval_state"));
        }
        let offer = from_base64url(&text(&body, "offer")).unwrap_or_default();
        let random = thirty_two(&body, "random");
        if zerohead_trust::commitment(&offer, &random) != asked.commitment {
            asked.state = "cancelled";
            return Err((StatusCode::BAD_REQUEST, "commitment_mismatch", Value::Null));
        }
        let new_device =
            Offer::parse(&offer).is_ok_and(|o| o.device.is_some()) && asked.known.is_none();
        asked.credential_hash = body["credential_hash"].as_str().map(str::to_owned);
        if asked.credential_hash.is_some() != new_device {
            return Err((StatusCode::BAD_REQUEST, "invalid_request", Value::Null));
        }
        asked.shown = Some((offer, random));
        asked.state = "revealed";
        Ok(())
    })
}

async fn confirm(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    inner.on_mine(&headers, |asked| {
        if asked.state != "revealed" {
            return Err(refused("approval_state"));
        }
        asked.state = "confirmed";
        Ok(())
    })
}

async fn waiting(State(inner): State<Arc<Inner>>, headers: HeaderMap) -> Response {
    inner.on_theirs(&headers, None, |_, _, _| Ok(()))
}

async fn open(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<Value>,
) -> Response {
    inner.on_theirs(&headers, Some(&id), |asked, app, list| {
        if asked.state != "waiting" {
            return Err(refused("approval_taken"));
        }
        let name = list.device(&app.key_id).map(|d| d.record.name.clone());
        asked.opened = Some((
            Approval {
                random: thirty_two(&body, "random"),
                list_id: hash_from_hex(&text(&body, "list_id")).unwrap_or_default(),
                head: hash_from_hex(&text(&body, "head")).unwrap_or_default(),
                approver: app.key_id,
            },
            name.unwrap_or_default(),
        ));
        asked.state = "opened";
        Ok(())
    })
}

async fn refuse(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Response {
    inner.on_theirs(&headers, Some(&id), |asked, _, _| {
        asked.state = "refused";
        Ok(())
    })
}

async fn approve(
    State(inner): State<Arc<Inner>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<Value>,
) -> Response {
    let new = entries_of(&body);
    let mut credential_hash = None;
    let checked = inner.on_theirs(&headers, Some(&id), |asked, _, _| {
        // One that is over never gets confirmed, so nobody may wait for it.
        if matches!(asked.state, "refused" | "cancelled" | "expired") {
            return Err(refused("approval_state"));
        }
        if asked.state != "confirmed" {
            return Err(refused("not_confirmed"));
        }
        credential_hash = asked.credential_hash.clone();
        Ok(())
    });
    if !checked.status().is_success() {
        return checked;
    }
    if let Err(refused) = inner.add(&new) {
        return answer(Err(refused));
    }
    let mut trust = inner.trust.lock().unwrap();
    for bytes in &new {
        match Entry::parse(bytes).expect("it was added").entry.body {
            Body::Device { device, .. } => trust.apps.push(App {
                id: uuid_like(),
                key_id: device.id(),
                credential_hash: credential_hash.clone().unwrap_or_default(),
            }),
            Body::Host(host) => {
                if let Some(asked) = &mut trust.approval {
                    asked.computer_id = Some(host.computer_id);
                }
            }
            _ => {}
        }
    }
    if let Some(asked) = &mut trust.approval {
        asked.state = "approved";
    }
    drop(trust);
    answer(Ok(json!({ "list": inner.list_json() })))
}
