//! The commands on this computer as a device of the account: keys of their own in
//! `cli-device.json`, which `zerohead sign-in` makes only to begin the list of an account from
//! before (`plan/61` §10).
//!
//! Every program of this user can read them, agents too, so they are for the time until another
//! device may approve. Then the server takes them out of the list ([`give_up`]).
//!
//! They go by one list only: the one they began. Connect shows a list, and it could show one that
//! has these keys in it and was begun by somebody else.

use std::fs::File;
use std::future::Future;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use futures_util::future::{BoxFuture, FutureExt};
use serde::{Deserialize, Serialize};
use zerohead_core::now_ms;
use zerohead_link::ConnectConfig;
use zerohead_link::account::{
    AccountError, AppKeys, CheckFor, add_trust_entries, approve, base64url, check_trust,
    from_base64url, hash_from_hex, hex, read_whole_trust,
};
use zerohead_store::AccountRowState;
use zerohead_trust::{Body, Entry, Hash, Refusal, Target, TrustList};

use super::{AppState, blocking, sync};
use crate::connect::stored::{service_url, write_private};

const FILE: &str = "cli-device.json";
/// Held by whoever uses the keys, so that a command and the server never do it at once.
const LOCK: &str = "cli-device.lock";
/// An entry that was sent without an answer is sent again this often.
const SEND_EVERY: Duration = Duration::from_secs(2);
/// At the end of an entry (PROTOCOL.md §17.2).
const SIGNATURE_BYTES: usize = 64;

/// A list and the entries it was made from.
pub type ShownList = (TrustList, Vec<Vec<u8>>);
pub type Result<T> = std::result::Result<T, CommandDeviceError>;

#[derive(Debug, thiserror::Error)]
pub enum CommandDeviceError {
    #[error("the file {FILE} {0}")]
    File(String),
    #[error(transparent)]
    Service(#[from] AccountError),
    #[error("Connect showed a list of devices that is not true: {0}")]
    NotTrue(#[from] Refusal),
    #[error("Connect showed the list of another account")]
    OtherAccount,
    #[error("this account was deleted")]
    Closed,
    #[error("the account has no list of devices")]
    NoList,
    #[error(
        "Connect shows another list of devices than the one this computer began. Someone may be between your devices. Nothing changed"
    )]
    OtherList,
    #[error(
        "Connect shows an older list of your devices than before. Nothing changed. Try again later"
    )]
    Older,
    #[error(
        "Connect says that the commands on this computer were removed. Approve new devices in the zerohead app on your phone or computer"
    )]
    Removed,
    #[error("the list of your devices changes all the time. Run the command again")]
    Moves,
    #[error(
        "Connect did not say whether the change went through. Wait a while and run the command again"
    )]
    Unknown,
    #[error("the keys of this computer's commands cannot be used")]
    Keys,
    #[error("zerohead here did not answer. Nothing changed")]
    Here,
}

fn file_error(error: impl std::fmt::Display) -> CommandDeviceError {
    CommandDeviceError::File(format!("cannot be used ({error})"))
}

/// The whole list as the service has it now, verified. `None` when the account has none.
pub async fn read_list(
    cfg: &ConnectConfig,
    bearer: &str,
    account_id: &str,
) -> Result<Option<ShownList>> {
    let Some((_, entries)) = read_whole_trust(cfg, bearer).await? else {
        return Ok(None);
    };
    let list = TrustList::verify(entries.iter().map(Vec::as_slice))?;
    if list.account_id() != account_id
        || list.service() != cfg.base_url.as_str().trim_end_matches('/')
    {
        return Err(CommandDeviceError::OtherAccount);
    }
    if list.closed().is_some() {
        return Err(CommandDeviceError::Closed);
    }
    Ok(Some((list, entries)))
}

/// Entries that were signed, until it is known what became of them. One that was signed can still
/// be published by whoever saw it, so the same bytes are sent again and nothing else is signed for
/// their place (PROTOCOL.md §17.3).
#[derive(Serialize, Deserialize)]
struct Signed {
    what: Change,
    /// base64url.
    entries: Vec<String>,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Change {
    Entries,
    /// The answer to this request.
    Approve(String),
}

#[derive(Serialize, Deserialize)]
pub struct CommandDevice {
    pub service: String,
    pub account_id: String,
    pub keys: AppKeys,
    /// The first entry of the list, once it is signed. Its hash is the only list these keys go by.
    #[serde(default)]
    start: Option<String>,
    /// The newest entry of that list seen so far. The service may not go back behind it.
    #[serde(default)]
    head: Option<String>,
    #[serde(default)]
    signed: Option<Signed>,
    #[serde(skip)]
    newest: Option<Newest>,
}

/// The list of the zerohead here and its newest entry, as they are when it is asked.
type Newest = Arc<dyn Fn() -> BoxFuture<'static, Result<Option<(Hash, Hash)>>> + Send + Sync>;

impl CommandDevice {
    pub fn new(service: String, account_id: String) -> Self {
        Self {
            service,
            account_id,
            keys: AppKeys::generate(),
            start: None,
            head: None,
            signed: None,
            newest: None,
        }
    }

    /// From now on nothing is signed for a list that does not have the newest entry of the
    /// zerohead here. The service may hold back one that a device brought here itself, and the next
    /// entry would take its place: a second version, and a true one.
    pub fn go_by<F, A>(&mut self, newest: F)
    where
        F: Fn() -> A + Send + Sync + 'static,
        A: Future<Output = Result<Option<(Hash, Hash)>>> + Send + 'static,
    {
        self.newest = Some(Arc::new(move || newest().boxed()));
    }

    async fn not_behind(&self, list: &TrustList) -> Result<()> {
        let Some(newest) = self.newest.clone() else {
            return Ok(());
        };
        match newest().await? {
            Some((id, head)) if id == list.id() && !list.knows(&head) => {
                Err(CommandDeviceError::Older)
            }
            _ => Ok(()),
        }
    }

    /// Waits until nobody else uses the keys. They are free again when the answer is dropped.
    pub fn lock(home: &Path) -> Result<File> {
        let file = lock_file(home)?;
        file.lock().map_err(file_error)?;
        Ok(file)
    }

    pub fn load(home: &Path) -> Result<Option<Self>> {
        let path = home.join(FILE);
        let bytes = match std::fs::read(&path) {
            Ok(bytes) => bytes,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
            Err(error) => return Err(file_error(error)),
        };
        // Others must not have been able to read it, or somebody else may be this device too.
        zerohead_runner::platform::private::make_private(&path).map_err(file_error)?;
        // Not the error of the reader, which could quote a key.
        let device = serde_json::from_slice(&bytes)
            .map_err(|_| CommandDeviceError::File("cannot be read".into()))?;
        Ok(Some(device))
    }

    pub fn save(&self, home: &Path) -> Result<()> {
        let json = serde_json::to_value(self).map_err(|_| CommandDeviceError::Keys)?;
        write_private(home, FILE, &json).map_err(file_error)
    }

    pub fn forget(home: &Path) -> Result<()> {
        match std::fs::remove_file(home.join(FILE)) {
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => Err(file_error(error)),
            _ => Ok(()),
        }
    }

    /// The first entry, kept from the moment it is signed.
    pub fn start(&self) -> Option<Vec<u8>> {
        self.start.as_deref().and_then(from_base64url)
    }

    pub fn set_start(&mut self, start: Option<&[u8]>) {
        self.start = start.map(base64url);
        self.head = None;
    }

    /// Whether this is the list these keys began. Nothing else about a list says that it is ours:
    /// anybody can put our public keys into one of his own.
    pub fn began(&self, list: &TrustList) -> bool {
        self.start()
            .and_then(|start| Some(Entry::parse(&start).ok()?.hash))
            .is_some_and(|hash| hash == list.id())
    }

    /// Whether it may approve others in this list. `None` when it is not in it.
    pub fn right_in(&self, list: &TrustList) -> Option<bool> {
        if !self.began(list) {
            return None;
        }
        Some(list.device(&self.keys.id()?)?.may_approve)
    }

    /// The account's list as the service has it now: verified, begun by these keys, and not older
    /// than what they saw before.
    pub async fn list(&mut self, home: &Path, cfg: &ConnectConfig) -> Result<ShownList> {
        let shown = read_list(cfg, self.keys.credential(), &self.account_id)
            .await?
            .ok_or(CommandDeviceError::NoList)?;
        self.accept(home, &shown.0).await?;
        Ok(shown)
    }

    /// Whether entries that are true say that these keys are in the list no more. That the service
    /// took such an entry is only its word.
    pub async fn is_out(&mut self, home: &Path, cfg: &ConnectConfig) -> Result<bool> {
        let (list, _) = self.list(home, cfg).await?;
        Ok(self.right_in(&list).is_none())
    }

    async fn accept(&mut self, home: &Path, list: &TrustList) -> Result<()> {
        if !self.began(list) {
            return Err(CommandDeviceError::OtherList);
        }
        let known = self.head.as_deref().and_then(hash_from_hex);
        if known.is_some_and(|head| !list.knows(&head)) {
            return Err(CommandDeviceError::Older);
        }
        self.not_behind(list).await?;
        let head = hex(&list.head());
        if self.head.as_ref() != Some(&head) {
            self.head = Some(head);
            self.save(home)?;
        }
        Ok(())
    }

    /// Finds out what became of entries that were sent without an answer.
    pub async fn settle(&mut self, home: &Path, cfg: &ConnectConfig) -> Result<()> {
        let Some(signed) = &self.signed else {
            return Ok(());
        };
        let what = signed.what.clone();
        let entries: Vec<Vec<u8>> = signed
            .entries
            .iter()
            .map(|entry| from_base64url(entry))
            .collect::<Option<_>>()
            .ok_or(CommandDeviceError::Keys)?;
        let first = Entry::parse(entries.first().ok_or(CommandDeviceError::Keys)?)?;
        let list = match self.list(home, cfg).await {
            // Such an entry may have done that, but the service alone does not end these keys.
            Err(CommandDeviceError::Service(AccountError::DeviceRemoved)) => {
                return Err(CommandDeviceError::Removed);
            }
            read => read?.0,
        };
        // Theirs or another entry has the place, so nothing can come of it any more.
        if !list.knows(&first.hash) && list.len() <= first.entry.number as usize {
            match send(cfg, self.keys.credential(), &what, &entries).await? {
                Ok(()) => self.has_seen(&entries),
                // Only a newer verified list can show that the place was taken.
                Err(error) if error.code() == Some("list_moved") => {
                    return Err(CommandDeviceError::Moves);
                }
                Err(_) => {}
            }
        }
        self.signed = None;
        self.save(home)
    }

    /// The service took them, so from now on it has to show them. Otherwise something else would be
    /// signed for their place.
    fn has_seen(&mut self, entries: &[Vec<u8>]) {
        let last = entries.last().and_then(|entry| Entry::parse(entry).ok());
        if let Some(last) = last {
            self.head = Some(hex(&last.hash));
        }
    }

    /// Whether signed entries may still be on their way.
    pub fn is_settled(&self) -> bool {
        self.signed.is_none()
    }

    /// Signs what comes next in `list` and publishes it: first it goes into a copy of the list,
    /// then the service is asked about it without the signatures, and only then it is saved and
    /// sent. `false` when the list moved meanwhile, and nothing came of it.
    pub async fn publish(
        &mut self,
        home: &Path,
        cfg: &ConnectConfig,
        what: Change,
        list: &TrustList,
        bodies: Vec<Body>,
    ) -> Result<bool> {
        // Even a caller that skipped settle cannot overwrite an outstanding change or
        // sign against the list it had before a successful retry.
        if !self.is_settled() {
            return Err(CommandDeviceError::Unknown);
        }
        self.accept(home, list).await?;
        let id = self.keys.id().ok_or(CommandDeviceError::Keys)?;
        let shown = list;
        let mut list = list.clone();
        let mut entries = Vec::new();
        for body in bodies {
            let entry = list.next(id, now_ms() as u64, body);
            let entry = self.keys.sign(&entry).ok_or(CommandDeviceError::Keys)?;
            list.add(&entry)?;
            entries.push(entry);
        }
        let payloads: Vec<Vec<u8>> = entries
            .iter()
            .map(|entry| entry[..entry.len() - SIGNATURE_BYTES].to_vec())
            .collect();
        let check = match &what {
            Change::Entries => CheckFor::Entries,
            Change::Approve(id) => CheckFor::Approve(id),
        };
        match check_trust(cfg, self.keys.credential(), check, &payloads).await {
            Ok(()) => {}
            Err(error) if error.code() == Some("list_moved") => return Ok(false),
            Err(error) => return Err(error.into()),
        }
        // Something may have come here while the service took its time.
        self.not_behind(shown).await?;
        self.signed = Some(Signed {
            what: what.clone(),
            entries: entries.iter().map(|entry| base64url(entry)).collect(),
        });
        self.save(home)?;
        let published = send(cfg, self.keys.credential(), &what, &entries).await?;
        if matches!(&published, Err(error) if error.code() == Some("list_moved")) {
            let (newer, _) = self.list(home, cfg).await?;
            if newer.len() <= shown.len() {
                return Err(CommandDeviceError::Moves);
            }
            self.signed = None;
            self.save(home)?;
            return Ok(newer.knows(&list.head()));
        }
        self.signed = None;
        if published.is_ok() {
            self.has_seen(&entries);
        }
        self.save(home)?;
        match published {
            Ok(()) => Ok(true),
            Err(error) => Err(error.into()),
        }
    }

    /// Takes these keys out of the list and, before them, a computer. Tries again when an entry
    /// came in between. `false` when they have to stay, because nobody else may approve.
    pub async fn leave(
        &mut self,
        home: &Path,
        cfg: &ConnectConfig,
        computer: Option<(&str, bool)>,
    ) -> Result<bool> {
        let id = self.keys.id().ok_or(CommandDeviceError::Keys)?;
        self.settle(home, cfg).await?;
        for _ in 0..3 {
            let (list, _) = self.list(home, cfg).await?;
            let mut bodies = Vec::new();
            if let Some((computer_id, stop_agents)) = computer
                && list.host(computer_id).is_some()
            {
                bodies.push(Body::Remove(Target::Host {
                    computer_id: computer_id.to_owned(),
                    stop_agents,
                }));
            }
            let right = self.right_in(&list);
            // The last one that may approve has to stay in the list.
            let last = list.trusted() == 1 && right == Some(true);
            if !last && right.is_some() {
                bodies.push(Body::Remove(Target::Device(id)));
            }
            if bodies.is_empty()
                || self
                    .publish(home, cfg, Change::Entries, &list, bodies)
                    .await?
            {
                return Ok(!last);
            }
        }
        Err(CommandDeviceError::Moves)
    }
}

/// Sends signed entries until the service says what became of them. An error outside means that
/// nobody knows, so they have to be sent again.
async fn send(
    cfg: &ConnectConfig,
    credential: &str,
    what: &Change,
    entries: &[Vec<u8>],
) -> Result<std::result::Result<(), AccountError>> {
    for _ in 0..3 {
        let sent = match what {
            Change::Entries => add_trust_entries(cfg, credential, entries).await.map(drop),
            Change::Approve(id) => approve(cfg, credential, id, entries).await.map(drop),
        };
        match sent {
            Err(AccountError::Unreachable | AccountError::InvalidAnswer) => {
                tokio::time::sleep(SEND_EVERY).await;
            }
            Err(AccountError::DeviceRemoved) => return Err(CommandDeviceError::Removed),
            Err(AccountError::Unauthenticated) => return Err(AccountError::Unauthenticated.into()),
            Err(error) if !error.definite() => return Err(CommandDeviceError::Unknown),
            known => return Ok(known),
        }
    }
    Err(CommandDeviceError::Unknown)
}

fn lock_file(home: &Path) -> Result<File> {
    File::options()
        .create(true)
        .truncate(false)
        .write(true)
        .open(home.join(LOCK))
        .map_err(file_error)
}

/// Whether the commands on this computer may approve devices in this list.
pub(super) fn may_approve(home: &Path, list: &TrustList) -> bool {
    CommandDevice::load(home)
        .ok()
        .flatten()
        .is_some_and(|device| device.right_in(list) == Some(true))
}

/// Asks for a look at whether the keys may go, when there are any.
pub(super) fn wake(state: &AppState) {
    if state.connect.home.join(FILE).exists() {
        state.account.look_at_service();
    }
}

/// Takes the commands' keys out of the list as soon as another device may approve, and deletes
/// them once the list of this server says that they are gone. `true` when there is something left
/// to do later.
pub(super) async fn give_up(state: &AppState) -> bool {
    match try_give_up(state).await {
        Ok(later) => later,
        Err(error) => {
            tracing::info!(%error, "the commands on this computer still are a trusted device");
            true
        }
    }
}

async fn try_give_up(state: &AppState) -> Result<bool> {
    let home = state.connect.home.clone();
    // While a person has to choose between two versions, nothing is added to either.
    let Some(current) = (state.account.current()).filter(|current| current.other.is_none()) else {
        return Ok(false);
    };
    let Some(list) = current.list else {
        return Ok(false);
    };
    // A command that uses them now is done soon.
    let taken = blocking(state, move |_| {
        if !home.join(FILE).exists() {
            return Ok(None);
        }
        let read = || -> Result<_> {
            let lock = lock_file(&home)?;
            if lock.try_lock().is_err() {
                return Ok(None);
            }
            Ok(CommandDevice::load(&home)?.map(|device| (lock, device)))
        };
        Ok(Some(read()))
    })
    .await
    .map_err(|_| CommandDeviceError::Keys)?;
    let Some(taken) = taken else {
        return Ok(false);
    };
    let Some((_lock, mut device)) = taken? else {
        return Ok(true);
    };
    if !device.began(&list) {
        return Ok(false);
    }
    let home = &state.connect.home;
    let own = device.keys.id().ok_or(CommandDeviceError::Keys)?;
    if list.device(&own).is_none() {
        // A verified entry took them out, and nothing less than that does.
        CommandDevice::forget(home)?;
        return Ok(false);
    }
    let others = list.devices().iter();
    if !others
        .filter(|device| device.record.id() != own)
        .any(|device| device.may_approve)
    {
        return Ok(false);
    }
    let cfg = service_url(&device.service)
        .ok()
        .and_then(|url| ConnectConfig::new(url).ok())
        .ok_or(CommandDeviceError::Keys)?;
    let account = state.account.clone();
    device.go_by(move || std::future::ready(Ok(account.newest())));
    if !device.leave(home, &cfg, None).await? {
        return Ok(false);
    }
    tracing::info!("the commands on this computer gave up their place in the account");
    // The keys go when that entry is here too, and not because the service said yes.
    let gone = if current.row.state == AccountRowState::Attached {
        if let Err(error) = sync::with_service(state, super::CALL_LIMIT).await {
            tracing::info!(%error, "the entry about it is not here yet");
        }
        let list = state.account.current().and_then(|current| current.list);
        list.is_some_and(|list| list.device(&own).is_none())
    } else {
        // The list here does not move any more.
        device.is_out(home, &cfg).await?
    };
    if gone {
        CommandDevice::forget(home)?;
    }
    Ok(!gone)
}
