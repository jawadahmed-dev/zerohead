//! `org.freedesktop.Notifications` over D-Bus.

use std::collections::HashMap;
use std::sync::Mutex;

use futures_util::StreamExt as _;
use tauri::AppHandle;
use tokio::sync::OnceCell;
use zbus::zvariant::Value;

use super::Click;

#[zbus::proxy(
    interface = "org.freedesktop.Notifications",
    default_service = "org.freedesktop.Notifications",
    default_path = "/org/freedesktop/Notifications",
    gen_blocking = false
)]
trait Notifications {
    #[allow(clippy::too_many_arguments)]
    fn notify(
        &self,
        app_name: &str,
        replaces_id: u32,
        app_icon: &str,
        summary: &str,
        body: &str,
        actions: &[&str],
        hints: HashMap<&str, Value<'_>>,
        expire_timeout: i32,
    ) -> zbus::Result<u32>;

    fn get_capabilities(&self) -> zbus::Result<Vec<String>>;

    #[zbus(signal)]
    fn action_invoked(&self, id: u32, action: String) -> zbus::Result<()>;

    #[zbus(signal)]
    fn notification_closed(&self, id: u32, reason: u32) -> zbus::Result<()>;
}

struct Center {
    proxy: NotificationsProxy<'static>,
    /// The body is read as markup, so its signs have to be written out.
    markup: bool,
}

static CENTER: OnceCell<Center> = OnceCell::const_new();
/// What each notification on screen opens.
static CLICKS: Mutex<Option<HashMap<u32, Click>>> = Mutex::new(None);

pub fn show(app: &AppHandle, title: String, body: String, click: Click) {
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        if let Err(error) = send(&app, &title, &body, click).await {
            eprintln!("A notification could not be shown: {error}");
        }
    });
}

async fn send(app: &AppHandle, title: &str, body: &str, click: Click) -> zbus::Result<()> {
    let center = CENTER.get_or_try_init(|| connect(app.clone())).await?;
    let body = if center.markup {
        escaped(body)
    } else {
        body.to_owned()
    };
    let hints = HashMap::from([("desktop-entry", Value::from("zerohead"))]);
    let actions = ["default", "Open"];
    let id = center
        .proxy
        .notify(
            "zerohead",
            0,
            "zerohead-desktop",
            title,
            &body,
            &actions,
            hints,
            -1,
        )
        .await?;
    let mut clicks = CLICKS.lock().unwrap();
    clicks.get_or_insert_default().insert(id, click);
    Ok(())
}

async fn connect(app: AppHandle) -> zbus::Result<Center> {
    let connection = zbus::Connection::session().await?;
    let proxy = NotificationsProxy::new(&connection).await?;
    let markup = proxy
        .get_capabilities()
        .await?
        .iter()
        .any(|capability| capability == "body-markup");
    let mut invoked = proxy.receive_action_invoked().await?;
    let mut closed = proxy.receive_notification_closed().await?;
    let take = |id| CLICKS.lock().unwrap().as_mut()?.remove(&id);
    tauri::async_runtime::spawn(async move {
        while let Some(signal) = invoked.next().await {
            if let Ok(args) = signal.args()
                && args.action == "default"
                && let Some(click) = take(args.id)
            {
                crate::app::clicked(&app, click);
            }
        }
    });
    tauri::async_runtime::spawn(async move {
        while let Some(signal) = closed.next().await {
            if let Ok(args) = signal.args() {
                // Some desktops say that it closed just before they say that it was clicked.
                tokio::time::sleep(std::time::Duration::from_secs(1)).await;
                take(args.id);
            }
        }
    });
    Ok(Center { proxy, markup })
}

fn escaped(text: &str) -> String {
    text.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
}

#[cfg(test)]
mod tests {
    #[test]
    fn an_agents_words_are_never_markup() {
        assert_eq!(
            super::escaped("<a href=\"x\">A & B</a>"),
            "&lt;a href=\"x\"&gt;A &amp; B&lt;/a&gt;"
        );
    }
}
