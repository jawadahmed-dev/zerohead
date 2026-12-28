//! Notifications of the system. Each one says what a click opens, and nothing is ever approved
//! from one.

use std::path::PathBuf;

use tauri::AppHandle;

#[cfg(target_os = "linux")]
mod linux;
#[cfg(target_os = "macos")]
mod macos;
#[cfg(windows)]
mod windows;

#[cfg(target_os = "linux")]
use linux as system;
#[cfg(target_os = "macos")]
use macos as system;
#[cfg(windows)]
use windows as system;

/// What a click opens.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Click {
    /// A screen of zerohead, as `rules::screen` allows it.
    Screen(String),
    /// The folder of a downloaded file. The file itself is never opened.
    Folder(PathBuf),
    /// zerohead's website.
    Website,
}

/// To be called on the main thread while the app starts, so that a click on an old one is heard.
#[cfg_attr(not(target_os = "macos"), allow(unused_variables))]
pub fn prepare(app: &AppHandle) {
    #[cfg(target_os = "macos")]
    system::prepare(app);
}

/// Asks the person whether notifications may be shown, where the system wants that.
pub fn allow() {
    #[cfg(target_os = "macos")]
    system::allow();
}

pub fn show(app: &AppHandle, title: &str, body: &str, click: Click) {
    system::show(app, title.to_owned(), body.to_owned(), click);
}
