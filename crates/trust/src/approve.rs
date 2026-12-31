//! The number both screens show when a device is approved (`PROTOCOL.md` §17.5).
//!
//! The new device commits to its keys before it sees anything of the other one, so whoever sits
//! between them gets one guess in a million and cannot search for keys that match.

use crate::Refusal;
use crate::entry::{DeviceRecord, Hash, HostRecord, KeyId, Reader, Writer};
use sha2::{Digest, Sha256};

const MAX_OFFER: usize = 2048;
const COMMIT: &[u8] = b"zerohead-approve-v1-commit\0";
const NUMBER: &[u8] = b"zerohead-approve-v1-number\0";

/// What asks to be let in: an app, the zerohead that runs beside it, or a zerohead alone on a
/// computer without a screen. An app that is in the list already names itself again with the
/// zerohead it adds.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Offer {
    pub device: Option<DeviceRecord>,
    pub host: Option<HostRecord>,
}

impl Offer {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer(vec![1]);
        out.0.push(self.device.is_some().into());
        if let Some(device) = &self.device {
            out.device(device);
        }
        out.0.push(self.host.is_some().into());
        if let Some(host) = &self.host {
            out.host(host);
        }
        out.0
    }

    pub fn parse(bytes: &[u8]) -> Result<Self, Refusal> {
        if bytes.len() > MAX_OFFER {
            return Err(Refusal::Malformed);
        }
        let mut input = Reader(bytes);
        match input.byte()? {
            1 => {}
            0 => return Err(Refusal::Malformed),
            _ => return Err(Refusal::NewerVersion),
        }
        let device = if input.flag()? {
            Some(input.device()?)
        } else {
            None
        };
        let host = if input.flag()? {
            Some(input.host()?)
        } else {
            None
        };
        if !input.0.is_empty() || (device.is_none() && host.is_none()) {
            return Err(Refusal::Malformed);
        }
        Ok(Self { device, host })
    }
}

/// What the new device sends first. `random` is 32 fresh bytes that it keeps until the other side
/// has sent its own.
pub fn commitment(offer: &[u8], random: &[u8; 32]) -> Hash {
    Sha256::new()
        .chain_update(COMMIT)
        .chain_update(random)
        .chain_update(offer)
        .finalize()
        .into()
}

/// What the device that approves answers with.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Approval {
    pub random: [u8; 32],
    pub list_id: Hash,
    pub head: Hash,
    pub approver: KeyId,
}

/// Six digits. The one that approves must check [`commitment`] before it shows them.
pub fn approval_number(offer: &[u8], random: &[u8; 32], approval: &Approval) -> String {
    let hash = Sha256::new()
        .chain_update(NUMBER)
        .chain_update(random)
        .chain_update(approval.random)
        .chain_update(approval.list_id)
        .chain_update(approval.head)
        .chain_update(approval.approver)
        .chain_update(offer)
        .finalize();
    let number = hash[..8]
        .iter()
        .fold(0u64, |number, byte| number << 8 | u64::from(*byte));
    format!("{:06}", number % 1_000_000)
}
