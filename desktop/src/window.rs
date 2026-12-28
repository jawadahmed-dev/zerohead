//! The windows: zerohead itself, what it opens, and the setup page.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use tauri::webview::{
    DownloadEvent, NewWindowResponse, PageLoadEvent, PermissionKind, PermissionResponse,
};
use tauri::{
    AppHandle, Manager as _, Url, WebviewUrl, WebviewWindow, WebviewWindowBuilder, WindowEvent, Wry,
};

use crate::app::{self, desk};
use crate::notify::{self, Click};
use crate::rules::{self, Place};
use crate::{browser, flow, tray, updates};

pub const MAIN: &str = "main";
/// The only window with commands (`capabilities/setup.json`).
pub const SETUP: &str = "setup";

type Builder<'a> = WebviewWindowBuilder<'a, Wry, AppHandle>;

/// Shows zerohead, at `screen` when one is named. False when its window does not exist.
pub fn show_main(app: &AppHandle, screen: Option<&str>) -> bool {
    let Some(window) = app.get_webview_window(MAIN) else {
        return false;
    };
    bring(&window);
    if let Some(screen) = screen {
        let _ = window.eval(rules::go_to(screen));
    }
    true
}

pub fn show_setup(app: &AppHandle) -> bool {
    let Some(window) = app.get_webview_window(SETUP) else {
        return false;
    };
    bring(&window);
    true
}

fn bring(window: &WebviewWindow) {
    let _ = window.unminimize();
    let _ = window.show();
    let _ = window.set_focus();
}

/// Opens zerohead at `screen`, in its window or a new one. A credential the page does not have
/// yet is handed over first.
pub fn open_main(app: &AppHandle, screen: &str) -> tauri::Result<()> {
    let desk = desk(app);
    let Some(home) = desk.home() else {
        return Ok(());
    };
    let new = desk
        .store
        .credential()
        .is_some_and(|credential| !credential.delivered);
    let to = |path: &str| home.join(path).unwrap_or_else(|_| home.clone());
    screen.clone_into(&mut desk.next.lock().unwrap());
    desk.wanted.store(true, Ordering::SeqCst);
    if let Some(window) = app.get_webview_window(MAIN) {
        if new {
            window.navigate(to(rules::DOORSTEP))?;
        } else {
            show_main(app, Some(screen));
            close_setup(app);
        }
        return Ok(());
    }
    let settings = desk.store.settings();
    let first = to(if new { rules::DOORSTEP } else { screen });
    let mut builder = WebviewWindowBuilder::new(app, MAIN, WebviewUrl::External(first))
        .title("zerohead")
        .inner_size(settings.width, settings.height)
        .min_inner_size(380.0, 560.0)
        .maximized(settings.maximized)
        .prevent_overflow()
        .visible(false)
        .on_page_load(|window, page| {
            if page.event() == PageLoadEvent::Finished {
                loaded(&window, page.url());
            }
        });
    // Without a tray its entries are in the window.
    if !desk.tray.load(Ordering::SeqCst) {
        builder = builder.menu(tray::window_menu(app)?);
    }
    let window = guarded(app, builder, &home).build()?;
    let handle = app.clone();
    window.on_window_event(move |event| {
        if let WindowEvent::CloseRequested { api, .. } = event {
            closing(&handle, api);
        }
    });
    // A page that does not load must not leave the person without a window.
    let handle = app.clone();
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_secs(10)).await;
        reveal(&handle);
    });
    Ok(())
}

/// The rules every window with zerohead's page has.
fn guarded<'a>(app: &AppHandle, builder: Builder<'a>, home: &Url) -> Builder<'a> {
    let version = app.package_info().version.to_string();
    let (here, there) = (home.clone(), home.clone());
    let (opener, saver) = (app.clone(), app.clone());
    let builder = builder
        .initialization_script(rules::identity(home, &version))
        // Files are dropped on the page itself.
        .disable_drag_drop_handler()
        .on_navigation(move |url| match rules::place(url, &here) {
            Place::Here => true,
            Place::Browser => {
                browser::open(url);
                false
            }
            Place::Nowhere => false,
        })
        .on_new_window(move |url, features| match rules::place(&url, &there) {
            Place::Here => {
                static NEXT: AtomicU64 = AtomicU64::new(1);
                let label = format!("page-{}", NEXT.fetch_add(1, Ordering::Relaxed));
                let blank = WebviewUrl::External("about:blank".parse().expect("a fixed address"));
                let window = WebviewWindowBuilder::new(&opener, label, blank)
                    .title("zerohead")
                    .inner_size(980.0, 760.0)
                    .window_features(features);
                match guarded(&opener, window, &there).build() {
                    Ok(window) => NewWindowResponse::Create { window },
                    Err(_) => NewWindowResponse::Deny,
                }
            }
            Place::Browser => {
                browser::open(&url);
                NewWindowResponse::Deny
            }
            Place::Nowhere => NewWindowResponse::Deny,
        })
        // Every window with these rules stays at zerohead's address, so this answers only its page.
        .on_permission_request(|webview, kind| {
            let home = desk(webview.app_handle()).home();
            let here = webview
                .url()
                .is_ok_and(|url| home.is_some_and(|home| rules::place(&url, &home) == Place::Here));
            if here && kind == PermissionKind::Microphone {
                PermissionResponse::Allow
            } else {
                PermissionResponse::Deny
            }
        })
        .on_download(move |_, event| download(&saver, event));
    #[cfg(windows)]
    let builder = builder.zoom_hotkeys_enabled(true);
    builder
}

fn loaded(window: &WebviewWindow, url: &Url) {
    let app = window.app_handle().clone();
    let state = desk(&app);
    let Some(home) = state.home() else { return };
    if !matches!(url.scheme(), "http" | "https") || rules::place(url, &home) != Place::Here {
        return;
    }
    if url.path() != rules::DOORSTEP {
        reveal(&app);
        let handle = app.clone();
        let _ = window.eval_with_callback(rules::SIGNED_IN, move |answer| {
            if answer == "false" {
                signed_out(&handle);
            }
        });
        return;
    }
    let next = state.next.lock().unwrap().clone();
    let next = home.join(&next).unwrap_or(home.clone());
    let Some(credential) = state.store.credential().filter(|c| !c.delivered) else {
        let _ = window.navigate(next);
        return;
    };
    let script = rules::hand_over(&home, &credential.token, &credential.device_id);
    let page = window.clone();
    let _ = window.eval_with_callback(script, move |answer| {
        if answer == "true" {
            let given = crate::store::Credential {
                delivered: true,
                ..credential.clone()
            };
            // Unsaved, the page would only get the same one again.
            let _ = desk(page.app_handle()).store.save_credential(&given);
        }
        let _ = page.navigate(next.clone());
    });
}

/// Puts the window on screen in place of the setup page.
fn reveal(app: &AppHandle) {
    if !desk(app).wanted.swap(false, Ordering::SeqCst) {
        return;
    }
    if let Some(window) = app.get_webview_window(MAIN) {
        bring(&window);
    }
    close_setup(app);
}

pub fn close_setup(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(SETUP) {
        let _ = window.destroy();
    }
}

/// The device was revoked, or the page signed out. The app says so and waits for the person.
pub fn signed_out(app: &AppHandle) {
    let state = desk(app);
    if state.signed_out.swap(true, Ordering::SeqCst) {
        return;
    }
    tray::say(app, &crate::notices::Summary::plain("Signed out"));
    let Some(window) = app.get_webview_window(MAIN) else {
        return;
    };
    let seen = window.is_visible().unwrap_or(false);
    let _ = window.hide();
    if seen {
        tauri::async_runtime::spawn(flow::start(app.clone(), false, None));
    }
}

fn closing(app: &AppHandle, api: &tauri::CloseRequestApi) {
    let state = desk(app);
    if !state.tray.load(Ordering::SeqCst) {
        app::quit(app);
        return;
    }
    api.prevent_close();
    remember_size(app);
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.hide();
    }
    if !state.store.settings().tray_told {
        state.store.change(|settings| settings.tray_told = true);
        let place = if cfg!(target_os = "macos") {
            "menu bar"
        } else {
            "tray"
        };
        notify::show(
            app,
            "zerohead is still here",
            &format!(
                "It stays in the {place}, so it can tell you when something needs you. Quit it from there."
            ),
            Click::Screen("/".into()),
        );
    }
    updates::window_closed(app);
}

pub fn remember_size(app: &AppHandle) {
    let Some(window) = app.get_webview_window(MAIN) else {
        return;
    };
    let (Ok(maximized), Ok(size), Ok(scale)) = (
        window.is_maximized(),
        window.inner_size(),
        window.scale_factor(),
    ) else {
        return;
    };
    let size = size.to_logical::<f64>(scale);
    desk(app).store.change(|settings| {
        settings.maximized = maximized;
        // The size it goes back to, not the one of the whole screen.
        if !maximized && size.width >= 380.0 && size.height >= 300.0 {
            settings.width = size.width;
            settings.height = size.height;
        }
    });
}

fn download(app: &AppHandle, event: DownloadEvent<'_>) -> bool {
    let state = desk(app);
    match event {
        DownloadEvent::Requested { url, destination } => {
            let allowed = url.scheme() == "data"
                || state
                    .home()
                    .is_some_and(|home| rules::place(&url, &home) == Place::Here);
            // A Linux desktop that never named its folders has no answer to the first.
            let folder = app
                .path()
                .download_dir()
                .or_else(|_| app.path().home_dir().map(|home| home.join("Downloads")));
            let (true, Ok(folder)) = (allowed, folder) else {
                return false;
            };
            if std::fs::create_dir_all(&folder).is_err() {
                return false;
            }
            let name = destination
                .file_name()
                .map(|name| name.to_string_lossy().into_owned())
                .unwrap_or_default();
            let mut downloads = state.downloads.lock().unwrap();
            let path = rules::free_file(&folder, &name, |path| {
                downloads.values().any(|writing| writing == path)
            });
            downloads.insert(url.to_string(), path.clone());
            *destination = path;
            true
        }
        DownloadEvent::Finished { url, path, success } => {
            let known = state.downloads.lock().unwrap().remove(url.as_str());
            let Some(path) = known.or(path) else {
                return true;
            };
            let name = path.file_name().unwrap_or_default().to_string_lossy();
            if success {
                let words = format!("{name} is in your Downloads folder.");
                notify::show(app, "Downloaded", &words, Click::Folder(path.clone()));
            } else {
                let words = format!("{name} could not be saved.");
                notify::show(app, "Not downloaded", &words, Click::Screen("/".into()));
            }
            true
        }
        _ => true,
    }
}

/// The setup page, from the app's own files. It goes nowhere else.
pub fn open_setup(app: &AppHandle) -> tauri::Result<()> {
    if show_setup(app) {
        return Ok(());
    }
    let window = WebviewWindowBuilder::new(app, SETUP, WebviewUrl::App("index.html".into()))
        .title("zerohead")
        .inner_size(480.0, 640.0)
        .min_inner_size(340.0, 420.0)
        .prevent_overflow()
        .center()
        .on_navigation(|url| {
            url.scheme() == "tauri" || (cfg!(windows) && url.host_str() == Some("tauri.localhost"))
        })
        .on_new_window(|_, _| NewWindowResponse::Deny)
        .on_download(|_, _| false)
        .on_permission_request(|_, _| PermissionResponse::Deny)
        .build()?;
    let app = app.clone();
    window.on_window_event(move |event| {
        if let WindowEvent::CloseRequested { api, .. } = event {
            api.prevent_close();
            flow::closed(&app);
        }
    });
    Ok(())
}
