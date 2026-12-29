//! The calls to Windows Hello's key storage (`hello.rs` says why these).
//!
//! `unsafe` only for calls of `ncrypt.dll`. Every pointer given to it is to a buffer that outlives
//! the call and comes with its length, or to text that ends with a NUL. It keeps none of them.
#![allow(unsafe_code)]

use windows::Security::Credentials::KeyCredentialManager;
use windows_sys::Win32::Foundation::{
    E_INVALIDARG, NTE_AUTHENTICATION_IGNORED, NTE_BAD_FLAGS, NTE_BAD_KEYSET, NTE_BAD_TYPE,
    NTE_INVALID_PARAMETER, NTE_NO_KEY, NTE_NOT_FOUND, NTE_NOT_SUPPORTED, NTE_USER_CANCELLED,
    SCARD_W_CANCELLED_BY_USER, SCARD_W_CHV_BLOCKED, TPM_20_E_LOCKOUT, TPM_E_DEFEND_LOCK_RUNNING,
};
use windows_sys::Win32::Security::Cryptography::{
    BCRYPT_OAEP_PADDING_INFO, BCRYPT_RSA_ALGORITHM, BCRYPT_RSAPUBLIC_BLOB, BCRYPT_SHA256_ALGORITHM,
    MS_NGC_KEY_STORAGE_PROVIDER, NCRYPT_ALLOW_DECRYPT_FLAG, NCRYPT_ALLOW_KEY_IMPORT_FLAG,
    NCRYPT_ALLOW_SIGNING_FLAG, NCRYPT_FLAGS, NCRYPT_HANDLE, NCRYPT_KEY_USAGE_PROPERTY,
    NCRYPT_LENGTH_PROPERTY, NCRYPT_PAD_OAEP_FLAG, NCRYPT_PIN_CACHE_IS_GESTURE_REQUIRED_PROPERTY,
    NCRYPT_SILENT_FLAG, NCRYPT_USE_CONTEXT_PROPERTY, NCRYPT_WINDOW_HANDLE_PROPERTY,
    NCryptCreatePersistedKey, NCryptDecrypt, NCryptDeleteKey, NCryptEncrypt, NCryptExportKey,
    NCryptFinalizeKey, NCryptFreeObject, NCryptGetProperty, NCryptOpenKey,
    NCryptOpenStorageProvider, NCryptSetProperty,
};
use windows_sys::core::{HRESULT, PCWSTR, w};
use zeroize::Zeroizing;

use super::Hello;
use crate::helper::Ask;
use crate::protocol::{Detail, Failure};
use crate::sealed::SealingKey;

/// `NCRYPT_NGC_CACHE_TYPE_PROPERTY`, and its name on older versions. In no public header, see
/// `hello.rs`.
const CACHE_TYPE: [PCWSTR; 2] = [w!("NgcCacheType"), w!("NgcCacheTypeProperty")];
/// `NCRYPT_NGC_CACHE_TYPE_PROPERTY_AUTH_MANDATORY_FLAG`: every use asks.
const AUTH_MANDATORY: u32 = 1;
const RSA_BITS: u32 = 2048;
const RSA_BYTES: usize = RSA_BITS as usize / 8;
/// `ERROR_CANCELLED` as an HRESULT.
const CANCELLED: HRESULT = 0x8007_04C7_u32 as HRESULT;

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
        said(unsafe {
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
        key.set(NCRYPT_LENGTH_PROPERTY, RSA_BITS)?;
        // Only decrypting is needed. The pair is what is known to be taken.
        let usage = NCRYPT_ALLOW_DECRYPT_FLAG | NCRYPT_ALLOW_SIGNING_FLAG;
        key.set(NCRYPT_KEY_USAGE_PROPERTY, usage)?;
        key.set(CACHE_TYPE[0], AUTH_MANDATORY)
            .or_else(|_| key.set(CACHE_TYPE[1], AUTH_MANDATORY))?;
        key.show(ask)?;
        // SAFETY: the key is open. This asks the person.
        said(unsafe { NCryptFinalizeKey(key.0, 0) })?;
        key.asks_each_time()?;
        key.public()
    }

    fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure> {
        let key = open(name, NCRYPT_SILENT_FLAG)?;
        key.asks_each_time()?;
        key.public()
    }

    fn wrap(&self, name: &str, key: &SealingKey) -> Result<Vec<u8>, Failure> {
        let to = open(name, NCRYPT_SILENT_FLAG)?;
        let mut wrapped = vec![0; RSA_BYTES];
        let mut length = 0;
        // SAFETY: see the top of this file.
        said(unsafe {
            NCryptEncrypt(
                to.0,
                key.as_ptr(),
                key.len() as u32,
                std::ptr::from_ref(&OAEP).cast(),
                wrapped.as_mut_ptr(),
                wrapped.len() as u32,
                &mut length,
                NCRYPT_PAD_OAEP_FLAG | NCRYPT_SILENT_FLAG,
            )
        })?;
        wrapped.truncate(length as usize);
        Ok(wrapped)
    }

    /// Windows has to refuse, and not because it cannot do this at all.
    fn would_ask(&self, name: &str, wrapped: &[u8]) -> bool {
        let Ok(key) = open(name, NCRYPT_SILENT_FLAG) else {
            return false;
        };
        let (status, _) = key.decrypt(wrapped, NCRYPT_SILENT_FLAG);
        status < 0
            && !matches!(
                status,
                NTE_NOT_SUPPORTED
                    | NTE_BAD_FLAGS
                    | NTE_BAD_TYPE
                    | NTE_INVALID_PARAMETER
                    | E_INVALIDARG
            )
    }

    fn unwrap(&self, name: &str, wrapped: &[u8], ask: &Ask<'_>) -> Result<SealingKey, Failure> {
        let key = open(name, 0)?;
        key.asks_each_time()?;
        key.show(ask)?;
        key.set(NCRYPT_PIN_CACHE_IS_GESTURE_REQUIRED_PROPERTY, 1)?;
        let (status, bytes) = key.decrypt(wrapped, 0);
        said(status)?;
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
        if unsafe { NCryptDeleteKey(key.0, NCRYPT_SILENT_FLAG) } >= 0 {
            std::mem::forget(key);
        }
    }
}

const OAEP: BCRYPT_OAEP_PADDING_INFO = BCRYPT_OAEP_PADDING_INFO {
    pszAlgId: BCRYPT_SHA256_ALGORITHM,
    pbLabel: std::ptr::null_mut(),
    cbLabel: 0,
};

impl Handle {
    fn set(&self, property: PCWSTR, value: u32) -> Result<(), Failure> {
        self.set_bytes(property, &value.to_ne_bytes())
    }

    fn set_bytes(&self, property: PCWSTR, value: &[u8]) -> Result<(), Failure> {
        // SAFETY: see the top of this file.
        said(unsafe { NCryptSetProperty(self.0, property, value.as_ptr(), value.len() as u32, 0) })
    }

    fn get(&self, property: PCWSTR) -> Result<u32, Failure> {
        let mut value = [0; 4];
        let mut length = 0;
        // SAFETY: see the top of this file.
        said(unsafe {
            NCryptGetProperty(
                self.0,
                property,
                value.as_mut_ptr(),
                value.len() as u32,
                &mut length,
                0,
            )
        })?;
        Ok(u32::from_ne_bytes(value))
    }

    /// What stands in the question, and the window it stands in front of.
    fn show(&self, ask: &Ask<'_>) -> Result<(), Failure> {
        if let Some(window) = ask.window {
            // It still asks when the window is gone, only somewhere else.
            let _ = self.set_bytes(
                NCRYPT_WINDOW_HANDLE_PROPERTY,
                &(window as usize).to_ne_bytes(),
            );
        }
        let words = wide(&format!("zerohead is trying to {}.", ask.reason));
        let bytes: Vec<u8> = words.iter().flat_map(|unit| unit.to_ne_bytes()).collect();
        // Never a question that does not say what it is about.
        self.set_bytes(NCRYPT_USE_CONTEXT_PROPERTY, &bytes)
    }

    /// A key of our name that lets itself be used without a question, or that was brought here
    /// from outside so that somebody may know it, is not the one we made.
    fn asks_each_time(&self) -> Result<(), Failure> {
        let usage = self.get(NCRYPT_KEY_USAGE_PROPERTY)?;
        let cache = self
            .get(CACHE_TYPE[0])
            .or_else(|_| self.get(CACHE_TYPE[1]))?;
        if usage & NCRYPT_ALLOW_KEY_IMPORT_FLAG == 0 && cache == AUTH_MANDATORY {
            Ok(())
        } else {
            Err(Failure::Failed(Detail::Gone))
        }
    }

    fn public(&self) -> Result<Vec<u8>, Failure> {
        let mut blob = vec![0; 1024];
        let mut length = 0;
        // SAFETY: see the top of this file.
        said(unsafe {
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
    fn decrypt(&self, wrapped: &[u8], flags: NCRYPT_FLAGS) -> (HRESULT, Zeroizing<Vec<u8>>) {
        let mut out = Zeroizing::new(vec![0; RSA_BYTES]);
        let mut length = 0;
        // SAFETY: see the top of this file.
        let status = unsafe {
            NCryptDecrypt(
                self.0,
                wrapped.as_ptr(),
                wrapped.len() as u32,
                std::ptr::from_ref(&OAEP).cast(),
                out.as_mut_ptr(),
                out.len() as u32,
                &mut length,
                NCRYPT_PAD_OAEP_FLAG | flags,
            )
        };
        out.truncate(length as usize);
        (status, out)
    }
}

fn storage() -> Result<Handle, Failure> {
    let mut storage = 0;
    // SAFETY: see the top of this file.
    said(unsafe { NCryptOpenStorageProvider(&mut storage, MS_NGC_KEY_STORAGE_PROVIDER, 0) })?;
    Ok(Handle(storage))
}

fn open(name: &str, flags: NCRYPT_FLAGS) -> Result<Handle, Failure> {
    let storage = storage()?;
    let name = full_name(name)?;
    let mut key = 0;
    // SAFETY: see the top of this file.
    said(unsafe { NCryptOpenKey(storage.0, &mut key, name.as_ptr(), 0, flags) })?;
    Ok(Handle(key))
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

fn said(status: HRESULT) -> Result<(), Failure> {
    match status {
        0.. => Ok(()),
        NTE_USER_CANCELLED | NTE_AUTHENTICATION_IGNORED | SCARD_W_CANCELLED_BY_USER | CANCELLED => {
            Err(Failure::Cancelled)
        }
        TPM_20_E_LOCKOUT | TPM_E_DEFEND_LOCK_RUNNING | SCARD_W_CHV_BLOCKED => {
            Err(Failure::Locked { wait_seconds: None })
        }
        NTE_BAD_KEYSET | NTE_NO_KEY | NTE_NOT_FOUND => Err(Failure::Failed(Detail::Gone)),
        _ => Err(Failure::Failed(Detail::System)),
    }
}

#[cfg(test)]
mod tests {
    use std::path::Path;

    use super::*;
    use crate::file::Bytes;
    use crate::hello::HelloKeys;
    use crate::helper::SystemKeys as _;

    /// Asks a person, so it never runs by itself. On a Windows PC with Hello set up:
    /// `cargo test -p zerohead-presence -- --ignored --nocapture windows_hello_asks`
    #[test]
    #[ignore = "needs a person at a Windows PC with Windows Hello"]
    fn windows_hello_asks() {
        println!("Say yes to two questions of Windows Hello, and close the third.");
        println!("Each has to say what zerohead is trying to do.");
        let keys = HelloKeys::new(WindowsHello);
        assert!(keys.way().is_some(), "Windows Hello is not set up here");
        let ask = Ask {
            reason: "use the approval key once",
            window: None,
        };
        let path = Path::new("zerohead-presence-test");
        let (file, _) = keys.create(path, &ask).expect(
            "no key: this Windows does not take OAEP here, or its key does not ask each time",
        );
        let key = file.key().unwrap();
        let messages = [Bytes(b"one".to_vec()), Bytes(b"two".to_vec())];
        let signed = keys.sign(&file.protection, &key, &messages, &ask).unwrap();
        assert!(crate::sealed::verify(&key, &messages, &signed));
        let closed = keys.sign(&file.protection, &key, &messages, &ask);
        keys.forget(&file.protection);
        assert_eq!(closed, Err(Failure::Cancelled));
        let gone = Err(Failure::Failed(Detail::Gone));
        assert_eq!(keys.check(&file.protection), gone);
    }
}
