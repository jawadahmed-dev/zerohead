//! The app's own updates (`plan/55` §8). There is one update for the owner, the server's: the
//! app follows it and never runs ahead of it. A new app is taken by itself, with no notice of its
//! own, once the service runs the zerohead the new app carries. An app newer than the service asks
//! the service to update, and the menu's button does too.

use std::sync::Mutex;
use std::sync::atomic::Ordering;
use std::time::Duration;

use serde_json::{Value, json};
use tauri::{AppHandle, Manager as _};
use tauri_plugin_updater::{Update, UpdaterExt as _};
use tokio::sync::Notify;

use crate::app::desk;
use crate::notify::{self, Click};
use crate::{browser, notices, server, tray, window};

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
    /// The zerohead the service runs, as the server said it.
    running: Mutex<Option<String>>,
    /// The service went to another version: the app looks, whatever the mode.
    moved: std::sync::atomic::AtomicBool,
    /// The zerohead this app carries, once the start found the service its own.
    carried: Mutex<Option<String>>,
    /// The carried version the service was asked to update to, once per start of the app.
    asked: Mutex<Option<String>>,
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

/// `a` is newer than `b`. A version that cannot be read is never newer.
fn newer(a: &str, b: &str) -> bool {
    match (semver::Version::parse(a), semver::Version::parse(b)) {
        (Ok(a), Ok(b)) => a > b,
        _ => false,
    }
}

/// The service runs the zerohead the new app carries, or a newer one. An app file that does not
/// say which (published before it did) is never taken by itself.
fn server_has(carries: Option<&str>, running: Option<&str>) -> bool {
    match (carries, running) {
        (Some(carries), Some(running)) => !newer(carries, running),
        _ => false,
    }
}

/// For a new app the service is ready for. `ours`: the app can replace itself. `told` and
/// `tried`: this version was said, or tried by itself, before. The owner agreed to the update when
/// the server took it, so the app follows in every mode and says nothing, unless it cannot replace
/// itself.
fn what_to_do(ours: bool, told: bool, tried: bool, seen: bool) -> Do {
    if !ours || tried {
        return Do::Offer { say: !told };
    }
    if seen { Do::Wait } else { Do::Install }
}

/// The app carries a newer zerohead than the service runs, and the service was not asked to take
/// it during this start of the app.
fn service_behind(carried: Option<&str>, running: Option<&str>, asked: Option<&str>) -> bool {
    match (carried, running) {
        (Some(carried), Some(running)) => newer(carried, running) && asked != Some(carried),
        _ => false,
    }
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

/// Takes the mode and the running version from the server's update state.
pub fn follow(app: &AppHandle, status: &Value) {
    let Some(mode) = read_mode(status) else {
        return;
    };
    let state = desk(app);
    let before = state.updates.mode.lock().unwrap().replace(mode);
    let mut changed = before != Some(mode);
    if let Some(running) = status["running"].as_str() {
        let was = state
            .updates
            .running
            .lock()
            .unwrap()
            .replace(running.to_owned());
        if was.as_deref() != Some(running) {
            changed = true;
            if was.is_some() {
                state.updates.moved.store(true, Ordering::SeqCst);
            }
        }
    }
    if changed {
        state.updates.changed.notify_one();
    }
}

/// The start found the service its own, with this zerohead in the app.
pub fn carry(app: &AppHandle, version: &str) {
    *desk(app).updates.carried.lock().unwrap() = Some(version.to_owned());
}

/// An app newer than the service asks it to update, once per start of the app. The server waits
/// for runs to end, as for its own Update now, and says why when it cannot.
pub async fn bring_service(app: &AppHandle, connection: &mut server::Connection) {
    let state = desk(app);
    let carried = state.updates.carried.lock().unwrap().clone();
    let running = state.updates.running.lock().unwrap().clone();
    let asked = state.updates.asked.lock().unwrap().clone();
    if !service_behind(carried.as_deref(), running.as_deref(), asked.as_deref()) {
        return;
    }
    *state.updates.asked.lock().unwrap() = carried;
    if connection.call("update.apply", json!({})).await.is_err() {
        eprintln!("zerohead was asked to update to the version this app carries, and did not.");
    }
}

/// Checks every day and when the mode changes, unless updates are off, and whenever the service
/// went to another version.
pub fn watch(app: &AppHandle) {
    if KEY.is_none() {
        return;
    }
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            let state = desk(&app);
            let mode = *state.updates.mode.lock().unwrap();
            let moved = state.updates.moved.swap(false, Ordering::SeqCst);
            if moved || mode.is_some_and(|mode| mode != Mode::Off) {
                check(&app, false).await;
            }
            tokio::select! {
                () = tokio::time::sleep(DAY) => {}
                () = state.updates.changed.notified() => {}
            }
        }
    });
}

/// The menu's button. A new app the service is ready for is installed; otherwise zerohead is
/// updated, on its Updates screen, and the app follows when it is done.
pub fn pressed(app: &AppHandle) {
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        if KEY.is_some() {
            check(&app, true).await;
        }
        let found = desk(&app)
            .updates
            .found
            .lock()
            .unwrap()
            .clone()
            .filter(|update| ready(&app, update));
        match found {
            Some(_) if !replaces_itself() => browser::website(),
            Some(update) => install(&app, update, true).await,
            None => update_server(&app).await,
        }
    });
}

fn carries(update: &Update) -> Option<&str> {
    update.raw_json["zerohead"].as_str()
}

fn ready(app: &AppHandle, update: &Update) -> bool {
    let running = desk(app).updates.running.lock().unwrap().clone();
    server_has(carries(update), running.as_deref())
}

/// Opens the Updates screen, which shows how it goes, and starts zerohead's update there.
async fn update_server(app: &AppHandle) {
    crate::app::open(app, Some(notices::UPDATES.into()));
    let Some(credential) = desk(app).store.credential() else {
        return;
    };
    if let server::SignIn::In(mut connection) = server::sign_in(&credential).await {
        // A refusal (up to date, an update going, a build from source) is on that screen.
        let _ = connection.call("update.apply", json!({})).await;
    }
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

/// Looks for a new app. `asked`: the button looks, and decides itself what to do with it.
async fn check(app: &AppHandle, asked: bool) {
    let state = desk(app);
    let update = match look(app).await {
        Ok(Some(update)) => update,
        Ok(None) => {
            *state.updates.found.lock().unwrap() = None;
            return;
        }
        Err(error) => {
            eprintln!("Looking for a new version of the app did not work: {error}");
            return;
        }
    };
    *state.updates.found.lock().unwrap() = Some(update.clone());
    if asked {
        return;
    }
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
    if !ready(app, &update) {
        return;
    }
    let next = what_to_do(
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
                    "It could not install itself. Try again from the zerohead menu.",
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
    fn a_new_app_follows_the_service_quietly_and_only_once_per_version() {
        let offer = |say| Do::Offer { say };
        // ours, told, tried, seen
        assert_eq!(what_to_do(true, false, false, false), Do::Install);
        assert_eq!(what_to_do(true, false, false, true), Do::Wait);
        // Tried by itself once and it did not work: said once, then only in the menu.
        assert_eq!(what_to_do(true, false, true, false), offer(true));
        assert_eq!(what_to_do(true, true, true, false), offer(false));
        // A package of the system is only ever offered, once.
        assert_eq!(what_to_do(false, false, false, false), offer(true));
        assert_eq!(what_to_do(false, true, false, false), offer(false));
    }

    #[test]
    fn the_app_never_runs_ahead_of_the_service() {
        assert!(server_has(Some("0.40.0"), Some("0.40.0")));
        assert!(server_has(Some("0.39.0"), Some("0.40.0")));
        assert!(!server_has(Some("0.40.0"), Some("0.39.0")));
        // An app file that does not say, or a service not heard yet, waits.
        assert!(!server_has(None, Some("0.40.0")));
        assert!(!server_has(Some("0.40.0"), None));
        // Versions compare as versions, not as words.
        assert!(!server_has(Some("0.10.0"), Some("0.9.0")));
    }

    #[test]
    fn an_app_newer_than_the_service_asks_it_once() {
        assert!(service_behind(Some("0.40.0"), Some("0.39.0"), None));
        assert!(!service_behind(
            Some("0.40.0"),
            Some("0.39.0"),
            Some("0.40.0")
        ));
        // A newer app asks again.
        assert!(service_behind(
            Some("0.41.0"),
            Some("0.39.0"),
            Some("0.40.0")
        ));
        assert!(!service_behind(Some("0.40.0"), Some("0.40.0"), None));
        assert!(!service_behind(Some("0.39.0"), Some("0.40.0"), None));
        // Not the app's own service (another zerohead), or not heard yet: nothing.
        assert!(!service_behind(None, Some("0.39.0"), None));
        assert!(!service_behind(Some("0.40.0"), None, None));
    }

    #[test]
    fn each_system_asks_for_its_own_file() {
        assert!(endpoint().starts_with("https://zerohead.app/download/latest/desktop-"));
        assert!(endpoint().ends_with(".json"));
    }
}
