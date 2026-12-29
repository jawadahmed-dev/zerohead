//! Local-only, install-wide methods for moving the owner's data (plan 61 §11).

use serde::{Deserialize, Serialize};
use ts_rs::TS;

// Wire descriptions only. The server removes the password before parsing parameters.
#[derive(TS)]
#[ts(export)]
pub struct BackupStartParams {
    #[ts(optional)]
    pub id: Option<String>,
    pub path: String,
    pub password: String,
    pub stop_runs: bool,
}

// Whoever begins a save, a restore or a look may choose its ID, and can then ask what became of it
// also when the answer to the beginning was lost. An unknown one is answered with an empty ID.
#[derive(Deserialize, TS)]
#[ts(export)]
pub struct BackupJobParams {
    #[ts(optional)]
    pub id: Option<String>,
}

// Only the job with this ID is stopped, and never whatever goes on by now.
#[derive(Deserialize, TS)]
#[ts(export)]
pub struct BackupCancelParams {
    pub id: String,
}

#[derive(TS)]
#[ts(export)]
pub struct RestoreParams {
    #[ts(optional)]
    pub id: Option<String>,
    pub path: String,
    pub password: String,
    #[ts(optional)]
    pub replace: Option<bool>,
}

#[derive(Serialize, Deserialize, TS)]
#[ts(export)]
pub struct SuggestedPassword {
    pub password: String,
}

#[derive(Deserialize, TS)]
#[ts(export)]
pub struct RestoreHereParams {
    pub confirmed: bool,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct BackupPlan {
    pub companies: Vec<String>,
    pub linked_skills: Vec<String>,
    #[ts(type = "number")]
    pub bytes: u64,
    pub parts: Vec<BackupPart>,
    pub excluded: Vec<String>,
    pub folders_outside: Vec<OutsideFolder>,
    pub renamed: Vec<BackupRename>,
    pub uncommitted: Vec<TaskPatchFile>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct OutsideFolder {
    pub project: String,
    pub path: String,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct BackupPart {
    pub name: String,
    #[ts(type = "number")]
    pub bytes: u64,
    pub files: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct BackupRename {
    pub original: String,
    pub saved_as: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TaskPatchFile {
    pub task_id: String,
    pub title: String,
    /// Relative name in the export. Never the patch itself.
    pub patch: Option<String>,
    #[serde(default)]
    pub bundle: Option<String>,
    #[serde(default)]
    pub project: String,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum BackupPhase {
    #[default]
    Idle,
    Planning,
    WaitingForRuns,
    Copying,
    Checking,
    Restoring,
    RestartNeeded,
    Done,
    Cancelled,
    Failed,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum BackupKind {
    #[default]
    None,
    // Counts what a save would have, or reads a file. It writes nothing.
    Look,
    Save,
    Restore,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct BackupStatus {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub kind: BackupKind,
    pub phase: BackupPhase,
    #[ts(type = "number")]
    pub bytes: u64,
    #[ts(type = "number")]
    pub total_bytes: u64,
    pub message: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub report: Option<Box<RestoreCheck>>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct RestoreCheck {
    #[serde(default)]
    pub companies: Vec<String>,
    #[serde(default)]
    pub computer: String,
    #[serde(default)]
    pub date: String,
    #[serde(default)]
    pub folders_outside: Vec<OutsideFolder>,
    #[serde(default)]
    pub linked_skills: Vec<String>,
    #[serde(default)]
    pub replaces: Vec<BackupPart>,
    pub server_id: String,
    #[ts(type = "number")]
    pub epoch: u32,
    pub version: String,
    pub system: String,
    #[ts(type = "number")]
    pub bytes: u64,
    pub excluded: Vec<String>,
    pub renamed: Vec<BackupRename>,
    pub uncommitted: Vec<TaskPatchFile>,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize, TS)]
#[serde(default)]
#[ts(export)]
pub struct RestoreChecklist {
    pub previous: Vec<BackupPart>,
    pub problem: Option<String>,
    pub programs: Vec<String>,
    pub addresses: Vec<String>,
    pub environment_names: Vec<String>,
    pub waiting_tasks: u32,
    pub routines: Vec<String>,
    pub chat_bridges: Vec<String>,
    pub linked_skills: Vec<String>,
    pub computer: String,
    pub held: bool,
    pub server_id: String,
    #[ts(type = "number")]
    pub epoch: u32,
    pub ai_tools: Vec<String>,
    pub project_folders: Vec<OutsideFolder>,
    pub apps: Vec<String>,
    pub triggers: Vec<String>,
    pub whatsapp: bool,
    pub whisper: bool,
    pub browser: bool,
    pub renamed: Vec<BackupRename>,
    pub uncommitted: Vec<TaskPatchFile>,
}
