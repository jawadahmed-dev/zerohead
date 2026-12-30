//! Personal Assistants (`plan/31`, API level 33): chat-first ongoing conversations with
//! independent agents (`Agent.independent = true`), backed by `TaskKind::Chat`.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::ids::{AgentId, TaskId};
use crate::model::TaskStatus;

/// Summary of one chat thread in an assistant's thread list.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct ChatThreadSummary {
    pub id: TaskId,
    pub agent_id: AgentId,
    pub title: String,
    pub status: TaskStatus,
    pub last_message_at: i64,
    pub last_preview: String,
    pub has_running_run: bool,
    pub pending_approvals: u32,
    pub unseen_failed: bool,
    pub cost_e7: i64,
    pub created_at: i64,
}
