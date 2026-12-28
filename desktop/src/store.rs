//! What the app keeps in its own data folder: its settings, and the credential of this device.

use std::path::{Path, PathBuf};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::private;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub width: f64,
    pub height: f64,
    pub maximized: bool,
    /// The address of a zerohead the person chose to use instead of one of this app's own.
    pub other: Option<String>,
    pub git_skipped: bool,
    /// Starting at login was turned on once. After that only the person changes it.
    pub login_set: bool,
    /// The person was told that closing the window keeps the app in the tray.
    pub tray_told: bool,
    /// The app version whose notice was shown, and the one that was tried by itself.
    pub update_told: Option<String>,
    pub update_tried: Option<String>,
    /// A newer app version that waits to be installed when the app starts.
    pub update_waits: bool,
    /// The next start shows no window, because this one had none.
    pub start_hidden: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            width: 1280.0,
            height: 820.0,
            maximized: false,
            other: None,
            git_skipped: false,
            login_set: false,
            tray_told: false,
            update_told: None,
            update_tried: None,
            update_waits: false,
            start_hidden: false,
        }
    }
}

/// A paired device. `Debug` leaves the token out.
#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Credential {
    pub device_id: String,
    pub token: String,
    pub address: String,
    /// The data folder it belongs to, when the app knows it. Another folder is another zerohead.
    #[serde(default)]
    pub home: Option<String>,
    /// The page has it. It is given once, so that signing out there holds.
    #[serde(default)]
    pub delivered: bool,
}

impl std::fmt::Debug for Credential {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Credential")
            .field("device_id", &self.device_id)
            .field("address", &self.address)
            .finish_non_exhaustive()
    }
}

impl Credential {
    pub fn is_for(&self, address: &str, home: Option<&str>) -> bool {
        self.address == address && self.home.as_deref() == home
    }
}

pub struct Store {
    folder: PathBuf,
    settings: Mutex<Settings>,
}

impl Store {
    pub fn open(folder: PathBuf) -> Self {
        let settings = std::fs::read(folder.join("settings.json"))
            .ok()
            .and_then(|bytes| serde_json::from_slice(&bytes).ok())
            .unwrap_or_default();
        Self {
            folder,
            settings: Mutex::new(settings),
        }
    }

    pub fn settings(&self) -> Settings {
        self.settings.lock().unwrap().clone()
    }

    /// A setting that cannot be saved still holds until the app ends.
    pub fn change(&self, change: impl FnOnce(&mut Settings)) {
        let mut settings = self.settings.lock().unwrap();
        let before = settings.clone();
        change(&mut settings);
        if *settings == before {
            return;
        }
        if let Ok(bytes) = serde_json::to_vec_pretty(&*settings)
            && let Err(error) = private::write(&self.folder.join("settings.json"), &bytes)
        {
            eprintln!("The app's settings could not be saved: {error}");
        }
    }

    fn device(&self) -> PathBuf {
        self.folder.join("device.json")
    }

    pub fn credential(&self) -> Option<Credential> {
        read_credential(&self.device())
    }

    pub fn save_credential(&self, credential: &Credential) -> std::io::Result<()> {
        private::write(&self.device(), &serde_json::to_vec(credential)?)
    }

    /// The next start is a first one again.
    pub fn forget(&self) {
        let _ = std::fs::remove_file(self.device());
        self.change(|settings| *settings = Settings::default());
    }
}

fn read_credential(path: &Path) -> Option<Credential> {
    let credential: Credential = serde_json::from_slice(&private::read(path).ok()?).ok()?;
    (!credential.token.is_empty()).then_some(credential)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn credential() -> Credential {
        Credential {
            device_id: "d-1".into(),
            token: "secret-token".into(),
            address: "http://localhost:4747".into(),
            home: Some("/home/a/z".into()),
            delivered: false,
        }
    }

    #[test]
    fn settings_are_kept_and_unknown_or_broken_ones_do_no_harm() {
        let folder = tempfile::tempdir().unwrap();
        let store = Store::open(folder.path().into());
        assert_eq!(store.settings(), Settings::default());
        store.change(|s| s.git_skipped = true);
        assert!(Store::open(folder.path().into()).settings().git_skipped);
        let path = folder.path().join("settings.json");
        std::fs::write(&path, r#"{"width":900,"later":1}"#).unwrap();
        assert_eq!(Store::open(folder.path().into()).settings().width, 900.0);
        std::fs::write(&path, "{").unwrap();
        assert_eq!(
            Store::open(folder.path().into()).settings(),
            Settings::default()
        );
    }

    #[test]
    fn a_credential_belongs_to_one_zerohead_and_never_shows_its_token() {
        let folder = tempfile::tempdir().unwrap();
        let store = Store::open(folder.path().into());
        assert_eq!(store.credential(), None);
        store.save_credential(&credential()).unwrap();
        let saved = store.credential().unwrap();
        assert_eq!(saved, credential());
        assert!(saved.is_for("http://localhost:4747", Some("/home/a/z")));
        assert!(!saved.is_for("http://localhost:4747", Some("/home/a/other")));
        assert!(!saved.is_for("http://localhost:4748", Some("/home/a/z")));
        assert!(!format!("{saved:?}").contains("secret"));
        store.change(|s| s.login_set = true);
        store.forget();
        assert_eq!(store.credential(), None);
        assert_eq!(
            Store::open(folder.path().into()).settings(),
            Settings::default()
        );
    }
}
