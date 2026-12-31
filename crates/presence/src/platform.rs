//! What this program needs from the system besides the prompts.

use std::fs::File;
use std::io;

/// The runner's own code for files that hold keys, so both have one meaning of "private". It is
/// taken in as a file because `zerohead-runner` as a dependency would bring a web client and an
/// async runtime into a program that should stay small.
#[path = "../../runner/src/platform/private.rs"]
// On Unix `file.rs` makes the open file private itself, and nothing is restored here.
#[allow(dead_code)]
pub(crate) mod private;

/// `private.rs` asks for the user here, as it does in the runner.
#[cfg(windows)]
pub(crate) mod service {
    pub(crate) use super::user::user_sid;
}

/// stdin without the buffer of `std::io::stdin`, which would keep a password for as long as the
/// program runs.
pub(crate) fn stdin() -> io::Result<File> {
    #[cfg(unix)]
    {
        use std::os::fd::AsFd as _;
        Ok(File::from(io::stdin().as_fd().try_clone_to_owned()?))
    }
    #[cfg(windows)]
    {
        use std::os::windows::io::AsHandle as _;
        Ok(File::from(io::stdin().as_handle().try_clone_to_owned()?))
    }
}

pub(crate) fn stdout() -> io::Result<File> {
    #[cfg(unix)]
    {
        use std::os::fd::AsFd as _;
        Ok(File::from(io::stdout().as_fd().try_clone_to_owned()?))
    }
    #[cfg(windows)]
    {
        use std::os::windows::io::AsHandle as _;
        Ok(File::from(io::stdout().as_handle().try_clone_to_owned()?))
    }
}

/// The first thing this program does. A failure changes nothing else, so it is not reported.
///
/// On Linux another program of the same user can then neither attach to this one nor read its
/// memory, and a crash leaves no copy of it on disk. Root still can. macOS and Windows have no
/// such switch for a program that is not signed (`README.md`).
///
/// On Windows libraries are loaded only from the system's own folder from here on, never from the
/// folder of the app, which this user can write to. For those that are loaded before this line
/// `build.rs` tells the linker the same.
pub(crate) fn harden() {
    #[cfg(target_os = "linux")]
    let _ = rustix::process::set_dumpable_behavior(rustix::process::DumpableBehavior::NotDumpable);
    #[cfg(windows)]
    {
        use windows_sys::Win32::System::LibraryLoader::{
            LOAD_LIBRARY_SEARCH_SYSTEM32, SetDefaultDllDirectories,
        };
        // SAFETY: it takes a number and no pointer.
        #[allow(unsafe_code)]
        unsafe {
            SetDefaultDllDirectories(LOAD_LIBRARY_SEARCH_SYSTEM32)
        };
    }
}

#[cfg(windows)]
mod user {
    //! `unsafe` only for the four calls that ask Windows which user this is. Each gets pointers
    //! to buffers that outlive it.
    #![allow(unsafe_code)]

    use std::io;

    use windows_sys::Win32::Foundation::{CloseHandle, HANDLE, LocalFree};
    use windows_sys::Win32::Security::Authorization::ConvertSidToStringSidW;
    use windows_sys::Win32::Security::{GetTokenInformation, TOKEN_QUERY, TOKEN_USER, TokenUser};
    use windows_sys::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};

    struct Token(HANDLE);

    impl Drop for Token {
        fn drop(&mut self) {
            // SAFETY: the handle came from OpenProcessToken and is closed once.
            unsafe { CloseHandle(self.0) };
        }
    }

    /// The security identifier of the user this program runs as. The runner asks `whoami`; this
    /// program starts no other one.
    pub(crate) fn user_sid() -> io::Result<String> {
        let mut token: HANDLE = std::ptr::null_mut();
        // SAFETY: the process handle is this process's own and needs no closing.
        if unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token) } == 0 {
            return Err(io::Error::last_os_error());
        }
        let token = Token(token);
        // A TOKEN_USER and the identifier behind it, at most 68 bytes. `u64` keeps it aligned.
        let mut buffer = [0u64; 32];
        let mut length = 0;
        // SAFETY: Windows writes at most the size it is given into `buffer`.
        let read = unsafe {
            GetTokenInformation(
                token.0,
                TokenUser,
                buffer.as_mut_ptr().cast(),
                size_of_val(&buffer) as u32,
                &mut length,
            )
        };
        if read == 0 {
            return Err(io::Error::last_os_error());
        }
        let mut text: *mut u16 = std::ptr::null_mut();
        // SAFETY: Windows filled `buffer` with a TOKEN_USER, whose identifier points into it.
        let written = unsafe {
            let user = &*buffer.as_ptr().cast::<TOKEN_USER>();
            ConvertSidToStringSidW(user.User.Sid, &mut text)
        };
        if written == 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: Windows wrote a NUL-terminated string at `text`, which is read to its end and
        // then freed the way Windows asks for.
        unsafe {
            let length = (0..).take_while(|&i| *text.add(i) != 0).count();
            let sid = String::from_utf16_lossy(std::slice::from_raw_parts(text, length));
            LocalFree(text.cast());
            Ok(sid)
        }
    }
}
