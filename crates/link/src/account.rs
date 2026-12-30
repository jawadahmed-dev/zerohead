//! Accounts with a trust list (PROTOCOL.md §18): reading the list, adding to it, and letting a
//! device or a computer in. What an entry means and whether it is true is for
//! `zerohead-trust`: nothing the service says here is believed without it.
//!
//! A bearer is an account session, the credential of an account's device (`zhd_…`) or of a
//! computer (`zhc_…`), or the ticket of a request (`zhr_…`). Which one a call takes stands with it.

use std::fmt;

use p256::ecdsa::SigningKey;
use rand::{RngCore, rngs::OsRng};
use reqwest::Method;
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use thiserror::Error;
use zerohead_trust::{Approval, DeviceRecord, Entry, Hash, KeyId, PublicKey};
use zeroize::{Zeroize, Zeroizing};

use crate::http::{percent_encode_path_segment, read_bounded_body};
use crate::{ConnectConfig, DeviceKeys, LinkError, b64};

/// 200 entries of the largest size as base64url, and what stands around them.
const MAX_ANSWER_BYTES: usize = 3 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum AccountError {
    /// No answer, or one of a service that has a problem. Nothing is known about what was asked.
    #[error("zerohead Connect cannot be reached")]
    Unreachable,
    /// The bearer means nothing to the service (any more).
    #[error("this sign-in does not work any more")]
    Unauthenticated,
    #[error("this device was removed from the account")]
    DeviceRemoved,
    /// Its own error code, and `details` when there are any.
    #[error("zerohead Connect refused: {code}")]
    Refused {
        status: u16,
        code: String,
        details: Value,
    },
    #[error("zerohead Connect did not answer as expected")]
    InvalidAnswer,
}

impl AccountError {
    /// Did the service answer the request itself? Keep in step with ServiceError.definite
    /// in the apps. A sign-out or a rate limit says nothing about a signed entry.
    pub fn definite(&self) -> bool {
        match self {
            Self::Refused { status, code, .. } => definite(*status, code),
            _ => false,
        }
    }

    /// The code of a refusal.
    pub fn code(&self) -> Option<&str> {
        match self {
            Self::Refused { code, .. } => Some(code),
            _ => None,
        }
    }
}

fn definite(status: u16, code: &str) -> bool {
    match status {
        401 | 403 | 404 => matches!(
            code,
            "approval_not_found"
                | "approval_expired"
                | "approval_needed"
                | "plan_limit_exceeded"
                | "not_allowed"
                | "fresh_session_needed"
                | "email_not_confirmed"
                | "computer_credential_needed"
                | "device_not_registered"
        ),
        408 | 429 => false,
        _ => (400..500).contains(&status),
    }
}

impl From<LinkError> for AccountError {
    fn from(error: LinkError) -> Self {
        match error {
            LinkError::InvalidResponse => Self::InvalidAnswer,
            LinkError::Unlinked => Self::Unauthenticated,
            _ => Self::Unreachable,
        }
    }
}

type Result<T> = std::result::Result<T, AccountError>;

async fn call(
    cfg: &ConnectConfig,
    bearer: &str,
    method: Method,
    path: &str,
    body: Option<Value>,
) -> Result<Value> {
    let mut request = cfg
        .client
        .request(method, cfg.endpoint(path)?)
        .bearer_auth(bearer);
    if let Some(body) = body {
        request = request.json(&body);
    }
    let response = request
        .send()
        .await
        .map_err(|_| AccountError::Unreachable)?;
    let status = response.status();
    if status.is_server_error() || status.is_redirection() {
        // Two of them say something: this service sends no email, or this one did not go.
        let bytes = read_bounded_body(response, MAX_ANSWER_BYTES)
            .await
            .unwrap_or_default();
        return Err(match refusal(&bytes) {
            Some((code, details)) if matches!(&*code, "email_unavailable" | "email_failed") => {
                AccountError::Refused {
                    status: status.as_u16(),
                    code,
                    details,
                }
            }
            _ => AccountError::Unreachable,
        });
    }
    if status.as_u16() == 204 {
        return Ok(Value::Null);
    }
    let bytes = read_bounded_body(response, MAX_ANSWER_BYTES).await?;
    if status.is_success() {
        return serde_json::from_slice(&bytes).map_err(|_| AccountError::InvalidAnswer);
    }
    let Some((code, details)) = refusal(&bytes) else {
        return Err(if status.as_u16() == 401 {
            AccountError::Unauthenticated
        } else {
            AccountError::InvalidAnswer
        });
    };
    Err(match (status.as_u16(), &*code) {
        (401, "device_removed") => AccountError::DeviceRemoved,
        (401, _) if !definite(401, &code) => AccountError::Unauthenticated,
        _ => AccountError::Refused {
            status: status.as_u16(),
            code,
            details,
        },
    })
}

/// The code and details of an error envelope. Only the service's own kind of code is taken.
fn refusal(bytes: &[u8]) -> Option<(String, Value)> {
    let mut answer: Value = serde_json::from_slice(bytes).ok()?;
    let code = answer["error"]["code"].as_str()?.to_owned();
    let named = !code.is_empty()
        && code.len() <= 64
        && code.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_');
    named.then(|| (code, answer["error"]["details"].take()))
}

fn read<T: DeserializeOwned>(value: Value) -> Result<T> {
    serde_json::from_value(value).map_err(|_| AccountError::InvalidAnswer)
}

// Bytes in JSON.

pub fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

/// 32 bytes from the lowercase hex of a hash or key ID.
pub fn hash_from_hex(text: &str) -> Option<Hash> {
    if text.len() != 64 || !text.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')) {
        return None;
    }
    let mut hash = [0; 32];
    for (at, byte) in hash.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&text[2 * at..2 * at + 2], 16).ok()?;
    }
    Some(hash)
}

pub fn base64url(bytes: &[u8]) -> String {
    b64(bytes)
}

pub fn from_base64url(text: &str) -> Option<Vec<u8>> {
    use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
    URL_SAFE_NO_PAD.decode(text).ok()
}

mod bytes_text {
    use super::*;
    use serde::{Deserializer, de::Error};

    pub fn hash<'de, D: Deserializer<'de>>(input: D) -> std::result::Result<Hash, D::Error> {
        hash_from_hex(&String::deserialize(input)?).ok_or_else(|| D::Error::custom("no hash"))
    }

    pub fn entries<'de, D: Deserializer<'de>>(
        input: D,
    ) -> std::result::Result<Vec<Vec<u8>>, D::Error> {
        Vec::<String>::deserialize(input)?
            .iter()
            .map(|entry| from_base64url(entry).ok_or_else(|| D::Error::custom("no entry")))
            .collect()
    }

    pub fn maybe_hash<'de, D: Deserializer<'de>>(
        input: D,
    ) -> std::result::Result<Option<Hash>, D::Error> {
        Option::<String>::deserialize(input)?
            .map(|text| hash_from_hex(&text).ok_or_else(|| D::Error::custom("no hash")))
            .transpose()
    }

    pub fn maybe_bytes<'de, D: Deserializer<'de>>(
        input: D,
    ) -> std::result::Result<Option<Vec<u8>>, D::Error> {
        Option::<String>::deserialize(input)?
            .map(|text| from_base64url(&text).ok_or_else(|| D::Error::custom("no base64url")))
            .transpose()
    }
}

fn thirty_two(bytes: Option<Vec<u8>>) -> Result<Option<[u8; 32]>> {
    bytes
        .map(|bytes| bytes.try_into().map_err(|_| AccountError::InvalidAnswer))
        .transpose()
}

/// A name without control and formatting characters (Unicode Cc and Cf) and line breaks, which
/// could write over a line or turn it around. The service refuses them in a request, and a name
/// somebody else chose is only shown like this.
pub fn plain_name(name: &str) -> String {
    let hidden = |c: char| {
        c.is_control()
            || matches!(u32::from(c),
                0xad | 0x600..=0x605 | 0x61c | 0x6dd | 0x70f | 0x890..=0x891 | 0x8e2 | 0x180e
                | 0x200b..=0x200f | 0x2028..=0x202e | 0x2060..=0x206f | 0xfeff
                | 0xfff9..=0xfffb | 0x110bd | 0x110cd | 0x13430..=0x1343f | 0x1bca0..=0x1bca3
                | 0x1d173..=0x1d17a | 0xe0001 | 0xe0020..=0xe007f)
    };
    name.chars().filter(|c| !hidden(*c)).collect()
}

// The keys of an app.

/// The keys and the credential of a device in a trust list: what signs entries, what opens
/// channels, and what the service knows it by.
///
/// # Secret handling
///
/// Serializing it writes the private keys and the credential in plaintext, for a file of this
/// user alone. [`fmt::Debug`] shows none of it, and [`Drop`] wipes it.
#[derive(Clone, Serialize, Deserialize)]
pub struct AppKeys {
    sign: Vec<u8>,
    agree: DeviceKeys,
    credential: String,
}

impl AppKeys {
    pub fn generate() -> Self {
        let mut random = Zeroizing::new([0u8; 32]);
        OsRng.fill_bytes(&mut *random);
        Self {
            sign: SigningKey::random(&mut OsRng).to_bytes().to_vec(),
            agree: DeviceKeys::generate(),
            credential: format!("zhd_{}", b64(&*random)),
        }
    }

    fn signing_key(&self) -> Option<SigningKey> {
        SigningKey::from_slice(&self.sign).ok()
    }

    /// `None` when the keys are damaged.
    pub fn record(&self, name: &str, platform: &str) -> Option<DeviceRecord> {
        let mut sign_key: PublicKey = [0; 65];
        let point = self.signing_key()?.verifying_key().to_encoded_point(false);
        sign_key.copy_from_slice(point.as_bytes());
        Some(DeviceRecord {
            sign_key,
            agree_key: self.agree.public_key.as_slice().try_into().ok()?,
            name: name.to_owned(),
            platform: platform.to_owned(),
        })
    }

    pub fn id(&self) -> Option<KeyId> {
        Some(self.record("", "")?.id())
    }

    pub fn sign(&self, entry: &Entry) -> Option<Vec<u8>> {
        Some(zerohead_trust::sign(entry, &self.signing_key()?))
    }

    /// For the encrypted channel (§7).
    pub fn agreement_keys(&self) -> &DeviceKeys {
        &self.agree
    }

    /// The device credential of the account. The service only ever gets its hash.
    pub fn credential(&self) -> &str {
        &self.credential
    }

    pub fn credential_hash(&self) -> String {
        credential_hash(&self.credential)
    }
}

impl fmt::Debug for AppKeys {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("AppKeys([REDACTED])")
    }
}

impl Drop for AppKeys {
    fn drop(&mut self) {
        self.sign.zeroize();
        self.credential.zeroize();
    }
}

pub fn credential_hash(credential: &str) -> String {
    hex(&Sha256::digest(credential.as_bytes()))
}

// The account.

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct Me {
    pub id: String,
    pub email: String,
    pub name: String,
    #[serde(default)]
    pub email_confirmed: bool,
}

/// `GET /v1/me`, with a session or a device credential.
pub async fn me(cfg: &ConnectConfig, bearer: &str) -> Result<Me> {
    let mut answer = call(cfg, bearer, Method::GET, "v1/me", None).await?;
    read(answer["user"].take())
}

/// A computer that is linked to the account. Somebody else chose its name.
#[derive(Debug, Clone, Deserialize)]
pub struct LinkedComputer {
    pub id: String,
    pub name: String,
}

/// The computers that are linked to the account (`GET /v1/computers`), with a session.
pub async fn linked_computers(cfg: &ConnectConfig, session: &str) -> Result<Vec<LinkedComputer>> {
    let mut answer = call(cfg, session, Method::GET, "v1/computers", None).await?;
    read(answer["computers"].take())
}

/// Sends the six digits that confirm the address (§15.2). `false` when it is confirmed already.
pub async fn send_email_code(cfg: &ConnectConfig, session: &str) -> Result<bool> {
    let answer = call(cfg, session, Method::POST, "v1/me/email/code", None).await?;
    Ok(answer["sent"].as_bool().unwrap_or(false))
}

pub async fn confirm_email(cfg: &ConnectConfig, session: &str, code: &str) -> Result<()> {
    let body = json!({ "code": code });
    call(
        cfg,
        session,
        Method::POST,
        "v1/me/email/confirm",
        Some(body),
    )
    .await
    .map(drop)
}

// Reading the list.

/// What the service says about its copy of a list.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct ListHead {
    #[serde(deserialize_with = "bytes_text::hash")]
    pub id: Hash,
    #[serde(deserialize_with = "bytes_text::hash")]
    pub head: Hash,
    pub count: u32,
}

/// What waits is left out here: only an app shows it.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct TrustPage {
    /// `None` when the account has no list.
    pub list: Option<ListHead>,
    /// At most 200, after the one the caller named.
    #[serde(deserialize_with = "bytes_text::entries")]
    pub entries: Vec<Vec<u8>>,
    #[serde(default)]
    pub more: bool,
    pub account_id: String,
}

/// `GET /v1/trust`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TrustAnswer {
    Page(TrustPage),
    /// The account is gone. The entries end with the one that says so. Without it this is no
    /// order: nobody signed it.
    Closed {
        entries: Vec<Vec<u8>>,
        more: bool,
    },
}

#[derive(Deserialize)]
struct ClosedPage {
    #[serde(deserialize_with = "bytes_text::entries")]
    entries: Vec<Vec<u8>>,
    #[serde(default)]
    more: bool,
}

/// Reads the list after the entry with the number `after`, or all of it. With a session, a device
/// or a computer credential, also that of a computer that was removed.
pub async fn read_trust(
    cfg: &ConnectConfig,
    bearer: &str,
    after: Option<u32>,
) -> Result<TrustAnswer> {
    let path = match after {
        Some(after) => format!("v1/trust?after={after}"),
        None => "v1/trust".to_owned(),
    };
    match call(cfg, bearer, Method::GET, &path, None).await {
        Ok(answer) => Ok(TrustAnswer::Page(read(answer)?)),
        Err(AccountError::Refused {
            status: 410,
            code,
            details,
        }) if code == "account_closed" => {
            let ClosedPage { entries, more } = read(details)?;
            Ok(TrustAnswer::Closed { entries, more })
        }
        Err(error) => Err(error),
    }
}

/// Every entry of the list as the service has it now, and its head. `None` without a list. The
/// caller verifies the chain.
pub async fn read_whole_trust(
    cfg: &ConnectConfig,
    bearer: &str,
) -> Result<Option<(ListHead, Vec<Vec<u8>>)>> {
    let mut entries: Vec<Vec<u8>> = Vec::new();
    loop {
        let after = (entries.len() as u32).checked_sub(1);
        let TrustAnswer::Page(page) = read_trust(cfg, bearer, after).await? else {
            return Err(AccountError::Refused {
                status: 410,
                code: "account_closed".into(),
                details: Value::Null,
            });
        };
        let Some(list) = page.list else {
            return Ok(None);
        };
        let empty = page.entries.is_empty();
        entries.extend(page.entries);
        if !page.more || empty {
            return Ok(Some((list, entries)));
        }
    }
}

// Writing to it.

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct AccountDevice {
    pub id: String,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    pub key_id: Option<KeyId>,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub last_seen_at: Option<i64>,
    #[serde(default)]
    pub from_before: bool,
    #[serde(default)]
    pub may_approve: bool,
}

/// `GET /v1/devices` with a device credential of the account.
pub async fn list_devices(cfg: &ConnectConfig, credential: &str) -> Result<Vec<AccountDevice>> {
    let mut answer = call(cfg, credential, Method::GET, "v1/devices", None).await?;
    read(answer["devices"].take())
}

fn device_and_list(mut answer: Value) -> Result<(AccountDevice, ListHead)> {
    Ok((read(answer["device"].take())?, read(answer["list"].take())?))
}

/// The first entry of an account's list (§18.3). An account from before needs the credential of a
/// computer that is linked to it.
pub async fn start_trust(
    cfg: &ConnectConfig,
    session: &str,
    entry: &[u8],
    credential_hash: &str,
    computer_credential: Option<&str>,
) -> Result<(AccountDevice, ListHead)> {
    let mut body = json!({ "entry": b64(entry), "credential_hash": credential_hash });
    if let Some(credential) = computer_credential {
        body["computer_credential"] = credential.into();
    }
    device_and_list(call(cfg, session, Method::POST, "v1/trust/start", Some(body)).await?)
}

fn as_text(entries: &[Vec<u8>]) -> Vec<String> {
    entries.iter().map(|entry| b64(entry)).collect()
}

/// What the service checks a change for before it is signed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CheckFor<'a> {
    Entries,
    /// The request that the entries answer.
    Approve(&'a str),
}

/// Asks whether the service would take these entries, without their signatures: one that is
/// signed and refused could still be published by whoever saw it (§17.3, §18.4). `Ok` is a yes.
pub async fn check_trust(
    cfg: &ConnectConfig,
    credential: &str,
    what: CheckFor<'_>,
    payloads: &[Vec<u8>],
) -> Result<()> {
    let mut body = json!({ "for": "entries", "payloads": as_text(payloads) });
    if let CheckFor::Approve(id) = what {
        body["for"] = "approve".into();
        body["approval_id"] = id.into();
    }
    call(cfg, credential, Method::POST, "v1/trust/check", Some(body))
        .await
        .map(drop)
}

/// Adds one to eight entries, all or none (§18.4). `list_moved` means that they were signed on an
/// older head.
pub async fn add_trust_entries(
    cfg: &ConnectConfig,
    credential: &str,
    entries: &[Vec<u8>],
) -> Result<ListHead> {
    let body = json!({ "entries": as_text(entries) });
    let mut answer = call(
        cfg,
        credential,
        Method::POST,
        "v1/trust/entries",
        Some(body),
    )
    .await?;
    read(answer["list"].take())
}

/// A computer registered for an account with a list. It waits until a `host` entry names it.
#[derive(Clone, Deserialize)]
pub struct NewComputer {
    pub computer_id: String,
    pub account_id: String,
    pub credential: String,
    /// `waiting`, `active` or `rejoin`.
    pub state: String,
}

impl fmt::Debug for NewComputer {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NewComputer")
            .field("computer_id", &self.computer_id)
            .field("state", &self.state)
            .finish_non_exhaustive()
    }
}

impl Drop for NewComputer {
    fn drop(&mut self) {
        self.credential.zeroize();
    }
}

/// `POST /v1/computers` with a session or a device credential.
pub async fn reserve_computer(
    cfg: &ConnectConfig,
    bearer: &str,
    name: &str,
    host_key: &[u8],
    server_id: &str,
) -> Result<NewComputer> {
    let body = json!({ "name": name, "public_key": b64(host_key), "server_id": server_id });
    let answer = call(cfg, bearer, Method::POST, "v1/computers", Some(body)).await?;
    let text = |value: &Value| value.as_str().unwrap_or_default().to_owned();
    let computer = NewComputer {
        computer_id: text(&answer["computer"]["id"]),
        account_id: text(&answer["computer"]["user_id"]),
        credential: text(&answer["credential"]),
        state: text(&answer["computer"]["state"]),
    };
    if computer.computer_id.is_empty() || computer.credential.is_empty() {
        return Err(AccountError::InvalidAnswer);
    }
    Ok(computer)
}

/// Gives back a computer that waits for its approval, with its own credential.
pub async fn discard_computer(cfg: &ConnectConfig, credential: &str) -> Result<()> {
    call(cfg, credential, Method::DELETE, "v1/computers/me", None)
        .await
        .map(drop)
}

/// A computer of the list says, with its own credential, that this app is on it. For ten minutes
/// the app may then become the `app` of the computer. `app` is its key ID.
pub async fn vouch_for_app(cfg: &ConnectConfig, credential: &str, app: &Hash) -> Result<()> {
    let body = json!({ "app": hex(app) });
    call(
        cfg,
        credential,
        Method::POST,
        "v1/computers/me/app",
        Some(body),
    )
    .await
    .map(drop)
}

// Being let in (§17.5, §18.5).

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ApprovalKind {
    Device,
    Host,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ApprovalState {
    Waiting,
    Opened,
    Revealed,
    Confirmed,
    Approved,
    Refused,
    Cancelled,
    Expired,
}

impl ApprovalState {
    /// Nothing comes after it.
    pub fn is_over(self) -> bool {
        matches!(self, Self::Refused | Self::Cancelled | Self::Expired)
    }
}

/// A request that was made, and the ticket it is followed with.
#[derive(Clone)]
pub struct AskedApproval {
    pub id: String,
    pub expires_at: i64,
    ticket: String,
}

impl AskedApproval {
    pub fn ticket(&self) -> &str {
        &self.ticket
    }
}

impl fmt::Debug for AskedApproval {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("AskedApproval")
            .field("id", &self.id)
            .field("expires_at", &self.expires_at)
            .finish_non_exhaustive()
    }
}

impl Drop for AskedApproval {
    fn drop(&mut self) {
        self.ticket.zeroize();
    }
}

/// A new device or computer asks to be let in. `commitment` is [`zerohead_trust::commitment`] of
/// its offer, which nobody sees before the other side has sent its random value.
pub async fn ask_approval(
    cfg: &ConnectConfig,
    bearer: &str,
    commitment: &Hash,
    kind: ApprovalKind,
    name: &str,
    platform: &str,
) -> Result<AskedApproval> {
    let body = json!({
        "commitment": hex(commitment),
        "kind": match kind { ApprovalKind::Device => "device", ApprovalKind::Host => "host" },
        "name": name,
        "platform": platform,
    });
    let answer = call(cfg, bearer, Method::POST, "v1/approvals", Some(body)).await?;
    let asked = AskedApproval {
        id: answer["approval"]["id"].as_str().unwrap_or_default().into(),
        expires_at: answer["approval"]["expires_at"].as_i64().unwrap_or(0),
        ticket: answer["ticket"].as_str().unwrap_or_default().into(),
    };
    if asked.ticket.is_empty() {
        return Err(AccountError::InvalidAnswer);
    }
    Ok(asked)
}

#[derive(Deserialize)]
struct MineOnWire {
    state: ApprovalState,
    #[serde(default)]
    expires_at: i64,
    #[serde(default, deserialize_with = "bytes_text::maybe_bytes")]
    random: Option<Vec<u8>>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    list_id: Option<Hash>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    head: Option<Hash>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    approver: Option<KeyId>,
    #[serde(default)]
    approver_name: Option<String>,
}

/// Where the own request stands.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MyApproval {
    pub state: ApprovalState,
    pub expires_at: i64,
    /// What the approving device sent, once it began.
    pub approval: Option<Approval>,
    /// As the service has it. The list says who a key ID is.
    pub approver_name: Option<String>,
}

fn mine(mut answer: Value) -> Result<MyApproval> {
    let wire: MineOnWire = read(answer["approval"].take())?;
    let random = thirty_two(wire.random)?;
    let approval = match (random, wire.list_id, wire.head, wire.approver) {
        (Some(random), Some(list_id), Some(head), Some(approver)) => Some(Approval {
            random,
            list_id,
            head,
            approver,
        }),
        _ => None,
    };
    Ok(MyApproval {
        state: wire.state,
        expires_at: wire.expires_at,
        approval,
        approver_name: wire.approver_name,
    })
}

const MINE: &str = "v1/approvals/mine";

pub async fn my_approval(cfg: &ConnectConfig, ticket: &str) -> Result<MyApproval> {
    mine(call(cfg, ticket, Method::GET, MINE, None).await?)
}

/// Shows the offer, once the other side is bound to its random value. `credential_hash` only with
/// a new device in the offer.
pub async fn reveal_approval(
    cfg: &ConnectConfig,
    ticket: &str,
    offer: &[u8],
    random: &[u8; 32],
    credential_hash: Option<&str>,
) -> Result<MyApproval> {
    let mut body = json!({ "offer": b64(offer), "random": b64(random) });
    if let Some(hash) = credential_hash {
        body["credential_hash"] = hash.into();
    }
    let path = format!("{MINE}/reveal");
    mine(call(cfg, ticket, Method::POST, &path, Some(body)).await?)
}

/// The person at the new device pressed **They match**.
pub async fn confirm_approval(cfg: &ConnectConfig, ticket: &str) -> Result<MyApproval> {
    let path = format!("{MINE}/confirm");
    mine(call(cfg, ticket, Method::POST, &path, None).await?)
}

pub async fn cancel_approval(cfg: &ConnectConfig, ticket: &str) -> Result<()> {
    call(cfg, ticket, Method::DELETE, MINE, None)
        .await
        .map(drop)
}

/// A request that waits for a device that may approve.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct WaitingApproval {
    pub id: String,
    pub state: ApprovalState,
    pub kind: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub platform: String,
    #[serde(default)]
    pub expires_at: i64,
    /// The approving device keeps the one it saw before it opened the request, and checks the
    /// offer against that.
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    commitment: Option<Hash>,
    #[serde(default, deserialize_with = "bytes_text::maybe_bytes")]
    pub offer: Option<Vec<u8>>,
    #[serde(default, deserialize_with = "bytes_text::maybe_bytes")]
    random: Option<Vec<u8>>,
    #[serde(default, deserialize_with = "bytes_text::maybe_bytes")]
    approver_random: Option<Vec<u8>>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    list_id: Option<Hash>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    head: Option<Hash>,
    #[serde(default, deserialize_with = "bytes_text::maybe_hash")]
    approver: Option<KeyId>,
}

impl WaitingApproval {
    /// What the service says the approving device sent. That device computes the number from what
    /// it did send, and refuses the request when this is anything else.
    pub fn opened_with(&self) -> Option<Approval> {
        Some(Approval {
            random: self.approver_random.clone()?.try_into().ok()?,
            list_id: self.list_id?,
            head: self.head?,
            approver: self.approver?,
        })
    }

    pub fn commitment(&self) -> Option<Hash> {
        self.commitment
    }

    /// What the new device showed, once it did: its offer and its random value.
    pub fn revealed(&self) -> Option<(Vec<u8>, [u8; 32])> {
        Some((self.offer.clone()?, self.random.clone()?.try_into().ok()?))
    }
}

/// The account's one request, with the credential of a device that may approve.
pub async fn waiting_approval(
    cfg: &ConnectConfig,
    credential: &str,
) -> Result<Option<WaitingApproval>> {
    let mut answer = call(cfg, credential, Method::GET, "v1/approvals", None).await?;
    read(answer["approval"].take())
}

fn approval_path(id: &str, what: &str) -> String {
    format!("v1/approvals/{}/{what}", percent_encode_path_segment(id))
}

/// The approving device begins, and is bound to its random value.
pub async fn open_approval(
    cfg: &ConnectConfig,
    credential: &str,
    id: &str,
    random: &[u8; 32],
    list_id: &Hash,
    head: &Hash,
) -> Result<()> {
    let body = json!({ "random": b64(random), "list_id": hex(list_id), "head": hex(head) });
    let path = approval_path(id, "open");
    call(cfg, credential, Method::POST, &path, Some(body))
        .await
        .map(drop)
}

pub async fn approve(
    cfg: &ConnectConfig,
    credential: &str,
    id: &str,
    entries: &[Vec<u8>],
) -> Result<ListHead> {
    let body = json!({ "entries": as_text(entries) });
    let path = approval_path(id, "approve");
    let mut answer = call(cfg, credential, Method::POST, &path, Some(body)).await?;
    read(answer["list"].take())
}

/// **This was not me.**
pub async fn refuse_approval(cfg: &ConnectConfig, credential: &str, id: &str) -> Result<()> {
    let path = approval_path(id, "refuse");
    call(cfg, credential, Method::POST, &path, None)
        .await
        .map(drop)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hashes_and_keys_read_back_as_written() {
        let hash: Hash = std::array::from_fn(|at| at as u8 * 7);
        assert_eq!(hash_from_hex(&hex(&hash)), Some(hash));
        for bad in [
            "",
            "00",
            &hex(&hash).to_uppercase(),
            &"g".repeat(64),
            &"é".repeat(32),
        ] {
            assert_eq!(hash_from_hex(bad), None, "{bad}");
        }
        let keys = AppKeys::generate();
        let stored = serde_json::to_string(&keys).unwrap();
        let read: AppKeys = serde_json::from_str(&stored).unwrap();
        assert_eq!(read.id(), keys.id());
        assert_eq!(read.credential_hash(), keys.credential_hash());
        assert_eq!(keys.credential().len(), 4 + 43);
        assert!(!format!("{keys:?}").contains("zhd_"));
    }

    #[test]
    fn a_name_cannot_write_over_what_stands_around_it() {
        assert_eq!(
            plain_name("Pixel \u{202e}\u{1b}[2Kevil\u{2028}"),
            "Pixel [2Kevil"
        );
        assert_eq!(plain_name("Zoë’s PC"), "Zoë’s PC");
    }

    #[test]
    fn only_a_code_of_the_service_is_taken_from_a_refusal() {
        let read = |text: &str| refusal(text.as_bytes()).map(|(code, _)| code);
        assert_eq!(
            read(r#"{"error":{"code":"list_moved","details":{"list":1}}}"#).as_deref(),
            Some("list_moved")
        );
        assert_eq!(read(r#"{"error":{"code":"a b"}}"#), None);
        assert_eq!(read(r#"{"error":"x"}"#), None);
        assert_eq!(read("<html>"), None);
    }
}
