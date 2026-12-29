//! The account this server belongs to (`plan/61`): its copy of the signed list of devices and
//! computers, which decides who may come in through Connect (`connect/PROTOCOL.md` §17.6), and
//! the methods with which a person at this computer attaches it, signs it out or accepts another
//! list.
//!
//! The list only moves forward, and only by entries that verify. What the service says without an
//! entry is no order: an outage, a refused credential or a claim that the account is gone changes
//! nothing here, and the agents go on. When two entries claim the same place, both versions stay
//! until a person at this computer chooses, and until then only devices of both come in (§17.3).

pub(crate) mod access;
mod sync;

use std::collections::{HashMap, HashSet};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde_json::Value;
use tokio::sync::Notify;
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountBelongsTo, AccountBranch, AccountBranchDevice,
    AccountChooseBranchParams, AccountDetachParams, AccountHostOffer, AccountHostOfferParams,
    AccountLinkCredential, AccountState, AccountStatus, AccountTrustNewListParams,
    AgentsHoldStatus, AgentsReleaseHoldParams, DeviceId, HoldReason, InstallEvent, RpcError,
    TrustEntriesParams, TrustEntriesResult, TrustFollowParams, TrustFollowResult, now_ms,
};
use zerohead_link::account::{
    AccountError, base64url, from_base64url, hash_from_hex, hex, plain_name, vouch_for_app,
};
use zerohead_link::{
    AccountInfo, ComputerLink, ConnectConfig, DEVICE_NOT_APPROVED, DeviceHello, TRUST_BEHIND,
};
use zerohead_store::{AccountRow, AccountRowState, NewAccount, Store};
use zerohead_trust::{Body, Entry, Refusal, TrustList};

use crate::AppState;
use crate::connect::stored::{self, StoredLink};
use crate::rpc::{self, Outcome};

use sync::SyncError;
pub(crate) use sync::keep_in_step;

/// How long a method waits for the service.
const CALL_LIMIT: Duration = Duration::from_secs(20);
/// How long a device that is not known yet waits for it (PROTOCOL.md §17.6).
const ASK_LIMIT: Duration = Duration::from_secs(3);
/// A longer list is not taken. No account comes near it.
const MAX_LIST_BYTES: usize = 4 * 1024 * 1024;
const ENTRIES_AT_ONCE: usize = 200;

const AT_THE_COMPUTER: &str =
    "Only the zerohead app or the zerohead command on the computer itself can do this.";
pub(crate) const APPROVE_INSTEAD: &str = "This computer belongs to an account now. Sign in on the new device and approve it on one that is in the account.";

/// The account as it is in the database, and its list, verified.
#[derive(Clone)]
struct Current {
    row: AccountRow,
    /// `None` when what is stored does not verify. Then nobody comes in through Connect.
    list: Option<Arc<TrustList>>,
    /// The other version, while a person has to choose between two.
    other: Option<Arc<TrustList>>,
    /// The devices from before the list, by their ID, each with the only key it may have.
    before: Arc<HashMap<String, Vec<u8>>>,
}

impl Current {
    /// Whether this device may come in or stay.
    fn takes(&self, device_id: &str, key: &[u8]) -> bool {
        let Some(list) = &self.list else {
            return false;
        };
        if self.row.state != AccountRowState::Attached {
            return false;
        }
        match (list.device_by_agree_key(key), &self.other) {
            (Some(device), Some(other)) => other.has_same(device),
            (Some(_), None) => true,
            (None, Some(_)) => false,
            (None, None) => self.before.get(device_id).is_some_and(|known| known == key),
        }
    }

    fn knows(&self, head: &[u8; 32]) -> bool {
        [&self.list, &self.other]
            .into_iter()
            .flatten()
            .any(|list| list.knows(head))
    }

    /// The keys of the devices that may come in because of the list.
    fn listed_keys(&self) -> HashSet<Vec<u8>> {
        let devices = self.list.iter().flat_map(|list| list.devices());
        devices
            .filter(|device| {
                self.other
                    .as_ref()
                    .is_none_or(|other| other.has_same(device))
            })
            .map(|device| device.record.agree_key.to_vec())
            .collect()
    }
}

pub(crate) struct Account {
    /// One change of the account or its list at a time.
    gate: tokio::sync::Mutex<()>,
    current: Mutex<Option<Current>>,
    /// Asks for a look at the service.
    ask: Notify,
    /// The service has been told that this computer read the end of the account.
    end_told: AtomicBool,
    pub(crate) access: access::AccessToken,
}

/// What a computer with a list thinks of a device.
enum Known {
    /// The computer has no list, so the rule from before it holds.
    NoList,
    Yes,
    /// It would come in, but it knows an entry that is not here.
    Ahead,
    No,
}

impl Account {
    pub(crate) fn open(store: &Store) -> zerohead_store::Result<Self> {
        let account = Self {
            gate: tokio::sync::Mutex::new(()),
            current: Mutex::new(None),
            ask: Notify::new(),
            end_told: AtomicBool::new(false),
            access: access::AccessToken::new(),
        };
        if let Some(row) = store.account()? {
            let entries = store.trust_entries()?;
            let list = TrustList::verify(entries.iter().map(Vec::as_slice))
                .ok()
                .filter(|list| hex(&list.id()) == row.list_id);
            let branch = store.trust_branch()?;
            let other = if branch.is_empty() {
                None
            } else {
                TrustList::branch(&entries, &branch).ok()
            };
            let broken = list.is_none() || (other.is_none() && !branch.is_empty());
            if broken {
                tracing::error!(
                    "the stored list of devices does not verify; nobody can connect from afar until this computer is signed in again"
                );
            }
            account.set(Some(Current {
                row,
                list: list.filter(|_| !broken).map(Arc::new),
                other: other.map(Arc::new),
                before: Arc::new(store.devices_from_before()?),
            }));
        }
        Ok(account)
    }

    fn current(&self) -> Option<Current> {
        self.lock().clone()
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Option<Current>> {
        self.current
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn set(&self, current: Option<Current>) {
        *self.lock() = current;
    }

    pub(crate) fn has_list(&self) -> bool {
        self.lock().is_some()
    }

    /// Asks for a look at the service soon.
    pub(crate) fn look_at_service(&self) {
        self.ask.notify_one();
    }

    /// Why the link may not run although there is a link file.
    pub(crate) fn blocks(&self, link: &StoredLink) -> Option<&'static str> {
        let current = self.lock();
        let row = &current.as_ref()?.row;
        if !is_of(link, row) {
            return Some("the link file is not the one of this computer's account; sign in again");
        }
        match row.state {
            AccountRowState::Attached => None,
            AccountRowState::Removed => Some("this computer was removed from the account"),
            AccountRowState::Closed => Some("the account was deleted"),
        }
    }

    /// The name of the device in the list that has this key.
    pub(crate) fn listed(&self, key: &[u8]) -> Option<String> {
        let current = self.lock();
        let list = current.as_ref()?.list.as_ref()?;
        Some(list.device_by_agree_key(key)?.record.name.clone())
    }

    /// Whether an open session of this device may go on.
    pub(crate) fn takes(&self, device_id: &str, key: &[u8]) -> bool {
        self.lock()
            .as_ref()
            .is_none_or(|current| current.takes(device_id, key))
    }

    /// A device from before the list was turned away here. It does not come back.
    pub(crate) fn forget_before(&self, device_id: &str) {
        if let Some(current) = self.lock().as_mut()
            && current.before.contains_key(device_id)
        {
            Arc::make_mut(&mut current.before).remove(device_id);
        }
    }

    fn look(&self, hello: &DeviceHello) -> Known {
        let current = self.lock();
        let Some(current) = current.as_ref() else {
            return Known::NoList;
        };
        if !current.takes(&hello.device_id, &hello.public_key) {
            Known::No
        } else if hello.trust_head.is_none_or(|head| current.knows(&head)) {
            Known::Yes
        } else {
            Known::Ahead
        }
    }

    /// Whether the device may come in, when that can be said at once. `pin` is the key it had
    /// before, which counts only while there is no list.
    pub(crate) fn judge_at_once(
        &self,
        hello: &DeviceHello,
        pin: Option<&[u8]>,
    ) -> Option<Result<(), &'static str>> {
        match self.look(hello) {
            Known::NoList => Some(if pin.is_none_or(|pin| pin == hello.public_key) {
                Ok(())
            } else {
                Err("unauthorized")
            }),
            Known::Yes => Some(Ok(())),
            Known::Ahead => None,
            // Nothing can be learned about an account that is over.
            Known::No => self
                .lock()
                .as_ref()
                .is_some_and(|c| c.list.is_none() || c.row.state != AccountRowState::Attached)
                .then_some(Err(DEVICE_NOT_APPROVED)),
        }
    }
}

fn is_of(link: &StoredLink, row: &AccountRow) -> bool {
    link.computer.computer_id == row.computer_id
        && link.computer.user_id == row.account_id
        && link.service_url == row.service
}

/// The rest of PROTOCOL.md §17.6: the device brings its entries, or the service is asked once.
pub(crate) async fn judge(state: &AppState, hello: DeviceHello) -> Result<(), &'static str> {
    let brought = !hello.trust_entries.is_empty();
    let learned = if brought {
        sync::advance(state, &hello.trust_entries).await
    } else {
        sync::with_service(state, ASK_LIMIT).await
    };
    if let Err(error) = learned {
        tracing::info!(%error, brought, "a device that is not known yet could not be explained");
    }
    match state.account.look(&hello) {
        Known::Yes | Known::NoList => Ok(()),
        // It showed what it knows, so an entry that is not true here does not keep it out.
        Known::Ahead if brought => Ok(()),
        Known::No if brought => Err(DEVICE_NOT_APPROVED),
        // Also a device that is known: it has seen an entry that the service did not show.
        Known::Ahead | Known::No => Err(TRUST_BEHIND),
    }
}

fn ever_keys(entries: &[Vec<u8>]) -> HashSet<Vec<u8>> {
    entries
        .iter()
        .filter_map(|entry| match Entry::parse(entry).ok()?.entry.body {
            Body::Start { device, .. }
            | Body::Device { device, .. }
            | Body::Recover { device, .. } => Some(device.agree_key.to_vec()),
            _ => None,
        })
        .collect()
}

/// Whether this host key was ever in these entries. A key that was is never taken again.
fn was_host_key(entries: &[Vec<u8>], key: &[u8]) -> bool {
    entries.iter().any(|entry| {
        Entry::parse(entry)
            .is_ok_and(|read| matches!(&read.entry.body, Body::Host(host) if host.host_key == key))
    })
}

fn announce(state: &AppState) {
    // An error only means nobody is listening.
    let _ = state.install_events.send(InstallEvent::AccountChanged {});
    state.connect.publish_blocking();
}

/// Ends the sessions of every device that the account as it is now does not take.
fn close_others(state: &AppState) {
    state
        .connect
        .close_unless(|id, key| state.account.takes(id, key));
}

/// The same, and for what else such a device had here.
fn drop_devices(state: &AppState, gone: Vec<DeviceId>) {
    close_others(state);
    for device in gone {
        let _ = state.revoked.send(device);
    }
}

async fn blocking<T: Send + 'static>(
    state: &AppState,
    work: impl FnOnce(&AppState) -> Outcome<T> + Send + 'static,
) -> Outcome<T> {
    let state = state.clone();
    tokio::task::spawn_blocking(move || work(&state))
        .await
        .map_err(|_| RpcError::internal("internal error"))?
}

fn file_problem(error: String) -> RpcError {
    tracing::error!(%error, "the link file cannot be used");
    RpcError::internal("The file with this computer's sign-in cannot be used.")
}

/// Which methods a session from afar, or one that did not sign in with the access file, may use.
fn from_anywhere(method: &str) -> bool {
    matches!(
        method,
        "account.status" | "account.sync" | "trust.entries" | "trust.follow" | "agents.hold_status"
    )
}

pub(crate) fn handles(method: &str) -> bool {
    from_anywhere(method)
        || matches!(
            method,
            "account.host_offer"
                | "account.attach"
                | "account.detach"
                | "account.trust_new_list"
                | "account.choose_branch"
                | "account.link_credential"
                | "agents.release_hold"
        )
}

/// `account.*`, `trust.entries` and the hold of the agents. `local` is a session that signed in
/// with the access file. The caller has checked that the device still exists.
pub(crate) async fn dispatch(
    state: &AppState,
    method: &str,
    raw: Value,
    local: bool,
) -> Outcome<Value> {
    if !local && !from_anywhere(method) {
        return Err(RpcError::conflict(AT_THE_COMPUTER).into());
    }
    match method {
        "account.status" => {
            let Empty {} = rpc::params(raw)?;
            rpc::result(blocking(state, status).await?)
        }
        "account.host_offer" => rpc::result(offer_host(state, rpc::params(raw)?).await?),
        "account.attach" => rpc::result(attach(state, attach_params(raw)?).await?),
        "account.detach" => rpc::result(detach(state, rpc::params(raw)?).await?),
        "account.trust_new_list" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| trust_new_list(state, p)).await?)
        }
        "account.choose_branch" => {
            let AccountChooseBranchParams { head } = rpc::params(raw)?;
            sync::choose(state, head).await?;
            rpc::result(blocking(state, status).await?)
        }
        "account.link_credential" => {
            let Empty {} = rpc::params(raw)?;
            rpc::result(blocking(state, link_credential).await?)
        }
        "account.sync" => {
            let Empty {} = rpc::params(raw)?;
            sync::with_service(state, CALL_LIMIT)
                .await
                .map_err(|error| RpcError::conflict(error.to_string()))?;
            rpc::result(blocking(state, status).await?)
        }
        "trust.entries" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| entries(state, p)).await?)
        }
        "trust.follow" => rpc::result(follow(state, rpc::params(raw)?).await?),
        "agents.hold_status" => {
            let Empty {} = rpc::params(raw)?;
            rpc::result(blocking(state, hold_status).await?)
        }
        "agents.release_hold" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| release_hold(state, p)).await?)
        }
        other => Err(RpcError::invalid(format!("unknown method `{other}`")).into()),
    }
}

/// Reads the params without repeating a value in an error: one of them is a credential.
fn attach_params(raw: Value) -> Outcome<AccountAttachParams> {
    serde_json::from_value(raw).map_err(|_| {
        RpcError::invalid(
            "account.attach needs service, account_id, email, computer_id, credential and entries",
        )
        .into()
    })
}

fn service_address(raw: &str) -> Outcome<String> {
    let url = stored::service_url(raw).map_err(RpcError::invalid)?;
    Ok(url.as_str().trim_end_matches('/').to_owned())
}

/// A name as a list and a request may have it (PROTOCOL.md §17.2, §18.5).
fn record_name(name: &str) -> String {
    let mut short = plain_name(name).trim().to_owned();
    while short.len() > 128 {
        short.pop();
    }
    if short.is_empty() {
        "Computer".to_owned()
    } else {
        short
    }
}

fn status(state: &AppState) -> Outcome<AccountStatus> {
    let identity = state.store.server_identity()?;
    let last = state.store.account_last()?;
    // Without a readable file there is no link to show, and the relay says why.
    let link = stored::load(&state.connect.home).ok().flatten();
    let current = state.account.current();
    let list = current.as_ref().and_then(|current| current.list.clone());
    let other = current.as_ref().and_then(|current| current.other.clone());
    let branches = match (&list, &other) {
        (Some(list), Some(other)) => vec![branch(list), branch(other)],
        _ => Vec::new(),
    };
    let row = current.map(|current| current.row);
    let runs_elsewhere = list.as_ref().zip(row.as_ref()).is_some_and(|(list, row)| {
        list.host_of_server(&identity.server_id)
            .is_some_and(|host| host.record.computer_id != row.computer_id)
    });
    let belongs_to = match (last.account_id, &link) {
        (Some(account_id), _) => Some(AccountBelongsTo {
            account_id,
            list_id: last.list_id,
            head: last.head,
        }),
        (None, Some(link)) => Some(AccountBelongsTo {
            account_id: link.account.id.clone(),
            list_id: None,
            head: None,
        }),
        (None, None) => None,
    };
    let state_now = match &row {
        None => AccountState::None,
        Some(row) => match row.state {
            AccountRowState::Removed => AccountState::Removed,
            AccountRowState::Closed => AccountState::Closed,
            AccountRowState::Attached if !branches.is_empty() => AccountState::Branch,
            AccountRowState::Attached if row.other_list.is_some() => AccountState::NewList,
            AccountRowState::Attached => AccountState::Attached,
        },
    };
    let host_key = link.as_ref().map(|link| base64url(&link.keys.public_key));
    let (service, account_id, email, computer_id) = match (&row, link) {
        (Some(row), _) => (
            Some(row.service.clone()),
            Some(row.account_id.clone()),
            Some(row.email.clone()),
            Some(row.computer_id.clone()),
        ),
        (None, Some(link)) => (
            Some(link.service_url.clone()),
            Some(link.account.id.clone()),
            Some(link.account.email.clone()),
            Some(link.computer.computer_id.clone()),
        ),
        (None, None) => (None, None, None, None),
    };
    Ok(AccountStatus {
        state: state_now,
        service,
        account_id,
        email,
        list_id: row.as_ref().map(|row| row.list_id.clone()),
        head: list.map(|list| hex(&list.head())),
        computer_id,
        server_id: identity.server_id,
        host_key,
        name: record_name(&zerohead_runner::platform::computer_name()),
        platform: std::env::consts::OS.to_owned(),
        epoch: identity.epoch,
        runs_elsewhere,
        agents_held: state.engine.agents_held(),
        new_list_id: row.as_ref().and_then(|row| row.other_list.clone()),
        belongs_to,
        branches,
    })
}

fn branch(list: &TrustList) -> AccountBranch {
    AccountBranch {
        head: hex(&list.head()),
        count: list.len() as u32,
        devices: list
            .devices()
            .iter()
            .map(|device| AccountBranchDevice {
                key_id: hex(&device.record.id()),
                name: device.record.name.clone(),
                platform: device.record.platform.clone(),
                may_approve: device.may_approve,
            })
            .collect(),
        computers: list
            .hosts()
            .iter()
            .map(|host| host.record.name.clone())
            .collect(),
    }
}

/// The lowest epoch with which this server may come into a list. Data from a saved file may still
/// run where it was saved, so it takes the epoch after the one it was saved with.
fn lowest_epoch(store: &Store) -> zerohead_store::Result<u32> {
    let epoch = store.server_identity()?.epoch;
    if !is_restored(store)? {
        return Ok(epoch);
    }
    // The epoch in the file, not the one here, which an attachment may have raised already.
    // Without the file's own record a higher one is always safe.
    Ok(match zerohead_backup::next_epoch(store) {
        Ok(next) => next.max(epoch),
        Err(_) => epoch.saturating_add(1),
    })
}

fn is_restored(store: &Store) -> zerohead_store::Result<bool> {
    let holds = store.agent_holds()?;
    Ok(store.restore_marked() || holds.iter().any(|hold| hold.reason == HoldReason::Restored))
}

/// The offer, and for an app that joins this computer the word of this computer that it is on it.
async fn offer_host(state: &AppState, p: AccountHostOfferParams) -> Outcome<AccountHostOffer> {
    let app = match &p.app {
        Some(app) => Some(
            hash_from_hex(app)
                .ok_or_else(|| RpcError::invalid("app is not the key ID of an app"))?,
        ),
        None => None,
    };
    let (offer, link) = blocking(state, move |state| {
        let link = stored::load(&state.connect.home).map_err(file_problem)?;
        Ok((host_offer(state, p)?, link))
    })
    .await?;
    let (Some(app), Some(computer_id)) = (app, &offer.computer_id) else {
        return Ok(offer);
    };
    let link = link
        .filter(|link| link.computer.computer_id == *computer_id)
        .ok_or_else(|| refuse("The sign-in of this computer changed meanwhile. Try again."))?;
    let cfg = stored::service_url(&link.service_url)
        .ok()
        .and_then(|url| ConnectConfig::new(url).ok())
        .ok_or_else(|| RpcError::internal("internal error"))?;
    let told = vouch_for_app(&cfg, &link.computer.credential, &app);
    let told = tokio::time::timeout(CALL_LIMIT, told)
        .await
        .unwrap_or(Err(AccountError::Unreachable));
    if let Err(error) = told {
        tracing::info!(%error, "Connect was not told that an app is on this computer");
        return Err(refuse(match error {
            AccountError::Unreachable => {
                "Connect could not be reached, so the app cannot be connected to this computer yet. Try again later."
            }
            _ => "Connect did not take this computer's word for the app. Nothing changed here. Try again later.",
        })
        .into());
    }
    Ok(offer)
}

fn host_offer(state: &AppState, p: AccountHostOfferParams) -> Outcome<AccountHostOffer> {
    let service = service_address(&p.service)?;
    let identity = state.store.server_identity()?;
    let restored = is_restored(&state.store)?;
    let home = &state.connect.home;
    let link = stored::load(home)
        .map_err(file_problem)?
        .filter(|link| link.service_url == service && !restored);
    let list = state.account.current().and_then(|current| current.list);
    if let Some(link) = &link
        && let Some(host) = list
            .as_ref()
            .and_then(|list| list.host_of_server(&identity.server_id))
        && host.record.computer_id == link.computer.computer_id
        && host.record.host_key[..] == link.keys.public_key[..]
    {
        let host = host.record.clone();
        return Ok(AccountHostOffer {
            server_id: host.server_id,
            computer_id: Some(host.computer_id),
            host_key: base64url(&host.host_key),
            epoch: host.epoch,
            name: host.name,
            platform: host.platform,
        });
    }
    // The key of a link from before goes on, unless a list has let go of it.
    let entries = state.store.trust_entries()?;
    let keys = match link.filter(|link| !was_host_key(&entries, &link.keys.public_key)) {
        Some(link) => link.keys.clone(),
        None => stored::host_key(home, &service).map_err(file_problem)?,
    };
    let next = list.and_then(|list| list.next_epoch(&identity.server_id));
    Ok(AccountHostOffer {
        server_id: identity.server_id,
        computer_id: None,
        host_key: base64url(&keys.public_key),
        epoch: next.unwrap_or(1).max(lowest_epoch(&state.store)?),
        name: record_name(&zerohead_runner::platform::computer_name()),
        platform: std::env::consts::OS.to_owned(),
    })
}

fn refuse(message: &str) -> RpcError {
    RpcError::conflict(message)
}

async fn attach(state: &AppState, p: AccountAttachParams) -> Outcome<AccountStatus> {
    let _gate = state.account.gate.lock().await;
    let (gone, before) = blocking(state, move |state| {
        let service = service_address(&p.service)?;
        if state.account.current().is_some_and(|c| c.other.is_some()) {
            return Err(refuse("Choose which version of the list is right first.").into());
        }
        if p.credential.is_empty() || p.credential.len() > 256 || p.email.len() > 320 {
            return Err(RpcError::invalid("the sign-in of this computer is missing").into());
        }
        if p.entries.iter().map(String::len).sum::<usize>() > MAX_LIST_BYTES {
            return Err(RpcError::invalid("the list is too long").into());
        }
        let entries: Vec<Vec<u8>> = p
            .entries
            .iter()
            .map(|entry| from_base64url(entry))
            .collect::<Option<_>>()
            .ok_or_else(|| RpcError::invalid("an entry of the list is not base64url"))?;
        let list = TrustList::verify(entries.iter().map(Vec::as_slice))
            .map_err(|refusal| RpcError::invalid(format!("the list is not true: {refusal}")))?;
        if list.account_id() != p.account_id || list.service() != service {
            return Err(refuse("This list belongs to another account or service.").into());
        }
        if list.closed().is_some() {
            return Err(refuse("This account was deleted.").into());
        }

        let home = &state.connect.home;
        let link = stored::load(home).map_err(file_problem)?;
        let last = state.store.account_last()?;
        let list_id = hex(&list.id());
        let wanted = (p.account_id.clone(), list_id.clone());
        let same = match (&last.account_id, &link) {
            (Some(account), _) => {
                *account == p.account_id && last.list_id.as_ref().is_none_or(|id| *id == list_id)
            }
            (None, Some(link)) => link.account.id == p.account_id && link.service_url == service,
            (None, None) => true,
        };
        let accepted = last.accepted == Some(wanted);
        if !same && !accepted {
            return Err(refuse(
                "This computer was used with another account or list. Accept the new one first.",
            )
            .into());
        }
        if last.list_id.as_ref() == Some(&list_id)
            && let Some(head) = last.head.as_deref().and_then(hash_from_hex)
            && !list.knows(&head)
            && !accepted
        {
            return Err(
                refuse("This computer has already seen a newer list than this one.").into(),
            );
        }

        let identity = state.store.server_identity()?;
        let own = link
            .as_ref()
            .filter(|link| {
                link.computer.computer_id == p.computer_id && link.service_url == service
            })
            .map(|link| link.keys.clone());
        let keys = match own {
            Some(keys) => keys,
            None => stored::host_key(home, &service).map_err(file_problem)?,
        };
        let host = list
            .host(&p.computer_id)
            .filter(|host| {
                host.record.server_id == identity.server_id
                    && host.record.host_key[..] == keys.public_key[..]
            })
            .map(|host| host.record.clone());
        let Some(host) = host else {
            // Its key was let in once, for a computer that is gone or whose sign-in was lost. Only
            // a new key can be let in, and the next offer has one.
            if was_host_key(&entries, &keys.public_key) {
                stored::forget_host_key(home, &service).map_err(file_problem)?;
            }
            return Err(refuse("The list does not have this computer.").into());
        };

        // An older record of this data must not take back the number a newer one gave it.
        if host.epoch < identity.epoch {
            return Err(refuse("The list has an older record of this computer. Try again.").into());
        }

        let linked_as = link
            .as_ref()
            .filter(|link| link.account.id == p.account_id && link.service_url == service)
            .map(|link| link.computer.computer_id.as_str());
        let listed = list.devices().iter();
        let listed = listed.map(|device| device.record.agree_key.to_vec());
        let gone = state.store.attach_account(&NewAccount {
            service: &service,
            account_id: &p.account_id,
            email: &p.email,
            computer_id: &p.computer_id,
            list_id: &list_id,
            head: &hex(&list.head()),
            epoch: host.epoch,
            entries: &entries,
            linked_as,
            listed: &listed.collect(),
            ever: &ever_keys(&entries),
        })?;
        stored::save(
            home,
            &StoredLink {
                service_url: service,
                computer: ComputerLink {
                    computer_id: p.computer_id.clone(),
                    user_id: p.account_id.clone(),
                    credential: p.credential.clone(),
                },
                keys,
                account: AccountInfo {
                    id: p.account_id.clone(),
                    email: p.email.clone(),
                    name: String::new(),
                },
                linked_at: now_ms(),
            },
        )
        .map_err(|error| file_problem(error.to_string()))?;
        let row = state
            .store
            .account()?
            .ok_or_else(|| RpcError::internal("internal error"))?;
        state.account.set(Some(Current {
            row,
            list: Some(Arc::new(list)),
            other: None,
            before: Arc::new(state.store.devices_from_before()?),
        }));
        Ok((
            gone,
            link.filter(|link| link.computer.computer_id != p.computer_id),
        ))
    })
    .await?;
    drop_devices(state, gone);
    if let Some(before) = before {
        // It has no place in the list, so its registration is of no use to anyone.
        tokio::spawn(unlink(before));
    }
    state.engine.look_again();
    announce(state);
    blocking(state, status).await
}

/// Tells the service that a link is over. It keeps a computer that is in a list.
async fn unlink(link: StoredLink) {
    let cfg = stored::service_url(&link.service_url)
        .ok()
        .and_then(|url| ConnectConfig::new(url).ok());
    if let Some(cfg) = cfg {
        let told = zerohead_link::unlink_this_computer(&cfg, &link.computer);
        let _ = tokio::time::timeout(CALL_LIMIT, told).await;
    }
}

async fn detach(state: &AppState, p: AccountDetachParams) -> Outcome<AccountStatus> {
    let _gate = state.account.gate.lock().await;
    let stop = p.stop_agents;
    let (gone, before) = blocking(state, move |state| {
        // The database first: when the file stays behind, nothing runs that it names.
        let home = &state.connect.home;
        let link = stored::load(home).ok().flatten();
        let gone = state.store.detach_account(stop)?;
        state.account.set(None);
        stored::remove(home).map_err(|error| file_problem(error.to_string()))?;
        Ok((gone, link))
    })
    .await?;
    if stop {
        state.engine.stop_runs().await;
    } else {
        state.engine.look_again();
    }
    drop_devices(state, gone);
    if let Some(before) = before {
        tokio::spawn(unlink(before));
    }
    announce(state);
    blocking(state, status).await
}

fn trust_new_list(state: &AppState, p: AccountTrustNewListParams) -> Outcome<AccountStatus> {
    let readable =
        |id: &str| (1..=128).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_graphic());
    if !readable(&p.account_id) || hash_from_hex(&p.list_id).is_none() {
        return Err(RpcError::invalid("account_id or list_id cannot be read").into());
    }
    state.store.accept_list(&p.account_id, &p.list_id)?;
    announce(state);
    status(state)
}

fn link_credential(state: &AppState) -> Outcome<AccountLinkCredential> {
    let link = stored::load(&state.connect.home)
        .map_err(file_problem)?
        .ok_or_else(|| RpcError::invalid("This computer is not linked to an account."))?;
    Ok(AccountLinkCredential {
        service: link.service_url.clone(),
        account_id: link.account.id.clone(),
        computer_id: link.computer.computer_id.clone(),
        credential: link.computer.credential.clone(),
    })
}

fn entries(state: &AppState, p: TrustEntriesParams) -> Outcome<TrustEntriesResult> {
    let entries = state.store.trust_entries()?;
    let first = p
        .after
        .map_or(0, |after| (after as usize).saturating_add(1));
    let rest = entries.get(first..).unwrap_or_default();
    Ok(TrustEntriesResult {
        entries: rest
            .iter()
            .take(ENTRIES_AT_ONCE)
            .map(|entry| base64url(entry))
            .collect(),
        more: rest.len() > ENTRIES_AT_ONCE,
    })
}

/// Entries from an app that may be ahead of the service (PROTOCOL.md §17.6).
async fn follow(state: &AppState, p: TrustFollowParams) -> Outcome<TrustFollowResult> {
    if p.entries.is_empty() || p.entries.iter().map(String::len).sum::<usize>() > MAX_LIST_BYTES {
        return Err(RpcError::invalid("entries is empty or too long").into());
    }
    let entries: Vec<Vec<u8>> = p
        .entries
        .iter()
        .map(|entry| from_base64url(entry))
        .collect::<Option<_>>()
        .ok_or_else(|| RpcError::invalid("an entry is not base64url"))?;
    let followed = sync::advance(state, &entries).await;
    let Some(Current {
        list: Some(list),
        other,
        ..
    }) = state.account.current()
    else {
        return Err(refuse("This computer has no list of devices.").into());
    };
    match followed {
        // The word that the app looks for, not one for a person.
        _ if other.is_some() => Err(refuse("branch").into()),
        Err(SyncError::Refused(Refusal::Branch)) => Err(refuse("branch").into()),
        Err(SyncError::Refused(refusal)) => {
            Err(RpcError::invalid(format!("the entries are not true: {refusal}")).into())
        }
        Err(error) => Err(RpcError::internal(error.to_string()).into()),
        Ok(()) => Ok(TrustFollowResult {
            head: hex(&list.head()),
            count: list.len() as u32,
        }),
    }
}

fn hold_status(state: &AppState) -> Outcome<AgentsHoldStatus> {
    Ok(AgentsHoldStatus {
        holds: state.store.agent_holds()?,
    })
}

fn release_hold(state: &AppState, p: AgentsReleaseHoldParams) -> Outcome<AgentsHoldStatus> {
    match p.reason {
        HoldReason::SignedOut | HoldReason::Removed | HoldReason::Closed => {}
        HoldReason::Restored => {
            return Err(refuse(
                "This data came from a saved file. Choose \"Start the agents here\", which first asks whether the old computer still runs them.",
            )
            .into());
        }
        HoldReason::Elsewhere => {
            return Err(refuse(
                "Another computer runs these agents now. Sign in here again to move them back.",
            )
            .into());
        }
        HoldReason::Export => {
            return Err(refuse(
                "The agents go on by themselves when the file is written. Stop saving it if they should go on now.",
            ).into());
        }
    }
    if state.engine.release_hold(p.reason)? {
        announce(state);
    }
    hold_status(state)
}
