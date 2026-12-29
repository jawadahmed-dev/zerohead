//! Windows Hello.
//!
//! **Why not a Hello key that signs by itself.** The key must be P-256 and sign our own bytes with
//! ES256. Read in Microsoft's documentation on 2026-12-29:
//!
//! - Hello's keys (`KeyCredentialManager`) are RSA with 2048 bits:
//!   <https://learn.microsoft.com/en-us/uwp/api/windows.security.credentials.keycredentialmanager>.
//!   Windows 11 24H2 added a `RequestCreateAsync` with an `algorithm`. Its values are not
//!   documented, and its only `ChallengeResponseKind` is for programs with an enclave of their own.
//! - Windows' key storage has P-256, also in the TPM, but such a key asks with the old "strong key"
//!   dialog and a password of its own, not with Hello:
//!   <https://learn.microsoft.com/en-us/windows/win32/api/ncrypt/ns-ncrypt-ncrypt_ui_policy>.
//! - A passkey can be ES256 with Hello, but it signs the authenticator's data and a hash of the
//!   caller's, never bytes that we choose: <https://www.w3.org/TR/webauthn-3/#sctn-op-get-assertion>.
//!
//! **What is done instead**, as password managers do it: Hello signs a random challenge that is
//! kept in the file. With RSASSA-PKCS1-v1_5 the same key and challenge always give the same
//! signature, so a key derived from it opens the P-256 key, which signs once and is wiped.
//!
//! Microsoft's pages do not agree on that padding. The page of the class says PSS, which is random
//! and would make this impossible. The guide says PKCS1-v1_5 and shows how to verify it:
//! <https://learn.microsoft.com/en-us/windows/apps/develop/security/windows-hello>. So nobody is
//! believed: [`HelloKeys::make`] checks the first signature as PKCS1-v1_5 and refuses Hello
//! (`unavailable`) when it is anything else, before any key depends on it.
//!
//! **Another program of this user** can read the name and the challenge in the file and ask Hello
//! for the same signature, because Windows keeps these credentials for a user and, for programs
//! without a package, not for a program. Hello then asks the person each time. It cannot be done
//! silently, but the prompt does not say who asks or why. Such a program can also delete the
//! credential without a prompt, which destroys the key and gives nothing away.
//!
//! **When Hello is reset** (the PIN was removed or forgotten, or the TPM was cleared) the
//! credential is gone and with it the key, for good. `status` and `sign` then say `gone`.

// Only tests use it on other systems.
#![cfg_attr(not(any(windows, test)), allow(dead_code))]

use hkdf::Hkdf;
use p256::ecdsa::SigningKey;
use sha2::{Digest as _, Sha256};
use zeroize::Zeroizing;

use crate::file::{Bytes, Key, KeyFile, PURPOSE, Protection};
use crate::helper::{Ask, SystemKeys};
use crate::protocol::{Detail, Failure, Signature, Way};
use crate::sealed::{self, SealingKey};

#[cfg(windows)]
pub(crate) mod windows;

/// The few things Windows Hello does for us, so that the rest runs in tests on any system.
pub(crate) trait Hello {
    fn available(&self) -> bool;

    /// Makes a credential, which asks the person, and gives its public key as Windows encodes it.
    fn create(&self, name: &str, window: Option<u64>) -> Result<Vec<u8>, Failure>;

    /// Asks nobody. `gone` when there is no such credential.
    fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure>;

    /// Asks the person.
    fn sign(
        &self,
        name: &str,
        data: &[u8],
        window: Option<u64>,
    ) -> Result<Zeroizing<Vec<u8>>, Failure>;

    /// Whether `signature` is RSASSA-PKCS1-v1_5 with SHA-256, the kind that is always the same.
    fn is_pkcs1(&self, public_key: &[u8], data: &[u8], signature: &[u8]) -> bool;

    fn delete(&self, name: &str);
}

pub(crate) struct HelloKeys<H> {
    hello: H,
}

impl<H: Hello> HelloKeys<H> {
    pub(crate) fn new(hello: H) -> Self {
        Self { hello }
    }

    fn make(
        &self,
        name: &str,
        window: Option<u64>,
    ) -> Result<(KeyFile, Option<SigningKey>), Failure> {
        let credential = self.hello.create(name, window)?;
        let challenge = sealed::random::<32>();
        let data = signed_data(&challenge);
        let signature = self.hello.sign(name, &data, window)?;
        if !self.hello.is_pkcs1(&credential, &data, &signature) {
            return Err(Failure::Unavailable);
        }
        let key = sealed::new_key();
        let public_key = sealed::public_key(&key);
        let mut protection = Protection::Hello {
            name: name.to_owned(),
            credential: Bytes(Sha256::digest(&credential).to_vec()),
            challenge: Bytes(challenge.to_vec()),
            nonce: Bytes::default(),
            sealed: Bytes::default(),
        };
        let bound = protection.bound_to(&public_key);
        if let Protection::Hello { nonce, sealed, .. } = &mut protection {
            let with = sealing_key(&signature, &public_key);
            (*nonce, *sealed) = sealed::seal(&with, &key, &bound);
        }
        Ok((KeyFile::new(public_key, protection), Some(key)))
    }
}

/// What Hello is asked to sign. The label keeps the signature from being one of anything else.
fn signed_data(challenge: &[u8]) -> Vec<u8> {
    [PURPOSE, b" challenge\0", challenge].concat()
}

fn sealing_key(signature: &[u8], public_key: &Key) -> SealingKey {
    let mut key = Zeroizing::new([0; 32]);
    Hkdf::<Sha256>::new(Some(PURPOSE), signature)
        .expand_multi_info(&[b"hello\0", public_key], key.as_mut_slice())
        .expect("32 bytes are not too long for HKDF");
    key
}

impl<H: Hello> SystemKeys for HelloKeys<H> {
    fn way(&self) -> Option<Way> {
        self.hello.available().then_some(Way::WindowsHello)
    }

    fn check(&self, protection: &Protection) -> Result<(), Failure> {
        let gone = Failure::Failed(Detail::Gone);
        let Protection::Hello {
            name, credential, ..
        } = protection
        else {
            // A file from another system.
            return Err(gone);
        };
        // Without Hello nothing can be said about its credentials.
        if !self.hello.available() {
            return Err(Failure::Unavailable);
        }
        let now = Sha256::digest(self.hello.public_key(name)?);
        if now.as_slice() == credential.0 {
            Ok(())
        } else {
            Err(gone)
        }
    }

    fn create(&self, window: Option<u64>) -> Result<(KeyFile, Option<SigningKey>), Failure> {
        let number = u64::from_be_bytes(sealed::random());
        let name = format!("app.zerohead.approval.{number:016x}");
        self.make(&name, window)
            .inspect_err(|_| self.hello.delete(&name))
    }

    fn sign(
        &self,
        protection: &Protection,
        public_key: &Key,
        messages: &[Bytes],
        ask: &Ask<'_>,
    ) -> Result<Vec<Signature>, Failure> {
        self.check(protection)?;
        let Protection::Hello {
            name,
            challenge,
            nonce,
            sealed,
            ..
        } = protection
        else {
            return Err(Failure::Failed(Detail::Gone));
        };
        let data = signed_data(&challenge.0);
        let signature = self.hello.sign(name, &data, ask.window)?;
        let with = sealing_key(&signature, public_key);
        let bound = protection.bound_to(public_key);
        let key = sealed::open(&with, nonce, sealed, &bound, public_key)
            .ok_or(Failure::Failed(Detail::Damaged))?;
        Ok(sealed::sign(&key, messages))
    }

    fn forget(&self, protection: &Protection) {
        if let Protection::Hello { name, .. } = protection {
            self.hello.delete(name);
        }
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use std::cell::{Cell, RefCell};
    use std::collections::HashMap;
    use std::rc::Rc;

    use super::*;

    /// Windows Hello as far as this code can tell: a credential is a number, and its signature a
    /// hash of it and the data, so the same each time, as with PKCS1-v1_5.
    #[derive(Clone, Default)]
    pub(crate) struct StandIn {
        pub(crate) off: Rc<Cell<bool>>,
        random_padding: Rc<Cell<bool>>,
        pub(crate) says: Rc<RefCell<Option<Failure>>>,
        prompts: Rc<Cell<u32>>,
        pub(crate) window: Rc<Cell<Option<u64>>>,
        credentials: Rc<RefCell<HashMap<String, u64>>>,
    }

    impl StandIn {
        fn prompt(&self, window: Option<u64>) -> Result<(), Failure> {
            self.prompts.set(self.prompts.get() + 1);
            self.window.set(window);
            self.says.borrow().clone().map_or(Ok(()), Err)
        }

        fn number(&self, name: &str) -> Result<u64, Failure> {
            let credentials = self.credentials.borrow();
            let number = credentials.get(name).copied();
            number.ok_or(Failure::Failed(Detail::Gone))
        }

        fn signature(number: u64, data: &[u8]) -> Vec<u8> {
            let mut hash = Sha256::new();
            hash.update(number.to_be_bytes());
            hash.update(data);
            hash.finalize().repeat(8)
        }

        /// What happens to every credential when the PIN is removed.
        pub(crate) fn reset(&self) {
            self.credentials.borrow_mut().clear();
        }
    }

    impl Hello for StandIn {
        fn available(&self) -> bool {
            !self.off.get()
        }

        fn create(&self, name: &str, window: Option<u64>) -> Result<Vec<u8>, Failure> {
            self.prompt(window)?;
            let number = u64::from_be_bytes(sealed::random());
            self.credentials
                .borrow_mut()
                .insert(name.to_owned(), number);
            self.public_key(name)
        }

        fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure> {
            Ok(self.number(name)?.to_be_bytes().to_vec())
        }

        fn sign(
            &self,
            name: &str,
            data: &[u8],
            window: Option<u64>,
        ) -> Result<Zeroizing<Vec<u8>>, Failure> {
            self.prompt(window)?;
            let mut signature = Self::signature(self.number(name)?, data);
            if self.random_padding.get() {
                signature[0] ^= sealed::random::<1>()[0] | 1;
            }
            Ok(Zeroizing::new(signature))
        }

        fn is_pkcs1(&self, public_key: &[u8], data: &[u8], signature: &[u8]) -> bool {
            let number = u64::from_be_bytes(public_key.try_into().unwrap());
            Self::signature(number, data) == signature
        }

        fn delete(&self, name: &str) {
            self.credentials.borrow_mut().remove(name);
        }
    }

    const ASK: Ask<'_> = Ask {
        reason: "approve Laptop",
        window: Some(7),
    };

    #[test]
    fn the_same_credential_and_challenge_open_the_key() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let (file, _) = keys.create(Some(7)).unwrap();
        assert_eq!(hello.prompts.get(), 2, "one to make it and one to try it");
        let key = file.key().unwrap();
        let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
        let signed = keys.sign(&file.protection, &key, &messages, &ASK).unwrap();
        assert!(sealed::verify(&key, &messages, &signed));
        assert_eq!(hello.prompts.get(), 3, "one prompt for both");
        assert_eq!(hello.window.get(), Some(7));
        keys.forget(&file.protection);
        assert!(hello.credentials.borrow().is_empty());
    }

    #[test]
    fn a_signature_that_changes_is_refused_before_a_key_depends_on_it() {
        let hello = StandIn::default();
        hello.random_padding.set(true);
        let made = HelloKeys::new(hello.clone()).create(None);
        assert_eq!(made.err(), Some(Failure::Unavailable));
        assert!(hello.credentials.borrow().is_empty(), "nothing is left");
    }

    #[test]
    fn after_a_reset_the_key_is_gone_and_nobody_is_asked() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let (file, _) = keys.create(None).unwrap();
        let key = file.key().unwrap();
        let prompts = hello.prompts.get();
        let gone = Failure::Failed(Detail::Gone);
        let message = [Bytes(b"one".to_vec())];

        // Another credential under the same name, as when a program made one.
        for number in hello.credentials.borrow_mut().values_mut() {
            *number ^= 1;
        }
        let signed = keys.sign(&file.protection, &key, &message, &ASK);
        assert_eq!(signed, Err(gone.clone()));

        hello.reset();
        assert_eq!(keys.check(&file.protection), Err(gone.clone()));
        let signed = keys.sign(&file.protection, &key, &message, &ASK);
        assert_eq!(signed, Err(gone));
        assert_eq!(hello.prompts.get(), prompts);

        hello.off.set(true);
        assert_eq!(keys.check(&file.protection), Err(Failure::Unavailable));
    }

    #[test]
    fn a_no_makes_nothing_and_signs_nothing() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let (file, _) = keys.create(None).unwrap();
        *hello.says.borrow_mut() = Some(Failure::Cancelled);
        assert_eq!(keys.create(None).err(), Some(Failure::Cancelled));
        assert_eq!(hello.credentials.borrow().len(), 1);
        let message = [Bytes(b"one".to_vec())];
        let signed = keys.sign(&file.protection, &file.key().unwrap(), &message, &ASK);
        assert_eq!(signed, Err(Failure::Cancelled));
    }

    #[test]
    fn the_derived_key_depends_on_the_signature_and_the_public_key() {
        let key = sealing_key(&[1; 256], &[4; 65]);
        assert_eq!(*key, *sealing_key(&[1; 256], &[4; 65]));
        assert_ne!(*key, *sealing_key(&[2; 256], &[4; 65]));
        assert_ne!(*key, *sealing_key(&[1; 256], &[5; 65]));
    }
}
