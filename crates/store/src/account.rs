//! The account this server belongs to, the signed list of it, and what holds its agents
//! (`plan/61`). Nothing here checks an entry: the caller verified the whole chain before it stores
//! one (`zerohead-trust`). The credential and the private key are in the server's private file.

use std::collections::{HashMap, HashSet};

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
}

/// The account and list the data was used with last, also after signing out or on another computer.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AccountLast {
    /// The account and its list. Once there is one it stays.
    pub had: Option<(String, String)>,
    pub head: Option<String>,
    /// The newest entry of the version a person chose, when there were two.
    pub chosen_head: Option<String>,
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
    /// The link this computer had with the same account. When this is its first list, the devices
    /// it knew through that link go on working.
    pub linked_as: Option<&'a str>,
    /// The agreement keys of the devices in the list now, and of all that were ever in it.
    pub listed: &'a HashSet<Vec<u8>>,
    pub ever: &'a HashSet<Vec<u8>>,
    /// The version of this same list that a person chose before is in it: that choice, and what it
    /// turned down, still hold.
    pub keeps_choice: bool,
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
    /// The person chose between two versions: this is the hash of the first entry of the other
    /// one. `entries` then take the place of what is here from `first` on, up to `head`.
    pub rejects: Option<&'a str>,
    pub head: &'a str,
    pub state: AccountRowState,
    pub holds: &'a [HoldChange],
    /// The keys that may come in now.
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
        let conn = self.conn();
        let last = conn
            .query_row("SELECT * FROM account_last", [], |row| {
                let accepted: (Option<String>, Option<String>) =
                    (row.get("accepted_account")?, row.get("accepted_list")?);
                Ok(AccountLast {
                    had: None,
                    head: row.get("head")?,
                    chosen_head: row.get("chosen_head")?,
                    accepted: accepted.0.zip(accepted.1),
                })
            })
            .optional()?
            .unwrap_or_default();
        Ok(AccountLast {
            had: had_list(&conn)?,
            ..last
        })
    }

    /// The entries of the list, in order.
    pub fn trust_entries(&self) -> Result<Vec<Vec<u8>>> {
        let conn = self.conn();
        let mut statement = conn.prepare("SELECT entry FROM trust_entries ORDER BY number")?;
        let rows = statement.query_map([], |row| row.get(0))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The entries of the other version of the list, from the place on where it differs.
    pub fn trust_branch(&self) -> Result<Vec<Vec<u8>>> {
        let conn = self.conn();
        let mut statement = conn.prepare("SELECT entry FROM trust_branch ORDER BY number")?;
        let rows = statement.query_map([], |row| row.get(0))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn trust_rejected(&self) -> Result<HashSet<String>> {
        let conn = self.conn();
        let mut statement = conn.prepare("SELECT hash FROM trust_rejected")?;
        let rows = statement.query_map([], |row| row.get(0))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The devices this computer knew before it had a list, by their ID, with the key each has to
    /// have.
    pub fn devices_from_before(&self) -> Result<HashMap<String, Vec<u8>>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT connect_device_id, before_key FROM connect_devices
             WHERE before_key IS NOT NULL",
        )?;
        let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The names of those devices, each with its ID.
    pub fn names_from_before(&self) -> Result<Vec<(String, String)>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT connect_device_id, name FROM connect_devices WHERE before_key IS NOT NULL
             ORDER BY first_seen_at, connect_device_id",
        )?;
        let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Attaches this server to an account, in place of any other. What held the agents because
    /// of the account before ends. Returns the entries of the device list that went.
    pub fn attach_account(&self, new: &NewAccount<'_>) -> Result<Vec<DeviceId>> {
        self.server_identity()?;
        let now = now_ms();
        let mut conn = self.conn();
        let conn = &mut *OnDisk::new(&mut conn)?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        drop_list(&tx)?;
        match had_list(&tx)? {
            None => {
                tx.execute(
                    "UPDATE connect_devices SET before_key = public_key, updated_at = ?2
                     WHERE computer_id = ?1 AND public_key IS NOT NULL
                       AND listed_key IS NULL AND refused_at IS NULL",
                    params![new.linked_as, now],
                )?;
            }
            Some((_, last)) if last != new.list_id => {
                tx.execute("UPDATE connect_devices SET before_key = NULL", [])?;
            }
            Some(_) => {}
        }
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
        insert_entries(&tx, "trust_entries", 0, new.entries, now)?;
        if !new.keeps_choice {
            tx.execute("DELETE FROM trust_rejected", [])?;
        }
        tx.execute(
            "INSERT OR REPLACE INTO had_list (one, account_id, list_id) VALUES (1, ?1, ?2)",
            params![new.account_id, new.list_id],
        )?;
        tx.execute(
            "INSERT INTO account_last (one, head) VALUES (1, ?1)
             ON CONFLICT (one) DO UPDATE SET head = ?1, accepted_account = NULL,
                 accepted_list = NULL, chosen_head = CASE WHEN ?2 THEN chosen_head END",
            params![new.head, new.keeps_choice],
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

    /// Stores entries that follow the newest one, or the version of the list that was chosen. An
    /// entry is never replaced otherwise: a number that is taken fails the whole step.
    pub fn advance_account(&self, step: &TrustStep<'_>) -> Result<Vec<DeviceId>> {
        let now = now_ms();
        let mut conn = self.conn();
        let conn = &mut *OnDisk::new(&mut conn)?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        if let Some(hash) = step.rejects {
            tx.execute("DELETE FROM trust_branch", [])?;
            tx.execute(
                "INSERT OR IGNORE INTO trust_rejected (hash) VALUES (?1)",
                [hash],
            )?;
            tx.execute("DELETE FROM trust_entries WHERE number >= ?1", [step.first])?;
        }
        let here: u32 = tx.query_row("SELECT COUNT(*) FROM trust_entries", [], |row| row.get(0))?;
        if here != step.first {
            return Err(StoreError::Conflict("the list moved".into()));
        }
        insert_entries(&tx, "trust_entries", step.first, step.entries, now)?;
        // Without a row when the data came from another computer.
        tx.execute(
            "INSERT INTO account_last (one, head) VALUES (1, ?1)
             ON CONFLICT (one) DO UPDATE SET head = ?1,
                 chosen_head = CASE WHEN ?2 THEN ?1 ELSE chosen_head END",
            params![step.head, step.rejects.is_some()],
        )?;
        tx.execute(
            "UPDATE account SET state = ?1, updated_at = ?2",
            params![enum_str(&step.state), now],
        )?;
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

    /// Keeps the other version of the list, whose first differing entry has the number `first`.
    /// Nothing else changes: no device loses anything because of a version nobody chose.
    pub fn keep_branch(&self, first: u32, entries: &[Vec<u8>]) -> Result<()> {
        let mut conn = self.conn();
        let conn = &mut *OnDisk::new(&mut conn)?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        tx.execute("DELETE FROM trust_branch", [])?;
        insert_entries(&tx, "trust_branch", first, entries, now_ms())?;
        Ok(tx.commit()?)
    }

    /// Notes the list the service has instead of the one here. Whether that is news.
    pub fn note_other_list(&self, list_id: Option<&str>) -> Result<bool> {
        Ok(self.conn().execute(
            "UPDATE account SET other_list = ?1, updated_at = ?2 WHERE other_list IS NOT ?1",
            params![list_id, now_ms()],
        )? > 0)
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
    /// true and is left alone. The devices from before lose their place for good: nobody would
    /// think of them when this computer is signed in again.
    pub fn detach_account(&self, hold_agents: bool) -> Result<Vec<DeviceId>> {
        let now = now_ms();
        let mut conn = self.conn();
        let conn = &mut *OnDisk::new(&mut conn)?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        drop_list(&tx)?;
        tx.execute("UPDATE connect_devices SET before_key = NULL", [])?;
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
    /// never pass for a device from before. The service gives out the IDs. When it hands this device
    /// over under the one of a device from before, that one keeps its name, because a person goes by
    /// it to turn that one away.
    pub fn listed_session_opened(
        &self,
        connect_device_id: &str,
        computer_id: &str,
        name: &str,
        agree_key: &[u8],
    ) -> Result<Option<zerohead_core::Device>> {
        let name: String = name.chars().take(100).collect();
        let now = now_ms();
        // What was refused keeps the key it was refused with, whatever comes under its ID.
        let own_id: Option<bool> = self
            .conn()
            .query_row(
                "INSERT INTO connect_devices (connect_device_id, name, first_seen_at, last_seen_at,
                                              updated_at, computer_id, listed_key)
                 VALUES (?1, ?2, ?3, ?3, ?3, ?4, ?5)
                 ON CONFLICT (connect_device_id) DO UPDATE SET listed_key = ?5,
                     name = CASE WHEN before_key IS NULL THEN ?2 ELSE name END
                 WHERE refused_at IS NULL
                 RETURNING before_key IS NULL",
                params![connect_device_id, name, now, computer_id, agree_key],
                |row| row.get(0),
            )
            .optional()?;
        let device = self.session_opened(connect_device_id, computer_id, Some(agree_key), false)?;
        if device.is_some() && own_id == Some(true) {
            self.name_connect_devices(&[(connect_device_id.to_owned(), name)])?;
        }
        Ok(device)
    }
}

/// What is committed while this lives is on the disk before the next step, also when the power
/// goes. Otherwise the last commits may be lost then, which is enough for everything but the list.
struct OnDisk<'a>(&'a mut Connection);

impl<'a> OnDisk<'a> {
    fn new(conn: &'a mut Connection) -> Result<Self> {
        conn.pragma_update(None, "synchronous", "FULL")?;
        Ok(Self(conn))
    }
}

impl std::ops::Deref for OnDisk<'_> {
    type Target = Connection;

    fn deref(&self) -> &Connection {
        self.0
    }
}

impl std::ops::DerefMut for OnDisk<'_> {
    fn deref_mut(&mut self) -> &mut Connection {
        self.0
    }
}

impl Drop for OnDisk<'_> {
    fn drop(&mut self) {
        // Staying careful does no harm.
        let _ = self.0.pragma_update(None, "synchronous", "NORMAL");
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
    })
}

fn had_list(conn: &Connection) -> Result<Option<(String, String)>> {
    Ok(conn
        .query_row("SELECT account_id, list_id FROM had_list", [], |row| {
            Ok((row.get(0)?, row.get(1)?))
        })
        .optional()?)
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

/// What was turned down stays: this computer may come into the same list again.
fn drop_list(conn: &Connection) -> Result<()> {
    Ok(conn.execute_batch(
        "DELETE FROM account; DELETE FROM trust_entries; DELETE FROM trust_branch;",
    )?)
}

fn insert_entries(
    conn: &Connection,
    table: &str,
    first: u32,
    entries: &[Vec<u8>],
    now: i64,
) -> Result<()> {
    let mut statement = conn.prepare(&format!(
        "INSERT INTO {table} (number, entry, created_at) VALUES (?1, ?2, ?3)"
    ))?;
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
        // From here on the list decides about it.
        conn.execute(
            "UPDATE connect_devices SET before_key = NULL WHERE before_key = ?1",
            [key],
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
                linked_as: Some("c"),
                keeps_choice: false,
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
        assert_ne!(identity.server_id, two.server_identity().unwrap().server_id);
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
                rejects: None,
                head: "cc",
                state: AccountRowState::Removed,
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
        assert_eq!(last.had, Some(("u".into(), "aa".into())));
        assert_eq!(last.accepted, Some(("v".into(), "dd".into())));
    }

    #[test]
    fn a_device_of_a_list_never_becomes_one_from_before() {
        let (_dir, store) = store();
        for (id, key) in [("old", [4, 1]), ("same", [4, 2]), ("refused", [4, 5])] {
            store.connect_session_opened(id, "c").unwrap();
            store.pin_connect_device(id, &key).unwrap();
        }
        store.connect_session_opened("elsewhere", "d").unwrap();
        store.pin_connect_device("elsewhere", &[4, 6]).unwrap();
        store.refuse_connect_device("refused").unwrap();
        attach(&store, &[vec![1]], &[&[4, 2]], &[&[4, 2]]);
        let before = || store.devices_from_before().unwrap();
        assert_eq!(before(), HashMap::from([("old".into(), vec![4, 1])]));
        // Neither a new pin nor signing in again adds to them.
        store.pin_connect_device("late", &[4, 7]).unwrap();
        attach(&store, &[vec![1]], &[&[4, 2]], &[&[4, 2]]);
        assert_eq!(before().len(), 1);
        // Once refused it is gone, also when it is allowed again.
        store.refuse_connect_device("old").unwrap();
        store.allow_connect_device("old").unwrap();
        assert!(before().is_empty());
        let phone = store
            .listed_session_opened("phone", "c", "Pixel", &[4, 3])
            .unwrap()
            .unwrap();
        assert_eq!(phone.connect_device_id.as_deref(), Some("phone"));
        let pins = || store.connect_pins().unwrap();
        assert!(pins().contains_key("old"));
        assert!(!pins().contains_key("same"), "a key of the list is no pin");
        // Neither is it one when the list goes.
        assert!(store.detach_account(true).unwrap().contains(&phone.id));
        assert!(!pins().contains_key("same") && !pins().contains_key("phone"));
        assert_eq!(
            store.agent_holds().unwrap()[0].reason,
            HoldReason::SignedOut
        );
    }

    #[test]
    fn two_versions_of_the_list_stay_until_one_is_chosen() {
        let (_dir, store) = store();
        attach(&store, &[vec![1], vec![2]], &[], &[]);
        let phone = store
            .listed_session_opened("phone", "c", "Pixel", &[4, 3])
            .unwrap()
            .unwrap();
        let none = HashSet::new();
        store.keep_branch(1, &[vec![3]]).unwrap();
        store.keep_branch(1, &[vec![3], vec![4]]).unwrap();
        assert!(store.device_exists(&phone.id).unwrap());
        assert_eq!(store.trust_branch().unwrap(), vec![vec![3], vec![4]]);
        assert_eq!(store.trust_entries().unwrap(), vec![vec![1], vec![2]]);
        store
            .advance_account(&TrustStep {
                first: 1,
                entries: &[vec![3], vec![4]],
                rejects: Some("ff"),
                head: "dd",
                state: AccountRowState::Attached,
                holds: &[],
                listed: &none,
                ever: &none,
            })
            .unwrap();
        assert_eq!(
            store.trust_entries().unwrap(),
            vec![vec![1], vec![3], vec![4]]
        );
        assert!(store.trust_branch().unwrap().is_empty());
        assert!(store.trust_rejected().unwrap().contains("ff"));
        let last = store.account_last().unwrap();
        assert_eq!(last.chosen_head.as_deref(), Some("dd"));
        assert!(!store.device_exists(&phone.id).unwrap());
        assert_eq!(store.account_last().unwrap().head.as_deref(), Some("dd"));
    }

    /// An installation of the version before lists: its link goes on as it was, and its devices are
    /// those from before once it takes a list.
    #[test]
    fn an_installation_from_before_keeps_its_devices() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("instance.sqlite");
        let before = &crate::instance::MIGRATIONS[..27];
        let old = crate::db::open(&path, before).unwrap();
        old.execute_batch(
            "INSERT INTO connect_devices (connect_device_id, name, public_key, refused_at,
                                          first_seen_at, last_seen_at, updated_at, computer_id)
             VALUES ('browser', 'Browser', x'0401', NULL, 1, 1, 1, 'c'),
                    ('phone', 'Phone', x'0402', NULL, 1, 1, 1, 'c'),
                    ('refused', 'Refused', x'0403', 1, 1, 1, 1, 'c'),
                    ('nobody', 'Nobody', NULL, NULL, 1, 1, 1, 'c'),
                    ('other', 'Other', x'0404', NULL, 1, 1, 1, 'd');",
        )
        .unwrap();
        drop(old);
        let store = Store::open(dir.path()).unwrap();
        assert!(store.account().unwrap().is_none());
        assert_eq!(store.account_last().unwrap(), AccountLast::default());
        assert!(store.agent_holds().unwrap().is_empty());
        assert_eq!(store.connect_pins().unwrap().len(), 4);
        assert!(store.devices_from_before().unwrap().is_empty());
        attach(&store, &[vec![1]], &[&[4, 9]], &[&[4, 9]]);
        let before_list = store.devices_from_before().unwrap();
        let mut names: Vec<&str> = before_list.keys().map(String::as_str).collect();
        names.sort_unstable();
        assert_eq!(names, ["browser", "phone"]);
        drop(store);
        assert!(crate::db::open(&path, before).is_err(), "no way back");
    }

    #[test]
    fn signing_out_ends_the_place_of_the_devices_from_before() {
        let (_dir, store) = store();
        store.connect_session_opened("old", "c").unwrap();
        store.pin_connect_device("old", &[4, 1]).unwrap();
        attach(&store, &[vec![1]], &[], &[]);
        assert_eq!(store.names_from_before().unwrap()[0].0, "old");
        store.detach_account(false).unwrap();
        attach(&store, &[vec![1]], &[], &[]);
        assert!(store.names_from_before().unwrap().is_empty());
        assert!(store.devices_from_before().unwrap().is_empty());
    }
    /// The service hands the phone over under the ID that a laptop from before has.
    #[test]
    fn a_device_from_before_shares_neither_name_nor_refusal_with_another_one() {
        for phone_goes in [false, true] {
            let (_dir, store) = store();
            store.connect_session_opened("laptop", "c").unwrap();
            store.pin_connect_device("laptop", &[4, 1]).unwrap();
            let name = |name: &str| {
                let names = [("laptop".to_owned(), name.to_owned())];
                store.name_connect_devices(&names).unwrap()
            };
            assert!(name("Old laptop"));
            attach(&store, &[vec![1]], &[&[4, 2]], &[&[4, 2]]);
            let phone = |id: &str| {
                let opened = store.listed_session_opened(id, "c", "Phone", &[4, 2]);
                opened.unwrap().is_some()
            };
            let laptop = || {
                let opened = store.old_session_opened("laptop", "c", &[4, 1]);
                opened.unwrap().is_some()
            };
            assert!(phone("laptop") && phone("phone") && laptop());
            assert!(!name("Phone"), "nobody signed that");
            assert_eq!(store.names_from_before().unwrap()[0].1, "Old laptop");
            let gone = if phone_goes { "phone" } else { "laptop" };
            store.refuse_connect_device(gone).unwrap();
            assert_eq!((phone("phone"), laptop()), (!phone_goes, phone_goes));
            let key = store.connect_refused().unwrap()[gone].clone();
            assert_eq!(key, Some(vec![4, if phone_goes { 2 } else { 1 }]));
            // Allowed again it is no device from before any more.
            store.allow_connect_device(gone).unwrap();
            assert_eq!((phone("phone"), laptop()), (true, phone_goes));
        }
    }

    #[test]
    fn a_choice_is_kept_only_for_a_list_that_has_it() {
        for keeps_choice in [true, false] {
            let (_dir, store) = store();
            attach(&store, &[vec![1], vec![2]], &[], &[]);
            let none = HashSet::new();
            store
                .advance_account(&TrustStep {
                    first: 1,
                    entries: &[vec![3]],
                    rejects: Some("ff"),
                    head: "dd",
                    state: AccountRowState::Attached,
                    holds: &[],
                    listed: &none,
                    ever: &none,
                })
                .unwrap();
            store.detach_account(false).unwrap();
            store
                .attach_account(&NewAccount {
                    service: "https://connect.example",
                    account_id: "u",
                    email: "a@example.test",
                    computer_id: "c",
                    list_id: "aa",
                    head: "ee",
                    epoch: 4,
                    linked_as: None,
                    keeps_choice,
                    entries: &[vec![1], vec![3]],
                    listed: &none,
                    ever: &none,
                })
                .unwrap();
            let last = store.account_last().unwrap();
            assert_eq!(last.head.as_deref(), Some("ee"));
            assert_eq!(last.chosen_head.is_some(), keeps_choice);
            assert_eq!(!store.trust_rejected().unwrap().is_empty(), keeps_choice);
        }
    }
}
