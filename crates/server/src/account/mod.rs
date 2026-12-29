//! The account this server belongs to (`plan/61`): its copy of the signed list of devices and
//! computers, which decides who may come in through Connect (`connect/PROTOCOL.md` §17.6), and
//! the methods with which a person at this computer attaches it, signs it out or accepts another
//! list.
//!
//! The list only moves forward, and only by entries that verify. What the service says without an
//! entry is no order: an outage, a refused credential or a claim that the account is gone changes
//! nothing here, and the agents go on.

pub(crate) mod access;
mod sync;

use std::collections::HashSet;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde_json::Value;
use tokio::sync::Notify;
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountBelongsTo, AccountDetachParams, AccountHostOffer,
    AccountHostOfferParams, AccountLinkCredential, AccountState, AccountStatus,
    AccountTrustNewListParams, AgentsHoldStatus, AgentsReleaseHoldParams, DeviceId, HoldReason,
    InstallEvent, RpcError, TrustEntriesParams, TrustEntriesResult, now_ms,
};
use zerohead_link::account::{base64url, from_base64url, hash_from_hex, hex};
use zerohead_link::{
    AccountInfo, ComputerLink, ConnectConfig, DEVICE_NOT_APPROVED, DeviceHello, TRUST_BEHIND,
};
use zerohead_store::{AccountRow, AccountRowState, NewAccount, Store};
use zerohead_trust::{Body, Entry, TrustList};

use crate::AppState;
use crate::connect::stored::{self, StoredLink};
use crate::rpc::{self, Outcome};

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
pub(crate) const APPROVE_INSTEAD: &str =
    "This computer belongs to an account now. Sign in on the new device and approve it on one that is in the account.";

/// The account as it is in the database, and its list, verified.
#[derive(Clone)]
struct Current {
    row: AccountRow,
    /// `None` when what is stored does not verify. Then nobody comes in through Connect.
    list: Option<Arc<TrustList>>,
    /// Every agreement key that was ever in the list.
    ever: Arc<HashSet<Vec<u8>>>,
}

pub(crate) struct Account {
    /// One change of the account or its list at a time.
    gate: tokio::sync::Mutex<()>,
    current: Mutex<Option<Current>>,
    /// Asks for a look at the service.
    ask: Notify,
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
            access: access::AccessToken::new(),
        };
        if let Some(row) = store.account()? {
            let entries = store.trust_entries()?;
            let list = match TrustList::verify(entries.iter().map(Vec::as_slice)) {
                Ok(list) if hex(&list.id()) == row.list_id => Some(Arc::new(list)),
                _ => {
                    tracing::error!(
                        "the stored list of devices does not verify; nobody can connect from afar until this computer is signed in again"
                    );
                    None
                }
            };
            account.set(Some(Current {
                row,
                list,
                ever: Arc::new(ever_keys(&entries)),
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
        if link.computer.computer_id != row.computer_id
            || link.computer.user_id != row.account_id
            || link.service_url != row.service
        {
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
        let device = current
            .as_ref()?
            .list
            .as_ref()?
            .device_by_agree_key(key)?
            .record
            .name
            .clone();
        Some(device)
    }

    /// Whether a device with this key may stay or come in. `pinned` is whether it is one from
    /// before the list.
    pub(crate) fn takes(&self, key: &[u8], pinned: bool) -> bool {
        match self.look(key, None, pinned) {
            Known::NoList => pinned,
            Known::Yes => true,
            Known::Ahead | Known::No => false,
        }
    }

    fn look(&self, key: &[u8], head: Option<&[u8; 32]>, pinned: bool) -> Known {
        let current = self.lock();
        let Some(current) = current.as_ref() else {
            return Known::NoList;
        };
        let Some(list) = &current.list else {
            return Known::No;
        };
        if current.row.state != AccountRowState::Attached {
            return Known::No;
        }
        let from_before = pinned && !current.ever.contains(key);
        if list.device_by_agree_key(key).is_none() && !from_before {
            return Known::No;
        }
        if head.is_none_or(|head| list.knows(head)) {
            Known::Yes
        } else {
            Known::Ahead
        }
    }

    /// Whether the device may come in, when that can be said at once.
    pub(crate) fn judge_at_once(
        &self,
        hello: &DeviceHello,
        pin: Option<&[u8]>,
    ) -> Option<Result<(), &'static str>> {
        let pinned = pin == Some(hello.public_key.as_slice());
        match self.look(&hello.public_key, hello.trust_head.as_ref(), pinned) {
            Known::NoList => Some(if pin.is_none() || pinned {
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

/// The rest of PROTOCOL.md §17.6: the device brings its entries, or the service is asked once.
pub(crate) async fn judge(
    state: &AppState,
    hello: DeviceHello,
    pin: Option<Vec<u8>>,
) -> Result<(), &'static str> {
    let pinned = pin.as_deref() == Some(hello.public_key.as_slice());
    let account = &state.account;
    if !hello.trust_entries.is_empty() {
        if let Err(error) = sync::advance(state, &hello.trust_entries).await {
            tracing::warn!(%error, "a device brought entries that do not go with this computer's list");
        }
        return match account.look(&hello.public_key, hello.trust_head.as_ref(), pinned) {
            Known::Yes | Known::Ahead | Known::NoList => Ok(()),
            Known::No => Err(DEVICE_NOT_APPROVED),
        };
    }
    if let Err(error) = sync::with_service(state, ASK_LIMIT).await {
        tracing::info!(%error, "could not ask Connect about a device");
    }
    match account.look(&hello.public_key, hello.trust_head.as_ref(), pinned) {
        Known::Yes | Known::NoList => Ok(()),
        // Also one that is known: it has seen an entry that the service did not show.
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

fn listed_keys(list: &TrustList) -> HashSet<Vec<u8>> {
    list.devices()
        .iter()
        .map(|device| device.record.agree_key.to_vec())
        .collect()
}

/// Whether this host key was ever in these entries. A key that was is never taken again.
fn was_host_key(entries: &[Vec<u8>], key: &[u8]) -> bool {
    entries.iter().any(|entry| {
        Entry::parse(entry).is_ok_and(
            |read| matches!(&read.entry.body, Body::Host(host) if host.host_key == key),
        )
    })
}

fn announce(state: &AppState) {
    // An error only means nobody is listening.
    let _ = state.install_events.send(InstallEvent::AccountChanged {});
    state.connect.publish_blocking();
}

/// Ends what devices that are not in the list any more still have open here.
fn drop_devices(state: &AppState, gone: Vec<DeviceId>) {
    state.connect.close_unlisted(&state.account);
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
        "account.status" | "account.sync" | "trust.entries" | "agents.hold_status"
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
        "account.host_offer" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| host_offer(state, p)).await?)
        }
        "account.attach" => rpc::result(attach(state, attach_params(raw)?).await?),
        "account.detach" => rpc::result(detach(state, rpc::params(raw)?).await?),
        "account.trust_new_list" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| trust_new_list(state, p)).await?)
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

/// A name as a list may have it (PROTOCOL.md §17.2).
fn record_name(name: &str) -> String {
    let mut short: String = name.chars().filter(|c| !c.is_control()).collect();
    while short.len() > 128 {
        short.pop();
    }
    if short.trim().is_empty() {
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
    let row = current.map(|current| current.row);
    let runs_elsewhere = list.as_ref().zip(row.as_ref()).is_some_and(|(list, row)| {
        list.host_of_server(&identity.server_id)
            .is_some_and(|host| host.record.computer_id != row.computer_id)
    });
    let belongs_to = match (last.account_id, &link) {
        (Some(account_id), _) => Some(AccountBelongsTo {
            account_id,
            list_id: last.list_id,
        }),
        (None, Some(link)) => Some(AccountBelongsTo {
            account_id: link.account.id.clone(),
            list_id: None,
        }),
        (None, None) => None,
    };
    let state_now = match &row {
        None => AccountState::None,
        Some(row) => match row.state {
            AccountRowState::Removed => AccountState::Removed,
            AccountRowState::Closed => AccountState::Closed,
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
        branch_seen_at: row.and_then(|row| row.branch_seen_at),
    })
}

fn host_offer(state: &AppState, p: AccountHostOfferParams) -> Outcome<AccountHostOffer> {
    let service = service_address(&p.service)?;
    let identity = state.store.server_identity()?;
    let home = &state.connect.home;
    let link = stored::load(home).map_err(file_problem)?;
    let list = state.account.current().and_then(|current| current.list);
    let entries = state.store.trust_entries()?;
    // The key of the link there is goes on, unless the list has let go of it.
    let linked = link
        .filter(|link| link.service_url == service)
        .filter(|link| {
            let key = &link.keys.public_key;
            !was_host_key(&entries, key)
                || list.as_ref().is_some_and(|list| {
                    let mut hosts = list.hosts().iter();
                    hosts.any(|host| host.record.host_key[..] == key[..])
                })
        });
    let keys = match linked {
        Some(link) => link.keys.clone(),
        None => stored::host_key(home, &service).map_err(file_problem)?,
    };
    let next = list.and_then(|list| list.next_epoch(&identity.server_id));
    Ok(AccountHostOffer {
        server_id: identity.server_id,
        host_key: base64url(&keys.public_key),
        epoch: next.unwrap_or(1).max(identity.epoch),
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
        if !same && last.accepted != Some(wanted) {
            return Err(refuse(
                "This computer was used with another account or list. Accept the new one first.",
            )
            .into());
        }
        if last.list_id.as_ref() == Some(&list_id)
            && let Some(head) = last.head.as_deref().and_then(hash_from_hex)
            && !list.knows(&head)
        {
            return Err(refuse("This computer has already seen a newer list than this one.").into());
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
            // Its key was let in once and is over: only a new one can be let in again.
            if was_host_key(&entries, &keys.public_key) {
                stored::forget_host_key(home, &service).map_err(file_problem)?;
            }
            return Err(refuse("The list does not have this computer.").into());
        };

        let ever = ever_keys(&entries);
        let gone = state.store.attach_account(&NewAccount {
            service: &service,
            account_id: &p.account_id,
            email: &p.email,
            computer_id: &p.computer_id,
            list_id: &list_id,
            head: &hex(&list.head()),
            epoch: host.epoch,
            entries: &entries,
            listed: &listed_keys(&list),
            ever: &ever,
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
            ever: Arc::new(ever),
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
    let readable = |id: &str| (1..=128).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_graphic());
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
        .ok_or_else(|| refuse("This computer is not linked to an account."))?;
    Ok(AccountLinkCredential {
        service: link.service_url.clone(),
        account_id: link.account.id.clone(),
        computer_id: link.computer.computer_id.clone(),
        credential: link.computer.credential.clone(),
    })
}

fn entries(state: &AppState, p: TrustEntriesParams) -> Outcome<TrustEntriesResult> {
    let entries = state.store.trust_entries()?;
    let first = p.after.map_or(0, |after| (after as usize).saturating_add(1));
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

fn hold_status(state: &AppState) -> Outcome<AgentsHoldStatus> {
    Ok(AgentsHoldStatus {
        holds: state.store.agent_holds()?,
    })
}

fn release_hold(state: &AppState, p: AgentsReleaseHoldParams) -> Outcome<AgentsHoldStatus> {
    match p.reason {
        HoldReason::SignedOut
        | HoldReason::Removed
        | HoldReason::Closed
        | HoldReason::Restored => {}
        HoldReason::Elsewhere => {
            return Err(refuse(
                "Another computer runs these agents now. Sign in here again to move them back.",
            )
            .into());
        }
        HoldReason::Export => {
            return Err(refuse("The agents go on by themselves when the file is written.").into());
        }
    }
    if state.engine.release_hold(p.reason)? {
        announce(state);
    }
    hold_status(state)
}
