//! The calls to Windows Hello's key storage (`hello.rs` says why these).
//!
//! `unsafe` only for calls of `ncrypt.dll`. Every pointer given to it is to a buffer that outlives
//! the call and comes with its length, or to text that ends with a NUL. It keeps none of them.
#![allow(unsafe_code)]

use std::ffi::c_void;
use std::fmt::Display;

use windows::Security::Credentials::KeyCredentialManager;
use windows_sys::Win32::Foundation::{
    E_INVALIDARG, E_NOTIMPL, NTE_AUTHENTICATION_IGNORED, NTE_BAD_DATA, NTE_BAD_FLAGS,
    NTE_BAD_KEYSET, NTE_BAD_LEN, NTE_BAD_TYPE, NTE_INVALID_PARAMETER, NTE_NO_KEY, NTE_NOT_FOUND,
    NTE_NOT_SUPPORTED, NTE_USER_CANCELLED, SCARD_W_CANCELLED_BY_USER, SCARD_W_CHV_BLOCKED,
    TPM_20_E_LOCKOUT, TPM_E_DEFEND_LOCK_RUNNING,
};
use windows_sys::Win32::Security::Cryptography::{
    BCRYPT_OAEP_PADDING_INFO, BCRYPT_RSA_ALGORITHM, BCRYPT_RSAPUBLIC_BLOB, BCRYPT_SHA256_ALGORITHM,
    MS_NGC_KEY_STORAGE_PROVIDER, NCRYPT_ALLOW_DECRYPT_FLAG, NCRYPT_ALLOW_KEY_IMPORT_FLAG,
    NCRYPT_ALLOW_SIGNING_FLAG, NCRYPT_FLAGS, NCRYPT_HANDLE, NCRYPT_KEY_USAGE_PROPERTY,
    NCRYPT_LENGTH_PROPERTY, NCRYPT_PAD_OAEP_FLAG, NCRYPT_PAD_PKCS1_FLAG,
    NCRYPT_PIN_CACHE_IS_GESTURE_REQUIRED_PROPERTY, NCRYPT_SILENT_FLAG, NCRYPT_USE_CONTEXT_PROPERTY,
    NCRYPT_WINDOW_HANDLE_PROPERTY, NCryptCreatePersistedKey, NCryptDecrypt, NCryptDeleteKey,
    NCryptEncrypt, NCryptExportKey, NCryptFinalizeKey, NCryptFreeObject, NCryptGetProperty,
    NCryptOpenKey, NCryptOpenStorageProvider, NCryptSetProperty,
};
use windows_sys::core::{HRESULT, PCWSTR, w};
use zeroize::Zeroizing;

use super::{Hello, Silently};
use crate::file::Padding;
use crate::helper::Ask;
use crate::protocol::{Detail, Failure};
use crate::sealed::SealingKey;

/// A property of a key, with its name to read.
#[derive(Clone, Copy)]
struct Property(&'static str, PCWSTR);

const LENGTH: Property = Property("Length", NCRYPT_LENGTH_PROPERTY);
const KEY_USAGE: Property = Property("Key Usage", NCRYPT_KEY_USAGE_PROPERTY);
const WINDOW: Property = Property("HWND Handle", NCRYPT_WINDOW_HANDLE_PROPERTY);
const CONTEXT: Property = Property("Use Context", NCRYPT_USE_CONTEXT_PROPERTY);
const GESTURE: Property = Property(
    "PinCacheIsGestureRequired",
    NCRYPT_PIN_CACHE_IS_GESTURE_REQUIRED_PROPERTY,
);
/// `NCRYPT_NGC_CACHE_TYPE_PROPERTY`, and its name on older versions. In no public header, see
/// `hello.rs`.
const CACHE_TYPE: [Property; 2] = [
    Property("NgcCacheType", w!("NgcCacheType")),
    Property("NgcCacheTypeProperty", w!("NgcCacheTypeProperty")),
];
/// `NCRYPT_NGC_CACHE_TYPE_PROPERTY_AUTH_MANDATORY_FLAG`: every use asks.
const AUTH_MANDATORY: u32 = 1;
const RSA_BITS: u32 = 2048;
const RSA_BYTES: usize = RSA_BITS as usize / 8;
/// `ERROR_CANCELLED` as an HRESULT.
const CANCELLED: HRESULT = 0x8007_04C7_u32 as HRESULT;
/// `ERROR_NOT_SUPPORTED` as an HRESULT.
const NOT_SUPPORTED: HRESULT = 0x8007_0032_u32 as HRESULT;

pub(crate) struct WindowsHello;

/// A storage or a key that is open.
struct Handle(NCRYPT_HANDLE);

impl Drop for Handle {
    fn drop(&mut self) {
        // SAFETY: the handle came from `ncrypt.dll` and is let go once.
        unsafe { NCryptFreeObject(self.0) };
    }
}

impl Hello for WindowsHello {
    /// Whether a PIN is set up, which Hello needs. This is the documented way to ask.
    fn available(&self) -> bool {
        KeyCredentialManager::IsSupportedAsync()
            .and_then(|operation| operation.join())
            .unwrap_or(false)
    }

    fn create(&self, name: &str, ask: &Ask<'_>) -> Result<Vec<u8>, Failure> {
        let storage = storage()?;
        let name = full_name(name)?;
        let mut key = 0;
        // SAFETY: see the top of this file. A key of this name makes it fail.
        said("NCryptCreatePersistedKey", unsafe {
            NCryptCreatePersistedKey(
                storage.0,
                &mut key,
                BCRYPT_RSA_ALGORITHM,
                name.as_ptr(),
                0,
                0,
            )
        })?;
        let key = Handle(key);
        key.set(LENGTH, RSA_BITS)?;
        // Only decrypting is needed. The pair is what is known to be taken.
        let usage = NCRYPT_ALLOW_DECRYPT_FLAG | NCRYPT_ALLOW_SIGNING_FLAG;
        key.set(KEY_USAGE, usage)?;
        key.set(CACHE_TYPE[0], AUTH_MANDATORY)
            .or_else(|_| key.set(CACHE_TYPE[1], AUTH_MANDATORY))?;
        key.show(ask)?;
        // SAFETY: the key is open. This asks the person.
        said("NCryptFinalizeKey", unsafe { NCryptFinalizeKey(key.0, 0) })?;
        key.asks_each_time()?;
        key.public()
    }

    fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure> {
        // HelloKeys::check retries this lookup itself.
        let key = open_once(name, NCRYPT_SILENT_FLAG)?;
        key.asks_each_time()?;
        key.public()
    }

    fn wait(ms: u64) {
        std::thread::sleep(std::time::Duration::from_millis(ms));
    }

    fn wrap(&self, name: &str, key: &SealingKey, padding: Padding) -> Result<Vec<u8>, Failure> {
        let to = open(name, NCRYPT_SILENT_FLAG)?;
        let (info, flag) = padding_for(padding);
        let mut wrapped = vec![0; RSA_BYTES];
        let mut length = 0;
        // SAFETY: see the top of this file.
        let status = unsafe {
            NCryptEncrypt(
                to.0,
                key.as_ptr(),
                key.len() as u32,
                info,
                wrapped.as_mut_ptr(),
                wrapped.len() as u32,
                &mut length,
                flag | NCRYPT_SILENT_FLAG,
            )
        };
        said(format_args!("NCryptEncrypt with {padding:?}"), status)?;
        wrapped.truncate(length as usize);
        Ok(wrapped)
    }

    /// Windows has to refuse, and not because it cannot do this at all.
    fn unwrap_silently(&self, name: &str, wrapped: &[u8], padding: Padding) -> Silently {
        let key = match open(name, NCRYPT_SILENT_FLAG) {
            Ok(key) => key,
            Err(no @ (Failure::Cancelled | Failure::Locked { .. })) => {
                return Silently::Stopped(no);
            }
            Err(_) => return Silently::CannotDo,
        };
        let (status, _) = key.decrypt(wrapped, padding, NCRYPT_SILENT_FLAG);
        if let Err(no @ (Failure::Cancelled | Failure::Locked { .. })) = said(
            format_args!("NCryptDecrypt with {padding:?}, where no question may be shown"),
            status,
        ) {
            return Silently::Stopped(no);
        }
        match status {
            0.. => Silently::Worked,
            NTE_NOT_SUPPORTED
            | NOT_SUPPORTED
            | E_NOTIMPL
            | NTE_BAD_FLAGS
            | NTE_BAD_TYPE
            | NTE_BAD_DATA
            | NTE_BAD_LEN
            | NTE_INVALID_PARAMETER
            | E_INVALIDARG => Silently::CannotDo,
            _ => Silently::Refused,
        }
    }

    fn unwrap(
        &self,
        name: &str,
        wrapped: &[u8],
        padding: Padding,
        ask: &Ask<'_>,
    ) -> Result<SealingKey, Failure> {
        let key = open(name, 0)?;
        key.asks_each_time()?;
        key.show(ask)?;
        key.set(GESTURE, 1)?;
        let (status, bytes) = key.decrypt(wrapped, padding, 0);
        said(
            format_args!("NCryptDecrypt with {padding:?} and a question"),
            status,
        )?;
        let bytes = bytes.as_slice().try_into();
        bytes
            .map(Zeroizing::new)
            .map_err(|_| Failure::Failed(Detail::Damaged))
    }

    fn delete(&self, name: &str) {
        let Ok(key) = open(name, NCRYPT_SILENT_FLAG) else {
            return;
        };
        // SAFETY: the key is open. Deleting it also lets the handle go, so it must not be let go
        // again then. Nothing more can be done when it fails: without our file the key is of no use.
        let status = unsafe { NCryptDeleteKey(key.0, NCRYPT_SILENT_FLAG) };
        heard("NCryptDeleteKey", status);
        if status >= 0 {
            std::mem::forget(key);
        }
    }
}

const OAEP: BCRYPT_OAEP_PADDING_INFO = BCRYPT_OAEP_PADDING_INFO {
    pszAlgId: BCRYPT_SHA256_ALGORITHM,
    pbLabel: std::ptr::null_mut(),
    cbLabel: 0,
};

/// What `ncrypt.dll` wants to know about a padding, and its flag.
fn padding_for(padding: Padding) -> (*const c_void, NCRYPT_FLAGS) {
    match padding {
        Padding::Oaep => (std::ptr::from_ref(&OAEP).cast(), NCRYPT_PAD_OAEP_FLAG),
        Padding::Pkcs1 => (std::ptr::null(), NCRYPT_PAD_PKCS1_FLAG),
    }
}

impl Handle {
    fn set(&self, property: Property, value: u32) -> Result<(), Failure> {
        self.set_bytes(property, &value.to_ne_bytes())
    }

    fn set_bytes(&self, property: Property, value: &[u8]) -> Result<(), Failure> {
        let Property(name, property) = property;
        // SAFETY: see the top of this file.
        let status =
            unsafe { NCryptSetProperty(self.0, property, value.as_ptr(), value.len() as u32, 0) };
        said(format_args!("set \"{name}\""), status)
    }

    fn get(&self, property: Property) -> Result<u32, Failure> {
        let Property(name, property) = property;
        let mut value = [0; 4];
        let mut length = 0;
        // SAFETY: see the top of this file.
        let status = unsafe {
            NCryptGetProperty(
                self.0,
                property,
                value.as_mut_ptr(),
                value.len() as u32,
                &mut length,
                0,
            )
        };
        let value = u32::from_ne_bytes(value);
        if status >= 0 && length == 4 {
            heard(format_args!("read \"{name}\", which is {value:#x}"), status);
            return Ok(value);
        }
        said(format_args!("read \"{name}\""), status)?;
        Err(Failure::Failed(Detail::System))
    }

    /// What stands in the question, and the window it stands in front of.
    fn show(&self, ask: &Ask<'_>) -> Result<(), Failure> {
        if let Some(window) = ask.window {
            // It still asks when the window is gone, only somewhere else.
            let _ = self.set_bytes(WINDOW, &(window as usize).to_ne_bytes());
        }
        let words = wide(&sentence(ask));
        let bytes: Vec<u8> = words.iter().flat_map(|unit| unit.to_ne_bytes()).collect();
        // Never a question that does not say what it is about.
        self.set_bytes(CONTEXT, &bytes)
    }

    /// A key of our name that lets itself be used without a question, or that was brought here
    /// from outside so that somebody may know it, is not the one we made.
    fn asks_each_time(&self) -> Result<(), Failure> {
        let usage = self.get(KEY_USAGE)?;
        let cache = self
            .get(CACHE_TYPE[0])
            .or_else(|_| self.get(CACHE_TYPE[1]))?;
        if usage & NCRYPT_ALLOW_KEY_IMPORT_FLAG == 0 && cache == AUTH_MANDATORY {
            Ok(())
        } else {
            Err(Failure::Failed(Detail::System))
        }
    }

    fn public(&self) -> Result<Vec<u8>, Failure> {
        let mut blob = vec![0; 1024];
        let mut length = 0;
        // SAFETY: see the top of this file.
        said("NCryptExportKey, of the public half", unsafe {
            NCryptExportKey(
                self.0,
                0,
                BCRYPT_RSAPUBLIC_BLOB,
                std::ptr::null(),
                blob.as_mut_ptr(),
                blob.len() as u32,
                &mut length,
                NCRYPT_SILENT_FLAG,
            )
        })?;
        blob.truncate(length as usize);
        Ok(blob)
    }

    /// What Windows answered, and what came out.
    fn decrypt(
        &self,
        wrapped: &[u8],
        padding: Padding,
        flags: NCRYPT_FLAGS,
    ) -> (HRESULT, Zeroizing<Vec<u8>>) {
        let (info, flag) = padding_for(padding);
        let mut out = Zeroizing::new(vec![0; RSA_BYTES]);
        let mut length = 0;
        // SAFETY: see the top of this file.
        let status = unsafe {
            NCryptDecrypt(
                self.0,
                wrapped.as_ptr(),
                wrapped.len() as u32,
                info,
                out.as_mut_ptr(),
                out.len() as u32,
                &mut length,
                flag | flags,
            )
        };
        out.truncate(length as usize);
        (status, out)
    }
}

fn storage() -> Result<Handle, Failure> {
    let mut storage = 0;
    // SAFETY: see the top of this file.
    said("NCryptOpenStorageProvider", unsafe {
        NCryptOpenStorageProvider(&mut storage, MS_NGC_KEY_STORAGE_PROVIDER, 0)
    })?;
    Ok(Handle(storage))
}

fn open(name: &str, flags: NCRYPT_FLAGS) -> Result<Handle, Failure> {
    super::retry_open(|| open_once(name, flags), WindowsHello::wait)
}

fn open_once(name: &str, flags: NCRYPT_FLAGS) -> Result<Handle, Failure> {
    let storage = storage()?;
    let name = full_name(name)?;
    let mut key = 0;
    // SAFETY: see the top of this file.
    let status = unsafe { NCryptOpenKey(storage.0, &mut key, name.as_ptr(), 0, flags) };
    opened(status)?;
    Ok(Handle(key))
}

fn opened(status: HRESULT) -> Result<(), Failure> {
    if matches!(status, NTE_BAD_KEYSET | NTE_NO_KEY | NTE_NOT_FOUND) {
        heard("NCryptOpenKey", status);
        return Err(Failure::Failed(Detail::Gone));
    }
    said("NCryptOpenKey", status)
}

/// Hello's storage has names of this form: the user, a domain, a part of it, and the name.
fn full_name(name: &str) -> Result<Vec<u16>, Failure> {
    let user = crate::platform::service::user_sid();
    let user = user.map_err(|_| Failure::Failed(Detail::System))?;
    Ok(wide(&format!("{user}//app.zerohead//{name}")))
}

fn wide(text: &str) -> Vec<u16> {
    text.encode_utf16().chain([0]).collect()
}

fn sentence(ask: &Ask<'_>) -> String {
    format!("zerohead is trying to {}.", ask.reason)
}

/// Only for `windows_hello_asks`, which says what Windows answered to each call. Outside of tests
/// this does nothing, and nothing secret is ever given to it.
fn heard(call: impl Display, status: HRESULT) {
    #[cfg(test)]
    tests::heard(&call.to_string(), status);
    #[cfg(not(test))]
    let _ = (call, status);
}

fn said(call: impl Display, status: HRESULT) -> Result<(), Failure> {
    heard(call, status);
    match status {
        0.. => Ok(()),
        NTE_USER_CANCELLED | NTE_AUTHENTICATION_IGNORED | SCARD_W_CANCELLED_BY_USER | CANCELLED => {
            Err(Failure::Cancelled)
        }
        TPM_20_E_LOCKOUT | TPM_E_DEFEND_LOCK_RUNNING | SCARD_W_CHV_BLOCKED => {
            Err(Failure::Locked { wait_seconds: None })
        }
        _ => Err(Failure::Failed(Detail::System)),
    }
}

#[cfg(test)]
mod tests {
    use std::cell::RefCell;
    use std::path::Path;

    use windows_sys::Win32::Foundation::{NTE_SILENT_CONTEXT, NTE_UI_REQUIRED};
    use windows_sys::Win32::Security::Cryptography::{
        NCRYPT_IMPL_HARDWARE_FLAG, NCRYPT_IMPL_SOFTWARE_FLAG, NCRYPT_IMPL_TYPE_PROPERTY,
        NCRYPT_IMPL_VIRTUAL_ISOLATION_FLAG,
    };

    use super::*;
    use crate::file::{Bytes, KeyFile, Protection};
    use crate::hello::{HelloKeys, name_for};
    use crate::helper::SystemKeys as _;

    const ASK: Ask<'_> = Ask {
        reason: "use the approval key once",
        window: None,
    };
    const AGAIN: &str = "is not known yet, because a question was answered with no. Run it again";

    #[test]
    fn only_opening_a_key_can_report_it_missing() {
        for status in [NTE_BAD_KEYSET, NTE_NO_KEY, NTE_NOT_FOUND] {
            assert_eq!(opened(status), Err(Failure::Failed(Detail::Gone)));
            assert_eq!(
                said("read a property", status),
                Err(Failure::Failed(Detail::System))
            );
        }
    }

    thread_local! {
        /// What Windows refused, for the last line.
        static REFUSED: RefCell<Vec<String>> = const { RefCell::new(Vec::new()) };
    }

    pub(super) fn heard(call: &str, status: HRESULT) {
        let meaning = match status {
            0.. => "",
            NTE_SILENT_CONTEXT => " NTE_SILENT_CONTEXT, it would have to ask",
            NTE_UI_REQUIRED => " NTE_UI_REQUIRED, it would have to ask",
            NTE_USER_CANCELLED => " NTE_USER_CANCELLED",
            NTE_NOT_SUPPORTED => " NTE_NOT_SUPPORTED",
            NTE_INVALID_PARAMETER => " NTE_INVALID_PARAMETER",
            NTE_BAD_FLAGS => " NTE_BAD_FLAGS",
            NTE_BAD_DATA => " NTE_BAD_DATA",
            NTE_BAD_KEYSET | NTE_NO_KEY | NTE_NOT_FOUND => " no such key",
            _ => "",
        };
        println!("    {call}: {status:#010x}{meaning}");
        // Looking for a key that is not there is a part of every run.
        if status < 0 && !matches!(status, NTE_BAD_KEYSET | NTE_NO_KEY | NTE_NOT_FOUND) {
            REFUSED.with_borrow_mut(|all| all.push(format!("{call}: {status:#010x}{meaning}")));
        }
    }

    fn refused() -> String {
        match REFUSED.take() {
            all if all.is_empty() => "no call says why".to_owned(),
            all => format!("Windows answered [{}]", all.join("; ")),
        }
    }

    fn step(text: &str) {
        println!("\n{text}");
    }

    /// Takes the key away in every case, also when the test breaks off.
    struct Clean(String);

    impl Drop for Clean {
        fn drop(&mut self) {
            step("Taking the key away again, if there is one.");
            WindowsHello.delete(&self.0);
        }
    }

    /// Asks a person, so it never runs by itself. On a Windows PC with Hello set up:
    /// `cargo test -p zerohead-presence -- --ignored --nocapture windows_hello_asks`
    ///
    /// It goes the way of the app, says what Windows answered to each call, and ends with one line
    /// that says what this PC can do. Nothing in what it writes is secret.
    #[test]
    #[ignore = "needs a person at a Windows PC with Windows Hello"]
    fn windows_hello_asks() {
        let version = std::process::Command::new("cmd")
            .args(["/c", "ver"])
            .output();
        let version = version.map_or_else(
            |error| error.to_string(),
            |output| String::from_utf8_lossy(&output.stdout).trim().to_owned(),
        );
        println!("\n{version}");
        println!("Say yes to each question of Windows Hello, until this window says otherwise.");
        println!(
            "Except for the check of the new key, each should say: \"{}\"",
            sentence(&ASK)
        );
        println!("If one has other words or none, please say so.");

        let path = Path::new("zerohead-presence-test");
        let clean = Clean(name_for(path));
        let result = go_through_it(path, &clean.0);
        drop(clean);
        let (Ok(line) | Err(line)) = &result;
        println!("\nThis PC: Windows Hello {line}.\n");
        assert!(result.is_ok(), "see the line above");
    }

    /// The rest of the sentence "Windows Hello …".
    fn go_through_it(path: &Path, name: &str) -> Result<String, String> {
        let keys = HelloKeys::new(WindowsHello);
        step("1. Is it set up?");
        if keys.way().is_none() {
            return Err("does not work, because no PIN is set up for it".to_owned());
        }
        println!("    yes");

        step(
            "2. Making and checking a key. SAY YES TO BOTH. The check may repeat if Windows needs the second padding.",
        );
        println!(
            "    The check should say: \"{}\"",
            sentence(&Ask {
                reason: crate::hello::CHECK_KEY,
                window: None
            })
        );
        let file = match keys.create(path, &ASK) {
            Ok((file, _)) => file,
            Err(Failure::Cancelled) => return Err(AGAIN.to_owned()),
            Err(failure) => {
                let why = format!("no key could be made ({failure:?}, {})", refused());
                return Err(format!("does not work, because {why}. {}", by_hand(name)));
            }
        };
        println!("    a key was made. {}", chip(name));
        let Protection::Hello { padding, .. } = &file.protection else {
            return Err("does not work, because the file is not of its kind".to_owned());
        };
        let works = match padding {
            Padding::Oaep => "works with OAEP",
            Padding::Pkcs1 => "works with PKCS#1 v1.5",
        };
        refused();

        step("3. Signing two messages with it. SAY YES. There should be one question.");
        match sign(&keys, &file) {
            Ok(true) => println!("    both signatures are right"),
            Ok(false) => return Err("does not work, because a signature is wrong".to_owned()),
            Err(Failure::Cancelled) => return Err(AGAIN.to_owned()),
            Err(failure) => {
                let why = format!("the key does not open ({failure:?}, {})", refused());
                return Err(format!("does not work, because {why}. {}", by_hand(name)));
            }
        }

        step("4. The last question. CLOSE THIS ONE, or press Cancel.");
        match sign(&keys, &file) {
            Err(Failure::Cancelled) => println!("    understood as a no"),
            Ok(_) => {
                let what = "the last question was answered with yes or never came";
                return Err(format!("{works}, but {what}"));
            }
            Err(failure) => {
                let what = format!("a no is not understood ({failure:?}, {})", refused());
                return Err(format!("{works}, but {what}"));
            }
        }

        step("5. Forgetting the key. Nobody should be asked.");
        keys.forget(&file.protection);
        match keys.check(&file.protection) {
            Err(Failure::Failed(Detail::Gone)) => Ok(works.to_owned()),
            other => Err(format!("{works}, but its key is still there ({other:?})")),
        }
    }

    fn sign(keys: &HelloKeys<WindowsHello>, file: &KeyFile) -> Result<bool, Failure> {
        let key = file.key().ok_or(Failure::Failed(Detail::Damaged))?;
        let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
        let signed = keys.sign(&file.protection, &key, &messages, &ASK)?;
        Ok(crate::sealed::verify(&key, &messages, &signed))
    }

    /// Goes on where the app gives up, in case it only takes an answer for something else: does
    /// each padding work when the person is asked?
    fn by_hand(name: &str) -> String {
        step("This is where the app gives up. Each way by hand now. SAY YES each time.");
        if WindowsHello.public_key(name).is_err() {
            WindowsHello.delete(name);
            if let Err(failure) = WindowsHello.create(name, &ASK) {
                return format!("By hand no key can be made either ({failure:?})");
            }
            println!("    a key was made. {}", chip(name));
        }
        let secret: SealingKey = Zeroizing::new(crate::sealed::random());
        let answers = [Padding::Oaep, Padding::Pkcs1].map(|padding| {
            let opened = WindowsHello
                .wrap(name, &secret, padding)
                .and_then(|wrapped| WindowsHello.unwrap(name, &wrapped, padding, &ASK));
            let answer = match opened {
                Ok(opened) if *opened == *secret => "works".to_owned(),
                Ok(_) => "gives something else".to_owned(),
                Err(failure) => format!("does not work ({failure:?})"),
            };
            format!("{padding:?} {answer}")
        });
        format!("By hand and with a question, {}", answers.join(" and "))
    }

    fn chip(name: &str) -> String {
        let property = Property("Impl Type", NCRYPT_IMPL_TYPE_PROPERTY);
        let of_key = open(name, NCRYPT_SILENT_FLAG).and_then(|key| key.get(property));
        let flags = of_key.or_else(|_| storage().and_then(|storage| storage.get(property)));
        let Ok(flags) = flags else {
            return "Windows does not say whether it is in a TPM.".to_owned();
        };
        let mut kinds = Vec::new();
        for (flag, kind) in [
            (NCRYPT_IMPL_HARDWARE_FLAG, "in hardware, so in a TPM"),
            (NCRYPT_IMPL_SOFTWARE_FLAG, "in software"),
            (NCRYPT_IMPL_VIRTUAL_ISOLATION_FLAG, "kept apart by VBS"),
        ] {
            if flags & flag != 0 {
                kinds.push(kind);
            }
        }
        format!("Windows says it is [{}] ({flags:#x}).", kinds.join(", "))
    }
}
