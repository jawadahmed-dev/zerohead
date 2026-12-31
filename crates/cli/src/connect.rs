//! Device sign-in and management of older devices.

use std::io::Write;
use std::net::SocketAddr;
use std::path::Path;
use std::time::Duration;

use anyhow::{Result, bail};
use zerohead_core::{ConnectStatus, RelayState, enum_str};
use zerohead_link::{
    AccountSession, ConnectConfig, LinkError, LoginPoll, poll_device_login, start_device_login,
};
use zerohead_server::connect_link;
use zerohead_store::Store;

use crate::owner::safe;

/// How long to wait for the service to end the sign-in session.
const UNLINK_TIMEOUT: Duration = Duration::from_secs(10);

pub(crate) fn runtime() -> Result<tokio::runtime::Runtime> {
    Ok(tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?)
}

/// The owner signs in on any device with a screen, with a short code from here.
pub(crate) async fn sign_in_elsewhere(cfg: &ConnectConfig, to: &str) -> Result<AccountSession> {
    let url = &cfg.base_url;
    let login = start_device_login(cfg).await.map_err(|error| {
        anyhow::anyhow!("could not reach the Connect service at {url}: {error}")
    })?;
    println!("{to}, open {}", login.verification_uri);
    println!("and enter the code {}", safe(&login.user_code));
    println!("Approve it only if you started this sign-in yourself.");
    let _ = std::io::stdout().flush();
    let deadline = tokio::time::Instant::now() + Duration::from_secs(login.expires_in);
    loop {
        if tokio::time::Instant::now() >= deadline {
            bail!("the code expired; run the command again");
        }
        match poll_device_login(cfg, &login).await {
            Ok(LoginPoll::Approved(session)) => return Ok(session),
            Ok(LoginPoll::Pending | LoginPoll::SlowDown) => {}
            Ok(LoginPoll::Denied) => bail!("the sign-in was denied"),
            Ok(LoginPoll::Expired) => bail!("the code expired; run the command again"),
            // The service did not answer this time: keep asking until the code expires.
            Err(LinkError::Request) => {}
            Err(error) => bail!("the sign-in failed: {error}"),
        }
    }
}

/// Signs the account session out at the service. The computer never needs it again; a failure
/// only leaves it to expire.
pub(crate) async fn sign_out(cfg: &ConnectConfig, session: &AccountSession) {
    let _ = tokio::time::timeout(UNLINK_TIMEOUT, zerohead_link::sign_out(cfg, session)).await;
}

/// `zerohead connect status`
pub fn status(home: &Path, server: SocketAddr) -> Result<()> {
    let linked = connect_link::load(home);
    if let Some(warning) = key_file_warning(
        cfg!(windows),
        &absolute(home),
        profile_folder().as_deref(),
        roaming_folder().as_deref(),
    ) {
        println!("Warning: {}", warning.lines().next().unwrap_or(warning));
    }
    match &linked {
        Ok(Some(stored)) => {
            println!(
                "Connect: linked to {} at {}",
                safe(&stored.account.email),
                safe(&stored.service_url)
            );
            println!("Computer: {}", safe(&stored.computer.computer_id));
        }
        Ok(None) => println!("Connect: not linked"),
        Err(error) => println!("Connect: the link cannot be used: {error}"),
    }
    let running = crate::health(server).is_some();
    if !home.join("instance.sqlite").is_file() {
        println!("Server: not running at http://{server}");
        return Ok(());
    }
    // Only looking: never migrates or writes the data folder.
    let store = Store::open_read_only(home)?;
    if running {
        println!("Server: running at http://{server}");
        let status = store
            .get_setting(zerohead_server::CONNECT_STATUS_SETTING)?
            .and_then(|json| serde_json::from_str::<ConnectStatus>(&json).ok());
        if let Some(status) = status {
            let mut relay = enum_str(&status.relay);
            if let Some(detail) = &status.detail {
                relay = format!("{relay} ({detail})");
            }
            println!("Relay: {}", safe(&relay));
            let connected: Vec<_> = status.devices.iter().filter(|d| d.sessions > 0).collect();
            println!("Devices connected now: {}", connected.len());
            if let Some(hint) = link_hint(matches!(linked, Ok(Some(_))), &status) {
                println!("{hint}");
            }
        }
    } else {
        println!("Server: not running at http://{server}");
    }
    let current = match &linked {
        Ok(Some(stored)) => Some(stored.computer.computer_id.as_str()),
        _ => None,
    };
    let devices = store.list_connect_devices(current)?;
    if !devices.is_empty() {
        println!("Connect devices:");
        for device in devices {
            println!(
                "  {}  {}{}",
                safe(&device.connect_device_id),
                safe(&device.name),
                if device.refused { "  (refused)" } else { "" }
            );
        }
    }
    Ok(())
}

/// `zerohead connect refuse <id>`
pub fn refuse(home: &Path, connect_device_id: &str) -> Result<()> {
    // As it is: one that is known here with a space in front has to be found with it.
    let id = connect_device_id;
    if id.is_empty() || id.len() > 64 {
        bail!("give the device's Connect ID, as `zerohead connect status` lists it");
    }
    Store::open(home)?.refuse_connect_device(id)?;
    let id = safe(id);
    println!(
        "Refused {id}. This computer turns its sessions away until `zerohead connect allow {id}`; a running server closes its open sessions within a second."
    );
    Ok(())
}

/// `zerohead connect allow <id>`
pub fn allow(home: &Path, connect_device_id: &str) -> Result<()> {
    let id = connect_device_id;
    if !Store::open(home)?.allow_connect_device(id)? {
        bail!("this computer has no record of a Connect device {id}");
    }
    let id = safe(id);
    println!("Allowed {id} again. A running server lets it in within a second.");
    Ok(())
}

/// What to say when the running server's status and the link file disagree: the server reads
/// the file every half second.
fn link_hint(file_linked: bool, status: &ConnectStatus) -> Option<&'static str> {
    match (file_linked, status.linked) {
        (true, false) if status.relay == RelayState::NotLinked => {
            Some("The server has not picked up the link yet.")
        }
        (false, true) => Some("The server has not seen the unlinking yet."),
        _ => None,
    }
}

fn absolute(path: &Path) -> std::path::PathBuf {
    std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf())
}

/// The user's roaming profile folder on Windows (`%APPDATA%`), which may be copied to a file
/// server.
fn roaming_folder() -> Option<std::path::PathBuf> {
    std::env::var_os("APPDATA").map(std::path::PathBuf::from)
}

/// The user's profile folder on Windows.
fn profile_folder() -> Option<std::path::PathBuf> {
    std::env::var_os("USERPROFILE").map(std::path::PathBuf::from)
}

/// On Windows the link file's privacy rests on its folder's access list (zerohead sets none of
/// its own). A data folder under the user's local profile is private to the user; one under the
/// roaming profile may be copied to a file server, and one elsewhere may not be private at all.
/// The check compares the paths' text: it does not follow a link or junction that leads out of
/// the profile. `None` when there is nothing to warn about.
fn key_file_warning(
    windows: bool,
    home: &Path,
    profile: Option<&Path>,
    roaming: Option<&Path>,
) -> Option<&'static str> {
    if !windows {
        return None;
    }
    if roaming.is_some_and(|roaming| is_inside(home, roaming)) {
        return Some(
            "the data folder is in your roaming profile folder.\nThe file with this computer's Connect key may be copied to a file server with your roaming profile. Use a data folder in your local profile (%LOCALAPPDATA%\\zerohead, the default), for example with ZEROHEAD_HOME.",
        );
    }
    if profile.is_some_and(|profile| is_inside(home, profile)) {
        return None;
    }
    Some(
        "the data folder is outside your user profile folder.\nThe file with this computer's Connect key is protected only by that folder's permissions, and other users of this computer may be able to read it. Use a data folder under your profile (the default), or limit the folder to your account.",
    )
}

/// Whether `path` is `folder` or inside it. Windows paths are compared without regard to case.
fn is_inside(path: &Path, folder: &Path) -> bool {
    let fold = |component: std::path::Component<'_>| {
        component.as_os_str().to_string_lossy().to_lowercase()
    };
    let mut path = path.components().map(fold);
    folder
        .components()
        .map(fold)
        .all(|part| path.next().as_deref() == Some(part.as_str()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    #[test]
    fn a_data_folder_outside_the_profile_is_warned_about_on_windows_only() {
        let profile = PathBuf::from("/Users/Alice");
        let roaming = PathBuf::from("/Users/Alice/AppData/Roaming");
        for inside in [
            "/Users/Alice/AppData/Local/zerohead",
            "/users/alice/data",
            "/Users/Alice",
        ] {
            assert!(
                key_file_warning(true, Path::new(inside), Some(&profile), Some(&roaming)).is_none(),
                "{inside}"
            );
        }
        for outside in [
            "/zerohead",
            "/Users/Alicia/zerohead",
            "/Users",
            "/Shared/zerohead",
        ] {
            assert!(
                key_file_warning(true, Path::new(outside), Some(&profile), Some(&roaming))
                    .is_some(),
                "{outside}"
            );
        }
        assert!(key_file_warning(true, Path::new("/Users/Alice/x"), None, None).is_some());
        assert!(key_file_warning(false, Path::new("/zerohead"), Some(&profile), None).is_none());
        // Under the roaming folder, which is inside the profile, it warns too: also the old
        // default when LOCALAPPDATA is missing.
        let warning = key_file_warning(
            true,
            Path::new("/Users/Alice/AppData/Roaming/zerohead"),
            Some(&profile),
            Some(&roaming),
        );
        assert!(warning.is_some_and(|text| text.contains("roaming")));
        assert!(
            key_file_warning(
                false,
                Path::new("/Users/Alice/AppData/Roaming/zerohead"),
                Some(&profile),
                Some(&roaming)
            )
            .is_none()
        );
    }

    fn status(linked: bool, relay: RelayState) -> ConnectStatus {
        ConnectStatus {
            linked,
            service_url: None,
            computer_id: None,
            account: None,
            relay,
            detail: None,
            retry_at: None,
            devices: vec![],
        }
    }

    #[test]
    fn status_says_when_the_server_has_not_caught_up_with_the_link_file() {
        assert!(link_hint(true, &status(false, RelayState::NotLinked)).is_some());
        assert!(link_hint(false, &status(true, RelayState::Online)).is_some());
        assert!(link_hint(true, &status(true, RelayState::Online)).is_none());
        assert!(link_hint(false, &status(false, RelayState::NotLinked)).is_none());
        assert!(link_hint(true, &status(false, RelayState::Failed)).is_none());
    }
}
