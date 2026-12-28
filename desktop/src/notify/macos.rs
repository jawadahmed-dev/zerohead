//! Notification Center (`UNUserNotificationCenter`), which only works inside an app bundle.
#![allow(unsafe_code)]

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

use block2::{DynBlock, RcBlock};
use objc2::rc::Retained;
use objc2::runtime::{Bool, NSObject, NSObjectProtocol, ProtocolObject};
use objc2::{AnyThread, define_class, msg_send};
use objc2_foundation::{NSBundle, NSError, NSString};
use objc2_user_notifications::{
    UNAuthorizationOptions, UNMutableNotificationContent, UNNotification,
    UNNotificationDefaultActionIdentifier, UNNotificationPresentationOptions,
    UNNotificationRequest, UNNotificationResponse, UNNotificationSound, UNUserNotificationCenter,
    UNUserNotificationCenterDelegate,
};
use tauri::AppHandle;

use super::Click;

static APP: OnceLock<AppHandle> = OnceLock::new();
/// What each notification opens, by the identifier it was sent with.
static CLICKS: Mutex<Option<HashMap<String, Click>>> = Mutex::new(None);
static NEXT: AtomicU64 = AtomicU64::new(0);

define_class!(
    // SAFETY: `NSObject` has no rules for its subclasses, and this one has no state to drop.
    #[unsafe(super(NSObject))]
    #[name = "ZeroheadNotificationDelegate"]
    struct Delegate;

    unsafe impl NSObjectProtocol for Delegate {}

    unsafe impl UNUserNotificationCenterDelegate for Delegate {
        /// Also while the window is in front, as a browser does it.
        #[unsafe(method(userNotificationCenter:willPresentNotification:withCompletionHandler:))]
        fn will_present(
            &self,
            _center: &UNUserNotificationCenter,
            _notification: &UNNotification,
            done: &DynBlock<dyn Fn(UNNotificationPresentationOptions)>,
        ) {
            done.call((UNNotificationPresentationOptions::Banner
                | UNNotificationPresentationOptions::List
                | UNNotificationPresentationOptions::Sound,));
        }

        #[unsafe(method(userNotificationCenter:didReceiveNotificationResponse:withCompletionHandler:))]
        fn did_receive(
            &self,
            _center: &UNUserNotificationCenter,
            response: &UNNotificationResponse,
            done: &DynBlock<dyn Fn()>,
        ) {
            let id = response.notification().request().identifier().to_string();
            // SAFETY: a constant of the framework, set for the life of the process.
            let pressed =
                *response.actionIdentifier() == *unsafe { UNNotificationDefaultActionIdentifier };
            let click = CLICKS
                .lock()
                .unwrap()
                .as_mut()
                .and_then(|clicks| clicks.remove(&id));
            if let (true, Some(app)) = (pressed, APP.get()) {
                // One from before the app was started again only opens the window.
                crate::app::clicked(app, click.unwrap_or(Click::Screen("/".into())));
            }
            done.call(());
        }
    }
);

impl Delegate {
    fn new() -> Retained<Self> {
        // SAFETY: `NSObject`'s own `init`, on a new object.
        unsafe { msg_send![Self::alloc(), init] }
    }
}

/// Outside a bundle (`cargo run`) the framework ends the process, so there it is not asked.
fn center() -> Option<Retained<UNUserNotificationCenter>> {
    NSBundle::mainBundle().bundleIdentifier()?;
    Some(UNUserNotificationCenter::currentNotificationCenter())
}

pub fn prepare(app: &AppHandle) {
    let _ = APP.set(app.clone());
    let Some(center) = center() else { return };
    // The center keeps only a weak reference, and the app needs this one until it ends.
    let delegate: &'static Delegate = Box::leak(Box::new(Delegate::new()));
    center.setDelegate(Some(ProtocolObject::from_ref(delegate)));
}

pub fn allow() {
    let Some(center) = center() else { return };
    center.requestAuthorizationWithOptions_completionHandler(
        UNAuthorizationOptions::Alert | UNAuthorizationOptions::Sound,
        &RcBlock::new(|_allowed: Bool, _error: *mut NSError| {}),
    );
}

pub fn show(_app: &AppHandle, title: String, body: String, click: Click) {
    let Some(center) = center() else { return };
    let id = format!(
        "{}-{}",
        std::process::id(),
        NEXT.fetch_add(1, Ordering::Relaxed)
    );
    CLICKS
        .lock()
        .unwrap()
        .get_or_insert_default()
        .insert(id.clone(), click);
    let content = UNMutableNotificationContent::new();
    content.setTitle(&NSString::from_str(&title));
    content.setBody(&NSString::from_str(&body));
    content.setSound(Some(&UNNotificationSound::defaultSound()));
    let request = UNNotificationRequest::requestWithIdentifier_content_trigger(
        &NSString::from_str(&id),
        &content,
        None,
    );
    center.addNotificationRequest_withCompletionHandler(&request, None);
}
