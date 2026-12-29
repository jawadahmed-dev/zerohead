//! `zerohead-presence`: started by the desktop app, spoken to on stdin and stdout. See the README.
// Without this Windows would open a console window beside the app. The pipes work all the same.
#![cfg_attr(windows, windows_subsystem = "windows")]

fn main() -> std::process::ExitCode {
    zerohead_presence::run()
}
