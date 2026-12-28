//! The app's own updates (`plan/55` §8). The server's update mode rules them: off asks nothing,
//! notify offers, automatic installs while the window is closed or at the next start. zerohead
//! itself updates on its own, and most releases need nothing from this app.

use std::sync::Mutex;
use std::sync::atomic::Ordering;
use std::time::Duration;

use serde_json::Value;
use tauri::{AppHandle, Manager as _};
use tauri_plugin_updater::{Update, UpdaterExt as _};
use tokio::sync::Notify;

use crate::app::desk;
use crate::notify::{self, Click};
use crate::{browser, tray, window};

/// The public key updates are signed for, given when the app is built. Without one there are
/// none, as in a build from source.
pub const KEY: Option<&str> = match option_env!("ZEROHEAD_DESKTOP_UPDATE_KEY") {
    Some(key) if !key.is_empty() => Some(key),
    _ => None,
};

const DAY: Duration = Duration::from_secs(24 * 60 * 60);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Mode {
    Off,
    Notify,
    Auto,
}

#[derive(Default)]
pub struct Updates {
    /// `None` until the server said it, and then nothing is asked.
    mode: Mutex<Option<Mode>>,
    changed: Notify,
    found: Mutex<Option<Update>>,
    busy: tokio::sync::Mutex<()>,
}

/// What a check does with a newer version.
#[derive(Debug, PartialEq, Eq)]
enum Do {
    /// Say so once, and offer it in the menu.
    Offer {
        say: bool,
    },
    Install,
    /// The window is open: when it closes, or at the next start.
    Wait,
}

fn read_mode(status: &Value) -> Option<Mode> {
    match status["mode"].as_str()? {
        "off" => Some(Mode::Off),
        "notify" => Some(Mode::Notify),
        "auto" => Some(Mode::Auto),
        _ => None,
    }
}

/// `asked`: the person pressed the button. `ours`: the app can replace itself. `told` and
/// `tried`: this version was said, or tried by itself, before.
fn what_to_do(mode: Mode, asked: bool, ours: bool, told: bool, tried: bool, seen: bool) -> Do {
    if mode != Mode::Auto || asked || !ours || tried {
        return Do::Offer {
            say: asked || !told,
        };
    }
    if seen { Do::Wait } else { Do::Install }
}

/// A `.deb` or `.rpm` belongs to the system. Only an AppImage can replace itself.
fn replaces_itself() -> bool {
    !cfg!(target_os = "linux") || std::env::var_os("APPIMAGE").is_some()
}

fn endpoint() -> String {
    #[cfg(debug_assertions)]
    if let Ok(address) = std::env::var("ZEROHEAD_DESKTOP_UPDATE_URL") {
        return address;
    }
    let system = match std::env::consts::OS {
        "windows" => "windows-x86_64",
        "macos" => "macos-aarch64",
        _ => "linux-x86_64",
    };
    format!("{}/download/latest/desktop-{system}.json", browser::WEBSITE)
}

/// Takes the mode from the server's update state.
pub fn follow(app: &AppHandle, status: &Value) {
    let Some(mode) = read_mode(status) else {
        return;
    };
    let state = desk(app);
    if mode != Mode::Auto {
        state.store.change(|settings| settings.update_waits = false);
    }
    let before = state.updates.mode.lock().unwrap().replace(mode);
    if before != Some(mode) {
        state.updates.changed.notify_one();
    }
}

/// Checks every day, and when the mode changes, unless updates are off.
pub fn watch(app: &AppHandle) {
    if KEY.is_none() {
        return;
    }
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            let state = desk(&app);
            let mode = *state.updates.mode.lock().unwrap();
            if let Some(mode) = mode.filter(|mode| *mode != Mode::Off) {
                check(&app, mode, false).await;
            }
            tokio::select! {
                () = tokio::time::sleep(DAY) => {}
                () = state.updates.changed.notified() => {}
            }
        }
    });
}

/// The menu's button: installs what was found, or looks.
pub fn pressed(app: &AppHandle) {
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let found = desk(&app).updates.found.lock().unwrap().clone();
        match found {
            Some(_) if !replaces_itself() => browser::website(),
            Some(update) => install(&app, update, true).await,
            None => {
                let mode = desk(&app)
                    .updates
                    .mode
                    .lock()
                    .unwrap()
                    .unwrap_or(Mode::Notify);
                check(&app, mode, true).await;
            }
        }
    });
}

async fn look(app: &AppHandle) -> tauri_plugin_updater::Result<Option<Update>> {
    let endpoint = endpoint().parse().map_err(|_| {
        tauri_plugin_updater::Error::Network("the update address cannot be read".into())
    })?;
    app.updater_builder()
        .pubkey(KEY.unwrap_or_default())
        .endpoints(vec![endpoint])?
        .timeout(Duration::from_secs(60))
        .build()?
        .check()
        .await
}

async fn check(app: &AppHandle, mode: Mode, asked: bool) {
    let state = desk(app);
    let update = match look(app).await {
        Ok(Some(update)) => update,
        Ok(None) => {
            if asked {
                say(
                    app,
                    "This app is up to date",
                    "zerohead itself is updated in Settings, under Updates.",
                    Click::Screen("/settings/general".into()),
                );
            }
            return;
        }
        Err(error) => {
            eprintln!("Looking for a new version of the app did not work: {error}");
            if asked {
                say(
                    app,
                    "Not checked",
                    "The new version could not be looked for. Try again later.",
                    Click::Screen("/".into()),
                );
            }
            return;
        }
    };
    let version = update.version.clone();
    let ours = replaces_itself();
    let settings = state.store.settings();
    let same = |known: &Option<String>| known.as_deref() == Some(version.as_str());
    // A window that is just being opened counts as open.
    let seen = state.busy.try_lock().is_err()
        || state.wanted.load(Ordering::SeqCst)
        || app
            .get_webview_window(window::MAIN)
            .is_some_and(|window| window.is_visible().unwrap_or(true));
    let next = what_to_do(
        mode,
        asked,
        ours,
        same(&settings.update_told),
        same(&settings.update_tried),
        seen,
    );
    tray::name_update(
        app,
        &if ours {
            format!("Install version {version} of this app")
        } else {
            format!("Get version {version} of this app")
        },
    );
    *state.updates.found.lock().unwrap() = Some(update.clone());
    match next {
        Do::Offer { say: true } => {
            state
                .store
                .change(|settings| settings.update_told = Some(version.clone()));
            let title = format!("Version {version} of the zerohead app is here");
            if ours {
                say(
                    app,
                    &title,
                    "Install it from the zerohead menu. Your agents keep working.",
                    Click::Screen("/".into()),
                );
            } else {
                say(app, &title, "Get it from zerohead.app.", Click::Website);
            }
        }
        Do::Offer { say: false } => {}
        Do::Wait => state.store.change(|settings| settings.update_waits = true),
        Do::Install => install(app, update, false).await,
    }
}

fn say(app: &AppHandle, title: &str, body: &str, click: Click) {
    notify::show(app, title, body, click);
}

/// The window went into the tray, so an update that waited can be installed.
pub fn window_closed(app: &AppHandle) {
    let state = desk(app);
    let found = state.updates.found.lock().unwrap().clone();
    if let Some(update) = found.filter(|_| state.store.settings().update_waits) {
        let app = app.clone();
        tauri::async_runtime::spawn(async move { install(&app, update, false).await });
    }
}

/// The last start left an update for this one.
pub fn waits(app: &AppHandle) -> bool {
    KEY.is_some() && replaces_itself() && desk(app).store.settings().update_waits
}

/// It is tried once: whatever comes of it, the app starts.
pub async fn install_waiting(app: &AppHandle) {
    desk(app)
        .store
        .change(|settings| settings.update_waits = false);
    let looking = tokio::time::timeout(Duration::from_secs(10), look(app)).await;
    if let Ok(Ok(Some(update))) = looking {
        *desk(app).updates.found.lock().unwrap() = Some(update.clone());
        install(app, update, false).await;
    }
}

/// Installs and starts the app again. The background service is not touched.
async fn install(app: &AppHandle, update: Update, asked: bool) {
    let state = desk(app);
    let Ok(_one) = state.updates.busy.try_lock() else {
        return;
    };
    let hidden = app
        .get_webview_window(window::MAIN)
        .is_some_and(|window| !window.is_visible().unwrap_or(true));
    state.store.change(|settings| {
        settings.update_waits = false;
        settings.update_tried = Some(update.version.clone());
        settings.start_hidden = hidden && !asked;
    });
    window::remember_size(app);
    if asked {
        tray::name_update(app, "Installing the new version");
    }
    // Windows ends the app itself once its installer runs.
    if let Err(error) = update.download_and_install(|_, _| {}, || {}).await {
        eprintln!("The new version of the app could not be installed: {error}");
        state.store.change(|settings| settings.start_hidden = false);
        let version = &update.version;
        tray::name_update(app, &format!("Install version {version} of this app"));
        if asked {
            say(
                app,
                "Not installed",
                "The new version of the app could not be installed. Try again later.",
                Click::Screen("/".into()),
            );
        }
        return;
    }
    app.restart();
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn the_mode_is_the_servers() {
        assert_eq!(read_mode(&json!({"mode":"off"})), Some(Mode::Off));
        assert_eq!(
            read_mode(&json!({"mode":"auto","phase":"idle"})),
            Some(Mode::Auto)
        );
        assert_eq!(read_mode(&json!({"mode":"later"})), None);
        assert_eq!(read_mode(&json!(null)), None);
    }

    #[test]
    fn only_automatic_installs_by_itself_and_only_once_per_version() {
        let offer = |say| Do::Offer { say };
        // mode, asked, ours, told, tried, seen
        assert_eq!(
            what_to_do(Mode::Auto, false, true, false, false, false),
            Do::Install
        );
        assert_eq!(
            what_to_do(Mode::Auto, false, true, false, false, true),
            Do::Wait
        );
        assert_eq!(
            what_to_do(Mode::Auto, false, true, false, true, false),
            offer(true)
        );
        assert_eq!(
            what_to_do(Mode::Notify, false, true, false, false, false),
            offer(true)
        );
        assert_eq!(
            what_to_do(Mode::Notify, false, true, true, false, false),
            offer(false)
        );
        // A package of the system is only ever offered.
        assert_eq!(
            what_to_do(Mode::Auto, false, false, true, false, false),
            offer(false)
        );
        // A press answers, whatever the mode is and whatever was said before.
        assert_eq!(
            what_to_do(Mode::Off, true, true, true, true, true),
            offer(true)
        );
    }

    #[test]
    fn each_system_asks_for_its_own_file() {
        assert!(endpoint().starts_with("https://zerohead.app/download/latest/desktop-"));
        assert!(endpoint().ends_with(".json"));
    }
}
