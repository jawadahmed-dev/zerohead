//! The tray icon (the menu bar on a Mac) and its menu. Where a Linux desktop shows no tray, the
//! same entries are a menu of the window.

use std::sync::Mutex;
use std::sync::atomic::Ordering;

use tauri::image::Image;
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem, Submenu};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager as _, Wry};

use crate::app::{self, desk};
use crate::notices::Summary;
use crate::{flow, updates};

const ICON: &[u8] = include_bytes!("../icons/128x128.png");
/// The amber of `DESIGN.md` for what needs the owner.
const LIGHT: [u8; 4] = [0xe9, 0xa4, 0x3e, 0xff];

struct Tray {
    icon: Option<TrayIcon>,
    state: MenuItem<Wry>,
    login: CheckMenuItem<Wry>,
    update: MenuItem<Wry>,
    menu: Submenu<Wry>,
    /// Where the first entry leads.
    leads: Mutex<Option<String>>,
}

/// Whether this desktop shows tray icons. At login it can start after this app, so then it is
/// waited for.
pub fn available(at_login: bool) -> bool {
    #[cfg(target_os = "linux")]
    {
        let tries = if at_login { 15 } else { 1 };
        for turn in 0..tries {
            if turn > 0 {
                std::thread::sleep(std::time::Duration::from_secs(1));
            }
            if host_is_there().unwrap_or(false) {
                return true;
            }
        }
        false
    }
    #[cfg(not(target_os = "linux"))]
    {
        let _ = at_login;
        true
    }
}

#[cfg(target_os = "linux")]
fn host_is_there() -> zbus::Result<bool> {
    let connection = zbus::blocking::Connection::session()?;
    let watcher = zbus::blocking::Proxy::new(
        &connection,
        "org.kde.StatusNotifierWatcher",
        "/StatusNotifierWatcher",
        "org.kde.StatusNotifierWatcher",
    )?;
    watcher.get_property("IsStatusNotifierHostRegistered")
}

pub fn build(app: &AppHandle) -> tauri::Result<()> {
    let item = |id: &str, text: &str| MenuItem::with_id(app, id, text, true, None::<&str>);
    let line = PredefinedMenuItem::separator(app)?;
    let state = MenuItem::with_id(app, "state", "Starting", false, None::<&str>)?;
    let update = item("update", "Check for updates")?;
    let login = CheckMenuItem::with_id(
        app,
        "login",
        "Start at login",
        true,
        app::starts_at_login(app),
        None::<&str>,
    )?;
    let open = item("open", "Open zerohead")?;
    let remove = item("remove", "Remove zerohead from this computer…")?;
    let quit = item("quit", "Quit (your agents keep working)")?;
    let mut entries: Vec<&dyn tauri::menu::IsMenuItem<Wry>> = vec![&state, &line, &open];
    let shown = desk(app).tray.load(Ordering::SeqCst);
    if shown {
        entries.push(&login);
    }
    if updates::KEY.is_some() {
        entries.push(&update);
    }
    entries.extend([&line as &dyn tauri::menu::IsMenuItem<Wry>, &remove, &quit]);
    let menu = Submenu::with_items(app, "zerohead", true, &entries)?;

    let icon = if shown {
        let menu = Menu::with_items(app, &entries)?;
        Some(
            TrayIconBuilder::with_id("zerohead")
                .icon(picture(false)?)
                .tooltip("zerohead")
                .menu(&menu)
                .show_menu_on_left_click(cfg!(target_os = "macos"))
                .on_tray_icon_event(|icon, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                        && !cfg!(target_os = "macos")
                    {
                        app::open(icon.app_handle(), None);
                    }
                })
                .build(app)?,
        )
    } else {
        None
    };
    app.manage(Tray {
        icon,
        state,
        login,
        update,
        menu,
        leads: Mutex::default(),
    });
    Ok(())
}

/// The same entries, for the window of a desktop without a tray.
pub fn window_menu(app: &AppHandle) -> tauri::Result<Menu<Wry>> {
    Menu::with_items(app, &[&app.state::<Tray>().menu])
}

pub fn pressed(app: &AppHandle, id: &str) {
    match id {
        "state" => {
            let screen = app.state::<Tray>().leads.lock().unwrap().clone();
            app::open(app, screen);
        }
        "open" => app::open(app, None),
        "login" => app::set_starts_at_login(app, !app::starts_at_login(app)),
        "update" => updates::pressed(app),
        "remove" => {
            tauri::async_runtime::spawn(flow::remove(app.clone()));
        }
        "quit" => app::quit(app),
        _ => {}
    }
}

pub fn refresh_login(app: &AppHandle) {
    let _ = app
        .state::<Tray>()
        .login
        .set_checked(app::starts_at_login(app));
}

pub fn name_update(app: &AppHandle, words: &str) {
    let _ = app.state::<Tray>().update.set_text(words);
}

/// What the agents are doing, or why the app does not know.
pub fn say(app: &AppHandle, summary: &Summary) {
    let tray = app.state::<Tray>();
    let _ = tray.state.set_text(&summary.sentence);
    let _ = tray.state.set_enabled(summary.navigate.is_some());
    tray.leads.lock().unwrap().clone_from(&summary.navigate);
    if let Some(icon) = &tray.icon {
        let _ = icon.set_tooltip(Some(format!("zerohead: {}", summary.sentence)));
        if let Ok(picture) = picture(summary.needs) {
            let _ = icon.set_icon(Some(picture));
        }
    }
}

/// The app's icon, with a dot in its corner when something needs the owner.
fn picture(needs: bool) -> tauri::Result<Image<'static>> {
    let icon = Image::from_bytes(ICON)?;
    let (width, height) = (icon.width(), icon.height());
    let mut pixels = icon.rgba().to_vec();
    if needs {
        mark(&mut pixels, width);
    }
    Ok(Image::new_owned(pixels, width, height))
}

fn mark(pixels: &mut [u8], width: u32) {
    let radius = width as f32 * 0.23;
    let center = (width as f32 - radius, radius);
    for (at, pixel) in pixels.as_chunks_mut::<4>().0.iter_mut().enumerate() {
        let (x, y) = (at as u32 % width, at as u32 / width);
        let away = (x as f32 + 0.5 - center.0).hypot(y as f32 + 0.5 - center.1);
        if away <= radius {
            *pixel = LIGHT;
        } else if away <= radius * 1.25 {
            // A gap, so that the dot stands apart from the icon behind it.
            *pixel = [0; 4];
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_needs_the_owner_is_marked_on_the_icon() {
        let plain = picture(false).unwrap();
        let marked = picture(true).unwrap();
        let light = |image: &Image<'_>| {
            image
                .rgba()
                .as_chunks::<4>()
                .0
                .iter()
                .filter(|p| **p == LIGHT)
                .count()
        };
        assert_eq!(light(&plain), 0);
        assert!(light(&marked) > 100);
        // The top right corner has it, the bottom left stays the icon.
        let last_row = (plain.height() - 20) as usize * plain.width() as usize * 4;
        assert_eq!(
            plain.rgba()[last_row..last_row + 80],
            marked.rgba()[last_row..last_row + 80]
        );
    }
}
