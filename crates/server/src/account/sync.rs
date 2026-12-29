//! Moving the list forward: with entries from the service or from a device that comes in, and
//! what a new entry means for this computer.

use std::collections::HashSet;
use std::sync::Arc;
use std::sync::atomic::Ordering;
use std::time::Duration;

use zerohead_core::{HoldReason, RpcError};
use zerohead_link::ConnectConfig;
use zerohead_link::account::{AccountError, TrustAnswer, hex, read_trust};
use zerohead_store::{AccountRowState, HoldChange, TrustStep};
use zerohead_trust::{Entry, Hash, Refusal, TrustList};

use super::{Current, announce, blocking, close_others, commands, drop_devices, ever_keys, whole};
use crate::AppState;
use crate::connect::stored;
use crate::rpc::Outcome;

/// Between two looks when nobody says that something changed.
const LOOK_EVERY: Duration = Duration::from_secs(60 * 60);
/// When something is left to do: an entry that could not be stored, or the commands' keys that are
/// still in the list.
const SOON: Duration = Duration::from_secs(60);
/// Right after the start, when the network may not be there yet.
const FIRST_LOOKS: Duration = Duration::from_secs(1);
/// How long the agents wait for the first look (`Account::first_look`).
pub(crate) const FIRST_LOOK_LIMIT: Duration = Duration::from_secs(10);

#[derive(Debug, thiserror::Error)]
pub(super) enum SyncError {
    #[error("Connect could not be reached. Nothing changed here.")]
    Unreachable,
    #[error("Connect did not answer as expected. Nothing changed here.")]
    Unexpected,
    #[error("the entries are not true: {0}")]
    Refused(#[from] Refusal),
    #[error("internal error")]
    Internal,
}

/// Looks at the service at the start, when something there may have changed, and every hour.
pub(crate) async fn keep_in_step(state: AppState) {
    let begun = tokio::time::Instant::now();
    let mut wait = Duration::ZERO;
    loop {
        tokio::select! {
            () = tokio::time::sleep(wait) => {}
            () = state.account.ask.notified() => {}
            () = state.shutdown.cancelled() => return,
        }
        let looked = tokio::select! {
            looked = with_service(&state, super::CALL_LIMIT) => looked,
            () = state.shutdown.cancelled() => return,
        };
        wait = LOOK_EVERY;
        match looked {
            Ok(()) => {
                state.account.looked.send_replace(true);
            }
            Err(error) => {
                tracing::info!(%error, "could not read the account's list from Connect");
                if !*state.account.looked.borrow() && begun.elapsed() < FIRST_LOOK_LIMIT {
                    wait = FIRST_LOOKS;
                } else if matches!(error, SyncError::Internal) {
                    wait = SOON;
                }
            }
        }
        let later = tokio::select! {
            later = commands::give_up(&state) => later,
            () = state.shutdown.cancelled() => return,
        };
        if later {
            wait = wait.min(SOON);
        }
    }
}

/// Reads on from the newest entry here. Does nothing when this server has no list.
pub(super) async fn with_service(state: &AppState, limit: Duration) -> Result<(), SyncError> {
    tokio::time::timeout(limit, read_on(state))
        .await
        .unwrap_or(Err(SyncError::Unreachable))
}

/// The list, when there is still something to read about it.
fn readable(state: &AppState) -> Option<Arc<TrustList>> {
    let current = state.account.current()?;
    let over = match current.row.state {
        AccountRowState::Attached => false,
        AccountRowState::Removed => true,
        // Until the service knows that it may let go of the chain.
        AccountRowState::Closed => state.account.end_told.load(Ordering::Relaxed),
    };
    if over {
        return None;
    }
    current.list
}

async fn read_on(state: &AppState) -> Result<(), SyncError> {
    let Some(list) = readable(state) else {
        return Ok(());
    };
    let link = blocking(state, |state| {
        Ok(stored::load(&state.connect.home).ok().flatten())
    })
    .await
    .map_err(|_| SyncError::Internal)?
    .filter(|link| state.account.unfit(link).is_none())
    .ok_or(SyncError::Unexpected)?;
    let cfg = stored::service_url(&link.service_url)
        .ok()
        .and_then(|url| ConnectConfig::new(url).ok())
        .ok_or(SyncError::Unexpected)?;

    let mut after = Some(list.len() as u32 - 1);
    // Read from the start, because the service shows another version than the one here.
    let mut whole = false;
    loop {
        let answer = read_trust(&cfg, &link.computer.credential, after)
            .await
            .map_err(|error| match error {
                AccountError::Unreachable => SyncError::Unreachable,
                _ => SyncError::Unexpected,
            })?;
        let (entries, more, head) = match answer {
            TrustAnswer::Page(page) => {
                let theirs = page.list.ok_or(SyncError::Unexpected)?;
                let other = (theirs.id != list.id()).then(|| hex(&theirs.id));
                let elsewhere = other.is_some();
                note_other_list(state, other).await?;
                if elsewhere {
                    return Ok(());
                }
                (page.entries, page.more, Some(theirs.head))
            }
            TrustAnswer::Closed { entries, more } => (entries, more, None),
        };
        let count = entries.len() as u32;
        let followed = if entries.is_empty() {
            Ok(())
        } else {
            advance(state, &entries).await
        };
        match followed {
            // Two versions are for a person to look at. Reading on is not wrong because of it.
            Ok(()) | Err(SyncError::Refused(Refusal::Branch)) => {}
            Err(SyncError::Refused(_)) if !whole => {
                (whole, after) = (true, None);
                continue;
            }
            Err(error) => return Err(error),
        }
        if more && count > 0 {
            after = Some(after.map_or(count - 1, |after| after + count));
            continue;
        }
        let Some(current) = state.account.current() else {
            return Ok(());
        };
        match head {
            Some(head) if !whole && !current.knows(&head) => (whole, after) = (true, None),
            Some(_) => return Ok(()),
            // Only the entry that closes an account says that it is closed.
            None if current.row.state != AccountRowState::Closed => {
                return Err(SyncError::Unexpected);
            }
            None => break,
        }
    }
    let Some(list) = readable(state) else {
        return Ok(());
    };
    // Read to the end and past it, so that the service may drop the chain (§18.2).
    if read_trust(&cfg, &link.computer.credential, Some(list.len() as u32 - 1))
        .await
        .is_ok()
    {
        state.account.end_told.store(true, Ordering::Relaxed);
    }
    Ok(())
}

/// Nobody signed that there is another list, so this server goes on with its own and only says it.
async fn note_other_list(state: &AppState, other: Option<String>) -> Result<(), SyncError> {
    if (state.account.current()).is_none_or(|current| current.row.other_list == other) {
        return Ok(());
    }
    let _gate = state.account.gate.lock().await;
    let changed = blocking(state, move |state| {
        let changed = state.store.note_other_list(other.as_deref())?;
        if changed && let Some(current) = state.account.lock().current.as_mut() {
            current.row.other_list = other;
        }
        Ok(changed)
    })
    .await
    .map_err(|_| SyncError::Internal)?;
    if changed {
        announce(state);
    }
    Ok(())
}

fn hash_of(entry: &[u8]) -> Option<Hash> {
    Entry::parse(entry).ok().map(|read| read.hash)
}

/// Those of `entries` that `list` took after its first `had`. The number alone says nothing: two
/// versions have the same ones.
fn taken(list: &TrustList, had: usize, entries: &[Vec<u8>]) -> Vec<Vec<u8>> {
    let mut new: Vec<Vec<u8>> = Vec::new();
    for entry in entries {
        // The same entry may come twice, its signature written in two ways: the first counts.
        let next = had + new.len();
        let is_next = Entry::parse(entry)
            .is_ok_and(|read| read.entry.number as usize == next && list.knows(&read.hash));
        if next < list.len() && is_next {
            new.push(entry.clone());
        }
    }
    new
}

/// Nothing is stored that would not be read again as this list: after the next start nobody could
/// come in.
fn check_whole(read: Result<TrustList, Refusal>, list: &TrustList) -> Outcome<()> {
    match read {
        Ok(read) if read.head() == list.head() => Ok(()),
        read => {
            let why = read.err().map(|error| error.to_string());
            tracing::error!(why, "entries of the account's list do not belong together");
            Err(RpcError::internal("internal error").into())
        }
    }
}

/// Follows entries that may begin before the newest one here or go past it. Those before one that
/// is refused stay, because they are true.
pub(super) async fn advance(state: &AppState, entries: &[Vec<u8>]) -> Result<(), SyncError> {
    let (state, entries) = (state.clone(), entries.to_vec());
    let refusal = whole(async move {
        let _gate = state.account.gate.lock().await;
        let (refusal, stop_runs) = blocking(&state, move |state| follow(state, &entries)).await?;
        if stop_runs {
            state.engine.stop_held_runs().await;
        }
        Ok(refusal)
    })
    .await
    .map_err(|_| SyncError::Internal)?;
    match refusal {
        Some(refusal) => Err(refusal.into()),
        None => Ok(()),
    }
}

/// What was refused, and whether runs have to stop.
fn follow(state: &AppState, entries: &[Vec<u8>]) -> Outcome<(Option<Refusal>, bool)> {
    let Some(current) = state.account.current() else {
        return Ok((None, false));
    };
    let Some(ours) = current.list.clone() else {
        return Ok((Some(Refusal::NotAStart), false));
    };
    // What a list says after the account or this computer in it is over changes nothing.
    if current.row.state != AccountRowState::Attached {
        return Ok((None, false));
    }
    if let Some(read) = entries.first().and_then(|entry| Entry::parse(entry).ok())
        && read.entry.number == 0
        && read.hash != ours.id()
    {
        // Another list, from an app that began one or follows one. No version of this one.
        return Ok((Some(Refusal::NotNext), false));
    }

    let mut list = TrustList::clone(&ours);
    let mut refusal = list.follow(entries.iter().map(Vec::as_slice)).err();
    let mut stop_runs = false;
    let new = taken(&list, ours.len(), entries);
    if !new.is_empty() {
        let first = ours.len() as u32;
        stop_runs = take(state, list, current.other.clone(), first, &new, None)?;
    }
    if refusal.is_none() {
        return Ok((None, stop_runs));
    }

    // They may go on from the other version, or be another version.
    let held = state.store.trust_entries()?;
    let branch = state.store.trust_branch()?;
    if let Some(other) = &current.other {
        let mut next = TrustList::clone(other);
        refusal = next.follow(entries.iter().map(Vec::as_slice)).err();
        let new = taken(&next, other.len(), entries);
        if !new.is_empty() {
            let first = (other.len() - branch.len()) as u32;
            keep_branch(state, next, first, [branch, new].concat())?;
        }
        return Ok((refusal, stop_runs));
    }
    if refusal != Some(Refusal::Branch) {
        return Ok((refusal, stop_runs));
    }
    let differs = |entry: &&Vec<u8>| {
        Entry::parse(entry).is_ok_and(|read| {
            held.get(read.entry.number as usize)
                .is_some_and(|known| hash_of(known) != Some(read.hash))
        })
    };
    let Some(at) = entries.iter().position(|entry| differs(&entry)) else {
        return Ok((refusal, stop_runs));
    };
    // Only from there on. What stands before it is of the version here.
    let (fork, entries) = (&entries[at], &entries[at..]);
    let hash = hash_of(fork).map(|hash| hex(&hash)).unwrap_or_default();
    if state.store.trust_rejected()?.contains(&hash) {
        return Ok((refusal, stop_runs));
    }
    // A person chose once. Whoever lost the right to approve by that choice cannot ask again and
    // again, and lock everybody else out each time.
    if let Some(chosen) = state.store.account_last()?.chosen_head
        && !may_begin_a_version(&ours, &held, &chosen, fork)
    {
        return Ok((Some(Refusal::NotAllowed), stop_runs));
    }
    let mut other = match TrustList::branch(&held, std::slice::from_ref(fork)) {
        Ok(other) => other,
        // Nobody who may do so signed it, so there are no two versions.
        Err(untrue) => return Ok((Some(untrue), stop_runs)),
    };
    let first = other.len() - 1;
    // As far as it is true. An entry that is not true after it does not hide it.
    let _ = other.follow(entries.iter().map(Vec::as_slice));
    let new = taken(&other, first, entries);
    tracing::warn!(
        "two versions of the account's list exist; a person at this computer has to choose"
    );
    keep_branch(state, other, first as u32, new)?;
    Ok((refusal, stop_runs))
}

/// Whether the signer of `fork` could approve in the version that a person chose, at that moment or
/// now, or used the recovery code.
fn may_begin_a_version(ours: &TrustList, held: &[Vec<u8>], chosen: &str, fork: &[u8]) -> bool {
    let Ok(signer) = Entry::parse(fork).map(|read| read.entry.signer) else {
        return false;
    };
    let up_to = held
        .iter()
        .position(|entry| hash_of(entry).is_some_and(|hash| hex(&hash) == chosen));
    let then = up_to.and_then(|at| TrustList::verify(held[..=at].iter().map(Vec::as_slice)).ok());
    then.iter().chain([ours]).any(|list| {
        zerohead_trust::key_id(list.recovery_key()) == signer
            || list
                .device(&signer)
                .is_some_and(|device| device.may_approve)
    })
}

/// Keeps the other version. What it says about this computer waits until it is chosen, and no
/// device loses more than its connection because of it.
fn keep_branch(
    state: &AppState,
    other: TrustList,
    first: u32,
    entries: Vec<Vec<u8>>,
) -> Outcome<()> {
    let Some(current) = state.account.current() else {
        return Ok(());
    };
    let held = state.store.trust_entries()?;
    check_whole(TrustList::branch(&held, &entries), &other)?;
    let next = Current {
        other: Some(Arc::new(other)),
        ..current
    };
    state.account.tighten(&next);
    close_others(state);
    state.store.keep_branch(first, &entries)?;
    put(state, next)?;
    announce(state);
    Ok(())
}

/// Takes the version of the list that has this head, and lets go of the other for good.
pub(super) async fn choose(state: &AppState, head: String) -> Outcome<()> {
    let _gate = state.account.gate.lock().await;
    let stop_runs = blocking(state, move |state| {
        let Some(Current {
            list: Some(ours),
            other: Some(other),
            ..
        }) = state.account.current()
        else {
            return Err(RpcError::conflict("There is nothing to choose.").into());
        };
        let held = state.store.trust_entries()?;
        let branch = state.store.trust_branch()?;
        let fork = other.len() - branch.len();
        let rejects = |entry: Option<&Vec<u8>>| {
            entry
                .and_then(|entry| hash_of(entry))
                .map(|hash| hex(&hash))
                .ok_or_else(|| RpcError::internal("internal error"))
        };
        if head == hex(&ours.head()) {
            let rejects = rejects(branch.first())?;
            let list = TrustList::clone(&ours);
            take(state, list, None, held.len() as u32, &[], Some(&rejects))
        } else if head == hex(&other.head()) {
            let rejects = rejects(held.get(fork))?;
            let list = TrustList::clone(&other);
            take(state, list, None, fork as u32, &branch, Some(&rejects))
        } else {
            Err(
                RpcError::conflict("The list changed meanwhile. Look at both versions again.")
                    .into(),
            )
        }
    })
    .await?;
    if stop_runs {
        state.engine.stop_held_runs().await;
    }
    state.engine.look_again();
    Ok(())
}

/// Stores the entries that are new, with what they mean for this computer, in one step. Before
/// anything else it ends the sessions of whoever is not in the list any more, and lets none of them
/// in again, also when the entries then cannot be stored. Returns whether the runs here have to
/// stop.
fn take(
    state: &AppState,
    list: TrustList,
    other: Option<Arc<TrustList>>,
    first: u32,
    new: &[Vec<u8>],
    rejects: Option<&str>,
) -> Outcome<bool> {
    let Some(mut current) = state.account.current() else {
        return Ok(false);
    };
    current.list = Some(Arc::new(list));
    current.other = other;
    let mut holds = Vec::new();
    // Which of two versions is true is not known, so neither changes what this computer does.
    if current.other.is_none()
        && let Some(list) = &current.list
    {
        let server_id = state.store.server_identity()?.server_id;
        let row = &mut current.row;
        let elsewhere = list
            .host_of_server(&server_id)
            .filter(|host| host.record.computer_id != row.computer_id);
        if let Some(stop) = list.closed() {
            row.state = AccountRowState::Closed;
            if stop {
                holds.push(HoldChange::Hold(HoldReason::Closed, None));
            }
        } else if let Some(host) = elsewhere {
            let name = Some(host.record.name.clone());
            holds.push(HoldChange::Hold(HoldReason::Elsewhere, name));
        } else if list.host(&row.computer_id).is_none()
            && let Some(stop) = list.removed_host(&row.computer_id)
        {
            row.state = AccountRowState::Removed;
            if stop {
                holds.push(HoldChange::Hold(HoldReason::Removed, None));
            }
        } else if rejects.is_some() && list.host(&row.computer_id).is_some() {
            // Only the version that nobody chose said that another computer runs them.
            holds.push(HoldChange::Release(HoldReason::Elsewhere));
        }
    }
    // For a version that is chosen here, what it takes away is only true once it is stored.
    if rejects.is_none() {
        state.account.tighten(&current);
        close_others(state);
    }
    let head = current.list.as_ref().map(|list| hex(&list.head()));
    // Those before the first new one: what comes after it in the version that was not chosen says
    // nothing about anybody.
    let mut entries = state.store.trust_entries()?;
    entries.truncate(first as usize);
    entries.extend_from_slice(new);
    if let Some(list) = &current.list {
        check_whole(TrustList::verify(entries.iter().map(Vec::as_slice)), list)?;
    }
    let ever = ever_keys(&entries);
    // While there are two versions no device loses more than its connection.
    let (listed, ever) = if current.other.is_some() {
        (ever, HashSet::new())
    } else {
        (current.listed_keys(), ever)
    };
    let gone = state.store.advance_account(&TrustStep {
        first,
        entries: new,
        rejects,
        head: head.as_deref().unwrap_or_default(),
        state: current.row.state,
        holds: &holds,
        listed: &listed,
        ever: &ever,
    })?;
    put(state, current)?;
    commands::wake(state);
    drop_devices(state, gone);
    announce(state);
    let holds_them = |change: &HoldChange| matches!(change, HoldChange::Hold(..));
    Ok(holds.iter().any(holds_them))
}

/// What is stored now is what counts.
fn put(state: &AppState, mut next: Current) -> Outcome<()> {
    next.before = Arc::new(state.store.devices_from_before()?);
    state.account.set(next);
    Ok(())
}
