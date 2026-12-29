//! Touch ID or the Mac's own password.
//!
//! The Secure Enclave of a Mac holds P-256 keys and signs ES256 itself, so the private key is
//! never in this program. It is made with `.userPresence`: Touch ID, or the password of the Mac
//! where there is no finger, each time:
//! <https://developer.apple.com/documentation/security/secaccesscontrolcreateflags/userpresence>.
//!
//! **Without entitlements.** The usual place for such a key is the data protection keychain. Apple
//! gives it only to programs with a keychain access group from a provisioning profile, which a
//! program without a developer certificate cannot have:
//! <https://developer.apple.com/documentation/technotes/tn3137-on-mac-keychains>. CryptoKit does not
//! need the keychain: `SecureEnclave.P256.Signing.PrivateKey` hands out a `dataRepresentation`,
//! "an encrypted block that only the same Secure Enclave can later use to restore the key":
//! <https://developer.apple.com/documentation/cryptokit/storing-cryptokit-keys-in-the-keychain>.
//! That block is kept in our file. Apple's pages name no entitlement for it, and `age-plugin-se`, a
//! command line tool, keeps its keys the same way (<https://github.com/remko/age-plugin-se>). It has
//! not been tried on a Mac with this program (`README.md` says how).
//!
//! CryptoKit has only a Swift interface. The attribute with which the C functions could do the same
//! is not in Apple's public headers, so `enclave/enclave.swift` is Swift, built by `build.rs`.
//!
//! **Another program of this user** can read the block and ask the same chip to use it. The Mac then
//! asks the person, with the name of that program and words of its choice. When it starts this program
//! instead, the words are ours (`entries.rs`).
//!
//! A Mac without a Secure Enclave, or without a password, gets the approval password.

// Only tests use it on other systems.
#![cfg_attr(not(any(target_os = "macos", test)), allow(dead_code))]

use std::path::Path;

use p256::ecdsa::SigningKey;

use crate::file::{Bytes, Key, KeyFile, Protection};
use crate::helper::{Ask, SystemKeys};
use crate::protocol::{Detail, Failure, Signature, Way};
use crate::sealed;

/// The chip, so that the rest runs in tests on any system.
pub(crate) trait Enclave {
    fn way(&self) -> Option<Way>;

    /// The key's encrypted block and its public half. Asks nobody.
    fn create(&self) -> Result<(Vec<u8>, Key), Failure>;

    /// Asks the person once.
    fn sign(&self, key: &[u8], reason: &str, messages: &[Bytes])
    -> Result<Vec<Signature>, Failure>;
}

pub(crate) struct EnclaveKeys<E> {
    chip: E,
}

impl<E: Enclave> EnclaveKeys<E> {
    pub(crate) fn new(chip: E) -> Self {
        Self { chip }
    }
}

impl<E: Enclave> SystemKeys for EnclaveKeys<E> {
    fn way(&self) -> Option<Way> {
        self.chip.way()
    }

    /// Whether the block is from this Mac shows only when it is used.
    fn check(&self, protection: &Protection) -> Result<(), Failure> {
        match protection {
            Protection::Enclave { .. } => Ok(()),
            _ => Err(Failure::Failed(Detail::Gone)),
        }
    }

    fn create(&self, _: &Path, _: &Ask<'_>) -> Result<(KeyFile, Option<SigningKey>), Failure> {
        let (key, public_key) = self.chip.create()?;
        let protection = Protection::Enclave { key: Bytes(key) };
        Ok((KeyFile::new(public_key, protection), None))
    }

    fn sign(
        &self,
        protection: &Protection,
        public_key: &Key,
        messages: &[Bytes],
        ask: &Ask<'_>,
    ) -> Result<Vec<Signature>, Failure> {
        let Protection::Enclave { key } = protection else {
            return Err(Failure::Failed(Detail::Gone));
        };
        self.chip.way().ok_or(Failure::Unavailable)?;
        let signatures = self.chip.sign(&key.0, ask.reason, messages)?;
        // A block from another file is a good key, but not this one.
        if !sealed::verify(public_key, messages, &signatures) {
            return Err(Failure::Failed(Detail::OtherKey));
        }
        Ok(signatures)
    }

    /// The chip keeps nothing: without the block the key does not exist any more.
    fn forget(&self, _: &Protection) {}
}

#[cfg(target_os = "macos")]
pub(crate) mod macos {
    //! `unsafe` only to call the three functions of `enclave.swift`. They keep no pointer after
    //! they return.
    #![allow(unsafe_code)]

    use super::Enclave;
    use crate::file::{Bytes, Key};
    use crate::protocol::{Detail, Failure, Signature, Way};

    unsafe extern "C" {
        fn zerohead_enclave_ways() -> i32;
        fn zerohead_enclave_create(
            key: *mut u8,
            capacity: isize,
            length: *mut isize,
            public_key: *mut u8,
        ) -> i32;
        fn zerohead_enclave_sign(
            key: *const u8,
            key_length: isize,
            reason: *const u8,
            reason_length: isize,
            messages: *const u8,
            lengths: *const isize,
            count: isize,
            signatures: *mut u8,
        ) -> i32;
    }

    pub(crate) struct Chip;

    impl Enclave for Chip {
        fn way(&self) -> Option<Way> {
            // SAFETY: it takes nothing and asks nobody.
            match unsafe { zerohead_enclave_ways() } {
                1 => Some(Way::MacPassword),
                2 => Some(Way::TouchId),
                _ => None,
            }
        }

        fn create(&self) -> Result<(Vec<u8>, Key), Failure> {
            // Room for more than the few hundred bytes a block has.
            let mut key = vec![0; 4096];
            let mut length = 0;
            let mut public_key = [0; 65];
            // SAFETY: it writes at most `capacity` bytes to `key` and 65 to `public_key`.
            answer(unsafe {
                zerohead_enclave_create(
                    key.as_mut_ptr(),
                    key.len() as isize,
                    &mut length,
                    public_key.as_mut_ptr(),
                )
            })?;
            key.truncate(length.try_into().unwrap_or(0));
            Ok((key, public_key))
        }

        fn sign(
            &self,
            key: &[u8],
            reason: &str,
            messages: &[Bytes],
        ) -> Result<Vec<Signature>, Failure> {
            let lengths: Vec<isize> = messages.iter().map(|m| m.0.len() as isize).collect();
            let all: Vec<u8> = messages.iter().flat_map(|m| m.0.iter().copied()).collect();
            let mut signatures = vec![[0; 64]; messages.len()];
            // SAFETY: every pointer comes with its length, `lengths` adds up to `all`, and there
            // are 64 bytes for each message in `signatures`.
            answer(unsafe {
                zerohead_enclave_sign(
                    key.as_ptr(),
                    key.len() as isize,
                    reason.as_ptr(),
                    reason.len() as isize,
                    all.as_ptr(),
                    lengths.as_ptr(),
                    messages.len() as isize,
                    signatures.as_mut_ptr().cast(),
                )
            })?;
            Ok(signatures)
        }
    }

    /// The numbers are at the top of `enclave.swift`.
    fn answer(number: i32) -> Result<(), Failure> {
        match number {
            0 => Ok(()),
            1 => Err(Failure::Cancelled),
            2 => Err(Failure::Unavailable),
            3 => Err(Failure::Locked { wait_seconds: None }),
            4 => Err(Failure::Failed(Detail::Gone)),
            _ => Err(Failure::Failed(Detail::System)),
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        /// Asks a person, so it never runs by itself. On a Mac with a Secure Enclave, in Terminal
        /// (not over SSH): `cargo test -p zerohead-presence -- --ignored --nocapture this_mac_asks`
        #[test]
        #[ignore = "needs a person at a Mac with a Secure Enclave"]
        fn this_mac_asks() {
            println!("Say yes once, then cancel once. One yes has to be enough for two entries.");
            let (key, public_key) = Chip.create().unwrap();
            let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
            let signed = Chip.sign(&key, "try the approval key", &messages).unwrap();
            assert!(crate::sealed::verify(&public_key, &messages, &signed));
            let again = Chip.sign(&key, "be cancelled", &messages);
            assert_eq!(again, Err(Failure::Cancelled));
        }
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use std::cell::{Cell, RefCell};
    use std::rc::Rc;

    use super::*;

    /// A chip whose encrypted block is the key itself.
    #[derive(Clone, Default)]
    pub(crate) struct StandIn {
        off: Rc<Cell<bool>>,
        pub(crate) refuses: Rc<Cell<bool>>,
        pub(crate) asked: Rc<RefCell<Vec<String>>>,
    }

    impl Enclave for StandIn {
        fn way(&self) -> Option<Way> {
            (!self.off.get()).then_some(Way::TouchId)
        }

        fn create(&self) -> Result<(Vec<u8>, Key), Failure> {
            let key = sealed::new_key();
            Ok((key.to_bytes().to_vec(), sealed::public_key(&key)))
        }

        fn sign(
            &self,
            key: &[u8],
            reason: &str,
            messages: &[Bytes],
        ) -> Result<Vec<Signature>, Failure> {
            self.asked.borrow_mut().push(reason.to_owned());
            if self.refuses.get() {
                return Err(Failure::Cancelled);
            }
            let key = SigningKey::from_slice(key).map_err(|_| Failure::Failed(Detail::Gone))?;
            Ok(sealed::sign(&key, messages))
        }
    }

    #[test]
    fn a_block_from_another_file_does_not_sign_for_this_key() {
        let chip = StandIn::default();
        let keys = EnclaveKeys::new(chip.clone());
        let ask = Ask {
            reason: "let “Laptop” in",
            window: None,
        };
        let create = || keys.create(Path::new("/key"), &ask).unwrap().0;
        let (one, two) = (create(), create());
        let messages = [Bytes(b"one".to_vec())];
        let sign = |file: &KeyFile, key: Key| keys.sign(&file.protection, &key, &messages, &ask);
        assert!(sign(&one, one.key().unwrap()).is_ok());
        let swapped = sign(&two, one.key().unwrap());
        assert_eq!(swapped, Err(Failure::Failed(Detail::OtherKey)));
        chip.off.set(true);
        assert_eq!(sign(&one, one.key().unwrap()), Err(Failure::Unavailable));
    }
}
