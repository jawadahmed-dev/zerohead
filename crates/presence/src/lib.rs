//! The approval key of a desktop: a P-256 key that signs entries of the trust list
//! (`connect/PROTOCOL.md` §17), and only when the person at the computer says yes.
//!
//! AI agents run commands as the same user on the same computer, so a key in a file that only
//! "this user" may read is no protection against them. Every use of this key therefore needs the
//! person: Touch ID or the Mac's password ([`enclave`]), Windows Hello ([`hello`]), or an
//! approval password where there is neither ([`password`]). `README.md` has the protocol the app
//! speaks and what this does not stop.

mod enclave;
mod entries;
mod file;
mod hello;
mod helper;
mod password;
mod platform;
mod protocol;
mod sealed;

use std::process::ExitCode;

/// Answers requests on stdin until it ends.
pub fn run() -> ExitCode {
    platform::harden();
    let system = system();
    let (Ok(input), Ok(output)) = (platform::stdin(), platform::stdout()) else {
        return ExitCode::FAILURE;
    };
    let helper = helper::Helper::new(system.as_deref(), password::Cost::STRONG);
    match helper.serve(input, output) {
        Ok(()) => ExitCode::SUCCESS,
        Err(_) => ExitCode::FAILURE,
    }
}

/// The way this system itself can ask for the person, if it has one.
fn system() -> Option<Box<dyn helper::SystemKeys>> {
    #[cfg(target_os = "macos")]
    return Some(Box::new(enclave::EnclaveKeys::new(enclave::macos::Chip)));
    #[cfg(windows)]
    return Some(Box::new(hello::HelloKeys::new(
        hello::windows::WindowsHello,
    )));
    #[cfg(not(any(target_os = "macos", windows)))]
    None
}
