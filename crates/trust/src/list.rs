//! The list that a chain of entries makes, and the rules for the next one (`PROTOCOL.md` §17.3).

use crate::entry::{
    Body, DeviceRecord, Entry, Hash, HostRecord, KeyId, PublicKey, Read, Target, key_id,
};
use crate::{Refusal, entry};
use std::collections::{BTreeMap, BTreeSet};

/// How many devices may approve others. Every verifier enforces it, not only the service.
pub const MAX_TRUSTED: usize = 3;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Device {
    pub record: DeviceRecord,
    pub may_approve: bool,
    pub added_at: u64,
    /// The device that let it in. None for the first one and for one that came with the
    /// recovery code.
    pub added_by: Option<KeyId>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Host {
    pub record: HostRecord,
    pub added_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TrustList {
    hashes: Vec<Hash>,
    account_id: String,
    service: String,
    first_device: KeyId,
    devices: Vec<Device>,
    hosts: Vec<Host>,
    recovery_key: PublicKey,
    /// Every key that was ever in the list. None comes back.
    used: BTreeSet<PublicKey>,
    computers: BTreeSet<String>,
    epochs: BTreeMap<String, u32>,
    /// What became of the hosts that were removed: whether their agents stop.
    removed_hosts: BTreeMap<String, bool>,
    closed: Option<bool>,
}

impl TrustList {
    /// Begins a list from its first entry. The caller compares the account and the service with
    /// its own.
    pub fn start(bytes: &[u8]) -> Result<Self, Refusal> {
        let read = Entry::parse(bytes)?;
        let Body::Start {
            account_id,
            service,
            device,
            recovery_key,
        } = &read.entry.body
        else {
            return Err(Refusal::NotAStart);
        };
        if read.entry.number != 0 || read.entry.previous != [0; 32] {
            return Err(Refusal::NotAStart);
        }
        if read.entry.signer != device.id() {
            return Err(Refusal::UnknownSigner);
        }
        read.check(&device.sign_key)?;
        let mut list = Self {
            hashes: vec![read.hash],
            account_id: account_id.clone(),
            service: service.clone(),
            first_device: read.entry.signer,
            devices: Vec::new(),
            hosts: Vec::new(),
            recovery_key: *recovery_key,
            used: BTreeSet::new(),
            computers: BTreeSet::new(),
            epochs: BTreeMap::new(),
            removed_hosts: BTreeMap::new(),
            closed: None,
        };
        list.use_key(recovery_key)?;
        list.add_device(device, true, read.entry.at, None)?;
        Ok(list)
    }

    /// A whole chain from its start.
    pub fn verify<'a>(entries: impl IntoIterator<Item = &'a [u8]>) -> Result<Self, Refusal> {
        let mut entries = entries.into_iter();
        let mut list = Self::start(entries.next().ok_or(Refusal::NotAStart)?)?;
        for entry in entries {
            list.add(entry)?;
        }
        Ok(list)
    }

    /// Adds the next entry. A refused one leaves the list as it was.
    pub fn add(&mut self, bytes: &[u8]) -> Result<Entry, Refusal> {
        let read = Entry::parse(bytes)?;
        if self.closed.is_some() {
            return Err(Refusal::Closed);
        }
        if read.entry.number as usize != self.hashes.len() || read.entry.previous != self.head() {
            return Err(Refusal::NotNext);
        }
        self.check_signer(&read)?;
        let mut next = self.clone();
        next.apply(&read.entry)?;
        match next.trusted() {
            0 => return Err(Refusal::NoneTrusted),
            1..=MAX_TRUSTED => {}
            _ => return Err(Refusal::TooManyTrusted),
        }
        next.hashes.push(read.hash);
        *self = next;
        Ok(read.entry)
    }

    /// Goes on with entries from someone who may be ahead or behind. Those that are here already
    /// are passed over, and another entry in the place of one is a second branch, which nothing
    /// can make true. Returns how many were new. Those before a refused one stay.
    pub fn follow<'a>(
        &mut self,
        entries: impl IntoIterator<Item = &'a [u8]>,
    ) -> Result<usize, Refusal> {
        let before = self.hashes.len();
        for bytes in entries {
            let read = Entry::parse(bytes)?;
            match self.hashes.get(read.entry.number as usize) {
                Some(hash) if *hash == read.hash => {}
                Some(_) => return Err(Refusal::Branch),
                None => {
                    self.add(bytes)?;
                }
            }
        }
        Ok(self.hashes.len() - before)
    }

    /// The other branch, after [`Refusal::Branch`]: `held` is the whole chain that is here, `given`
    /// what someone sent. A computer that gets one lets in only devices that both lists have
    /// ([`TrustList::has_same`]) until a person there chooses (`PROTOCOL.md` §17.3).
    pub fn branch(held: &[Vec<u8>], given: &[Vec<u8>]) -> Result<Self, Refusal> {
        let first = Entry::parse(given.first().ok_or(Refusal::NotAStart)?)?;
        let common = held
            .get(..first.entry.number as usize)
            .ok_or(Refusal::NotNext)?;
        Self::verify(common.iter().chain(given).map(Vec::as_slice))
    }

    /// Whether the device is here too, with the same two keys.
    pub fn has_same(&self, device: &Device) -> bool {
        self.devices.iter().any(|known| {
            known.record.sign_key == device.record.sign_key
                && known.record.agree_key == device.record.agree_key
        })
    }

    /// The hash of the first entry. It names the list.
    pub fn id(&self) -> Hash {
        self.hashes[0]
    }

    /// The hash of the newest entry.
    pub fn head(&self) -> Hash {
        self.hashes[self.hashes.len() - 1]
    }

    pub fn len(&self) -> usize {
        self.hashes.len()
    }

    /// Never true: a list has its start.
    pub fn is_empty(&self) -> bool {
        self.hashes.is_empty()
    }

    /// Whether the list has been at this entry, so whoever names it is behind or level.
    pub fn knows(&self, hash: &Hash) -> bool {
        self.hashes.contains(hash)
    }

    pub fn account_id(&self) -> &str {
        &self.account_id
    }

    pub fn service(&self) -> &str {
        &self.service
    }

    pub fn devices(&self) -> &[Device] {
        &self.devices
    }

    pub fn hosts(&self) -> &[Host] {
        &self.hosts
    }

    pub fn device(&self, id: &KeyId) -> Option<&Device> {
        self.devices.iter().find(|device| device.record.id() == *id)
    }

    /// The device whose key opened a channel. This is what a computer asks before it answers.
    pub fn device_by_agree_key(&self, key: &[u8]) -> Option<&Device> {
        self.devices
            .iter()
            .find(|device| device.record.agree_key == key)
    }

    pub fn host(&self, computer_id: &str) -> Option<&Host> {
        self.hosts
            .iter()
            .find(|host| host.record.computer_id == computer_id)
    }

    /// Where the data of a server runs now.
    pub fn host_of_server(&self, server_id: &str) -> Option<&Host> {
        self.hosts
            .iter()
            .find(|host| host.record.server_id == server_id)
    }

    /// For a computer that was removed: whether its agents stop.
    pub fn removed_host(&self, computer_id: &str) -> Option<bool> {
        self.removed_hosts.get(computer_id).copied()
    }

    /// The epoch the next entry for this server has to have.
    pub fn next_epoch(&self, server_id: &str) -> Option<u32> {
        match self.epochs.get(server_id) {
            Some(epoch) => epoch.checked_add(1),
            None => Some(1),
        }
    }

    /// The device that began the list, which may have left since. Every recovery code of the list
    /// belongs to it ([`RecoveryKey::from_code`](crate::RecoveryKey::from_code)).
    pub fn first_device(&self) -> &KeyId {
        &self.first_device
    }

    pub fn recovery_key(&self) -> &PublicKey {
        &self.recovery_key
    }

    pub fn trusted(&self) -> usize {
        self.devices
            .iter()
            .filter(|device| device.may_approve)
            .count()
    }

    /// Set when the account was deleted: whether agents stop.
    pub fn closed(&self) -> Option<bool> {
        self.closed
    }

    /// The next entry, ready to be signed.
    pub fn next(&self, signer: KeyId, at: u64, body: Body) -> Entry {
        Entry {
            number: self.hashes.len() as u32,
            previous: self.head(),
            at,
            signer,
            body,
        }
    }

    fn check_signer(&self, read: &Read<'_>) -> Result<(), Refusal> {
        let signer = read.entry.signer;
        let key = if let Body::Recover { .. } = read.entry.body {
            // The one thing the recovery key signs, and no device signs it.
            if signer != key_id(&self.recovery_key) {
                return Err(Refusal::UnknownSigner);
            }
            self.recovery_key
        } else {
            let device = self.device(&signer).ok_or(Refusal::UnknownSigner)?;
            // Signing out needs no right: a device takes away itself and what it set up.
            let leaves = match &read.entry.body {
                Body::Remove(Target::Device(device)) => *device == signer,
                Body::Remove(Target::Host { computer_id, .. }) => self
                    .host(computer_id)
                    .is_some_and(|host| host.record.app == Some(signer)),
                _ => false,
            };
            if !device.may_approve && !leaves {
                return Err(Refusal::NotAllowed);
            }
            device.record.sign_key
        };
        read.check(&key)
    }

    fn apply(&mut self, entry: &Entry) -> Result<(), Refusal> {
        match &entry.body {
            Body::Start { .. } => return Err(Refusal::NotNext),
            Body::Device {
                device,
                may_approve,
                replaces,
            } => {
                if let Some(old) = replaces {
                    self.remove_device(old)?;
                }
                self.add_device(device, *may_approve, entry.at, Some(entry.signer))?;
            }
            Body::Host(host) => self.add_host(host, entry.at)?,
            Body::Right {
                device,
                may_approve,
            } => {
                let device = self
                    .devices
                    .iter_mut()
                    .find(|known| known.record.id() == *device)
                    .ok_or(Refusal::UnknownTarget)?;
                if device.may_approve == *may_approve {
                    return Err(Refusal::NoChange);
                }
                device.may_approve = *may_approve;
            }
            Body::Remove(Target::Device(device)) => self.remove_device(device)?,
            Body::Remove(Target::Host {
                computer_id,
                stop_agents,
            }) => {
                let at = self
                    .hosts
                    .iter()
                    .position(|host| host.record.computer_id == *computer_id)
                    .ok_or(Refusal::UnknownTarget)?;
                self.hosts.remove(at);
                self.removed_hosts.insert(computer_id.clone(), *stop_agents);
            }
            Body::Recovery { recovery_key } => self.set_recovery_key(recovery_key)?,
            Body::Recover {
                device,
                removes,
                recovery_key,
            } => {
                for old in removes {
                    self.remove_device(old)?;
                }
                self.set_recovery_key(recovery_key)?;
                self.add_device(device, true, entry.at, None)?;
            }
            Body::Close { stop_agents } => self.closed = Some(*stop_agents),
        }
        Ok(())
    }

    fn use_key(&mut self, key: &entry::PublicKey) -> Result<(), Refusal> {
        if self.used.insert(*key) {
            Ok(())
        } else {
            Err(Refusal::UsedBefore)
        }
    }

    fn set_recovery_key(&mut self, key: &PublicKey) -> Result<(), Refusal> {
        self.use_key(key)?;
        self.recovery_key = *key;
        Ok(())
    }

    fn add_device(
        &mut self,
        record: &DeviceRecord,
        may_approve: bool,
        added_at: u64,
        added_by: Option<KeyId>,
    ) -> Result<(), Refusal> {
        self.use_key(&record.sign_key)?;
        self.use_key(&record.agree_key)?;
        self.devices.push(Device {
            record: record.clone(),
            may_approve,
            added_at,
            added_by,
        });
        Ok(())
    }

    fn remove_device(&mut self, id: &KeyId) -> Result<(), Refusal> {
        let at = self
            .devices
            .iter()
            .position(|device| device.record.id() == *id)
            .ok_or(Refusal::UnknownTarget)?;
        self.devices.remove(at);
        Ok(())
    }

    /// A server that is here already moves: its new entry takes the place of the old one.
    fn add_host(&mut self, record: &HostRecord, added_at: u64) -> Result<(), Refusal> {
        if let Some(app) = &record.app
            && self.device(app).is_none()
        {
            return Err(Refusal::UnknownTarget);
        }
        if let Some(at) = self.hosts.iter().position(|host| {
            host.record.server_id == record.server_id
                && host.record.computer_id == record.computer_id
                && host.record.host_key == record.host_key
                && host.record.epoch == record.epoch
        }) {
            return self.change_host(at, record);
        }
        // A list that begins again does not know the epochs of the one before, so the first may
        // be any but 0.
        let expected = match self.epochs.get(&record.server_id) {
            Some(_) => self.next_epoch(&record.server_id),
            None => Some(record.epoch.max(1)),
        };
        if Some(record.epoch) != expected {
            return Err(Refusal::WrongEpoch);
        }
        self.use_key(&record.host_key)?;
        if !self.computers.insert(record.computer_id.clone()) {
            return Err(Refusal::UsedBefore);
        }
        self.epochs.insert(record.server_id.clone(), record.epoch);
        self.hosts
            .retain(|host| host.record.server_id != record.server_id);
        self.hosts.push(Host {
            record: record.clone(),
            added_at,
        });
        Ok(())
    }

    /// The same computer, named again: an app joins a zerohead that was there before it, and both
    /// are one installation from then on. An app that is still in the list keeps what it set up.
    fn change_host(&mut self, at: usize, record: &HostRecord) -> Result<(), Refusal> {
        let known = &self.hosts[at].record;
        if known == record {
            return Err(Refusal::NoChange);
        }
        if known.app != record.app && known.app.is_some_and(|app| self.device(&app).is_some()) {
            return Err(Refusal::NotAllowed);
        }
        self.hosts[at].record = record.clone();
        Ok(())
    }
}
