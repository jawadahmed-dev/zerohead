//! `zerohead telemetry`: usage statistics from the command line, with or without a server running.

use std::path::Path;

use anyhow::Result;
use clap::Subcommand;
use zerohead_core::TELEMETRY_ON_BY_DEFAULT;
use zerohead_server::telemetry::{TELEMETRY_URL, TelemetryOptions};
use zerohead_store::Store;

#[derive(Subcommand)]
pub enum TelemetryAction {
    /// Say whether usage statistics are on.
    Status,
    /// Send usage statistics once a day.
    On,
    /// Send nothing, and forget this install's random ID.
    Off,
}

/// What a serving program gives the server. Only a release sends anything, and `DO_NOT_TRACK` or
/// `ZEROHEAD_TELEMETRY=0` in the server's own environment stops it.
pub fn server_options(release: bool) -> TelemetryOptions {
    let sends = TelemetryOptions {
        url: Some(TELEMETRY_URL.to_owned()),
        why_not: None,
        ..TelemetryOptions::default()
    };
    if !release {
        return TelemetryOptions::default();
    }
    match turned_off_by(|name| std::env::var(name).ok()) {
        Some(name) => TelemetryOptions {
            url: None,
            why_not: Some(format!(
                "{name} is set for this server, so it sends nothing."
            )),
            ..sends
        },
        None => sends,
    }
}

fn turned_off_by(read: impl Fn(&str) -> Option<String>) -> Option<&'static str> {
    let off = |value: &str| matches!(value.trim(), "0" | "false" | "off" | "no");
    let set = |name| read(name).filter(|value| !value.trim().is_empty());
    if set("ZEROHEAD_TELEMETRY").is_some_and(|value| off(&value)) {
        return Some("ZEROHEAD_TELEMETRY");
    }
    ["DO_NOT_TRACK", "CI"]
        .into_iter()
        .find(|name| set(name).is_some_and(|value| !off(&value)))
}

pub fn run(home: &Path, action: TelemetryAction) -> Result<()> {
    let state = match action {
        TelemetryAction::Status => Store::open_read_only(home)?.telemetry()?,
        TelemetryAction::On | TelemetryAction::Off => {
            Store::open(home)?.change_telemetry(|state| {
                state.set_enabled(matches!(action, TelemetryAction::On));
            })?
        }
    };
    println!(
        "Usage statistics are {}{}.",
        if state.enabled() { "on" } else { "off" },
        if state.choice.is_none() && TELEMETRY_ON_BY_DEFAULT {
            " (the default)"
        } else {
            ""
        }
    );
    if state.enabled() {
        println!(
            "Once a day zerohead sends counts, its version and a random install ID to zerohead.app. It never sends names, prompts, memory, file paths or keys."
        );
        if state.notice_shown_at.is_none() {
            println!("Nothing is sent before the app has shown its notice.");
        }
        println!(
            "Install ID: {}",
            state.install_id.as_deref().unwrap_or("none yet")
        );
        println!("Turn them off with `zerohead telemetry off`.");
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_environment_turns_it_off() {
        let by = |name: &'static str, value: &'static str| {
            turned_off_by(move |asked| (asked == name).then(|| value.to_owned()))
        };
        assert_eq!(by("DO_NOT_TRACK", "1"), Some("DO_NOT_TRACK"));
        assert_eq!(by("DO_NOT_TRACK", "0"), None);
        assert_eq!(by("CI", "true"), Some("CI"));
        assert_eq!(by("ZEROHEAD_TELEMETRY", "0"), Some("ZEROHEAD_TELEMETRY"));
        assert_eq!(by("ZEROHEAD_TELEMETRY", "1"), None);
        assert_eq!(by("OTHER", "1"), None);
    }

    #[test]
    fn a_build_from_source_sends_nothing() {
        assert!(server_options(false).url.is_none());
    }

    #[test]
    fn off_forgets_the_install_id() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store
            .change_telemetry(|state| state.install_id = Some("id".to_owned()))
            .unwrap();
        run(dir.path(), TelemetryAction::Off).unwrap();
        let state = store.telemetry().unwrap();
        assert!(!state.enabled() && state.install_id.is_none() && state.since().is_none());
        run(dir.path(), TelemetryAction::On).unwrap();
        assert!(store.telemetry().unwrap().since().is_some());
    }
}
