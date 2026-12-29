//! Local-only, install-wide methods for moving the owner's data (plan 61 §11).

use serde::{Deserialize, Serialize};
use ts_rs::TS;

// Wire descriptions only. The server removes the password before parsing parameters.
#[derive(TS)]
#[ts(export)]
pub struct BackupStartParams {
    pub path: String,
    pub password: String,
    pub stop_runs: bool,
}

#[derive(TS)]
#[ts(export)]
pub struct RestoreParams {
    pub path: String,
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
    pub patch: String,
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

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct BackupStatus {
    pub phase: BackupPhase,
    #[ts(type = "number")]
    pub bytes: u64,
    #[ts(type = "number")]
    pub total_bytes: u64,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct RestoreCheck {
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
#[ts(export)]
pub struct RestoreChecklist {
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
