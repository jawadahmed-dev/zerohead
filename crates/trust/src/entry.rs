//! One entry as bytes (`PROTOCOL.md` §17.2). Everything is read from the bytes that were signed,
//! and nothing is ever encoded again to check it.

use crate::Refusal;
use p256::ecdsa::{Signature, SigningKey, VerifyingKey, signature::Signer, signature::Verifier};
use sha2::{Digest, Sha256};

pub type Hash = [u8; 32];
/// The SHA-256 of a public signing key. It names a device in the list.
pub type KeyId = [u8; 32];
/// An uncompressed P-256 point: `0x04 || X || Y`.
pub type PublicKey = [u8; 65];

/// What every signature begins with, so that no signature made for something else fits here.
const LABEL: &[u8] = b"zerohead-trust-v1\0";
const VERSION: u8 = 1;
const SIGNATURE: usize = 64;
const MAX_ENTRY: usize = 8192;
const MAX_TEXT: usize = 128;
/// A time or a number that JavaScript can hold exactly.
const MAX_NUMBER: u64 = 0x1f_ffff_ffff_ffff;

const START: u8 = 1;
const DEVICE: u8 = 2;
const HOST: u8 = 3;
const RIGHT: u8 = 4;
const REMOVE: u8 = 5;
const RECOVERY: u8 = 6;
const RECOVER: u8 = 7;
const CLOSE: u8 = 8;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeviceRecord {
    pub sign_key: PublicKey,
    /// For the encrypted channel (§7).
    pub agree_key: PublicKey,
    pub name: String,
    /// `windows`, `android` and so on. Only shown.
    pub platform: String,
}

impl DeviceRecord {
    pub fn id(&self) -> KeyId {
        key_id(&self.sign_key)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HostRecord {
    /// Belongs to the data, and goes with it to another computer.
    pub server_id: String,
    pub host_key: PublicKey,
    /// What the service calls this computer.
    pub computer_id: String,
    /// Which of the computers that had this data runs it now: the highest.
    pub epoch: u32,
    pub name: String,
    pub platform: String,
    /// The app that set this computer up. Both count as one device.
    pub app: Option<KeyId>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Target {
    Device(KeyId),
    Host {
        computer_id: String,
        stop_agents: bool,
    },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Body {
    Start {
        account_id: String,
        service: String,
        device: DeviceRecord,
        recovery_key: PublicKey,
    },
    Device {
        device: DeviceRecord,
        may_approve: bool,
        replaces: Option<KeyId>,
    },
    Host(HostRecord),
    Right {
        device: KeyId,
        may_approve: bool,
    },
    Remove(Target),
    Recovery {
        recovery_key: PublicKey,
    },
    Recover {
        device: DeviceRecord,
        removes: Vec<KeyId>,
        recovery_key: PublicKey,
    },
    Close {
        stop_agents: bool,
    },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    /// 0 for the start, then one more each time.
    pub number: u32,
    /// The hash of the entry before. Zeros for the start.
    pub previous: Hash,
    /// Unix milliseconds, as the signer's clock had it. Only shown, never a rule.
    pub at: u64,
    pub signer: KeyId,
    pub body: Body,
}

pub fn key_id(sign_key: &PublicKey) -> KeyId {
    Sha256::digest(sign_key).into()
}

impl Entry {
    /// The bytes to sign. A signing key in hardware signs [`Entry::message`] and gives [`signed`]
    /// the result.
    pub fn payload(&self) -> Vec<u8> {
        let mut out = Writer(vec![VERSION, self.kind()]);
        out.0.extend(self.number.to_be_bytes());
        out.0.extend(self.previous);
        out.0.extend(self.at.to_be_bytes());
        out.0.extend(self.signer);
        match &self.body {
            Body::Start {
                account_id,
                service,
                device,
                recovery_key,
            } => {
                out.text(account_id);
                out.text(service);
                out.device(device);
                out.0.extend(recovery_key);
            }
            Body::Device {
                device,
                may_approve,
                replaces,
            } => {
                out.device(device);
                out.flag(*may_approve);
                out.optional(replaces.as_ref());
            }
            Body::Host(host) => out.host(host),
            Body::Right {
                device,
                may_approve,
            } => {
                out.0.extend(device);
                out.flag(*may_approve);
            }
            Body::Remove(Target::Device(device)) => {
                out.0.push(1);
                out.0.extend(device);
            }
            Body::Remove(Target::Host {
                computer_id,
                stop_agents,
            }) => {
                out.0.push(2);
                out.text(computer_id);
                out.flag(*stop_agents);
            }
            Body::Recovery { recovery_key } => out.0.extend(recovery_key),
            Body::Recover {
                device,
                removes,
                recovery_key,
            } => {
                out.device(device);
                out.0.push(removes.len().min(255) as u8);
                for id in removes {
                    out.0.extend(id);
                }
                out.0.extend(recovery_key);
            }
            Body::Close { stop_agents } => out.flag(*stop_agents),
        }
        out.0
    }

    /// What is signed for a payload. Its SHA-256 is the hash of the entry.
    pub fn message(payload: &[u8]) -> Vec<u8> {
        [LABEL, payload].concat()
    }

    fn kind(&self) -> u8 {
        match self.body {
            Body::Start { .. } => START,
            Body::Device { .. } => DEVICE,
            Body::Host(_) => HOST,
            Body::Right { .. } => RIGHT,
            Body::Remove(_) => REMOVE,
            Body::Recovery { .. } => RECOVERY,
            Body::Recover { .. } => RECOVER,
            Body::Close { .. } => CLOSE,
        }
    }

    pub fn parse(bytes: &[u8]) -> Result<Read<'_>, Refusal> {
        if bytes.len() > MAX_ENTRY || bytes.len() <= SIGNATURE {
            return Err(Refusal::Malformed);
        }
        let (payload, signature) = bytes.split_at(bytes.len() - SIGNATURE);
        if payload[0] == 0 {
            return Err(Refusal::Malformed);
        }
        if payload[0] > VERSION {
            return Err(Refusal::NewerVersion);
        }
        let mut input = Reader(&payload[1..]);
        let kind = input.byte()?;
        let number = u32::from_be_bytes(input.array()?);
        let previous = input.array()?;
        let at = u64::from_be_bytes(input.array()?);
        if at > MAX_NUMBER {
            return Err(Refusal::Malformed);
        }
        let signer = input.array()?;
        let body = match kind {
            START => Body::Start {
                account_id: input.ascii()?,
                service: input.ascii()?,
                device: input.device()?,
                recovery_key: input.point()?,
            },
            DEVICE => Body::Device {
                device: input.device()?,
                may_approve: input.flag()?,
                replaces: input.optional()?,
            },
            HOST => Body::Host(input.host()?),
            RIGHT => Body::Right {
                device: input.array()?,
                may_approve: input.flag()?,
            },
            REMOVE => Body::Remove(match input.byte()? {
                1 => Target::Device(input.array()?),
                2 => Target::Host {
                    computer_id: input.ascii()?,
                    stop_agents: input.flag()?,
                },
                _ => return Err(Refusal::Malformed),
            }),
            RECOVERY => Body::Recovery {
                recovery_key: input.point()?,
            },
            RECOVER => {
                let device = input.device()?;
                let count = input.byte()?;
                let mut removes = Vec::new();
                for _ in 0..count {
                    removes.push(input.array()?);
                }
                Body::Recover {
                    device,
                    removes,
                    recovery_key: input.point()?,
                }
            }
            CLOSE => Body::Close {
                stop_agents: input.flag()?,
            },
            _ => return Err(Refusal::Malformed),
        };
        if !input.0.is_empty() {
            return Err(Refusal::Malformed);
        }
        let message = Entry::message(payload);
        Ok(Read {
            hash: Sha256::digest(&message).into(),
            entry: Entry {
                number,
                previous,
                at,
                signer,
                body,
            },
            message,
            signature,
        })
    }
}

/// An entry that can be read. Whether it is true is for the list to say.
pub struct Read<'a> {
    pub entry: Entry,
    /// Of what was signed, without the signature, which can be written in two ways.
    pub hash: Hash,
    message: Vec<u8>,
    signature: &'a [u8],
}

impl Read<'_> {
    pub(crate) fn check(&self, key: &PublicKey) -> Result<(), Refusal> {
        let key = VerifyingKey::from_sec1_bytes(key).map_err(|_| Refusal::BadSignature)?;
        let signature = Signature::from_slice(self.signature).map_err(|_| Refusal::BadSignature)?;
        key.verify(&self.message, &signature)
            .map_err(|_| Refusal::BadSignature)
    }
}

/// The entry as it is stored and sent: what was signed, then `r || s`.
pub fn signed(payload: &[u8], signature: &[u8; SIGNATURE]) -> Vec<u8> {
    [payload, signature].concat()
}

pub fn sign(entry: &Entry, key: &SigningKey) -> Vec<u8> {
    let payload = entry.payload();
    let signature: Signature = key.sign(&Entry::message(&payload));
    signed(&payload, &signature.to_bytes().into())
}

pub(crate) struct Writer(pub Vec<u8>);

impl Writer {
    pub fn text(&mut self, text: &str) {
        let length = u16::try_from(text.len()).unwrap_or(u16::MAX);
        self.0.extend(length.to_be_bytes());
        self.0.extend(text.as_bytes());
    }

    fn flag(&mut self, flag: bool) {
        self.0.push(flag.into());
    }

    fn optional(&mut self, id: Option<&KeyId>) {
        self.flag(id.is_some());
        self.0.extend(id.into_iter().flatten());
    }

    pub fn device(&mut self, device: &DeviceRecord) {
        self.0.extend(device.sign_key);
        self.0.extend(device.agree_key);
        self.text(&device.name);
        self.text(&device.platform);
    }

    pub fn host(&mut self, host: &HostRecord) {
        self.text(&host.server_id);
        self.0.extend(host.host_key);
        self.text(&host.computer_id);
        self.0.extend(host.epoch.to_be_bytes());
        self.text(&host.name);
        self.text(&host.platform);
        self.optional(host.app.as_ref());
    }
}

pub(crate) struct Reader<'a>(pub &'a [u8]);

impl Reader<'_> {
    fn take(&mut self, count: usize) -> Result<&[u8], Refusal> {
        let (taken, rest) = self.0.split_at_checked(count).ok_or(Refusal::Malformed)?;
        self.0 = rest;
        Ok(taken)
    }

    fn array<const N: usize>(&mut self) -> Result<[u8; N], Refusal> {
        self.take(N)?.try_into().map_err(|_| Refusal::Malformed)
    }

    pub fn byte(&mut self) -> Result<u8, Refusal> {
        Ok(self.array::<1>()?[0])
    }

    pub fn flag(&mut self) -> Result<bool, Refusal> {
        match self.byte()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Refusal::Malformed),
        }
    }

    fn optional(&mut self) -> Result<Option<KeyId>, Refusal> {
        Ok(if self.flag()? {
            Some(self.array()?)
        } else {
            None
        })
    }

    /// 1 to 128 bytes of UTF-8 with no control characters.
    fn text(&mut self) -> Result<String, Refusal> {
        let length = u16::from_be_bytes(self.array()?) as usize;
        if length == 0 || length > MAX_TEXT {
            return Err(Refusal::Malformed);
        }
        let text = std::str::from_utf8(self.take(length)?).map_err(|_| Refusal::Malformed)?;
        if text.chars().any(char::is_control) {
            return Err(Refusal::Malformed);
        }
        Ok(text.to_owned())
    }

    /// An ID or an address: visible ASCII only, so that two that look the same are the same.
    fn ascii(&mut self) -> Result<String, Refusal> {
        let text = self.text()?;
        if text.bytes().all(|byte| byte.is_ascii_graphic()) {
            Ok(text)
        } else {
            Err(Refusal::Malformed)
        }
    }

    fn point(&mut self) -> Result<PublicKey, Refusal> {
        let point: PublicKey = self.array()?;
        if point[0] != 4 || VerifyingKey::from_sec1_bytes(&point).is_err() {
            return Err(Refusal::Malformed);
        }
        Ok(point)
    }

    pub fn device(&mut self) -> Result<DeviceRecord, Refusal> {
        Ok(DeviceRecord {
            sign_key: self.point()?,
            agree_key: self.point()?,
            name: self.text()?,
            platform: self.ascii()?,
        })
    }

    pub fn host(&mut self) -> Result<HostRecord, Refusal> {
        Ok(HostRecord {
            server_id: self.ascii()?,
            host_key: self.point()?,
            computer_id: self.ascii()?,
            epoch: u32::from_be_bytes(self.array()?),
            name: self.text()?,
            platform: self.ascii()?,
            app: self.optional()?,
        })
    }
}
