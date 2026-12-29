//! Agent harnesses: the vendors' command-line agents (Claude Code, Codex, Cursor, OpenCode, Pi)
//! as the owner sees them on this computer. A harness is installed and connected on purpose, and
//! only a connected one runs agents (`plan/05` §3, `harness.*`).

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::model::AdapterKind;

/// What zerohead recorded when the owner connected a harness.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessConnection {
    pub harness: AdapterKind,
    /// The program that was checked. Runs start this file unless the agent names its own `command`.
    pub path: String,
    /// What the program said to `--version`.
    pub version: String,
    pub connected_at: i64,
    /// The settings file zerohead added its entry to, when the harness has one. Disconnect
    /// removes that entry and nothing else.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub settings_file: Option<String>,
}

/// What is kept about a tool besides its connection, also after it is disconnected
/// (`plan/61` §16).
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct HarnessDetails {
    /// What the owner wrote behind the path of a program zerohead does not know (`acp_other`).
    pub args: Vec<String>,
    /// The name such a program gives itself.
    pub name: Option<String>,
    /// What the tool said it can do at the check it was connected with.
    pub abilities: Option<ToolAbilities>,
}

/// What a tool said it can do, when it was checked. Nothing here is guessed from its name
/// (`plan/61` §16, API level 90).
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct ToolAbilities {
    /// It can be given pictures.
    pub pictures: bool,
    /// It can go on with a conversation of before.
    pub goes_on: bool,
    /// It takes zerohead's own tools at their address. Otherwise it starts zerohead's bridge.
    pub tools_by_address: bool,
    /// It takes instructions apart from the prompt.
    pub instructions_apart: bool,
    /// The names of its ways to sign in.
    pub sign_in_ways: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum HarnessState {
    /// The program was not found on this computer.
    NotInstalled,
    /// Found, but the owner has not connected it. No agent runs through it.
    NotConnected,
    Connected,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum SignIn {
    SignedIn,
    NotSignedIn,
    /// The harness has no way to say without a model run, or it did not say.
    Unknown,
}

/// What the last check of a harness found. A check runs the program's `--version` and, where the
/// harness has one, its sign-in status command. It never sends a prompt.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessCheck {
    /// `None` when the program did not run.
    pub version: Option<String>,
    pub sign_in: SignIn,
    /// A short line from the program or about it, for the owner.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub note: Option<String>,
    /// Why the program could not be used, when it could not.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub problem: Option<String>,
    pub checked_at: i64,
    /// What the tool said it can do, where it says so (API level 90).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub abilities: Option<ToolAbilities>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum InstallState {
    Running,
    Succeeded,
    Failed,
}

/// One install, from the owner pressing Install until it ends.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessInstallRun {
    pub state: InstallState,
    /// The last lines the installer printed, secrets and all that the vendor's script prints.
    pub output: Vec<String>,
    pub started_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub finished_at: Option<i64>,
    /// What went wrong and what to do, in words, when `state` is `failed`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum HarnessSignInState {
    /// The tool was asked, and has given no address yet.
    Starting,
    /// It waits for the owner, who has the address.
    Waiting,
    /// It has the code, or it ended and is being checked.
    Finishing,
    Failed,
}

/// A sign-in to a harness, from the owner pressing Sign in until it ends. One that worked is gone:
/// `check` says that the tool is signed in.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessSignIn {
    pub state: HarnessSignInState,
    /// The vendor's page to sign in on, always `https`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub url: Option<String>,
    /// A code the owner types on that page.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub code: Option<String>,
    /// The page may show a code instead, which goes to `harness.sign_in_code`.
    pub takes_code: bool,
    /// There is no address: the tool opens its page in the browser of the computer it is on
    /// (API level 90).
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    #[ts(optional = nullable, type = "boolean")]
    pub on_computer: bool,
    /// Why it did not work and what to do, in words, when `state` is `failed`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    pub started_at: i64,
}

/// How a harness is installed, as shown before anything runs.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessInstall {
    /// Whether zerohead can run the installer on this computer.
    pub supported: bool,
    /// The exact command zerohead runs. It is the vendor's own installer.
    pub command: String,
    /// The vendor's page for it.
    pub vendor_url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub run: Option<HarnessInstallRun>,
}

/// One row of the Agent tools list.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessInfo {
    pub harness: AdapterKind,
    /// "Claude Code"
    pub label: String,
    /// The program's name: `claude`.
    pub program: String,
    pub state: HarnessState,
    /// Where the program is: the connected one's recorded path, else the one found.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path: Option<String>,
    /// The recorded version for a connected harness, else the last check's.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub version: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub connected_at: Option<i64>,
    /// The settings file that holds zerohead's entry, when Connect added one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub settings_file: Option<String>,
    /// The last check this server made, if any.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub check: Option<HarnessCheck>,
    /// Connected, but the program is no longer where it was.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    #[ts(optional = nullable, type = "boolean")]
    pub missing: bool,
    /// Whether zerohead can sign the owner in to it (`harness.sign_in_start`, API level 81).
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    #[ts(optional = nullable, type = "boolean")]
    pub can_sign_in: bool,
    /// The sign-in that is going, or how the last one failed.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub signing_in: Option<HarnessSignIn>,
    pub install: HarnessInstall,
    /// What the owner should know before he chooses it: what it needs, and what it cannot do
    /// (API level 90).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    #[ts(optional = nullable)]
    pub notes: Vec<String>,
    /// What the tool said it can do at its last check, or when it was connected.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub abilities: Option<ToolAbilities>,
}

/// Reasoning effort level across harnesses (`plan/30`, API level 32).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum EffortLevel {
    Off,
    Minimal,
    Low,
    Medium,
    High,
    Xhigh,
    Max,
    Ultra,
}

impl EffortLevel {
    /// Wire and CLI string form.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::Minimal => "minimal",
            Self::Low => "low",
            Self::Medium => "medium",
            Self::High => "high",
            Self::Xhigh => "xhigh",
            Self::Max => "max",
            Self::Ultra => "ultra",
        }
    }

    /// Parse a level from a CLI, catalog, or config string (case-insensitive).
    pub fn from_name(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "off" | "none" => Some(Self::Off),
            "minimal" => Some(Self::Minimal),
            "low" => Some(Self::Low),
            "medium" | "med" => Some(Self::Medium),
            "high" => Some(Self::High),
            "xhigh" | "extra_high" | "extra-high" => Some(Self::Xhigh),
            "max" => Some(Self::Max),
            "ultra" => Some(Self::Ultra),
            _ => None,
        }
    }

    /// All effort levels in ascending order.
    pub const ALL: [Self; 8] = [
        Self::Off,
        Self::Minimal,
        Self::Low,
        Self::Medium,
        Self::High,
        Self::Xhigh,
        Self::Max,
        Self::Ultra,
    ];
}

/// Where a model catalog came from (`plan/30`, API level 32).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum ModelSource {
    /// Read from the installed CLI/SDK or OpenRouter API.
    Discovered,
    /// Built-in curated catalog used when the CLI/API has not been queried or could not be reached.
    Fallback,
}

/// One selectable model for a harness or OpenRouter (`plan/30`, API level 32).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct ModelOption {
    /// Stable ID saved in `adapter_config.model` (e.g. "opus", "gpt-6-luna", "anthropic/claude-sonnet-5.5").
    pub id: String,
    /// Human-readable name shown in Web and TUI (e.g. "Claude Opus 5.5", "GPT-6 Luna").
    pub label: String,
    /// Underlying version when `id` is an alias (e.g. "claude-opus-5-5" for "opus").
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub resolved_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub context_window: Option<u32>,
    /// Valid effort levels for this model, in ascending order. Empty means no effort control.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub effort_levels: Vec<EffortLevel>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub default_effort: Option<EffortLevel>,
    /// Used when effort maps to a distinct CLI model ID (Cursor). Stored in catalog only;
    /// `adapter_config` still stores the clean `(model, effort)` pair (or a resolved ID if typed manually).
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub effort_model_ids: BTreeMap<EffortLevel, String>,
    /// True when this is the harness's own default model.
    #[serde(default)]
    pub is_default: bool,
    /// Older / overflow models shown below a divider or behind "Show older models".
    #[serde(default)]
    pub secondary: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub subscription_note: Option<String>,
    pub source: ModelSource,
}

/// Discovered or fallback model catalog for one harness (`plan/30`, API level 32).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessModels {
    pub harness: AdapterKind,
    pub source: ModelSource,
    /// Plain-English tier label only, e.g. "Claude Max", "ChatGPT Free", "Cursor Premium".
    /// Never an email address, org ID, or token.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub account_note: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fetched_at: Option<i64>,
    pub models: Vec<ModelOption>,
    /// Non-fatal reason discovery fell back to cache or built-in list.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub problem: Option<String>,
}

/// `harness.models` params (`plan/30`, API level 32).
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessModelsParams {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub harness: Option<AdapterKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub refresh: Option<bool>,
}

/// `harness.models` result (`plan/30`, API level 32).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct HarnessModelsResult {
    pub catalogs: Vec<HarnessModels>,
}

/// `openrouter.models` params (`plan/30`, API level 32).
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct OpenRouterModelsParams {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub refresh: Option<bool>,
}

/// `openrouter.models` result (`plan/30`, API level 32).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct OpenRouterModelsResult {
    pub source: ModelSource,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fetched_at: Option<i64>,
    pub models: Vec<ModelOption>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub problem: Option<String>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_on_the_wire() {
        assert_eq!(
            crate::enum_str(&HarnessState::NotConnected),
            "not_connected"
        );
        assert_eq!(crate::enum_str(&SignIn::NotSignedIn), "not_signed_in");
        assert_eq!(crate::enum_str(&InstallState::Running), "running");
        assert_eq!(crate::enum_str(&EffortLevel::Xhigh), "xhigh");
        assert_eq!(crate::enum_str(&ModelSource::Discovered), "discovered");
        assert_eq!(EffortLevel::from_name("none"), Some(EffortLevel::Off));
        assert_eq!(EffortLevel::from_name("xhigh"), Some(EffortLevel::Xhigh));
    }
}
