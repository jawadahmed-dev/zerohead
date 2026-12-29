//! Moving the list forward: with entries from the service or from a device that comes in, and
//! what a new entry means for this computer.

use std::sync::Arc;
use std::time::Duration;

use zerohead_core::{DeviceId, HoldReason};
use zerohead_link::ConnectConfig;
use zerohead_link::account::{AccountError, TrustAnswer, hex, read_trust};
use zerohead_store::{AccountRowState, HoldChange, TrustStep};
use zerohead_trust::{Entry, Refusal, TrustList};

use super::{Current, announce, blocking, drop_devices, ever_keys, listed_keys};
use crate::AppState;
use crate::connect::stored;

/// Between two looks when nobody says that something changed.
const LOOK_EVERY: Duration = Duration::from_secs(60 * 60);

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
    let mut every = tokio::time::interval(LOOK_EVERY);
    every.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        tokio::select! {
            _ = every.tick() => {}
            () = state.account.ask.notified() => {}
            () = state.shutdown.cancelled() => return,
        }
        let looked = tokio::select! {
            looked = with_service(&state, super::CALL_LIMIT) => looked,
            () = state.shutdown.cancelled() => return,
        };
        if let Err(error) = looked {
            tracing::info!(%error, "could not read the account's list from Connect");
        }
    }
}

/// Reads on from the newest entry here. Does nothing when this server has no list.
pub(super) async fn with_service(state: &AppState, limit: Duration) -> Result<(), SyncError> {
    tokio::time::timeout(limit, read_on(state))
        .await
        .unwrap_or(Err(SyncError::Unreachable))
}

async fn read_on(state: &AppState) -> Result<(), SyncError> {
    loop {
        let Some(Current {
            row,
            list: Some(list),
            ..
        }) = state.account.current()
        else {
            return Ok(());
        };
        if row.state != AccountRowState::Attached {
            return Ok(());
        }
        let link = blocking(state, |state| {
            Ok(stored::load(&state.connect.home).ok().flatten())
        })
        .await
        .map_err(|_| SyncError::Internal)?
        .filter(|link| state.account.blocks(link).is_none())
        .ok_or(SyncError::Unexpected)?;
        let cfg = stored::service_url(&link.service_url)
            .ok()
            .and_then(|url| ConnectConfig::new(url).ok())
            .ok_or(SyncError::Unexpected)?;
        let newest = list.len() as u32 - 1;
        let page = match read_trust(&cfg, &link.computer.credential, Some(newest)).await {
            Ok(TrustAnswer::Page(page)) => page,
            // Only the entry that closed the account says that it is closed.
            Ok(TrustAnswer::Closed { entry: Some(entry) }) => {
                advance(state, &[entry]).await?;
                return Ok(());
            }
            Ok(TrustAnswer::Closed { entry: None }) => return Err(SyncError::Unexpected),
            Err(AccountError::Unreachable) => return Err(SyncError::Unreachable),
            Err(_) => return Err(SyncError::Unexpected),
        };
        let Some(theirs) = page.list else {
            return Err(SyncError::Unexpected);
        };
        let other = (theirs.id != list.id()).then(|| hex(&theirs.id));
        note_other_list(state, other.clone()).await?;
        if other.is_some() || page.entries.is_empty() {
            return Ok(());
        }
        advance(state, &page.entries).await?;
        if !page.more {
            return Ok(());
        }
    }
}

/// Nobody signed that there is another list, so this server goes on with its own and only says it.
async fn note_other_list(state: &AppState, other: Option<String>) -> Result<(), SyncError> {
    let _gate = state.account.gate.lock().await;
    let changed = blocking(state, move |state| {
        let changed = state.store.note_other_list(other.as_deref())?;
        if changed && let Some(current) = state.account.lock().as_mut() {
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

struct Moved {
    gone: Vec<DeviceId>,
    stop_runs: bool,
}

/// Follows entries that may begin before the newest one here or go past it. Those before one that
/// is refused stay, because they are true.
pub(super) async fn advance(state: &AppState, entries: &[Vec<u8>]) -> Result<(), SyncError> {
    let _gate = state.account.gate.lock().await;
    let Some(current) = state.account.current() else {
        return Ok(());
    };
    let Some(before) = current.list.clone() else {
        return Err(SyncError::Unexpected);
    };
    if let Some(first) = entries.first()
        && let Ok(read) = Entry::parse(first)
        && read.entry.number == 0
        && read.hash != before.id()
    {
        // Another list, from an app that began one or follows one. No branch of this one.
        return Err(Refusal::NotNext.into());
    }
    let entries = entries.to_vec();
    let (refusal, moved) = blocking(state, move |state| {
        let mut list = TrustList::clone(&before);
        let refusal = list.follow(entries.iter().map(Vec::as_slice)).err();
        if refusal == Some(Refusal::Branch) {
            state.store.note_branch()?;
            if let Some(current) = state.account.lock().as_mut() {
                current.row.branch_seen_at = Some(zerohead_core::now_ms());
            }
        }
        // The same entry may come twice, with its signature written in two ways: the first counts.
        let mut new: Vec<Vec<u8>> = Vec::new();
        for entry in entries {
            let number = Entry::parse(&entry).map(|read| read.entry.number as usize);
            if before.len() + new.len() < list.len() && number == Ok(before.len() + new.len()) {
                new.push(entry);
            }
        }
        if new.is_empty() {
            return Ok((refusal, None));
        }
        let moved = take(state, current, &before, list, &new)?;
        Ok((refusal, Some(moved)))
    })
    .await
    .map_err(|_| SyncError::Internal)?;
    if let Some(moved) = &moved
        && moved.stop_runs
    {
        state.engine.stop_runs().await;
    }
    let changed = moved.is_some() || refusal == Some(Refusal::Branch);
    if let Some(moved) = moved {
        drop_devices(state, moved.gone);
    }
    if changed {
        announce(state);
    }
    match refusal {
        Some(refusal) => Err(refusal.into()),
        None => Ok(()),
    }
}

/// Stores the entries that are new, with what they mean for this computer, in one step.
fn take(
    state: &AppState,
    mut current: Current,
    before: &TrustList,
    list: TrustList,
    new: &[Vec<u8>],
) -> crate::rpc::Outcome<Moved> {
    let server_id = state.store.server_identity()?.server_id;
    let row = &mut current.row;
    let mut holds = Vec::new();
    let elsewhere = list
        .host_of_server(&server_id)
        .filter(|host| host.record.computer_id != row.computer_id);
    if let Some(stop) = list.closed() {
        row.state = AccountRowState::Closed;
        if stop {
            holds.push(HoldChange::Hold(HoldReason::Closed, None));
        }
    } else if let Some(host) = elsewhere {
        if before
            .host_of_server(&server_id)
            .is_none_or(|was| was.record.computer_id != host.record.computer_id)
        {
            let name = Some(host.record.name.clone());
            holds.push(HoldChange::Hold(HoldReason::Elsewhere, name));
        }
    } else if list.host(&row.computer_id).is_none()
        && let Some(stop) = list.removed_host(&row.computer_id)
    {
        row.state = AccountRowState::Removed;
        if stop {
            holds.push(HoldChange::Hold(HoldReason::Removed, None));
        }
    }
    let ever = &*current.ever | &ever_keys(new);
    let gone = state.store.advance_account(&TrustStep {
        first: before.len() as u32,
        entries: new,
        head: &hex(&list.head()),
        state: Some(row.state),
        holds: &holds,
        listed: &listed_keys(&list),
        ever: &ever,
    })?;
    state.account.set(Some(Current {
        row: current.row,
        list: Some(Arc::new(list)),
        ever: Arc::new(ever),
    }));
    Ok(Moved {
        gone,
        stop_runs: !holds.is_empty(),
    })
}
