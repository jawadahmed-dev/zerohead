//! The trust list of an account (`connect/PROTOCOL.md` §17): which apps and computers belong
//! together, as a chain of signed entries. Pure: no network, no clock, no storage.
//!
//! The same rules are in `mobile/shared` (`trust/`) and in `connect/src/trust/`. All three are
//! held to `connect/protocol/vectors/trust-list.json`, so a change here is a change there.

mod approve;
mod entry;
mod list;
mod recovery;

pub use approve::{Approval, Offer, approval_number, commitment};
pub use entry::{
    Body, DeviceRecord, Entry, Hash, HostRecord, KeyId, PublicKey, Target, key_id, sign, signed,
};
pub use list::{Device, Host, MAX_TRUSTED, TrustList};
pub use recovery::{RecoveryKey, new_recovery_code};

/// Why an entry, or a chain of them, is refused. [`Refusal::code`] is the name in the vectors.
#[derive(Debug, Clone, Copy, PartialEq, Eq, thiserror::Error)]
pub enum Refusal {
    #[error("the entry cannot be read")]
    Malformed,
    #[error("the entry is of a newer version")]
    NewerVersion,
    #[error("a list begins with one start entry")]
    NotAStart,
    #[error("the account of this list was deleted")]
    Closed,
    #[error("the entry does not follow the newest one")]
    NotNext,
    #[error("the list has another entry at this place")]
    Branch,
    #[error("the signer is not in the list")]
    UnknownSigner,
    #[error("the signer may not do this")]
    NotAllowed,
    #[error("the signature is wrong")]
    BadSignature,
    #[error("the entry names something that is not in the list")]
    UnknownTarget,
    #[error("a key or name was used before")]
    UsedBefore,
    #[error("the epoch of the computer is not the next one")]
    WrongEpoch,
    #[error("the entry changes nothing")]
    NoChange,
    #[error("at most three devices may approve")]
    TooManyTrusted,
    #[error("one device that may approve has to stay")]
    NoneTrusted,
}

impl Refusal {
    pub fn code(self) -> &'static str {
        match self {
            Self::Malformed => "malformed",
            Self::NewerVersion => "newer_version",
            Self::NotAStart => "not_a_start",
            Self::Closed => "closed",
            Self::NotNext => "not_next",
            Self::Branch => "branch",
            Self::UnknownSigner => "unknown_signer",
            Self::NotAllowed => "not_allowed",
            Self::BadSignature => "bad_signature",
            Self::UnknownTarget => "unknown_target",
            Self::UsedBefore => "used_before",
            Self::WrongEpoch => "wrong_epoch",
            Self::NoChange => "no_change",
            Self::TooManyTrusted => "too_many_trusted",
            Self::NoneTrusted => "none_trusted",
        }
    }
}
