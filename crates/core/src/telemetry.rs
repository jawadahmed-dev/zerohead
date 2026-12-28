//! Usage statistics (`plan/54`, API level 82): one small message a day about how zerohead is used,
//! on by default, sent only after the owner was shown the notice, and off with one press.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

/// The one place that says whether an install that chose nothing sends usage statistics.
pub const TELEMETRY_ON_BY_DEFAULT: bool = true;

/// Everything zerohead ever sends about its use. `site/worker/telemetry.js` accepts exactly these
/// fields, and `site/content/docs/4.reference/3.usage-statistics.md` lists them: change all three
/// together. Never a name, a title, a prompt, a path, an address or a key.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TelemetryMessage {
    /// Random, made on this computer, and forgotten when statistics are turned off.
    pub install_id: String,
    pub version: String,
    /// Such as `linux-x86_64`.
    pub platform: String,
    /// Whether a zerohead app was used since the last message.
    pub opened: bool,
    pub companies: u32,
    /// Agents that are not archived or deleted.
    pub agents: u32,
    /// Tasks and messages the owner wrote since the last message.
    pub asked: u32,
    /// Runs that ended since the last message.
    pub runs: u32,
    /// Those of them that failed or ran out of time.
    pub runs_failed: u32,
    /// The agent tools those runs used.
    pub tools: Vec<crate::AdapterKind>,
    /// Which parts of zerohead are set up.
    pub features: Vec<TelemetryFeature>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum TelemetryFeature {
    Browser,
    Budgets,
    ChatBridge,
    Connect,
    Connectors,
    Projects,
    Routines,
    Teams,
    Trackers,
    Triggers,
}

/// Result of `telemetry.status` and `telemetry.update`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TelemetryStatus {
    /// The owner's choice, or the default.
    pub enabled: bool,
    /// Why this computer sends nothing whatever `enabled` says, in words.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub why_not: Option<String>,
    /// Whether the notice still has to be shown. Nothing is sent before it was.
    pub notice: bool,
    /// Unix milliseconds of the last message that arrived.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub last_sent_at: Option<i64>,
}

/// Params of `telemetry.update`. What is left out is not changed; one must be given.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TelemetryUpdateParams {
    /// Off also forgets the install ID.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub enabled: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub notice: Option<TelemetryNotice>,
    /// `true` makes a new install ID.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub new_id: Option<bool>,
}

/// What happened to the notice.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum TelemetryNotice {
    /// It is on a screen. From now on messages may be sent.
    Shown,
    /// The owner closed it.
    Closed,
}

/// Result of `telemetry.preview`: the message as it would be sent now. `None` while off.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TelemetryPreviewResult {
    pub message: Option<TelemetryMessage>,
}
