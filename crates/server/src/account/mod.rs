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
pub mod commands;
mod sync;
mod versions;

use std::collections::{HashMap, HashSet};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde_json::Value;
use tokio::sync::{Notify, watch};
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountBelongsTo, AccountBranch, AccountBranchDevice,
    AccountChooseBranchParams, AccountDetachParams, AccountHostOffer, AccountHostOfferParams,
    AccountLinkCredential, AccountLinkProblem, AccountOldDevice, AccountState, AccountStatus,
    AccountTrustNewListParams, AccountWithdrawOfferParams, AgentsHoldStatus,
    AgentsReleaseHoldParams, DeviceId, HoldReason, InstallEvent, RpcError, TrustEntriesParams,
    TrustEntriesResult, TrustFollowParams, TrustFollowResult, now_ms,
};
use zerohead_link::account::{
    AccountError, base64url, from_base64url, hash_from_hex, hex, plain_name, vouch_for_app,
};
use zerohead_link::{
    AccountInfo, ComputerKeys, ComputerLink, ConnectConfig, DEVICE_NOT_APPROVED, DeviceHello,
    TRUST_BEHIND,
};
use zerohead_store::{AccountRow, AccountRowState, NewAccount, Store};
use zerohead_trust::{Body, Entry, Hash, Refusal, TrustList};

use crate::AppState;
use crate::connect::stored::{self, StoredLink};
use crate::rpc::{self, Outcome};

use sync::SyncError;
pub(crate) use sync::{FIRST_LOOK_LIMIT, keep_in_step};

/// How long a method waits for the service.
const CALL_LIMIT: Duration = Duration::from_secs(20);
/// How long a device that is not known yet waits for it (PROTOCOL.md §17.6).
const ASK_LIMIT: Duration = Duration::from_secs(3);
/// A longer list is not taken. No account comes near it.
const MAX_LIST_BYTES: usize = 4 * 1024 * 1024;
const ENTRIES_AT_ONCE: usize = 200;

const AT_THE_COMPUTER: &str =
    "Only the zerohead app or the zerohead command on the computer itself can do this.";
/// Why the ways to link a computer or a device from before lists are over here.
const APPROVE_INSTEAD: &str = "This computer belongs to an account now. Sign in on the new device and approve it on one that is in the account.";
const SIGN_IN_INSTEAD: &str = "This computer was in an account with trusted devices, so one of them has to let it in again. Sign in to your account in the zerohead app on this computer.";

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

/// The account as it counts now.
#[derive(Default)]
struct Lists {
    current: Option<Current>,
    /// What a verified entry already took away, from the moment it is known until it is stored.
    /// When it cannot be stored (a full disk), nobody it took out comes in meanwhile.
    stricter: Option<Current>,
    /// This server had a list. From then on a valid pass alone never opens anything, with an
    /// account or without one (PROTOCOL.md §17.6).
    had: bool,
}

impl Lists {
    fn takes(&self, device_id: &str, key: &[u8]) -> bool {
        match &self.current {
            Some(current) => [Some(current), self.stricter.as_ref()]
                .into_iter()
                .flatten()
                .all(|lists| lists.takes(device_id, key)),
            None => !self.had,
        }
    }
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
    lists: Mutex<Lists>,
    /// Asks for a look at the service.
    ask: Notify,
    /// Whether the list was read once since this server started.
    looked: watch::Sender<bool>,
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
            lists: Mutex::default(),
            ask: Notify::new(),
            looked: watch::channel(false).0,
            end_told: AtomicBool::new(false),
            access: access::AccessToken::new(),
        };
        account.lock().had = store.account_last()?.had.is_some();
        if let Some(row) = store.account()? {
            let entries = store.trust_entries()?;
            let list = TrustList::verify(entries.iter().map(Vec::as_slice))
                .ok()
                .filter(|list| hex(&list.id()) == row.list_id);
            let mut branch = store.trust_branch()?;
            if let Some(list) = &list
                && versions::of_this_list(list, &branch).is_err()
            {
                // Stored before `versions.rs` refused it. The list here is as true as it was.
                tracing::warn!(
                    "another list was stored as a version of this account's; it is dropped"
                );
                store.keep_branch(0, &[])?;
                branch.clear();
            }
            let other = if branch.is_empty() {
                None
            } else {
                versions::version(&entries, &branch).ok()
            };
            let broken = list.is_none() || (other.is_none() && !branch.is_empty());
            // Then there is nothing to choose either. Signing in again gets the list anew.
            let other = other.filter(|_| !broken);
            if broken {
                tracing::error!(
                    "the stored list of devices does not verify; nobody can connect from afar until this computer is signed in again"
                );
            }
            account.set(Current {
                row,
                list: list.filter(|_| !broken).map(Arc::new),
                other: other.map(Arc::new),
                before: Arc::new(store.devices_from_before()?),
            });
        }
        Ok(account)
    }

    fn current(&self) -> Option<Current> {
        self.lock().current.clone()
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Lists> {
        self.lists
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// What is stored now.
    fn set(&self, current: Current) {
        *self.lock() = Lists {
            current: Some(current),
            stricter: None,
            had: true,
        };
    }

    /// No account any more. Whoever had a list keeps that, and nobody comes in.
    fn clear(&self) {
        let mut lists = self.lock();
        *lists = Lists {
            had: lists.had,
            ..Lists::default()
        };
    }

    /// The list here and its newest entry.
    fn newest(&self) -> Option<(Hash, Hash)> {
        let lists = self.lock();
        let list = lists.current.as_ref()?.list.as_ref()?;
        Some((list.id(), list.head()))
    }

    /// Before `next` is stored: what it takes away is gone already.
    fn tighten(&self, next: &Current) {
        self.lock().stricter = Some(next.clone());
    }

    pub(crate) fn has_list(&self) -> bool {
        self.lock().current.is_some()
    }

    /// Whether this server ever had a list.
    pub(crate) fn had_list(&self) -> bool {
        self.lock().had
    }

    /// Why this computer cannot be linked, or show a code, the way it was before lists.
    pub(crate) fn instead_of_linking(&self) -> Option<&'static str> {
        let lists = self.lock();
        match (&lists.current, lists.had) {
            (Some(_), _) => Some(APPROVE_INSTEAD),
            (None, true) => Some(SIGN_IN_INSTEAD),
            (None, false) => None,
        }
    }

    /// Asks for a look at the service soon.
    pub(crate) fn look_at_service(&self) {
        self.ask.notify_one();
    }

    /// Why this link file is not the one that belongs to what the database says. A link from before
    /// lists counts only where there never was one, and a link with a list only while the database
    /// has that list.
    fn unfit(&self, link: &StoredLink) -> Option<&'static str> {
        let lists = self.lock();
        match (&lists.current, &link.list_id) {
            (Some(current), Some(list_id))
                if is_of(link, &current.row) && *list_id == current.row.list_id =>
            {
                None
            }
            (Some(_), _) => {
                Some("the link file is not the one of this computer's account; sign in again")
            }
            (None, None) if !lists.had => None,
            (None, None) => Some(
                "this computer was in an account with trusted devices, so a link without one does not count; sign in again",
            ),
            (None, Some(_)) => Some(
                "the link file belongs to a list of devices that the data here does not have; sign in again",
            ),
        }
    }

    /// Why the link may not run although there is a link file.
    pub(crate) fn blocks(&self, link: &StoredLink) -> Option<&'static str> {
        if let Some(why) = self.unfit(link) {
            return Some(why);
        }
        match self.lock().current.as_ref()?.row.state {
            AccountRowState::Attached => None,
            AccountRowState::Removed => Some("this computer was removed from the account"),
            AccountRowState::Closed => Some("the account was deleted"),
        }
    }

    /// The name of the device in the list that has this key.
    pub(crate) fn listed(&self, key: &[u8]) -> Option<String> {
        let lists = self.lock();
        let list = lists.current.as_ref()?.list.as_ref()?;
        Some(list.device_by_agree_key(key)?.record.name.clone())
    }

    /// Whether an open session of this device may go on.
    pub(crate) fn takes(&self, device_id: &str, key: &[u8]) -> bool {
        self.lock().takes(device_id, key)
    }

    /// Waits for the first look at the list since the start, for at most `limit`: this computer
    /// may have been off when it was taken out of the account.
    pub(crate) async fn first_look(&self, limit: Duration) {
        let mut looked = self.looked.subscribe();
        let _ = tokio::time::timeout(limit, looked.wait_for(|looked| *looked)).await;
    }

    /// Lets go of the devices from before that the database has no more: another program turned
    /// them away. Only takes away, because what was read may be older than what is here.
    pub(crate) fn keep_before(&self, stored: &HashMap<String, Vec<u8>>) {
        if let Some(current) = self.lock().current.as_mut()
            && current
                .before
                .iter()
                .any(|(id, key)| stored.get(id) != Some(key))
        {
            Arc::make_mut(&mut current.before).retain(|id, key| stored.get(id) == Some(key));
        }
    }

    /// A device from before the list was turned away here. It does not come back.
    pub(crate) fn forget_before(&self, device_id: &str) {
        if let Some(current) = self.lock().current.as_mut()
            && current.before.contains_key(device_id)
        {
            Arc::make_mut(&mut current.before).remove(device_id);
        }
    }

    fn look(&self, hello: &DeviceHello) -> Known {
        let lists = self.lock();
        let takes = lists.takes(&hello.device_id, &hello.public_key);
        let Some(current) = &lists.current else {
            return if takes { Known::NoList } else { Known::No };
        };
        if !takes {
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
            // Nothing can be learned without an account, or about one that is over.
            Known::No => self
                .lock()
                .current
                .as_ref()
                .is_none_or(|c| c.list.is_none() || c.row.state != AccountRowState::Attached)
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

/// Runs a change to its end, also when whoever asked for it is gone or out of patience: half a
/// change could leave runs going that a stored hold ends, or a computer between two accounts.
async fn whole<T: Send + 'static>(
    change: impl Future<Output = Outcome<T>> + Send + 'static,
) -> Outcome<T> {
    tokio::spawn(change)
        .await
        .map_err(|_| RpcError::internal("internal error"))?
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
                | "account.withdraw_offer"
                | "account.attach"
                | "account.detach"
                | "account.trust_new_list"
                | "account.choose_branch"
                | "account.link_credential"
                | "agents.release_hold"
        )
}

/// `account.*`, `trust.entries` and the hold of the agents. `local` is a session that signed in
/// with the access file, and `remote` one that came through the relay, which never is one. The
/// caller has checked that the device still exists.
pub(crate) async fn dispatch(
    state: &AppState,
    method: &str,
    raw: Value,
    local: bool,
    remote: bool,
) -> Outcome<Value> {
    if !(local && !remote) && !from_anywhere(method) {
        return Err(RpcError::conflict(AT_THE_COMPUTER).into());
    }
    match method {
        "account.status" => {
            let Empty {} = rpc::params(raw)?;
            rpc::result(blocking(state, status).await?)
        }
        "account.host_offer" => rpc::result(offer_host(state, rpc::params(raw)?).await?),
        "account.withdraw_offer" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| withdraw_offer(state, p)).await?)
        }
        "account.attach" => {
            let (state, p) = (state.clone(), attach_params(raw)?);
            rpc::result(whole(async move { attach(&state, p).await }).await?)
        }
        "account.detach" => {
            let (state, p) = (state.clone(), rpc::params(raw)?);
            rpc::result(whole(async move { detach(&state, p).await }).await?)
        }
        "account.trust_new_list" => {
            let p = rpc::params(raw)?;
            rpc::result(blocking(state, move |state| trust_new_list(state, p)).await?)
        }
        "account.choose_branch" => {
            let AccountChooseBranchParams { head } = rpc::params(raw)?;
            let chosen = state.clone();
            whole(async move { sync::choose(&chosen, head).await }).await?;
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
            commands::wake(state);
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
    let current = state.account.current();
    // Without a file that can be used there is no link to show.
    let file = stored::load(&state.connect.home);
    let link =
        (file.as_ref().ok().cloned().flatten()).filter(|link| state.account.unfit(link).is_none());
    let link_problem = match current.as_ref().map(|current| current.row.state) {
        Some(AccountRowState::Attached) => link.is_none().then_some(AccountLinkProblem::Missing),
        Some(_) => None,
        None if state.account.had_list() && !matches!(file, Ok(None)) => {
            Some(AccountLinkProblem::LeftOver)
        }
        // As after a stop while this computer took its first list.
        None if link.is_none() && matches!(file, Ok(Some(_))) => Some(AccountLinkProblem::LeftOver),
        None => None,
    };
    let list = current.as_ref().and_then(|current| current.list.clone());
    let other = current.as_ref().and_then(|current| current.other.clone());
    let branches = match (&current, &list, &other) {
        (Some(current), Some(list), Some(other)) => [list, other]
            .map(|list| branch(list, &current.row, &identity.server_id))
            .into(),
        _ => Vec::new(),
    };
    let devices_from_before = match &current {
        // Every one that comes in, whatever ID this computer had when it knew them. They are let in
        // without a number, so this is the only place where a person sees them.
        Some(current) if !current.before.is_empty() => state
            .store
            .names_from_before()?
            .into_iter()
            .filter(|(id, _)| current.before.contains_key(id))
            .map(|(id, name)| AccountOldDevice {
                connect_device_id: id,
                name: plain_name(&name),
            })
            .collect(),
        _ => Vec::new(),
    };
    let commands_may_approve = list
        .as_ref()
        .is_some_and(|list| commands::may_approve(&state.connect.home, list));
    let row = current.map(|current| current.row);
    let runs_elsewhere = list.as_ref().zip(row.as_ref()).is_some_and(|(list, row)| {
        list.host_of_server(&identity.server_id)
            .is_some_and(|host| host.record.computer_id != row.computer_id)
    });
    let belongs_to = match (last.had, &link) {
        (Some((account_id, list_id)), _) => Some(AccountBelongsTo {
            account_id,
            list_id: Some(list_id),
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
        devices_from_before,
        commands_may_approve,
        link_problem,
    })
}

fn branch(list: &TrustList, row: &AccountRow, server_id: &str) -> AccountBranch {
    let removed = (list.host(&row.computer_id).is_none())
        .then(|| list.removed_host(&row.computer_id))
        .flatten();
    let runs_elsewhere = list
        .host_of_server(server_id)
        .is_some_and(|host| host.record.computer_id != row.computer_id);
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
        account_closed: list.closed().is_some(),
        computer_removed: removed.is_some(),
        runs_elsewhere,
        stops_agents: runs_elsewhere
            || list.closed() == Some(true)
            || (list.closed().is_none() && removed == Some(true)),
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
    if app.is_some() && p.anew == Some(true) {
        // The service knows this computer only in the account before.
        return Err(RpcError::invalid("app and anew do not go together").into());
    }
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
    if p.anew == Some(true) {
        // Beside the link of the account before, which stays as it is. A list that does not know
        // this server takes any epoch, so it needs none after the one in that account.
        let keys = stored::host_key(home, &service).map_err(file_problem)?;
        return Ok(new_host(
            &keys,
            identity.server_id,
            lowest_epoch(&state.store)?,
        ));
    }
    let link = stored::load(home)
        .map_err(file_problem)?
        .filter(|link| link.service_url == service && !restored)
        .filter(|link| state.account.unfit(link).is_none());
    let current = state.account.current();
    let list = current.as_ref().and_then(|current| current.list.clone());
    // The offer is for another list when the account was deleted, when the service has another one
    // for it, and when the person here accepted another one.
    let accepted = state.store.account_last()?.accepted;
    let list_counts = current.is_none_or(|current| {
        let row = current.row;
        row.state == AccountRowState::Attached
            && row.other_list.is_none()
            && accepted.is_none_or(|accepted| accepted == (row.account_id, row.list_id))
    });
    if let Some(link) = &link
        && list_counts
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
    // The key of a link from before goes on, unless it was offered and not approved here. Every
    // other key of a link was in a list, and none comes back.
    let mut keys = None;
    if let Some(link) = link.filter(|link| link.list_id.is_none())
        && !stored::is_withdrawn(home, &link.keys.public_key).map_err(file_problem)?
    {
        keys = Some(link.keys);
    }
    let keys = match keys {
        Some(keys) => keys,
        None => stored::host_key(home, &service).map_err(file_problem)?,
    };
    let next = list.and_then(|list| list.next_epoch(&identity.server_id));
    let epoch = next.unwrap_or(1).max(lowest_epoch(&state.store)?);
    Ok(new_host(&keys, identity.server_id, epoch))
}

/// The offer of a server that has no place in the list yet.
fn new_host(keys: &ComputerKeys, server_id: String, epoch: u32) -> AccountHostOffer {
    AccountHostOffer {
        server_id,
        computer_id: None,
        host_key: base64url(&keys.public_key),
        epoch,
        name: record_name(&zerohead_runner::platform::computer_name()),
        platform: std::env::consts::OS.to_owned(),
    }
}

fn withdraw_offer(state: &AppState, p: AccountWithdrawOfferParams) -> Outcome<Empty> {
    let service = service_address(&p.service)?;
    let ask = AccountHostOfferParams {
        service: service.clone(),
        app: None,
        anew: p.anew,
    };
    let offer = host_offer(state, ask)?;
    if offer.computer_id.is_some() {
        return Err(refuse("This computer is in the account already.").into());
    }
    let key = from_base64url(&offer.host_key).unwrap_or_default();
    stored::withdraw(&state.connect.home, &service, &key).map_err(file_problem)?;
    Ok(Empty {})
}

fn refuse(message: &str) -> RpcError {
    RpcError::conflict(message)
}

/// What `account.attach` found to be true, before it changes anything.
struct Joining {
    service: String,
    list: TrustList,
    entries: Vec<Vec<u8>>,
    keys: ComputerKeys,
    epoch: u32,
    /// The link from before lists that this computer had with the same account.
    linked_as: Option<String>,
    /// The version that a person here chose is in this list, so that choice still holds.
    keeps_choice: bool,
}

fn check_attach(state: &AppState, p: &AccountAttachParams) -> Outcome<Joining> {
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
    let link = stored::load(home)
        .map_err(file_problem)?
        .filter(|link| state.account.unfit(link).is_none());
    let last = state.store.account_last()?;
    let wanted = (p.account_id.clone(), hex(&list.id()));
    let same = match (&last.had, &link) {
        (Some(had), _) => *had == wanted,
        (None, Some(link)) => link.account.id == p.account_id && link.service_url == service,
        (None, None) => true,
    };
    let accepted = last.accepted.as_ref() == Some(&wanted);
    let from_another = last.had.as_ref().is_some_and(|had| *had != wanted);
    if !same && !accepted {
        return Err(refuse(
            "This computer was used with another account or list. Accept the new one first.",
        )
        .into());
    }
    let keeps_choice = last.had.as_ref() == Some(&wanted)
        && (last.chosen_head.as_deref())
            .and_then(hash_from_hex)
            .is_some_and(|chosen| list.knows(&chosen));
    if last.had == Some(wanted)
        && let Some(head) = last.head.as_deref().and_then(hash_from_hex)
        && !list.knows(&head)
        && !accepted
    {
        return Err(refuse("This computer has already seen a newer list than this one.").into());
    }

    let identity = state.store.server_identity()?;
    let own = link
        .as_ref()
        .filter(|link| link.computer.computer_id == p.computer_id && link.service_url == service);
    let keys = match own {
        Some(link) => link.keys.clone(),
        None => stored::host_key(home, &service).map_err(file_problem)?,
    };
    // Somebody at this computer said no to it, so no list makes it right.
    if stored::is_withdrawn(home, &keys.public_key).map_err(file_problem)? {
        return Err(refuse("This computer was not approved with a number that matched.").into());
    }
    let host = list.host(&p.computer_id).filter(|host| {
        host.record.server_id == identity.server_id
            && host.record.host_key[..] == keys.public_key[..]
    });
    let Some(host) = host else {
        return Err(refuse("The list does not have this computer.").into());
    };
    let epoch = host.record.epoch;
    // An older record of this data must not take back the number a newer one gave it. Each list
    // counts for itself, so the number of another account's list says nothing about this one.
    // Data from a saved file may still run where it was saved, whatever list it comes into.
    if epoch < identity.epoch && (!from_another || is_restored(&state.store)?) {
        return Err(refuse("The list has an older record of this computer. Try again.").into());
    }
    let mut linked_as = link
        .filter(|link| link.list_id.is_none())
        .filter(|link| link.account.id == p.account_id && link.service_url == service)
        .map(|link| link.computer.computer_id.clone());
    if linked_as.is_none() && last.had.is_none() {
        linked_as = stored::in_place_of(home, &hex(&list.id())).map_err(file_problem)?;
    }
    Ok(Joining {
        service,
        list,
        entries,
        keys,
        epoch,
        linked_as,
        keeps_choice,
    })
}

async fn attach(state: &AppState, p: AccountAttachParams) -> Outcome<AccountStatus> {
    let _gate = state.account.gate.lock().await;
    let (p, joining) = blocking(state, move |state| {
        check_attach(state, &p).map(|joining| (p, joining))
    })
    .await?;
    // Nobody is let in by one rule while the other one is on its way.
    let stopped = state.connect.stop_link().await;
    let (gone, before) = blocking(state, move |state| {
        let home = &state.connect.home;
        let link = stored::load(home).map_err(file_problem)?;
        let list_id = hex(&joining.list.id());
        // The file first. With a list that the database does not have it is refused, so whatever
        // happens from here on lets nobody in, and signing in again helps.
        let next = StoredLink {
            service_url: joining.service.clone(),
            computer: ComputerLink {
                computer_id: p.computer_id.clone(),
                user_id: p.account_id.clone(),
                credential: p.credential.clone(),
            },
            keys: joining.keys,
            account: AccountInfo {
                id: p.account_id.clone(),
                email: p.email.clone(),
                name: String::new(),
            },
            linked_at: now_ms(),
            list_id: Some(list_id.clone()),
        };
        stored::save_in_place_of(home, &next, joining.linked_as.as_deref())
            .map_err(|error| file_problem(error.to_string()))?;
        let listed = joining.list.devices().iter();
        let listed = listed.map(|device| device.record.agree_key.to_vec());
        let attached = state.store.attach_account(&NewAccount {
            service: &joining.service,
            account_id: &p.account_id,
            email: &p.email,
            computer_id: &p.computer_id,
            list_id: &list_id,
            head: &hex(&joining.list.head()),
            epoch: joining.epoch,
            entries: &joining.entries,
            linked_as: joining.linked_as.as_deref(),
            listed: &listed.collect(),
            ever: &ever_keys(&joining.entries),
            keeps_choice: joining.keeps_choice,
        });
        let gone = match attached {
            Ok(gone) => gone,
            Err(error) => {
                if let Err(error) = stored::put_back(home, link.as_ref(), &next) {
                    tracing::error!(%error, "could not put the link file back");
                }
                return Err(error.into());
            }
        };
        // The database has it all now.
        if joining.linked_as.is_some()
            && let Err(error) = stored::save(home, &next)
        {
            tracing::warn!(%error, "the link file still names the link from before");
        }
        let row = state
            .store
            .account()?
            .ok_or_else(|| RpcError::internal("internal error"))?;
        state.account.set(Current {
            row,
            list: Some(Arc::new(joining.list)),
            other: None,
            before: Arc::new(state.store.devices_from_before()?),
        });
        Ok((
            gone,
            link.filter(|link| link.computer.computer_id != p.computer_id),
        ))
    })
    .await?;
    drop(stopped);
    drop_devices(state, gone);
    if let Some(before) = before {
        // It has no place in the list, so its registration is of no use to anyone.
        tokio::spawn(unlink(before));
    }
    state.engine.look_again();
    state.account.look_at_service();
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
    // The connection first, and to its end: no session may be judged without the list.
    let stopped = state.connect.stop_link().await;
    let (gone, before) = blocking(state, move |state| {
        let home = &state.connect.home;
        let link = stored::load(home).ok().flatten();
        // Without a list ever, the file alone opens this computer. It is signed out when that is
        // gone, and not before.
        if !state.account.had_list() {
            stored::clear(home).map_err(|error| file_problem(error.to_string()))?;
        }
        let gone = state.store.detach_account(p.stop_agents)?;
        state.account.clear();
        if let Err(error) = stored::clear(home) {
            // It opens nothing: its list is one that the database does not have any more.
            // `link_problem` says that it is there.
            tracing::error!(%error, "could not delete the file with this computer's sign-in");
        }
        Ok((gone, link))
    })
    .await?;
    drop(stopped);
    // Whatever holds the agents now, ended runs or not, is in the database.
    state.engine.stop_held_runs().await;
    state.engine.look_again();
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
        .filter(|link| state.account.unfit(link).is_none())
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
