//! The app itself: its state, how it starts and ends, and the connection that brings notices.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use serde_json::json;
use tauri::{AppHandle, Manager as _, RunEvent, Url};
use tauri_plugin_autostart::ManagerExt as _;

use crate::notices::{self, Board, Notice, Summary};
use crate::notify::{self, Click};
use crate::server::{self, SignIn};
use crate::store::Store;
use crate::{browser, flow, rules, tray, updates, window};

/// Given by the entry that starts the app at login: no window, only the tray.
const HIDDEN: &str = "--hidden";

pub struct Desk {
    pub store: Store,
    pub ui: flow::Ui,
    /// One of the start, signing in again and removing at a time.
    pub busy: tokio::sync::Mutex<()>,
    /// zerohead's address, once it is known.
    home: Mutex<Option<Url>>,
    /// This computer shows tray icons.
    pub tray: AtomicBool,
    /// The person has to sign in again.
    pub signed_out: AtomicBool,
    /// The person was told that zerohead is too old to send notices.
    old_told: AtomicBool,
    /// Where the window goes once it is signed in.
    pub next: Mutex<String>,
    /// The window should be on screen as soon as its page is there.
    pub wanted: AtomicBool,
    /// The files that are being downloaded, by their address.
    pub downloads: Mutex<HashMap<String, PathBuf>>,
    pub updates: updates::Updates,
    listening: Mutex<Option<tauri::async_runtime::JoinHandle<()>>>,
}

impl Desk {
    pub fn home(&self) -> Option<Url> {
        self.home.lock().unwrap().clone()
    }

    pub fn set_home(&self, address: &str) {
        *self.home.lock().unwrap() = Url::parse(address).ok();
    }
}

pub fn desk(app: &AppHandle) -> tauri::State<'_, Desk> {
    app.state()
}

pub fn run() {
    let app = tauri::Builder::default()
        // The first one: a second start ends here and shows the window that is there.
        .plugin(tauri_plugin_single_instance::init(|app, args, _| {
            if !args.iter().any(|arg| arg == HIDDEN) {
                open(app, None);
            }
        }))
        .plugin(
            tauri_plugin_autostart::Builder::new()
                .app_name("zerohead")
                .arg(HIDDEN)
                .build(),
        )
        .plugin(tauri_plugin_updater::Builder::new().build())
        .invoke_handler(tauri::generate_handler![flow::setup_view, flow::setup_act])
        .on_menu_event(|app, event| tray::pressed(app, event.id().as_ref()))
        .setup(|app| {
            let store = Store::open(app.path().app_local_data_dir()?);
            let mut hidden = std::env::args().any(|arg| arg == HIDDEN);
            // Started again after an update that was installed with the window closed.
            if store.settings().start_hidden {
                hidden = true;
                store.change(|settings| settings.start_hidden = false);
            }
            let tray = tray::available(hidden);
            if hidden && !tray {
                // Nobody could see or end an app without a window and without a tray.
                app.handle().exit(0);
                return Ok(());
            }
            app.manage(Desk {
                store,
                ui: flow::Ui::default(),
                busy: tokio::sync::Mutex::default(),
                home: Mutex::default(),
                tray: AtomicBool::new(tray),
                signed_out: AtomicBool::default(),
                old_told: AtomicBool::default(),
                next: Mutex::new("/".into()),
                wanted: AtomicBool::default(),
                downloads: Mutex::default(),
                updates: updates::Updates::default(),
                listening: Mutex::default(),
            });
            let app = app.handle();
            notify::prepare(app);
            tray::build(app)?;
            updates::watch(app);
            // The app may have been moved, and the entry names its place.
            if starts_at_login(app) {
                set_starts_at_login(app, true);
            }
            tauri::async_runtime::spawn(flow::start(app.clone(), hidden, None));
            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("zerohead could not start its window");
    app.run(|app, event| match event {
        // The last window is gone. Only `quit` ends the app.
        RunEvent::ExitRequested {
            code: None, api, ..
        } => api.prevent_exit(),
        #[cfg(target_os = "macos")]
        RunEvent::Reopen { .. } => open(app, None),
        _ => {
            let _ = app;
        }
    });
}

/// Shows the app, at a screen when one is named.
pub fn open(app: &AppHandle, screen: Option<String>) {
    // A second start can come before the first one is ready.
    let Some(desk) = app.try_state::<Desk>() else {
        return;
    };
    if window::show_setup(app) {
        return;
    }
    if desk.signed_out.load(Ordering::SeqCst) || !window::show_main(app, screen.as_deref()) {
        tauri::async_runtime::spawn(flow::start(app.clone(), false, screen));
    }
}

/// Agents keep working: they belong to the background service and not to this app.
pub fn quit(app: &AppHandle) {
    window::remember_size(app);
    app.exit(0);
}

pub fn clicked(app: &AppHandle, click: Click) {
    match click {
        Click::Screen(screen) => open(app, Some(screen)),
        Click::Folder(file) => browser::folder_of(&file),
        Click::Website => browser::website(),
    }
}

pub fn starts_at_login(app: &AppHandle) -> bool {
    app.autolaunch().is_enabled().unwrap_or(false)
}

pub fn set_starts_at_login(app: &AppHandle, on: bool) {
    let entry = app.autolaunch();
    let done = if on { entry.enable() } else { entry.disable() };
    if let Err(error) = done {
        eprintln!("Starting at login could not be changed: {error}");
    }
    tray::refresh_login(app);
}

/// Notices for as long as the app runs, with the credential that is saved now.
pub fn listen(app: &AppHandle) {
    let task = tauri::async_runtime::spawn(stay_connected(app.clone()));
    if let Some(old) = desk(app).listening.lock().unwrap().replace(task) {
        old.abort();
    }
}

pub fn stop_listening(app: &AppHandle) {
    if let Some(old) = desk(app).listening.lock().unwrap().take() {
        old.abort();
    }
}

async fn stay_connected(app: AppHandle) {
    let mut failures = 0;
    while let Some(credential) = desk(&app).store.credential() {
        match server::sign_in(&credential).await {
            SignIn::Out => {
                window::signed_out(&app);
                return;
            }
            SignIn::Unknown => {
                // Once is a restart of the server, after an update for example.
                if failures > 1 {
                    tray::say(&app, &Summary::plain("zerohead does not answer"));
                }
            }
            SignIn::In(connection) => {
                let since = Instant::now();
                hear(&app, *connection).await;
                if since.elapsed() > Duration::from_secs(30) {
                    failures = 0;
                }
            }
        }
        tokio::time::sleep(notices::wait(failures)).await;
        failures += 1;
    }
}

async fn hear(app: &AppHandle, mut connection: server::Connection) {
    let mut board = Board::default();
    tray::say(app, &board.summary());
    if let Ok(status) = connection.call("update.status", json!({})).await {
        updates::follow(app, &status);
        updates::bring_service(app, &mut connection).await;
    }
    if connection.api_level >= notices::NOTICES_API_LEVEL {
        let _ = connection.call("notices.listen", json!({})).await;
    } else {
        // Its page is as old, and speaks of a browser. Said once, and the tray keeps saying it.
        tray::say(app, &notices::too_old());
        if !desk(app).old_told.swap(true, Ordering::SeqCst) {
            notify::show(
                app,
                "Update zerohead to get notifications",
                "The zerohead this app uses is too old to send them. Update it in Settings, under Updates.",
                Click::Screen(notices::UPDATES.into()),
            );
        }
    }
    while let Some(frame) = connection.event().await {
        if frame["event"] == "update.changed" {
            updates::follow(app, &frame["data"]["status"]);
            continue;
        }
        let Some(home) = desk(app).home() else {
            continue;
        };
        match notices::read(&frame) {
            Some(Notice::Alert {
                title,
                body,
                navigate,
            }) => notify::show(
                app,
                &notices::title(&title),
                &notices::body(&body),
                Click::Screen(rules::screen(&navigate, &home)),
            ),
            Some(Notice::Live {
                company_id,
                state,
                title,
                navigate,
                ..
            }) => {
                board.set(company_id, state, &title, rules::screen(&navigate, &home));
                tray::say(app, &board.summary());
            }
            None => {}
        }
    }
}
