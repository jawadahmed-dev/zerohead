//! The approval password, for a computer that has neither Windows Hello nor Touch ID.

use argon2::{Algorithm, Argon2, Block, Params, Version};
use p256::ecdsa::SigningKey;
use zeroize::{Zeroize as _, Zeroizing};

use crate::file::{Bytes, Key, KeyFile, Protection, Tries};
use crate::protocol::{Detail, Failure};
use crate::sealed::{self, SealingKey};

const MIN_CHARACTERS: usize = 10;
pub(crate) const MAX_BYTES: usize = 1024;

/// Argon2id with one lane, because this code uses one processor and more lanes would only help
/// someone who guesses.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Cost {
    pub(crate) memory_kib: u32,
    pub(crate) passes: u32,
}

impl Cost {
    /// About a second on a computer of 2026. RFC 9106 §4 asks for at least 64 MiB and three
    /// passes where memory is short.
    pub(crate) const STRONG: Self = Self {
        memory_kib: 256 * 1024,
        passes: 4,
    };

    /// A changed file must not make this program take all memory or never end.
    fn sane(self) -> bool {
        self.memory_kib <= 1024 * 1024 && self.passes <= 16
    }
}

/// Whether it may be a new password. Long enough, and nothing in it that another keyboard or a
/// field with one line would lose.
pub(crate) fn acceptable(password: &[u8]) -> bool {
    std::str::from_utf8(password).is_ok_and(|text| {
        text.chars().count() >= MIN_CHARACTERS && !text.chars().any(char::is_control)
    })
}

pub(crate) fn create(password: &[u8], cost: Cost) -> Result<(KeyFile, SigningKey), Failure> {
    let key = sealed::new_key();
    Ok((lock(&key, password, cost)?, key))
}

/// A file with `key`, which only `password` opens.
pub(crate) fn lock(key: &SigningKey, password: &[u8], cost: Cost) -> Result<KeyFile, Failure> {
    let public_key = sealed::public_key(key);
    let salt = sealed::random::<16>();
    let with = derive(password, &salt, cost)?;
    let mut protection = Protection::Password {
        salt: Bytes(salt.to_vec()),
        memory_kib: cost.memory_kib,
        passes: cost.passes,
        nonce: Bytes::default(),
        sealed: Bytes::default(),
        tries: Tries::default(),
    };
    let bound = protection.bound_to(&public_key);
    if let Protection::Password { nonce, sealed, .. } = &mut protection {
        (*nonce, *sealed) = sealed::seal(&with, key, &bound);
    }
    Ok(KeyFile::new(public_key, protection))
}

/// The key, or None when the password is wrong (or the file was changed with care).
pub(crate) fn open(
    protection: &Protection,
    public_key: &Key,
    password: &[u8],
) -> Result<Option<SigningKey>, Failure> {
    let Protection::Password {
        salt,
        memory_kib,
        passes,
        nonce,
        sealed,
        ..
    } = protection
    else {
        return Err(Failure::Failed(Detail::Damaged));
    };
    let cost = Cost {
        memory_kib: *memory_kib,
        passes: *passes,
    };
    let with = derive(password, &salt.0, cost)?;
    let bound = protection.bound_to(public_key);
    Ok(sealed::open(&with, nonce, sealed, &bound, public_key))
}

fn derive(password: &[u8], salt: &[u8], cost: Cost) -> Result<SealingKey, Failure> {
    let damaged = || Failure::Failed(Detail::Damaged);
    let system = || Failure::Failed(Detail::System);
    if !cost.sane() {
        return Err(damaged());
    }
    let params = Params::new(cost.memory_kib, cost.passes, 1, Some(32)).map_err(|_| damaged())?;
    let mut memory: Vec<Block> = Vec::new();
    memory
        .try_reserve_exact(params.block_count())
        .map_err(|_| system())?;
    memory.resize(params.block_count(), Block::default());
    let mut key = Zeroizing::new([0; 32]);
    let done = Argon2::new(Algorithm::Argon2id, Version::V0x13, params)
        .hash_password_into_with_memory(password, salt, key.as_mut_slice(), &mut memory);
    memory.iter_mut().for_each(Block::zeroize);
    done.map_err(|_| damaged())?;
    Ok(key)
}

impl Tries {
    /// One more wrong try, counted before the password is checked: stopping the program in
    /// between then gains nothing.
    pub(crate) fn one_more(self, now: u64) -> Self {
        let wrong = self.wrong.saturating_add(1);
        Self {
            wrong,
            wait_until: now.saturating_add(wait_after(wrong)),
        }
    }

    /// Never longer than the wait this count asks for, also when the clock was put back.
    pub(crate) fn seconds_left(self, now: u64) -> u64 {
        self.wait_until
            .saturating_sub(now)
            .min(wait_after(self.wrong))
    }
}

/// Four tries are free. Then half a minute, twice as long each time, at most a quarter of an
/// hour: a program that types nonsense must not lock the person out for a day.
fn wait_after(wrong: u32) -> u64 {
    match wrong {
        0..=4 => 0,
        _ => (30u64 << (wrong - 5).min(5)).min(15 * 60),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const CHEAP: Cost = Cost {
        memory_kib: 64,
        passes: 1,
    };

    #[test]
    fn a_new_password_needs_ten_characters_that_can_be_typed() {
        assert!(acceptable(b"ten chars!"));
        assert!(acceptable("zehn Zeichäü".as_bytes()));
        assert!(!acceptable("ääääääää".as_bytes()), "16 bytes, 8 characters");
        assert!(!acceptable(b"nine char"));
        assert!(!acceptable(b"with a\ttab in it"));
        assert!(!acceptable(b"\xff\xff\xff\xff\xff\xff\xff\xff\xff\xff\xff"));
    }

    #[test]
    fn the_wait_grows_and_ends() {
        let waits: Vec<u64> = (0..13).map(wait_after).collect();
        assert_eq!(waits, [0, 0, 0, 0, 0, 30, 60, 120, 240, 480, 900, 900, 900]);
        assert_eq!(wait_after(u32::MAX), 900);
        let mut tries = Tries::default();
        for _ in 0..5 {
            tries = tries.one_more(1000);
        }
        assert_eq!(tries.seconds_left(1000), 30);
        assert_eq!(tries.seconds_left(1029), 1);
        assert_eq!(tries.seconds_left(1030), 0);
        assert_eq!(tries.seconds_left(1), 30, "the clock was put back");
    }

    #[test]
    fn a_cost_nobody_chose_is_refused() {
        for cost in [
            Cost {
                memory_kib: u32::MAX,
                passes: 1,
            },
            Cost {
                memory_kib: 64,
                passes: 1000,
            },
            Cost {
                memory_kib: 0,
                passes: 0,
            },
        ] {
            let refused = derive(b"password", &[0; 16], cost);
            assert_eq!(refused.unwrap_err(), Failure::Failed(Detail::Damaged));
        }
    }

    /// The expected bytes are from OpenSSL 3.5: `openssl kdf -keylen 32 -kdfopt
    /// pass:"correct horse" -kdfopt salt:somesaltsomesalt -kdfopt iter:3 -kdfopt memcost:1024
    /// -kdfopt lanes:1 ARGON2ID`.
    #[test]
    fn the_derivation_is_argon2id() {
        let cost = Cost {
            memory_kib: 1024,
            passes: 3,
        };
        let key = derive(b"correct horse", b"somesaltsomesalt", cost).unwrap();
        let hex: String = key.iter().map(|byte| format!("{byte:02x}")).collect();
        assert_eq!(
            hex,
            "bf30b46a26ad5c876ecb04716ec43317e647ac25186c5ccd2a37400fda9b6652"
        );
    }

    #[test]
    fn the_right_password_signs_and_a_wrong_one_does_not() {
        let (file, _) = create(b"right password", CHEAP).unwrap();
        let key = file.key().unwrap();
        let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
        let opened = open(&file.protection, &key, b"right password").unwrap();
        let signed = sealed::sign(&opened.unwrap(), &messages);
        assert!(sealed::verify(&key, &messages, &signed));
        let wrong = open(&file.protection, &key, b"wrong password").unwrap();
        assert!(wrong.is_none());
        // A sealed key from another file, with that file's public key left as it is.
        let (other, _) = create(b"right password", CHEAP).unwrap();
        let swapped = open(&other.protection, &key, b"right password").unwrap();
        assert!(swapped.is_none());
    }

    /// Run with `cargo test --release -p zerohead-presence -- --ignored --nocapture strong`.
    #[test]
    #[ignore = "takes a second in a release build and a minute without"]
    fn how_long_the_strong_cost_takes() {
        let start = std::time::Instant::now();
        derive(b"right password", &[0; 16], Cost::STRONG).unwrap();
        println!("{:?}: {:?}", Cost::STRONG, start.elapsed());
    }
}
