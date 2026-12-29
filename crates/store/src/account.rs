//! The account this server belongs to, the signed list of it, and what holds its agents
//! (`plan/61`). Nothing here checks an entry: the caller verified the whole chain before it stores
//! one (`zerohead-trust`). The credential and the private key are in the server's private file.

use std::collections::HashSet;

use rusqlite::{Connection, OptionalExtension, Row, TransactionBehavior, params};
use zerohead_core::{AgentsHold, DeviceId, HoldReason, enum_str, now_ms};

use crate::db::get_enum;
use crate::instance::Store;
use crate::{Result, StoreError};

/// Which server the data is, wherever it runs.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerIdentity {
    pub server_id: String,
    /// Goes up when the data begins to run on another computer.
    pub epoch: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AccountRowState {
    Attached,
    Removed,
    Closed,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountRow {
    pub state: AccountRowState,
    pub service: String,
    pub account_id: String,
    pub email: String,
    pub computer_id: String,
    /// Hex, as every hash here.
    pub list_id: String,
    pub other_list: Option<String>,
    pub branch_seen_at: Option<i64>,
}

/// The account and list the data was used with last, also after signing out.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AccountLast {
    pub account_id: Option<String>,
    pub list_id: Option<String>,
    pub head: Option<String>,
    /// The account and list a person at the computer accepted instead.
    pub accepted: Option<(String, String)>,
}

/// A verified list and the account it belongs to.
pub struct NewAccount<'a> {
    pub service: &'a str,
    pub account_id: &'a str,
    pub email: &'a str,
    pub computer_id: &'a str,
    pub list_id: &'a str,
    pub head: &'a str,
    pub epoch: u32,
    pub entries: &'a [Vec<u8>],
    /// The agreement keys of the devices in the list now, and of all that were ever in it.
    pub listed: &'a HashSet<Vec<u8>>,
    pub ever: &'a HashSet<Vec<u8>>,
}

pub enum HoldChange {
    Hold(HoldReason, Option<String>),
    Release(HoldReason),
}

/// Verified entries that follow the ones here, and everything they mean, in one transaction.
pub struct TrustStep<'a> {
    /// The number of the first of `entries`.
    pub first: u32,
    pub entries: &'a [Vec<u8>],
    pub head: &'a str,
    pub state: Option<AccountRowState>,
    pub holds: &'a [HoldChange],
    pub listed: &'a HashSet<Vec<u8>>,
    pub ever: &'a HashSet<Vec<u8>>,
}

impl Store {
    /// Which server this is, made on first use.
    pub fn server_identity(&self) -> Result<ServerIdentity> {
        let conn = self.conn();
        let read = |conn: &Connection| {
            conn.query_row("SELECT server_id, epoch FROM server_identity", [], |row| {
                Ok(ServerIdentity {
                    server_id: row.get(0)?,
                    epoch: row.get(1)?,
                })
            })
            .optional()
        };
        if let Some(identity) = read(&conn)? {
            return Ok(identity);
        }
        conn.execute(
            "INSERT OR IGNORE INTO server_identity (one, server_id, epoch) VALUES (1, ?1, 1)",
            // Every ID of zerohead is a UUID made the same way.
            [DeviceId::new().as_str()],
        )?;
        read(&conn)?.ok_or_else(|| StoreError::NotFound("server identity".into()))
    }

    pub fn set_epoch(&self, epoch: u32) -> Result<()> {
        self.server_identity()?;
        set_epoch(&self.conn(), epoch)
    }

    pub fn account(&self) -> Result<Option<AccountRow>> {
        Ok(self
            .conn()
            .query_row("SELECT * FROM account", [], account_from_row)
            .optional()?)
    }

    pub fn account_last(&self) -> Result<AccountLast> {
        Ok(self
            .conn()
            .query_row("SELECT * FROM account_last", [], |row| {
                let accepted: (Option<String>, Option<String>) =
                    (row.get("accepted_account")?, row.get("accepted_list")?);
                Ok(AccountLast {
                    account_id: row.get("account_id")?,
                    list_id: row.get("list_id")?,
                    head: row.get("head")?,
                    accepted: accepted.0.zip(accepted.1),
                })
            })
            .optional()?
            .unwrap_or_default())
    }

    /// The entries of the list, in order.
    pub fn trust_entries(&self) -> Result<Vec<Vec<u8>>> {
        let conn = self.conn();
        let mut statement = conn.prepare("SELECT entry FROM trust_entries ORDER BY number")?;
        let rows = statement.query_map([], |row| row.get(0))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Attaches this server to an account, in place of any other. What held the agents because
    /// of the account before ends. Returns the entries of the device list that went.
    pub fn attach_account(&self, new: &NewAccount<'_>) -> Result<Vec<DeviceId>> {
        self.server_identity()?;
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        tx.execute("DELETE FROM account", [])?;
        tx.execute("DELETE FROM trust_entries", [])?;
        tx.execute(
            "INSERT INTO account (one, state, service, account_id, email, computer_id, list_id,
                                  created_at, updated_at)
             VALUES (1, 'attached', ?1, ?2, ?3, ?4, ?5, ?6, ?6)",
            params![
                new.service,
                new.account_id,
                new.email,
                new.computer_id,
                new.list_id,
                now
            ],
        )?;
        insert_entries(&tx, 0, new.entries, now)?;
        tx.execute(
            "INSERT OR REPLACE INTO account_last (one, account_id, list_id, head) VALUES (1, ?1, ?2, ?3)",
            params![new.account_id, new.list_id, new.head],
        )?;
        set_epoch(&tx, new.epoch)?;
        for reason in [
            HoldReason::SignedOut,
            HoldReason::Removed,
            HoldReason::Closed,
            HoldReason::Elsewhere,
        ] {
            release(&tx, reason)?;
        }
        let gone = keep_listed(&tx, new.listed, new.ever, now)?;
        tx.commit()?;
        Ok(gone)
    }

    /// Stores entries that follow the newest one. An entry is never replaced: a number that is
    /// taken fails the whole step.
    pub fn advance_account(&self, step: &TrustStep<'_>) -> Result<Vec<DeviceId>> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let here: u32 = tx.query_row("SELECT COUNT(*) FROM trust_entries", [], |row| row.get(0))?;
        if here != step.first {
            return Err(StoreError::Conflict("the list moved".into()));
        }
        insert_entries(&tx, step.first, step.entries, now)?;
        tx.execute("UPDATE account_last SET head = ?1", [step.head])?;
        if let Some(state) = step.state {
            tx.execute(
                "UPDATE account SET state = ?1, updated_at = ?2",
                params![enum_str(&state), now],
            )?;
        }
        for change in step.holds {
            match change {
                HoldChange::Hold(reason, detail) => {
                    hold(&tx, *reason, detail.as_deref(), now)?;
                }
                HoldChange::Release(reason) => {
                    release(&tx, *reason)?;
                }
            }
        }
        let gone = keep_listed(&tx, step.listed, step.ever, now)?;
        tx.commit()?;
        Ok(gone)
    }

    /// Notes the list the service has instead of the one here. Whether that is news.
    pub fn note_other_list(&self, list_id: Option<&str>) -> Result<bool> {
        Ok(self.conn().execute(
            "UPDATE account SET other_list = ?1, updated_at = ?2 WHERE other_list IS NOT ?1",
            params![list_id, now_ms()],
        )? > 0)
    }

    pub fn note_branch(&self) -> Result<()> {
        self.conn().execute(
            "UPDATE account SET branch_seen_at = ?1, updated_at = ?1",
            [now_ms()],
        )?;
        Ok(())
    }

    /// A person at the computer accepts an account and list other than the last one.
    pub fn accept_list(&self, account_id: &str, list_id: &str) -> Result<()> {
        self.conn().execute(
            "INSERT INTO account_last (one, accepted_account, accepted_list) VALUES (1, ?1, ?2)
             ON CONFLICT (one) DO UPDATE SET accepted_account = ?1, accepted_list = ?2",
            params![account_id, list_id],
        )?;
        Ok(())
    }

    /// Lets go of the account and its list. With `hold` the agents stay on hold, without it
    /// nothing about the account holds them any more. That another computer runs this data stays
    /// true and is left alone.
    pub fn detach_account(&self, hold_agents: bool) -> Result<Vec<DeviceId>> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        tx.execute("DELETE FROM account", [])?;
        tx.execute("DELETE FROM trust_entries", [])?;
        for reason in [
            HoldReason::SignedOut,
            HoldReason::Removed,
            HoldReason::Closed,
        ] {
            release(&tx, reason)?;
        }
        if hold_agents {
            hold(&tx, HoldReason::SignedOut, None, now)?;
        }
        let gone = keep_listed(&tx, &HashSet::new(), &HashSet::new(), now)?;
        tx.commit()?;
        Ok(gone)
    }

    /// Everything that keeps the agents from starting, the oldest first.
    pub fn agent_holds(&self) -> Result<Vec<AgentsHold>> {
        let conn = self.conn();
        let mut statement = conn.prepare_cached(
            "SELECT reason, since, detail FROM agent_holds ORDER BY since, reason",
        )?;
        let rows = statement.query_map([], |row| {
            Ok(AgentsHold {
                reason: get_enum(row, "reason")?,
                since: row.get("since")?,
                detail: row.get("detail")?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Keeps every agent from starting until [`Store::release_hold`]. A reason that is there
    /// already keeps its time.
    pub fn hold_agents(&self, reason: HoldReason, detail: Option<&str>) -> Result<()> {
        hold(&self.conn(), reason, detail, now_ms())
    }

    /// `false` when that reason was not there.
    pub fn release_hold(&self, reason: HoldReason) -> Result<bool> {
        release(&self.conn(), reason)
    }

    /// Records a session of a device that is in the list, and returns its entry in the device
    /// list. `None` when the owner refused it here. Its key is kept as one of the list, so it can
    /// never pass for a device from before.
    pub fn listed_session_opened(
        &self,
        connect_device_id: &str,
        computer_id: &str,
        name: &str,
        agree_key: &[u8],
    ) -> Result<Option<zerohead_core::Device>> {
        let name: String = name.chars().take(100).collect();
        let now = now_ms();
        {
            let conn = self.conn();
            conn.execute(
                "INSERT INTO connect_devices (connect_device_id, name, first_seen_at, last_seen_at,
                                              updated_at, computer_id, listed_key)
                 VALUES (?1, ?2, ?3, ?3, ?3, ?4, ?5)
                 ON CONFLICT (connect_device_id) DO UPDATE SET name = ?2, listed_key = ?5",
                params![connect_device_id, name, now, computer_id, agree_key],
            )?;
        }
        let device = self.connect_session_opened(connect_device_id, computer_id)?;
        if device.is_some() {
            self.name_connect_devices(&[(connect_device_id.to_owned(), name)])?;
        }
        Ok(device)
    }
}

fn account_from_row(row: &Row<'_>) -> rusqlite::Result<AccountRow> {
    Ok(AccountRow {
        state: get_enum(row, "state")?,
        service: row.get("service")?,
        account_id: row.get("account_id")?,
        email: row.get("email")?,
        computer_id: row.get("computer_id")?,
        list_id: row.get("list_id")?,
        other_list: row.get("other_list")?,
        branch_seen_at: row.get("branch_seen_at")?,
    })
}

fn set_epoch(conn: &Connection, epoch: u32) -> Result<()> {
    conn.execute("UPDATE server_identity SET epoch = ?1", [epoch])?;
    Ok(())
}

fn hold(conn: &Connection, reason: HoldReason, detail: Option<&str>, now: i64) -> Result<()> {
    conn.execute(
        "INSERT INTO agent_holds (reason, since, detail) VALUES (?1, ?2, ?3)
         ON CONFLICT (reason) DO UPDATE SET detail = ?3",
        params![enum_str(&reason), now, detail],
    )?;
    Ok(())
}

fn release(conn: &Connection, reason: HoldReason) -> Result<bool> {
    Ok(conn.execute(
        "DELETE FROM agent_holds WHERE reason = ?1",
        [enum_str(&reason)],
    )? > 0)
}

fn insert_entries(conn: &Connection, first: u32, entries: &[Vec<u8>], now: i64) -> Result<()> {
    let mut statement = conn
        .prepare("INSERT INTO trust_entries (number, entry, created_at) VALUES (?1, ?2, ?3)")?;
    for (number, entry) in (first..).zip(entries) {
        statement.execute(params![number, entry, now])?;
    }
    Ok(())
}

/// Marks every device whose key was ever in the list, and drops those that are not in it any
/// more, with their place in the device list and so their notifications.
fn keep_listed(
    conn: &Connection,
    listed: &HashSet<Vec<u8>>,
    ever: &HashSet<Vec<u8>>,
    now: i64,
) -> Result<Vec<DeviceId>> {
    for key in ever {
        conn.execute(
            "UPDATE connect_devices SET listed_key = public_key, updated_at = ?2
             WHERE public_key = ?1 AND listed_key IS NULL",
            params![key, now],
        )?;
    }
    let known: Vec<(String, Vec<u8>)> = conn
        .prepare(
            "SELECT connect_device_id, listed_key FROM connect_devices
             WHERE listed_key IS NOT NULL",
        )?
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?
        .collect::<rusqlite::Result<_>>()?;
    let mut gone = Vec::new();
    for (id, key) in known {
        if listed.contains(&key) {
            continue;
        }
        let device: Option<String> = conn
            .query_row(
                "DELETE FROM devices WHERE connect_device_id = ?1 RETURNING id",
                [&id],
                |row| row.get(0),
            )
            .optional()?;
        gone.extend(device.map(DeviceId::from));
        // The row stays, so the key is known as one of a list also after that list is gone.
        conn.execute(
            "UPDATE connect_devices SET computer_id = NULL, updated_at = ?2
             WHERE connect_device_id = ?1",
            params![id, now],
        )?;
    }
    Ok(gone)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store() -> (tempfile::TempDir, Store) {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        (dir, store)
    }

    fn keys(keys: &[&[u8]]) -> HashSet<Vec<u8>> {
        keys.iter().map(|key| key.to_vec()).collect()
    }

    fn attach(store: &Store, entries: &[Vec<u8>], listed: &[&[u8]], ever: &[&[u8]]) {
        store
            .attach_account(&NewAccount {
                service: "https://connect.example",
                account_id: "u",
                email: "a@example.test",
                computer_id: "c",
                list_id: "aa",
                head: "bb",
                epoch: 3,
                entries,
                listed: &keys(listed),
                ever: &keys(ever),
            })
            .unwrap();
    }

    #[test]
    fn a_server_keeps_its_id_and_no_two_share_one() {
        let (dir, one) = store();
        let (_other, two) = store();
        let identity = one.server_identity().unwrap();
        assert_eq!(identity.epoch, 1);
        assert_ne!(
            identity.server_id,
            two.server_identity().unwrap().server_id
        );
        one.set_epoch(4).unwrap();
        drop(one);
        let again = Store::open(dir.path()).unwrap().server_identity().unwrap();
        assert_eq!((again.server_id, again.epoch), (identity.server_id, 4));
    }

    #[test]
    fn a_hold_stays_across_a_restart_until_its_reason_ends() {
        let (dir, store) = store();
        assert!(store.agent_holds().unwrap().is_empty());
        store.hold_agents(HoldReason::Export, None).unwrap();
        store
            .hold_agents(HoldReason::SignedOut, Some("because"))
            .unwrap();
        drop(store);
        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.agent_holds().unwrap().len(), 2);
        assert!(store.release_hold(HoldReason::Export).unwrap());
        assert!(!store.release_hold(HoldReason::Export).unwrap());
        let left = store.agent_holds().unwrap();
        assert_eq!(left[0].reason, HoldReason::SignedOut);
        assert_eq!(left[0].detail.as_deref(), Some("because"));
    }

    #[test]
    fn entries_are_only_added_and_a_step_is_all_or_nothing() {
        let (_dir, store) = store();
        attach(&store, &[vec![1], vec![2]], &[], &[]);
        assert_eq!(store.server_identity().unwrap().epoch, 3);
        let step = |first, entry: u8| {
            store.advance_account(&TrustStep {
                first,
                entries: &[vec![entry]],
                head: "cc",
                state: Some(AccountRowState::Removed),
                holds: &[HoldChange::Hold(HoldReason::Removed, None)],
                listed: &HashSet::new(),
                ever: &HashSet::new(),
            })
        };
        assert!(step(1, 9).is_err());
        assert_eq!(store.trust_entries().unwrap(), vec![vec![1], vec![2]]);
        assert!(store.agent_holds().unwrap().is_empty());
        step(2, 3).unwrap();
        assert_eq!(store.trust_entries().unwrap().len(), 3);
        assert_eq!(
            store.account().unwrap().unwrap().state,
            AccountRowState::Removed
        );
        assert_eq!(store.agent_holds().unwrap().len(), 1);

        // Letting them work ends what the account held, and the last list is remembered.
        store.detach_account(false).unwrap();
        assert!(store.agent_holds().unwrap().is_empty());
        assert!(store.account().unwrap().is_none());
        assert!(store.trust_entries().unwrap().is_empty());
        assert_eq!(store.account_last().unwrap().head.as_deref(), Some("cc"));
        store.accept_list("v", "dd").unwrap();
        let last = store.account_last().unwrap();
        assert_eq!(last.account_id.as_deref(), Some("u"));
        assert_eq!(last.accepted, Some(("v".into(), "dd".into())));
    }

    #[test]
    fn a_device_of_a_list_never_becomes_one_from_before() {
        let (_dir, store) = store();
        store.pin_connect_device("old", &[4, 1]).unwrap();
        store.pin_connect_device("same", &[4, 2]).unwrap();
        attach(&store, &[vec![1]], &[&[4, 2]], &[&[4, 2]]);
        let phone = store
            .listed_session_opened("phone", "c", "Pixel", &[4, 3])
            .unwrap()
            .unwrap();
        assert_eq!(store.list_devices().unwrap()[0].name, "Pixel");
        assert_eq!(
            store.connect_pins().unwrap().keys().collect::<Vec<_>>(),
            vec!["old"],
            "a key of the list is no pin"
        );
        // Neither is it one when the list goes.
        assert_eq!(store.detach_account(true).unwrap(), vec![phone.id]);
        assert_eq!(store.connect_pins().unwrap().len(), 1);
        assert_eq!(
            store.agent_holds().unwrap()[0].reason,
            HoldReason::SignedOut
        );
    }
}
