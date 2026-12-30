//! Windows Hello.
//!
//! **Why not a Hello key that signs by itself.** The key must be P-256 and sign our own bytes with
//! ES256. Read in Microsoft's documentation on 2026-12-29:
//!
//! - Hello's keys are RSA with 2048 bits:
//!   <https://learn.microsoft.com/en-us/uwp/api/windows.security.credentials.keycredentialmanager>.
//! - Windows' other key storage has P-256, also in the TPM, but such a key asks with the old "strong
//!   key" dialog and a password of its own, not with Hello:
//!   <https://learn.microsoft.com/en-us/windows/win32/api/ncrypt/ns-ncrypt-ncrypt_ui_policy>.
//! - A passkey can be ES256 with Hello, but it signs the authenticator's data and a hash of the
//!   caller's, never bytes that we choose: <https://www.w3.org/TR/webauthn-3/#sctn-op-get-assertion>.
//!
//! **What is done instead.** The P-256 key is encrypted in the file with a random key, and that one
//! is encrypted for an RSA key of Hello's. Only Hello can decrypt it, and it asks the person each
//! time. The P-256 key then signs once and is wiped.
//!
//! The RSA key is made with Windows' plain key storage functions in the storage that belongs to Hello
//! (`MS_NGC_KEY_STORAGE_PROVIDER` of `ncrypt.h`) and not with `KeyCredentialManager`. So the question
//! has our words in it and stands in front of the app's window, making a key asks once, and nothing
//! depends on how Hello signs, about which Microsoft's pages do not agree.
//!
//! **What is not documented.** Microsoft names this storage and its properties for the words and the
//! window. That a key asks for every use is set with a property (`NgcCacheType`) that is in no public
//! header we found. `KeePassWinHello` uses it the same way, and the names of the keys are built as it
//! does (<https://github.com/sirAndros/KeePassWinHello>). So nothing of it is believed:
//! [`HelloKeys::make`] requires Windows to refuse a silent opening and then give back the right key
//! with a question. Otherwise Hello counts as `unavailable`, and the person gets an approval password.
//!
//! **Two paddings.** That this storage takes RSA-OAEP is not known from any page. `KeePassWinHello`
//! uses PKCS#1 v1.5, so that one is tried when OAEP is not taken, and the file says which it is.
//! v1.5 is known for attacks that learn a secret from how thousands of changed messages are
//! answered. They are no danger here: every decryption needs a yes of the person, so nobody can ask
//! thousands of times, and whoever gets one yes has the key at once and needs no attack.
//!
//! **Another program of this user** can open the same Hello key by its name and ask with words of its
//! choice, because Windows keeps these keys for a user and not for a program. It cannot do so
//! silently. It can also delete the key without a question, which gives nothing away.
//!
//! **Without a TPM** Windows keeps Hello's keys in software. Then an administrator, or whoever has
//! the disk, may get further than with a chip.
//!
//! **When Hello is reset** (the PIN was removed or forgotten, or the TPM was cleared) its key is gone
//! and with it ours, for good. `status` and `sign` then say `gone`.

// Only tests use it on other systems.
#![cfg_attr(not(any(windows, test)), allow(dead_code))]

use std::path::Path;

use p256::ecdsa::SigningKey;
use sha2::{Digest as _, Sha256};
use zeroize::Zeroizing;

use crate::file::{Bytes, Key, KeyFile, Padding, Protection};
use crate::helper::{Ask, SystemKeys};
use crate::protocol::{Detail, Failure, Signature, Way};
use crate::sealed::{self, SealingKey};

#[cfg(windows)]
pub(crate) mod windows;

/// The few things Windows Hello does for us, so that the rest runs in tests on any system.
pub(crate) trait Hello {
    fn available(&self) -> bool;

    /// Makes an RSA key, which asks the person, and gives its public half as Windows encodes it.
    fn create(&self, name: &str, ask: &Ask<'_>) -> Result<Vec<u8>, Failure>;

    /// Asks nobody. `gone` only when opening the key says there is no such key.
    fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure>;

    fn wait(ms: u64);

    /// Encrypts for the key. Asks nobody.
    fn wrap(&self, name: &str, key: &SealingKey, padding: Padding) -> Result<Vec<u8>, Failure>;

    /// Tries to decrypt where no question may be shown.
    fn unwrap_silently(&self, name: &str, wrapped: &[u8], padding: Padding) -> Silently;

    /// Asks the person.
    fn unwrap(
        &self,
        name: &str,
        wrapped: &[u8],
        padding: Padding,
        ask: &Ask<'_>,
    ) -> Result<SealingKey, Failure>;

    /// Asks nobody, and does nothing when there is no such key.
    fn delete(&self, name: &str);
}

/// What came of decrypting without a question.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Silently {
    /// It needs the person, as it should.
    Refused,
    /// This storage cannot do it at all.
    CannotDo,
    /// The key does not ask, so it protects nothing.
    Worked,
}

pub(crate) struct HelloKeys<H> {
    hello: H,
}

pub(crate) const CHECK_KEY: &str = "check that Windows Hello can open your new approval key";

// Windows can report a missing key for a moment. Retry only the lookup, never a question.
fn retry_open<T>(
    mut open: impl FnMut() -> Result<T, Failure>,
    wait: impl Fn(u64),
) -> Result<T, Failure> {
    for ms in [100, 300, 600] {
        match open() {
            Err(Failure::Failed(Detail::Gone)) => wait(ms),
            result => return result,
        }
    }
    open()
}

impl<H: Hello> HelloKeys<H> {
    pub(crate) fn new(hello: H) -> Self {
        Self { hello }
    }

    fn make(&self, name: &str, ask: &Ask<'_>) -> Result<(KeyFile, SigningKey), Failure> {
        // Whatever else than a no goes wrong here, an approval password still works.
        let or_password = |failure| match failure {
            Failure::Failed(_) => Failure::Unavailable,
            other => other,
        };
        let credential = self.hello.create(name, ask).map_err(or_password)?;
        let with: SealingKey = Zeroizing::new(sealed::random());
        let check = Ask {
            reason: CHECK_KEY,
            window: ask.window,
        };
        let mut paddings = [Padding::Oaep, Padding::Pkcs1].into_iter();
        let (padding, wrapped) = loop {
            let padding = paddings.next().ok_or(Failure::Unavailable)?;
            let wrapped = match self.hello.wrap(name, &with, padding) {
                Ok(wrapped) => wrapped,
                Err(no @ (Failure::Cancelled | Failure::Locked { .. })) => return Err(no),
                Err(_) => continue,
            };
            match self.hello.unwrap_silently(name, &wrapped, padding) {
                Silently::Worked => return Err(Failure::Unavailable),
                Silently::CannotDo => continue,
                Silently::Refused => {}
            }
            match self.hello.unwrap(name, &wrapped, padding, &check) {
                Ok(opened) if *opened == *with => break (padding, wrapped),
                Err(no @ (Failure::Cancelled | Failure::Locked { .. })) => return Err(no),
                _ => continue,
            }
        };
        let key = sealed::new_key();
        let public_key = sealed::public_key(&key);
        let mut protection = Protection::Hello {
            name: name.to_owned(),
            credential: Bytes(Sha256::digest(&credential).to_vec()),
            wrapped: Bytes(wrapped),
            padding,
            nonce: Bytes::default(),
            sealed: Bytes::default(),
        };
        let bound = protection.bound_to(&public_key);
        if let Protection::Hello { nonce, sealed, .. } = &mut protection {
            (*nonce, *sealed) = sealed::seal(&with, &key, &bound);
        }
        Ok((KeyFile::new(public_key, protection), key))
    }
}

/// One name for each file, so that what a try left behind that was stopped halfway is found and
/// replaced by the next one.
fn name_for(path: &Path) -> String {
    let hash = Sha256::digest(path.as_os_str().as_encoded_bytes());
    let short: String = hash[..8].iter().map(|byte| format!("{byte:02x}")).collect();
    format!("{NAME}{short}")
}

const NAME: &str = "approval-";

/// A file that was changed must not make this program open or delete a key of another app.
fn ours(name: &str) -> bool {
    name.strip_prefix(NAME)
        .is_some_and(|hex| hex.len() == 16 && hex.bytes().all(|b| b.is_ascii_hexdigit()))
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
        if !ours(name) {
            return Err(Failure::Failed(Detail::Damaged));
        }
        // Without Hello nothing can be said about its keys.
        if !self.hello.available() {
            return Err(Failure::Unavailable);
        }
        let now = Sha256::digest(retry_open(|| self.hello.public_key(name), H::wait)?);
        if now.as_slice() == credential.0 {
            Ok(())
        } else {
            Err(gone)
        }
    }

    fn create(&self, path: &Path, ask: &Ask<'_>) -> Result<(KeyFile, Option<SigningKey>), Failure> {
        let name = name_for(path);
        self.hello.delete(&name);
        self.make(&name, ask)
            .map(|(file, key)| (file, Some(key)))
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
            wrapped,
            padding,
            nonce,
            sealed,
            ..
        } = protection
        else {
            return Err(Failure::Failed(Detail::Gone));
        };
        let with = self.hello.unwrap(name, &wrapped.0, *padding, ask)?;
        let bound = protection.bound_to(public_key);
        let key = sealed::open(&with, nonce, sealed, &bound, public_key)
            .ok_or(Failure::Failed(Detail::Damaged))?;
        Ok(sealed::sign(&key, messages))
    }

    fn forget(&self, protection: &Protection) {
        if let Protection::Hello { name, .. } = protection
            && ours(name)
        {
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

    /// Windows Hello as far as this code can tell: a key is a number, and what is encrypted for it
    /// has the number and the padding in front.
    #[derive(Clone, Default)]
    pub(crate) struct StandIn {
        pub(crate) off: Rc<Cell<bool>>,
        never_asks: Rc<Cell<bool>>,
        locked: Rc<Cell<bool>>,
        cannot_encrypt: Rc<RefCell<Vec<Padding>>>,
        cannot_decrypt: Rc<RefCell<Vec<Padding>>>,
        /// Refused without a question as they should be, and not taken with one either.
        pub(crate) cannot_open: Rc<RefCell<Vec<Padding>>>,
        pub(crate) on_open: Rc<RefCell<Option<Failure>>>,
        wrong_key: Rc<Cell<bool>>,
        /// How often it still says that there is no such key when there is one.
        misses: Rc<Cell<u32>>,
        pub(crate) says: Rc<RefCell<Option<Failure>>>,
        pub(crate) asked: Rc<RefCell<Vec<String>>>,
        pub(crate) window: Rc<Cell<Option<u64>>>,
        keys: Rc<RefCell<HashMap<String, u64>>>,
    }

    impl StandIn {
        fn prompt(&self, ask: &Ask<'_>) -> Result<(), Failure> {
            self.asked.borrow_mut().push(ask.reason.to_owned());
            self.window.set(ask.window);
            self.says.borrow().clone().map_or(Ok(()), Err)
        }

        fn number(&self, name: &str) -> Result<[u8; 8], Failure> {
            let number = self.keys.borrow().get(name).copied();
            let number = number.ok_or(Failure::Failed(Detail::Gone))?;
            Ok(number.to_be_bytes())
        }

        pub(crate) fn credentials(&self) -> usize {
            self.keys.borrow().len()
        }

        /// What happens to every key when the PIN is removed.
        pub(crate) fn reset(&self) {
            self.keys.borrow_mut().clear();
        }
    }

    impl Hello for StandIn {
        fn available(&self) -> bool {
            !self.off.get()
        }

        fn create(&self, name: &str, ask: &Ask<'_>) -> Result<Vec<u8>, Failure> {
            self.prompt(ask)?;
            let number = u64::from_be_bytes(sealed::random());
            let before = self.keys.borrow_mut().insert(name.to_owned(), number);
            assert_eq!(before, None, "one that was there is deleted first");
            self.public_key(name)
        }

        fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure> {
            if let Some(left) = self.misses.get().checked_sub(1) {
                self.misses.set(left);
                return Err(Failure::Failed(Detail::Gone));
            }
            Ok(self.number(name)?.to_vec())
        }

        fn wait(_: u64) {}

        fn wrap(&self, name: &str, key: &SealingKey, padding: Padding) -> Result<Vec<u8>, Failure> {
            if self.cannot_encrypt.borrow().contains(&padding) {
                return Err(Failure::Failed(Detail::System));
            }
            Ok([
                self.number(name)?.as_slice(),
                &[padding as u8],
                key.as_slice(),
            ]
            .concat())
        }

        fn unwrap_silently(&self, _: &str, _: &[u8], padding: Padding) -> Silently {
            if self.locked.get() {
                Silently::Stopped(Failure::Locked { wait_seconds: None })
            } else if self.cannot_decrypt.borrow().contains(&padding) {
                Silently::CannotDo
            } else if self.never_asks.get() {
                Silently::Worked
            } else {
                Silently::Refused
            }
        }

        fn unwrap(
            &self,
            name: &str,
            wrapped: &[u8],
            padding: Padding,
            ask: &Ask<'_>,
        ) -> Result<SealingKey, Failure> {
            self.prompt(ask)?;
            if let Some(failure) = self.on_open.take() {
                return Err(failure);
            }
            if self.wrong_key.get() {
                return Ok(Zeroizing::new([0; 32]));
            }
            if self.cannot_open.borrow().contains(&padding) {
                return Err(Failure::Failed(Detail::System));
            }
            let key = wrapped
                .strip_prefix(&self.number(name)?)
                .and_then(|rest| rest.strip_prefix(&[padding as u8]))
                .ok_or(Failure::Failed(Detail::System))?;
            Ok(Zeroizing::new(key.try_into().unwrap()))
        }

        fn delete(&self, name: &str) {
            self.keys.borrow_mut().remove(name);
        }
    }

    const ASK: Ask<'_> = Ask {
        reason: "let “Laptop” in",
        window: Some(7),
    };

    fn create(keys: &HelloKeys<StandIn>, path: &str) -> Result<KeyFile, Failure> {
        keys.create(Path::new(path), &ASK).map(|(file, _)| file)
    }

    #[test]
    fn two_questions_make_it_and_one_signs_everything() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let file = create(&keys, "/key").unwrap();
        assert_eq!(*hello.asked.borrow(), [ASK.reason, CHECK_KEY]);
        assert_eq!(hello.window.get(), ASK.window);
        let key = file.key().unwrap();
        let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
        let signed = keys.sign(&file.protection, &key, &messages, &ASK).unwrap();
        assert!(sealed::verify(&key, &messages, &signed));
        assert_eq!(*hello.asked.borrow(), [ASK.reason, CHECK_KEY, ASK.reason]);
        assert_eq!(hello.window.get(), Some(7));
        keys.forget(&file.protection);
        assert_eq!(hello.credentials(), 0);
    }

    const BOTH: [Padding; 2] = [Padding::Oaep, Padding::Pkcs1];

    fn padding_of(file: &KeyFile) -> Padding {
        match &file.protection {
            Protection::Hello { padding, .. } => *padding,
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn the_older_padding_is_taken_only_where_oaep_is_not() {
        let message = [Bytes(b"one".to_vec())];
        let hello = StandIn::default();
        let file = create(&HelloKeys::new(hello), "/key").unwrap();
        assert_eq!(padding_of(&file), Padding::Oaep);

        for refuse in [
            |hello: &StandIn| hello.cannot_encrypt.borrow_mut().push(Padding::Oaep),
            |hello: &StandIn| hello.cannot_decrypt.borrow_mut().push(Padding::Oaep),
        ] {
            let hello = StandIn::default();
            refuse(&hello);
            let keys = HelloKeys::new(hello.clone());
            let file = create(&keys, "/key").unwrap();
            assert_eq!(padding_of(&file), Padding::Pkcs1);
            assert_eq!(hello.asked.borrow().len(), 2);
            let key = file.key().unwrap();
            let signed = keys.sign(&file.protection, &key, &message, &ASK).unwrap();
            assert!(sealed::verify(&key, &message, &signed));
        }
    }

    #[test]
    fn a_hello_that_does_not_ask_or_takes_no_padding_is_no_hello() {
        for break_it in [
            |hello: &StandIn| hello.never_asks.set(true),
            |hello: &StandIn| hello.cannot_encrypt.borrow_mut().extend(BOTH),
            |hello: &StandIn| hello.cannot_decrypt.borrow_mut().extend(BOTH),
            |hello: &StandIn| hello.wrong_key.set(true),
            |hello: &StandIn| {
                // The one that is left does not ask.
                hello.cannot_decrypt.borrow_mut().push(Padding::Oaep);
                hello.never_asks.set(true);
            },
        ] {
            let hello = StandIn::default();
            break_it(&hello);
            let made = create(&HelloKeys::new(hello.clone()), "/key");
            assert_eq!(made, Err(Failure::Unavailable));
            assert_eq!(hello.credentials(), 0, "nothing is left");
        }
    }

    /// "It would have to ask" says nothing about the padding: Windows can say it for one that it
    /// does not take afterwards. The first entry of a list is signed before that shows, so the
    /// person would have a first device that can never approve another one.
    #[test]
    fn a_key_that_never_opens_again_is_not_made() {
        let hello = StandIn::default();
        hello.cannot_open.borrow_mut().extend(BOTH);
        let keys = HelloKeys::new(hello.clone());
        assert_eq!(create(&keys, "/key"), Err(Failure::Unavailable));
        assert_eq!(hello.credentials(), 0);
    }

    #[test]
    fn only_the_second_padding_opens_with_a_question() {
        let hello = StandIn::default();
        hello.cannot_open.borrow_mut().push(Padding::Oaep);
        let keys = HelloKeys::new(hello.clone());
        let file = create(&keys, "/key").unwrap();
        assert_eq!(padding_of(&file), Padding::Pkcs1);
        assert_eq!(*hello.asked.borrow(), [ASK.reason, CHECK_KEY, CHECK_KEY]);
        let message = [Bytes(b"one".to_vec())];
        let key = file.key().unwrap();
        let signed = keys.sign(&file.protection, &key, &message, &ASK).unwrap();
        assert!(sealed::verify(&key, &message, &signed));
    }

    /// Windows says "no such key" (`NTE_BAD_KEYSET`) now and then for one that is there a moment
    /// later: <https://github.com/sirAndros/KeePassWinHello/issues/69>.
    #[test]
    fn a_key_that_is_there_again_a_moment_later_is_not_gone() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let file = create(&keys, "/key").unwrap();
        hello.misses.set(3);
        assert_eq!(keys.check(&file.protection), Ok(()));
    }

    #[test]
    fn a_file_whose_padding_was_changed_does_not_open() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let mut file = create(&keys, "/key").unwrap();
        let key = file.key().unwrap();
        let message = [Bytes(b"one".to_vec())];
        let sign = |file: &KeyFile| keys.sign(&file.protection, &key, &message, &ASK);

        // Any third one is not read at all.
        let text = serde_json::to_string(&file).unwrap();
        assert!(serde_json::from_str::<KeyFile>(&text).is_ok());
        for other in ["\"none\"", "\"OAEP\"", "null"] {
            let text = text.replace("\"oaep\"", other);
            assert!(serde_json::from_str::<KeyFile>(&text).is_err());
        }

        if let Protection::Hello { padding, .. } = &mut file.protection {
            *padding = Padding::Pkcs1;
        }
        assert_eq!(sign(&file), Err(Failure::Failed(Detail::System)));
        // Also when the right key comes out: what it opens is bound to the padding.
        if let Protection::Hello { wrapped, .. } = &mut file.protection {
            wrapped.0[8] = Padding::Pkcs1 as u8;
        }
        assert_eq!(sign(&file), Err(Failure::Failed(Detail::Damaged)));
    }

    #[test]
    fn a_try_that_was_stopped_leaves_nothing_for_good() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        hello.create(&name_for(Path::new("/key")), &ASK).unwrap();
        create(&keys, "/key").unwrap();
        assert_eq!(hello.credentials(), 1);
        create(&keys, "/another").unwrap();
        assert_eq!(hello.credentials(), 2, "each file has its own");
    }

    #[test]
    fn a_changed_name_reaches_no_key_of_another_app() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let mut file = create(&keys, "/key").unwrap();
        hello.create("another app", &ASK).unwrap();
        if let Protection::Hello { name, .. } = &mut file.protection {
            *name = "another app".to_owned();
        }
        let damaged = Err(Failure::Failed(Detail::Damaged));
        assert_eq!(keys.check(&file.protection), damaged);
        keys.forget(&file.protection);
        assert_eq!(hello.credentials(), 2);
        assert!(ours(&name_for(Path::new("/key"))));
        assert!(!ours("approval-0123456789abcdeg"));
        assert!(!ours("approval-0123456789abcdef/x"));
    }

    #[test]
    fn after_a_reset_the_key_is_gone_and_nobody_is_asked() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let file = create(&keys, "/key").unwrap();
        let key = file.key().unwrap();
        let gone = Failure::Failed(Detail::Gone);
        let message = [Bytes(b"one".to_vec())];

        // Another key under the same name, as when a program made one.
        for number in hello.keys.borrow_mut().values_mut() {
            *number ^= 1;
        }
        let signed = keys.sign(&file.protection, &key, &message, &ASK);
        assert_eq!(signed, Err(gone.clone()));

        hello.reset();
        assert_eq!(keys.check(&file.protection), Err(gone.clone()));
        let signed = keys.sign(&file.protection, &key, &message, &ASK);
        assert_eq!(signed, Err(gone));
        assert_eq!(hello.asked.borrow().len(), 2);

        hello.off.set(true);
        assert_eq!(keys.check(&file.protection), Err(Failure::Unavailable));
    }

    #[test]
    fn a_no_makes_nothing_and_signs_nothing() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        hello.locked.set(true);
        assert_eq!(
            create(&keys, "/key"),
            Err(Failure::Locked { wait_seconds: None })
        );
        assert_eq!(hello.credentials(), 0);
        hello.locked.set(false);
        let file = create(&keys, "/key").unwrap();
        *hello.says.borrow_mut() = Some(Failure::Cancelled);
        assert_eq!(create(&keys, "/another"), Err(Failure::Cancelled));
        assert_eq!(hello.credentials(), 1);
        let message = [Bytes(b"one".to_vec())];
        let signed = keys.sign(&file.protection, &file.key().unwrap(), &message, &ASK);
        assert_eq!(signed, Err(Failure::Cancelled));
    }

    #[test]
    fn a_wrapped_key_from_another_file_does_not_open_this_one() {
        let hello = StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let mut file = create(&keys, "/key").unwrap();
        let key = file.key().unwrap();
        if let Protection::Hello { name, wrapped, .. } = &mut file.protection {
            let other = Zeroizing::new([7; 32]);
            wrapped.0 = hello.wrap(name, &other, Padding::Oaep).unwrap();
        }
        let message = [Bytes(b"one".to_vec())];
        let signed = keys.sign(&file.protection, &key, &message, &ASK);
        assert_eq!(signed, Err(Failure::Failed(Detail::Damaged)));
    }
}
