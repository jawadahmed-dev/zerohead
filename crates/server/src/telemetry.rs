//! Usage statistics (`plan/54`): once a day one small message to zerohead.app, made of counts from
//! this computer's databases. Nothing is sent before the notice was shown, while statistics are
//! off, or by a program built from source. Sending never starts, wakes or stops a run.

use std::time::Duration;

use zerohead_core::{
    RpcError, TelemetryFeature, TelemetryMessage, TelemetryPreviewResult, TelemetryStatus,
    TelemetryUpdateParams, now_ms,
};
use zerohead_store::TelemetryState;

use crate::AppState;
use crate::rpc::Outcome;

/// Where a release sends its message. No setting changes it.
pub const TELEMETRY_URL: &str = "https://zerohead.app/api/telemetry";

const DAY_MS: i64 = 24 * 60 * 60 * 1000;

#[derive(Debug, Clone)]
pub struct TelemetryOptions {
    /// `None` sends nothing, and [`why_not`](Self::why_not) says why.
    pub url: Option<String>,
    pub why_not: Option<String>,
    /// How long after the start to look for the first time, and then how often.
    pub first: Duration,
    pub every: Duration,
}

impl Default for TelemetryOptions {
    fn default() -> Self {
        Self {
            url: None,
            why_not: Some("This zerohead was built from source, so it sends nothing.".to_owned()),
            first: Duration::from_secs(10 * 60),
            every: Duration::from_secs(60 * 60),
        }
    }
}

pub(crate) struct Telemetry {
    options: TelemetryOptions,
}

impl Telemetry {
    pub(crate) fn new(options: TelemetryOptions) -> Self {
        Self { options }
    }

    fn view(&self, state: &TelemetryState) -> TelemetryStatus {
        TelemetryStatus {
            enabled: state.enabled(),
            why_not: self.options.why_not.clone(),
            notice: self.options.url.is_some() && state.enabled() && !state.notice_closed,
            last_sent_at: state.sent_at,
        }
    }
}

pub(crate) fn status(state: &AppState) -> Outcome<TelemetryStatus> {
    Ok(state.telemetry.view(&state.store.telemetry()?))
}

pub(crate) fn update(state: &AppState, p: &TelemetryUpdateParams) -> Outcome<TelemetryStatus> {
    if p.enabled.is_none() && p.notice.is_none() && p.new_id != Some(true) {
        return Err(RpcError::invalid("give enabled, notice or new_id").into());
    }
    let changed = state.store.change_telemetry(|saved| {
        if let Some(on) = p.enabled {
            saved.set_enabled(on);
        }
        if let Some(notice) = p.notice {
            saved.notice(notice);
        }
        if p.new_id == Some(true) {
            saved.install_id = saved.enabled().then(new_install_id);
        }
    })?;
    Ok(state.telemetry.view(&changed))
}

pub(crate) fn preview(state: &AppState) -> Outcome<TelemetryPreviewResult> {
    let saved = state.store.telemetry()?;
    let message = match (&state.telemetry.options.url, saved.enabled()) {
        (Some(_), true) => Some(message(state, saved.since().unwrap_or_else(now_ms))?),
        _ => None,
    };
    Ok(TelemetryPreviewResult { message })
}

/// The message as of now. It makes the install ID when there is none yet.
fn message(state: &AppState, since: i64) -> Outcome<TelemetryMessage> {
    let saved = state.store.change_telemetry(|saved| {
        if saved.enabled() && saved.install_id.is_none() {
            saved.install_id = Some(new_install_id());
        }
    })?;
    let install_id = saved
        .install_id
        .ok_or_else(|| RpcError::conflict("Usage statistics are off."))?;
    let mut counts = state.store.telemetry_counts(since)?;
    if matches!(
        crate::connect::stored::load(state.store.root()),
        Ok(Some(_))
    ) {
        counts.features.push(TelemetryFeature::Connect);
    }
    Ok(TelemetryMessage {
        install_id,
        version: zerohead_core::version().to_owned(),
        platform: zerohead_update::PLATFORM.to_owned(),
        opened: counts.opened,
        companies: counts.companies,
        agents: counts.agents,
        asked: counts.asked,
        runs: counts.runs,
        runs_failed: counts.runs_failed,
        tools: counts.tools,
        features: counts.features,
    })
}

/// A random (version 4) UUID, so it says nothing about when or where it was made.
fn new_install_id() -> String {
    let mut bytes = [0u8; 16];
    getrandom::fill(&mut bytes).expect("the system has random numbers");
    bytes[6] = bytes[6] & 0x0f | 0x40;
    bytes[8] = bytes[8] & 0x3f | 0x80;
    let hex: String = bytes.iter().map(|byte| format!("{byte:02x}")).collect();
    [
        &hex[..8],
        &hex[8..12],
        &hex[12..16],
        &hex[16..20],
        &hex[20..],
    ]
    .join("-")
}

/// Looks every hour whether today's message (UTC) is due.
pub(crate) async fn send_daily(state: AppState) {
    let Some(url) = state.telemetry.options.url.clone() else {
        return;
    };
    let every = state.telemetry.options.every;
    let mut wait = state.telemetry.options.first;
    loop {
        tokio::select! {
            () = tokio::time::sleep(wait) => {}
            () = state.shutdown.cancelled() => return,
        }
        wait = every;
        let (state, url) = (state.clone(), url.clone());
        match tokio::task::spawn_blocking(move || send_if_due(&state, &url)).await {
            Ok(Ok(())) => {}
            // The next look tries again, with the same counts and more.
            Ok(Err(why)) => tracing::debug!(why, "usage statistics were not sent"),
            Err(error) => tracing::warn!(%error, "usage statistics failed"),
        }
    }
}

fn send_if_due(state: &AppState, url: &str) -> Result<(), String> {
    let words = |error: crate::rpc::Failure| error.0.message;
    let saved = state.store.telemetry().map_err(|error| error.to_string())?;
    let now = now_ms();
    let Some(since) = saved.since() else {
        return Ok(());
    };
    if saved
        .sent_at
        .is_some_and(|sent| sent / DAY_MS >= now / DAY_MS)
    {
        return Ok(());
    }
    let message = message(state, since).map_err(words)?;
    let agent: ureq::Agent = ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(10)))
        .max_redirects(0)
        .user_agent("zerohead")
        .build()
        .into();
    let response = agent
        .post(url)
        .content_type("application/json")
        .send(serde_json::to_string(&message).expect("plain data"))
        .map_err(|error| error.to_string())?;
    if !response.status().is_success() {
        return Err(format!("status {}", response.status()));
    }
    state
        .store
        .change_telemetry(|saved| {
            // Turned off, or given a new ID, while the message was on its way.
            if saved.install_id.as_deref() == Some(message.install_id.as_str()) {
                saved.sent_at = Some(now);
            }
        })
        .map(drop)
        .map_err(|error| error.to_string())
}
