//! Install-wide settings shared across all companies (API level 60; the hourly run limit since 69,
//! the time limit of a run since 87).

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::{AgentId, CompanyId};

/// Default number of agent runs allowed to be active at once across the install.
pub const DEFAULT_MAX_RUNS: u32 = 2;

/// Minimum user-configurable concurrent agent run limit.
pub const MIN_MAX_RUNS: u32 = 1;

/// Maximum user-configurable concurrent agent run limit.
pub const MAX_MAX_RUNS: u32 = 64;

/// Default number of runs one agent may start in a rolling hour.
pub const DEFAULT_RUNS_PER_HOUR: u32 = 12;

/// Minimum hourly run limit the owner can save. `0` (start nothing) stays a startup flag only.
pub const MIN_RUNS_PER_HOUR: u32 = 1;

/// Maximum hourly run limit the owner can save.
pub const MAX_RUNS_PER_HOUR: u32 = 240;

/// Default time limit of one run, in minutes.
pub const DEFAULT_RUN_MINUTES: u32 = 30;

/// Shortest time limit of a run the owner can save.
pub const MIN_RUN_MINUTES: u32 = 5;

/// Longest time limit of a run the owner can save.
pub const MAX_RUN_MINUTES: u32 = 240;

/// Where an effective run limit came from for the running server process.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum MaxRunsSource {
    /// No saved setting or startup override; using the default limit.
    Default,
    /// Loaded from or updated in the install's saved settings (`instance.sqlite`).
    Setting,
    /// Overridden for this process by the limit's CLI flag, such as `--max-runs`.
    Flag,
    /// Overridden for this process by the limit's variable, such as `ZEROHEAD_MAX_RUNS`.
    Env,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum TimeZoneSource {
    #[default]
    Automatic,
    Chosen,
}

/// Install-wide settings returned by `instance.settings` and `instance.settings_changed`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct InstanceSettings {
    /// Effective concurrent agent run limit for this server process.
    pub max_runs: u32,
    /// Default limit used when no saved setting or startup override is set.
    pub default_max_runs: u32,
    /// Minimum limit accepted by `instance.update_settings`.
    pub min_max_runs: u32,
    /// Maximum limit accepted by `instance.update_settings`.
    pub max_max_runs: u32,
    /// Where `max_runs` came from.
    pub max_runs_source: MaxRunsSource,
    /// Effective limit on runs one agent may start in a rolling hour (API level 69). A computer
    /// below that level does not send this or the fields after it; they then read as defaults.
    #[serde(default = "default_runs_per_hour")]
    pub runs_per_hour: u32,
    /// Default hourly limit used when no saved setting or startup override is set.
    #[serde(default = "default_runs_per_hour")]
    pub default_runs_per_hour: u32,
    /// Minimum hourly limit accepted by `instance.update_settings`.
    #[serde(default = "min_runs_per_hour")]
    pub min_runs_per_hour: u32,
    /// Maximum hourly limit accepted by `instance.update_settings`.
    #[serde(default = "max_runs_per_hour")]
    pub max_runs_per_hour: u32,
    /// Where `runs_per_hour` came from.
    #[serde(default = "default_source")]
    pub runs_per_hour_source: MaxRunsSource,
    /// How long one run may take, in minutes (API level 87). Rounded up when this process was
    /// started with a limit in seconds. A run that has started keeps the limit it started with.
    #[serde(default = "default_run_minutes")]
    pub run_minutes: u32,
    /// Default time limit used when no saved setting or startup override is set.
    #[serde(default = "default_run_minutes")]
    pub default_run_minutes: u32,
    /// Shortest time limit accepted by `instance.update_settings`.
    #[serde(default = "min_run_minutes")]
    pub min_run_minutes: u32,
    /// Longest time limit accepted by `instance.update_settings`.
    #[serde(default = "max_run_minutes")]
    pub max_run_minutes: u32,
    /// Where `run_minutes` came from.
    #[serde(default = "default_source")]
    pub run_minutes_source: MaxRunsSource,
    /// Whether work that reaches its time limit goes on by itself, once, before the owner is asked
    /// (API level 87).
    #[serde(default)]
    pub continue_after_time_limit: bool,
    /// The owner's clock, and what Automatic would give (API level 90).
    #[serde(default)]
    pub time_zone: String,
    #[serde(default)]
    pub time_zone_source: TimeZoneSource,
    #[serde(default)]
    pub automatic_time_zone: String,
}

fn default_runs_per_hour() -> u32 {
    DEFAULT_RUNS_PER_HOUR
}

fn min_runs_per_hour() -> u32 {
    MIN_RUNS_PER_HOUR
}

fn max_runs_per_hour() -> u32 {
    MAX_RUNS_PER_HOUR
}

fn default_run_minutes() -> u32 {
    DEFAULT_RUN_MINUTES
}

fn min_run_minutes() -> u32 {
    MIN_RUN_MINUTES
}

fn max_run_minutes() -> u32 {
    MAX_RUN_MINUTES
}

fn default_source() -> MaxRunsSource {
    MaxRunsSource::Default
}

/// Result of `instance.settings` and `instance.update_settings`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct InstanceSettingsResult {
    pub settings: InstanceSettings,
}

/// Params of `instance.update_settings`. What is left out is not changed; one must be given.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct InstanceSettingsUpdateParams {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub max_runs: Option<u32>,
    /// Runs one agent may start in a rolling hour (API level 69).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub runs_per_hour: Option<u32>,
    /// How long one run may take, in minutes (API level 87).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub run_minutes: Option<u32>,
    /// Whether work goes on by itself once when its time runs out (API level 87).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub continue_after_time_limit: Option<bool>,
    /// An IANA name, or null to use Automatic again.
    #[serde(
        default,
        deserialize_with = "crate::rpc::patch",
        skip_serializing_if = "Option::is_none"
    )]
    #[ts(optional, type = "string | null")]
    pub time_zone: Option<Option<String>>,
    /// Only the desktop on this computer may report its zone.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub desktop_time_zone: Option<String>,
}

/// How much of its hourly run limit one agent has used (API level 70).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AgentRunUsage {
    pub company_id: CompanyId,
    pub company_name: String,
    pub agent_id: AgentId,
    pub agent_name: String,
    /// Runs started in the last rolling hour, counted as the scheduler counts them.
    pub runs: u32,
    /// When the agent is below the limit again (Unix milliseconds). `None` below the limit, and
    /// for a limit of zero.
    pub next_start_at: Option<i64>,
}

/// Result of `instance.run_usage`: agents with a run in the last hour, the most used first.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct InstanceRunUsageResult {
    pub agents: Vec<AgentRunUsage>,
}
