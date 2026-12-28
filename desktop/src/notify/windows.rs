//! Toasts. Windows shows one for an app it knows by its ID, which the installer writes on the
//! Start menu entry.

use tauri::AppHandle;
use tauri_winrt_notification::Toast;

use super::Click;

pub fn show(app: &AppHandle, title: String, body: String, click: Click) {
    // A build that was never installed has no Start menu entry.
    let id = if cfg!(debug_assertions) {
        Toast::POWERSHELL_APP_ID.to_owned()
    } else {
        app.config().identifier.clone()
    };
    let app = app.clone();
    let shown = Toast::new(&id)
        .title(&title)
        .text1(&body)
        .on_activated(move |_| {
            crate::app::clicked(&app, click.clone());
            Ok(())
        })
        .show();
    if let Err(error) = shown {
        eprintln!("A notification could not be shown: {error}");
    }
}
