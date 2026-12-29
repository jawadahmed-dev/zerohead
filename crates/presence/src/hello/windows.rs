//! The calls to Windows Hello, through Microsoft's `windows` crate.
//!
//! `unsafe` for three things only: two interfaces of Windows that the crate does not have yet,
//! reading a Windows buffer in place so that the copy of the signature in it can be wiped too, and
//! finding Hello's dialog to bring it to the front.
#![allow(unsafe_code)]

use std::ffi::c_void;
use std::sync::mpsc::{self, RecvTimeoutError};
use std::time::Duration;

use windows::Security::Credentials::{
    KeyCredential, KeyCredentialCreationOption, KeyCredentialManager, KeyCredentialOperationResult,
    KeyCredentialRetrievalResult, KeyCredentialStatus,
};
use windows::Security::Cryptography::Core::{
    AsymmetricAlgorithmNames, AsymmetricKeyAlgorithmProvider, CryptographicEngine,
};
use windows::Security::Cryptography::CryptographicBuffer;
use windows::Storage::Streams::IBuffer;
use windows::UI::WindowId;
use windows::Win32::System::WinRT::IBufferByteAccess;
use windows_core::{GUID, HRESULT, HSTRING, IUnknown, IUnknown_Vtbl, Interface as _, interface};
use windows_future::IAsyncOperation;
use windows_sys::Win32::UI::WindowsAndMessaging::{FindWindowW, SetForegroundWindow};
use zeroize::{Zeroize as _, Zeroizing};

use super::Hello;
use crate::protocol::{Detail, Failure};

/// `IKeyCredentialManagerCreateWithWindowStatics` and `IKeyCredentialWithWindow` of the Windows
/// SDK 10.0.28000 (`windows.security.credentials.idl`): the calls that put Hello's prompt in front
/// of a window. A Windows that does not have them says so when they are asked for, and one that does
/// not take a window of another program fails without a question. The plain calls follow then.
///
/// The first three functions are those of `IInspectable`, the base of every such interface, because
/// the macro knows only `IUnknown` as a base.
/// <https://learn.microsoft.com/en-us/uwp/api/windows.security.credentials.keycredential.requestsignforwindowasync>
#[interface("30B1B9C9-61EF-43E8-88AC-CC433B38D1A6")]
unsafe trait ICreateForWindow: IUnknown {
    fn get_iids(&self, count: *mut u32, iids: *mut *mut GUID) -> HRESULT;
    fn get_runtime_class_name(&self, name: *mut *mut c_void) -> HRESULT;
    fn get_trust_level(&self, level: *mut i32) -> HRESULT;
    fn request_create_for_window_async(
        &self,
        window: WindowId,
        name: *mut c_void,
        option: KeyCredentialCreationOption,
        operation: *mut *mut c_void,
    ) -> HRESULT;
}

#[interface("050DEB3B-B19C-4635-9DF6-5650D66C62B1")]
unsafe trait ISignForWindow: IUnknown {
    fn get_iids(&self, count: *mut u32, iids: *mut *mut GUID) -> HRESULT;
    fn get_runtime_class_name(&self, name: *mut *mut c_void) -> HRESULT;
    fn get_trust_level(&self, level: *mut i32) -> HRESULT;
    fn request_sign_for_window_async(
        &self,
        window: WindowId,
        data: *mut c_void,
        operation: *mut *mut c_void,
    ) -> HRESULT;
}

pub(crate) struct WindowsHello;

impl Hello for WindowsHello {
    fn available(&self) -> bool {
        KeyCredentialManager::IsSupportedAsync()
            .and_then(|operation| operation.join())
            .unwrap_or(false)
    }

    fn create(&self, name: &str, window: Option<u64>) -> Result<Vec<u8>, Failure> {
        let name = HSTRING::from(name);
        // The name is new, so there is nothing to replace. If there is, it is not ours.
        let option = KeyCredentialCreationOption::FailIfExists;
        let result = window
            .and_then(|window| create_for_window(&name, option, window)?.join().ok())
            .map_or_else(
                || in_front(|| KeyCredentialManager::RequestCreateAsync(&name, option)?.join()),
                Ok,
            )
            .map_err(failed)?;
        said(result.Status().map_err(failed)?)?;
        encoded(&result.Credential().map_err(failed)?).map_err(failed)
    }

    fn public_key(&self, name: &str) -> Result<Vec<u8>, Failure> {
        encoded(&open(name)?).map_err(failed)
    }

    fn sign(
        &self,
        name: &str,
        data: &[u8],
        window: Option<u64>,
    ) -> Result<Zeroizing<Vec<u8>>, Failure> {
        let credential = open(name)?;
        let data = CryptographicBuffer::CreateFromByteArray(data).map_err(failed)?;
        let result = window
            .and_then(|window| sign_for_window(&credential, &data, window)?.join().ok())
            .map_or_else(
                || in_front(|| credential.RequestSignAsync(&data)?.join()),
                Ok,
            )
            .map_err(failed)?;
        said(result.Status().map_err(failed)?)?;
        take(&result.Result().map_err(failed)?).map_err(failed)
    }

    fn is_pkcs1(&self, public_key: &[u8], data: &[u8], signature: &[u8]) -> bool {
        let verify = || -> windows_core::Result<bool> {
            let public_key = CryptographicBuffer::CreateFromByteArray(public_key)?;
            let data = CryptographicBuffer::CreateFromByteArray(data)?;
            let key = AsymmetricKeyAlgorithmProvider::OpenAlgorithm(
                &AsymmetricAlgorithmNames::RsaSignPkcs1Sha256()?,
            )?
            .ImportDefaultPublicKeyBlob(&public_key)?;
            let signature = CryptographicBuffer::CreateFromByteArray(signature)?;
            let verified = CryptographicEngine::VerifySignature(&key, &data, &signature);
            with_bytes(&signature, |bytes| bytes.zeroize())?;
            verified
        };
        verify().unwrap_or(false)
    }

    fn delete(&self, name: &str) {
        // Nothing more can be done when it fails: without the file the credential is of no use.
        let _ = KeyCredentialManager::DeleteAsync(&HSTRING::from(name))
            .and_then(|operation| operation.join());
    }
}

fn open(name: &str) -> Result<KeyCredential, Failure> {
    let result = KeyCredentialManager::OpenAsync(&HSTRING::from(name))
        .and_then(|operation| operation.join())
        .map_err(failed)?;
    said(result.Status().map_err(failed)?)?;
    result.Credential().map_err(failed)
}

/// None on a Windows without this call.
fn create_for_window(
    name: &HSTRING,
    option: KeyCredentialCreationOption,
    window: u64,
) -> Option<IAsyncOperation<KeyCredentialRetrievalResult>> {
    let manager = windows_core::factory::<KeyCredentialManager, ICreateForWindow>().ok()?;
    let window = WindowId { Value: window };
    let mut operation = std::ptr::null_mut();
    // SAFETY: an HSTRING is one pointer, and passing it by its bits lends it for the call, during
    // which `name` lives. Windows writes an operation that is ours to `operation`, or leaves it
    // null.
    unsafe {
        let name = std::mem::transmute_copy(name);
        let asked = manager.request_create_for_window_async(window, name, option, &mut operation);
        asked.ok().ok()?;
        started(operation)
    }
}

fn sign_for_window(
    credential: &KeyCredential,
    data: &IBuffer,
    window: u64,
) -> Option<IAsyncOperation<KeyCredentialOperationResult>> {
    let credential = credential.cast::<ISignForWindow>().ok()?;
    let window = WindowId { Value: window };
    let mut operation = std::ptr::null_mut();
    // SAFETY: `data` lives through the call, and Windows writes an operation that is ours to
    // `operation`, or leaves it null.
    unsafe {
        let asked = credential.request_sign_for_window_async(window, data.as_raw(), &mut operation);
        asked.ok().ok()?;
        started(operation)
    }
}

/// # Safety
/// `operation` is null, or an `IAsyncOperation<T>` that the caller owns and gives away here.
unsafe fn started<T: windows_core::RuntimeType + 'static>(
    operation: *mut c_void,
) -> Option<IAsyncOperation<T>> {
    // SAFETY: the caller's promise.
    (!operation.is_null()).then(|| unsafe { IAsyncOperation::from_raw(operation) })
}

fn encoded(credential: &KeyCredential) -> windows_core::Result<Vec<u8>> {
    with_bytes(
        &credential.RetrievePublicKeyWithDefaultBlobType()?,
        |bytes| bytes.to_vec(),
    )
}

/// The bytes of `buffer`, which are wiped in it.
fn take(buffer: &IBuffer) -> windows_core::Result<Zeroizing<Vec<u8>>> {
    with_bytes(buffer, |bytes| {
        let copy = Zeroizing::new(bytes.to_vec());
        bytes.zeroize();
        copy
    })
}

fn with_bytes<T>(buffer: &IBuffer, f: impl FnOnce(&mut [u8]) -> T) -> windows_core::Result<T> {
    let length = buffer.Length()? as usize;
    if length == 0 {
        return Ok(f(&mut []));
    }
    let access = buffer.cast::<IBufferByteAccess>()?;
    // SAFETY: Windows gives the start of `Length` bytes that live as long as the buffer, and
    // nobody else uses this one now.
    unsafe { Ok(f(std::slice::from_raw_parts_mut(access.Buffer()?, length))) }
}

/// Runs `ask` and brings Hello's dialog to the front as soon as it is there. An older Windows
/// can open it behind the app. It lets this program move the dialog, because the app that started
/// it was in front:
/// <https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setforegroundwindow>
fn in_front<T>(ask: impl FnOnce() -> T) -> T {
    let (done, answered) = mpsc::channel::<()>();
    std::thread::scope(|scope| {
        scope.spawn(move || {
            let class: Vec<u16> = "Credential Dialog Xaml Host\0".encode_utf16().collect();
            for _ in 0..40 {
                let wait = answered.recv_timeout(Duration::from_millis(100));
                if wait != Err(RecvTimeoutError::Timeout) {
                    return;
                }
                // SAFETY: `class` ends with a NUL and outlives the call. When the dialog is gone
                // before the second call, that one does nothing.
                let shown = unsafe {
                    let dialog = FindWindowW(class.as_ptr(), std::ptr::null());
                    !dialog.is_null() && SetForegroundWindow(dialog) != 0
                };
                if shown {
                    return;
                }
            }
        });
        let answer = ask();
        drop(done);
        answer
    })
}

fn said(status: KeyCredentialStatus) -> Result<(), Failure> {
    match status {
        KeyCredentialStatus::Success => Ok(()),
        KeyCredentialStatus::UserCanceled | KeyCredentialStatus::UserPrefersPassword => {
            Err(Failure::Cancelled)
        }
        KeyCredentialStatus::SecurityDeviceLocked => Err(Failure::Locked { wait_seconds: None }),
        KeyCredentialStatus::NotFound => Err(Failure::Failed(Detail::Gone)),
        _ => Err(Failure::Failed(Detail::System)),
    }
}

fn failed(_: windows_core::Error) -> Failure {
    Failure::Failed(Detail::System)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::file::Bytes;
    use crate::hello::HelloKeys;
    use crate::helper::{Ask, SystemKeys as _};

    /// Asks a person, so it never runs by itself. On a Windows PC with Hello set up:
    /// `cargo test -p zerohead-presence -- --ignored --nocapture windows_hello_asks`
    #[test]
    #[ignore = "needs a person at a Windows PC with Windows Hello"]
    fn windows_hello_asks() {
        println!("Say yes to three prompts of Windows Hello, and close the fourth.");
        let keys = HelloKeys::new(WindowsHello);
        assert!(keys.way().is_some(), "Windows Hello is not set up here");
        let ask = Ask {
            reason: "try the approval key",
            window: None,
        };
        let (file, _) = keys.create(None).unwrap();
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
