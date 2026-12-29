//! zerohead Connect devices: their place in the device list, the public key pinned for each, and
//! the owner's refusals. The link itself (credential and keys) is not in the database; the server
//! keeps it in a private file.

use std::collections::HashMap;

use rusqlite::{OptionalExtension, params};
use zerohead_core::{Device, DeviceId, now_ms};

use crate::Result;
use crate::instance::{Store, device_from_row};

/// The name a Connect device has until the service tells the computer its registered name.
pub const UNNAMED_CONNECT_DEVICE: &str = "Connect device";

/// One row of `connect_devices`, with its entry in the device list if it has one.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StoredConnectDevice {
    pub connect_device_id: String,
    pub device_id: Option<DeviceId>,
    pub name: String,
    pub refused: bool,
    pub first_seen_at: i64,
    pub last_seen_at: Option<i64>,
}

impl Store {
    /// Every pinned device key, by Connect device ID. The key of a device that was ever in a trust
    /// list is no pin: that list decides about it.
    pub fn connect_pins(&self) -> Result<HashMap<String, Vec<u8>>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT connect_device_id, public_key FROM connect_devices
             WHERE public_key IS NOT NULL AND listed_key IS NULL",
        )?;
        let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Pins a device's key unless one is pinned already. A pin never changes.
    pub fn pin_connect_device(&self, connect_device_id: &str, public_key: &[u8]) -> Result<()> {
        let now = now_ms();
        self.conn().execute(
            "INSERT INTO connect_devices (connect_device_id, name, public_key, first_seen_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?4)
             ON CONFLICT (connect_device_id) DO UPDATE SET
                 public_key = COALESCE(connect_devices.public_key, excluded.public_key),
                 updated_at = excluded.updated_at",
            params![connect_device_id, UNNAMED_CONNECT_DEVICE, public_key, now],
        )?;
        Ok(())
    }

    /// The Connect devices the owner refused, each with its key when it is known. The service
    /// gives out the IDs, so a refusal holds for the key under any other ID too.
    pub fn connect_refused(&self) -> Result<HashMap<String, Option<Vec<u8>>>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT connect_device_id, COALESCE(listed_key, public_key) FROM connect_devices
             WHERE refused_at IS NOT NULL",
        )?;
        let rows = statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The key a Connect device has here. A device from before is known by its own, also when the
    /// service handed another one over under its ID.
    pub fn connect_device_key(&self, connect_device_id: &str) -> Result<Option<Vec<u8>>> {
        let key = self.conn().query_row(
            "SELECT COALESCE(before_key, listed_key, public_key) FROM connect_devices
             WHERE connect_device_id = ?1",
            [connect_device_id],
            |row| row.get(0),
        );
        Ok(key.optional()?.flatten())
    }

    /// Records a session the link accepted for a Connect device, under the link to
    /// `computer_id`, and returns its entry in the device list, creating it on first use. `None`
    /// when the owner refused the device: the check and the entry are one transaction, so a
    /// refusal can't slip in between.
    pub fn connect_session_opened(
        &self,
        connect_device_id: &str,
        computer_id: &str,
    ) -> Result<Option<Device>> {
        self.session_opened(connect_device_id, computer_id, None, false)
    }

    /// The same for a device from before the list, which has this key. `None` also when it has no
    /// such place here any more.
    pub fn old_session_opened(
        &self,
        connect_device_id: &str,
        computer_id: &str,
        key: &[u8],
    ) -> Result<Option<Device>> {
        self.session_opened(connect_device_id, computer_id, Some(key), true)
    }

    /// `key` is the one the device came with, when that is not simply the one that is known.
    pub(crate) fn session_opened(
        &self,
        connect_device_id: &str,
        computer_id: &str,
        key: Option<&[u8]>,
        from_before: bool,
    ) -> Result<Option<Device>> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction()?;
        if from_before {
            let has_place: bool = tx.query_row(
                "SELECT EXISTS (SELECT 1 FROM connect_devices
                     WHERE connect_device_id = ?1 AND before_key = ?2)",
                params![connect_device_id, key],
                |row| row.get(0),
            )?;
            if !has_place {
                return Ok(None);
            }
        }
        tx.execute(
            "INSERT INTO connect_devices (connect_device_id, name, first_seen_at, last_seen_at, updated_at, computer_id)
             VALUES (?1, ?2, ?3, ?3, ?3, ?4)
             ON CONFLICT (connect_device_id) DO UPDATE SET
                 last_seen_at = excluded.last_seen_at, updated_at = excluded.updated_at,
                 computer_id = excluded.computer_id",
            params![connect_device_id, UNNAMED_CONNECT_DEVICE, now, computer_id],
        )?;
        let (name, refused): (String, bool) = tx.query_row(
            "SELECT name, EXISTS (
                 SELECT 1 FROM connect_devices other WHERE other.refused_at IS NOT NULL AND (
                     other.connect_device_id = mine.connect_device_id
                     OR COALESCE(other.listed_key, other.public_key)
                        = COALESCE(?2, mine.listed_key, mine.public_key)))
             FROM connect_devices mine WHERE connect_device_id = ?1",
            params![connect_device_id, key],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;
        if refused {
            return Ok(None);
        }
        tx.execute(
            "INSERT INTO devices (id, name, token_hash, last_seen_at, created_at, updated_at, connect_device_id)
             VALUES (?1, ?2, ?3, ?4, ?4, ?4, ?5)
             ON CONFLICT (connect_device_id) DO UPDATE SET
                 last_seen_at = excluded.last_seen_at, updated_at = excluded.updated_at",
            params![
                DeviceId::new().as_str(),
                name,
                format!("connect:{connect_device_id}"),
                now,
                connect_device_id
            ],
        )?;
        let device = tx.query_row(
            "SELECT * FROM devices WHERE connect_device_id = ?1",
            [connect_device_id],
            device_from_row,
        )?;
        tx.commit()?;
        Ok(Some(device))
    }

    /// Notes that a Connect device was seen now (a session of it ended).
    pub fn connect_device_seen(&self, connect_device_id: &str) -> Result<()> {
        let now = now_ms();
        let conn = self.conn();
        conn.execute(
            "UPDATE connect_devices SET last_seen_at = ?2, updated_at = ?2 WHERE connect_device_id = ?1",
            params![connect_device_id, now],
        )?;
        conn.execute(
            "UPDATE devices SET last_seen_at = ?2, updated_at = ?2 WHERE connect_device_id = ?1",
            params![connect_device_id, now],
        )?;
        Ok(())
    }

    /// Stores the names the service gave for these devices, in both tables. Only devices this
    /// computer already knows are touched. Returns whether anything changed.
    /// A device from before the list and a refused one keep the name they have: a person goes by it
    /// to turn one away or to let it in again, and nobody signed the new one.
    pub fn name_connect_devices(&self, names: &[(String, String)]) -> Result<bool> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction()?;
        let mut changed = 0;
        for (connect_device_id, name) in names {
            let name: String = name.trim().chars().take(100).collect();
            if name.is_empty() {
                continue;
            }
            changed += tx.execute(
                "UPDATE connect_devices SET name = ?2, updated_at = ?3
                 WHERE connect_device_id = ?1 AND name <> ?2
                   AND (name = ?4 OR (before_key IS NULL AND refused_at IS NULL))",
                params![connect_device_id, name, now, UNNAMED_CONNECT_DEVICE],
            )?;
            changed += tx.execute(
                "UPDATE devices SET name = ?2, updated_at = ?3
                 WHERE connect_device_id = ?1 AND name <> ?2 AND EXISTS (
                     SELECT 1 FROM connect_devices known
                     WHERE known.connect_device_id = ?1 AND known.name = ?2)",
                params![connect_device_id, name, now],
            )?;
        }
        tx.commit()?;
        Ok(changed > 0)
    }

    /// Refuses a Connect device on this computer and removes it from the device list (its push
    /// subscriptions go with it). A device never seen is remembered as refused all the same.
    /// Returns the device-list entry that was removed, so its connections can be closed.
    pub fn refuse_connect_device(&self, connect_device_id: &str) -> Result<Option<DeviceId>> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction()?;
        tx.execute(
            "INSERT INTO connect_devices (connect_device_id, name, refused_at, first_seen_at, updated_at)
             VALUES (?1, ?2, ?3, ?3, ?3)
             ON CONFLICT (connect_device_id) DO UPDATE SET
                 refused_at = COALESCE(connect_devices.refused_at, excluded.refused_at),
                 -- One from before is refused with its own key, not with that of a device which the
                 -- service handed over under its ID.
                 listed_key = CASE WHEN before_key IS NULL THEN listed_key END,
                 before_key = NULL, updated_at = excluded.updated_at",
            params![connect_device_id, UNNAMED_CONNECT_DEVICE, now],
        )?;
        let removed: Option<String> = tx
            .query_row(
                "SELECT id FROM devices WHERE connect_device_id = ?1",
                [connect_device_id],
                |row| row.get(0),
            )
            .optional()?;
        tx.execute(
            "DELETE FROM devices WHERE connect_device_id = ?1",
            [connect_device_id],
        )?;
        tx.commit()?;
        Ok(removed.map(DeviceId::from))
    }

    /// Marks the Connect device behind a device-list entry as refused, without removing the
    /// entry. Returns its Connect ID; `None` for a paired device.
    pub fn refuse_connect_device_of(&self, device_id: &DeviceId) -> Result<Option<String>> {
        let connect_device_id: Option<Option<String>> = self
            .conn()
            .query_row(
                "SELECT connect_device_id FROM devices WHERE id = ?1",
                [device_id.as_str()],
                |row| row.get(0),
            )
            .optional()?;
        let Some(Some(connect_device_id)) = connect_device_id else {
            return Ok(None);
        };
        let now = now_ms();
        self.conn().execute(
            "UPDATE connect_devices
             SET refused_at = COALESCE(refused_at, ?2),
                 listed_key = CASE WHEN before_key IS NULL THEN listed_key END,
                 before_key = NULL, updated_at = ?2
             WHERE connect_device_id = ?1",
            params![connect_device_id, now],
        )?;
        Ok(Some(connect_device_id))
    }

    /// Forgets a Connect device altogether: its pinned key, its refusal and its entry in the list.
    /// For a device the service has deleted (a paired one the owner removed), whose credential no
    /// longer works anywhere, so there is nothing left to refuse. Returns the removed list entry.
    /// The refusal of a device that was in a trust list stays: only that list can take its key
    /// away, whatever the service says.
    pub fn forget_connect_device(&self, connect_device_id: &str) -> Result<Option<DeviceId>> {
        let mut conn = self.conn();
        let tx = conn.transaction()?;
        let removed: Option<String> = tx
            .query_row(
                "SELECT id FROM devices WHERE connect_device_id = ?1",
                [connect_device_id],
                |row| row.get(0),
            )
            .optional()?;
        tx.execute(
            "DELETE FROM devices WHERE connect_device_id = ?1",
            [connect_device_id],
        )?;
        tx.execute(
            "DELETE FROM connect_devices WHERE connect_device_id = ?1 AND listed_key IS NULL",
            [connect_device_id],
        )?;
        tx.commit()?;
        Ok(removed.map(DeviceId::from))
    }

    /// Lifts a refusal, under every ID its key had. `false` if this computer has no record of the
    /// device.
    pub fn allow_connect_device(&self, connect_device_id: &str) -> Result<bool> {
        let changed = self.conn().execute(
            "UPDATE connect_devices SET refused_at = NULL, updated_at = ?2
             WHERE connect_device_id = ?1 OR COALESCE(listed_key, public_key) = (
                 SELECT COALESCE(listed_key, public_key) FROM connect_devices
                 WHERE connect_device_id = ?1)",
            params![connect_device_id, now_ms()],
        )?;
        Ok(changed > 0)
    }

    /// Removes every Connect device from the device list (on unlinking), keeping pins and
    /// refusals. Returns the removed entries.
    pub fn remove_connect_devices_from_list(&self) -> Result<Vec<DeviceId>> {
        let mut conn = self.conn();
        let tx = conn.transaction()?;
        let removed = {
            let mut statement =
                tx.prepare("SELECT id FROM devices WHERE connect_device_id IS NOT NULL")?;
            let rows = statement.query_map([], |row| row.get::<_, String>(0))?;
            rows.collect::<rusqlite::Result<Vec<_>>>()?
        };
        tx.execute(
            "DELETE FROM devices WHERE connect_device_id IS NOT NULL",
            [],
        )?;
        tx.commit()?;
        Ok(removed.into_iter().map(DeviceId::from).collect())
    }

    /// The Connect devices worth showing, oldest first: those that connected under the link to
    /// `computer_id` (none when nothing is linked), and every refused one whatever link it came
    /// from, so the owner can still allow it. A device of an earlier link that was never refused
    /// is left out: it can't connect, and its name belongs to that link's account.
    pub fn list_connect_devices(
        &self,
        computer_id: Option<&str>,
    ) -> Result<Vec<StoredConnectDevice>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT c.connect_device_id, d.id, c.name, c.refused_at, c.first_seen_at, c.last_seen_at
             FROM connect_devices c LEFT JOIN devices d ON d.connect_device_id = c.connect_device_id
             WHERE c.refused_at IS NOT NULL OR (?1 IS NOT NULL AND c.computer_id = ?1)
             ORDER BY c.first_seen_at, c.connect_device_id",
        )?;
        let rows = statement.query_map([computer_id], |row| {
            Ok(StoredConnectDevice {
                connect_device_id: row.get(0)?,
                device_id: row.get::<_, Option<String>>(1)?.map(DeviceId::from),
                name: row.get(2)?,
                refused: row.get::<_, Option<i64>>(3)?.is_some(),
                first_seen_at: row.get(4)?,
                last_seen_at: row.get(5)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store() -> (tempfile::TempDir, Store) {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        (dir, store)
    }

    #[test]
    fn a_connect_device_joins_the_device_list_and_cannot_sign_in_with_a_token() {
        let (_dir, store) = store();
        let device = store
            .connect_session_opened("phone-1", "computer-1")
            .unwrap()
            .unwrap();
        assert_eq!(device.connect_device_id.as_deref(), Some("phone-1"));
        assert_eq!(device.name, UNNAMED_CONNECT_DEVICE);
        assert!(device.last_seen_at.is_some());
        let again = store
            .connect_session_opened("phone-1", "computer-1")
            .unwrap()
            .unwrap();
        assert_eq!(again.id, device.id, "one entry per device");
        assert_eq!(store.list_devices().unwrap().len(), 1);
        assert!(store.device_for_token("connect:phone-1").unwrap().is_none());

        assert!(
            store
                .name_connect_devices(&[("phone-1".into(), "Alice's phone".into())])
                .unwrap()
        );
        assert!(
            !store
                .name_connect_devices(&[("phone-1".into(), "Alice's phone".into())])
                .unwrap()
        );
        assert_eq!(store.list_devices().unwrap()[0].name, "Alice's phone");
    }

    #[test]
    fn a_refusal_removes_the_entry_survives_revoke_and_unlink_and_can_be_lifted() {
        let (_dir, store) = store();
        let device = store
            .connect_session_opened("phone-1", "computer-1")
            .unwrap()
            .unwrap();
        store.pin_connect_device("phone-1", &[4, 1, 2]).unwrap();
        store.pin_connect_device("phone-1", &[4, 9, 9]).unwrap();
        assert_eq!(
            store.connect_pins().unwrap()["phone-1"],
            vec![4, 1, 2],
            "a pin never changes"
        );

        assert_eq!(
            store.refuse_connect_device("phone-1").unwrap(),
            Some(device.id.clone())
        );
        assert!(!store.device_exists(&device.id).unwrap());
        assert!(
            store
                .connect_session_opened("phone-1", "computer-1")
                .unwrap()
                .is_none()
        );
        assert!(store.connect_refused().unwrap().contains_key("phone-1"));
        assert_eq!(store.remove_connect_devices_from_list().unwrap(), vec![]);
        assert!(store.connect_refused().unwrap().contains_key("phone-1"));

        assert!(store.allow_connect_device("phone-1").unwrap());
        assert!(
            store
                .connect_session_opened("phone-1", "computer-1")
                .unwrap()
                .is_some()
        );
        assert!(!store.allow_connect_device("never-seen").unwrap());
        assert_eq!(store.refuse_connect_device("never-seen").unwrap(), None);
        let listed = store.list_connect_devices(Some("computer-1")).unwrap();
        assert_eq!(listed.len(), 2);
        assert!(
            listed
                .iter()
                .any(|d| d.connect_device_id == "never-seen" && d.refused)
        );
        assert_eq!(store.connect_pins().unwrap()["phone-1"], vec![4, 1, 2]);
    }

    #[test]
    fn a_refusal_is_of_the_key_and_not_only_of_the_id() {
        let (_dir, store) = store();
        let open = |id: &str| {
            let opened = store.listed_session_opened(id, "computer-1", "Pixel", &[4, 1]);
            opened.unwrap().is_some()
        };
        assert!(open("phone-1"));
        store.refuse_connect_device("phone-1").unwrap();
        assert!(!open("phone-2"), "the same key under another ID");
        // Another key under the refused ID does not make the refused one free.
        let other = store.listed_session_opened("phone-1", "computer-1", "Pixel", &[4, 2]);
        assert!(other.unwrap().is_none());
        assert_eq!(
            store.connect_refused().unwrap()["phone-1"],
            Some(vec![4, 1])
        );
        // Nor does the service, by saying that it deleted the device.
        store.forget_connect_device("phone-1").unwrap();
        assert!(!open("phone-1") && !open("phone-2"));
        assert!(store.allow_connect_device("phone-2").unwrap());
        assert!(open("phone-1") && open("phone-2"));
    }

    #[test]
    fn revoking_a_connect_entry_refuses_it_and_unlinking_empties_the_list() {
        let (_dir, store) = store();
        let device = store
            .connect_session_opened("phone-1", "computer-1")
            .unwrap()
            .unwrap();
        let (paired, _) = store.add_device("Laptop").unwrap();
        assert_eq!(store.refuse_connect_device_of(&paired.id).unwrap(), None);
        assert_eq!(
            store
                .refuse_connect_device_of(&device.id)
                .unwrap()
                .as_deref(),
            Some("phone-1")
        );
        assert!(store.connect_refused().unwrap().contains_key("phone-1"));
        store.allow_connect_device("phone-1").unwrap();
        assert_eq!(
            store.remove_connect_devices_from_list().unwrap(),
            vec![device.id]
        );
        assert_eq!(store.list_devices().unwrap(), vec![paired]);
    }

    #[test]
    fn the_list_holds_the_current_links_devices_and_every_refused_one() {
        let (_dir, store) = store();
        store
            .connect_session_opened("old-phone", "computer-1")
            .unwrap();
        store
            .connect_session_opened("old-tablet", "computer-1")
            .unwrap();
        store.refuse_connect_device("old-tablet").unwrap();
        store
            .connect_session_opened("new-phone", "computer-2")
            .unwrap();
        // Sorted here: devices seen in the same millisecond list in name order.
        let ids = |computer: Option<&str>| -> Vec<String> {
            let mut ids: Vec<String> = store
                .list_connect_devices(computer)
                .unwrap()
                .into_iter()
                .map(|device| device.connect_device_id)
                .collect();
            ids.sort();
            ids
        };
        assert_eq!(ids(Some("computer-2")), vec!["new-phone", "old-tablet"]);
        assert_eq!(ids(Some("computer-1")), vec!["old-phone", "old-tablet"]);
        assert_eq!(ids(None), vec!["old-tablet"], "unlinked: only the refused");
    }
}
