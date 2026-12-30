//! History of install-owned conversations (`plan/42`).

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::harness::EffortLevel;
use crate::ids::{CompanyId, StandaloneChatId, StandaloneChatMessageId};
use crate::model::AdapterKind;
use crate::slash::SlashInvocation;

/// Who authored a message in a standalone chat.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum StandaloneChatRole {
    User,
    Assistant,
}

/// Optional semantic kind of a standalone chat message (API level 59).
///
/// Notices are stored with `role = 'assistant'`, `status = 'complete'`, and `invocation_json`
/// populated so no `instance.sqlite` schema rebuild is required; `CommandNotice` is derived when
/// reading `role == Assistant && invocation.is_some()`. Synchronous control-plane notices persist
/// `adapter = NULL`, while model-backed `/compact` notices retain `adapter` (along with `model`
/// and `effort`) so unpriced compactions still count in `/cost`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum StandaloneChatMessageKind {
    Turn,
    CommandNotice,
}

/// Lifecycle status of a standalone chat message.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum StandaloneChatMessageStatus {
    Complete,
    Running,
    Failed,
    Cancelled,
}

/// One standalone chat record (never exposes server-internal `harness_session_id`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChat {
    pub id: StandaloneChatId,
    pub title: String,
    pub adapter: AdapterKind,
    pub model: Option<String>,
    pub effort: Option<EffortLevel>,
    pub company_id: Option<CompanyId>,
    pub archived_at: Option<i64>,
    pub created_at: i64,
    pub updated_at: i64,
    pub last_message_at: i64,
}

/// Summary of a standalone chat for list and header views.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatSummary {
    pub id: StandaloneChatId,
    pub title: String,
    pub adapter: AdapterKind,
    pub model: Option<String>,
    pub effort: Option<EffortLevel>,
    pub company_id: Option<CompanyId>,
    pub archived_at: Option<i64>,
    pub created_at: i64,
    pub updated_at: i64,
    pub last_message_at: i64,
    pub last_preview: Option<String>,
    pub is_running: bool,
    pub company_name: Option<String>,
}

/// One message in a standalone chat transcript.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatMessage {
    pub id: StandaloneChatMessageId,
    pub chat_id: StandaloneChatId,
    pub role: StandaloneChatRole,
    pub content: String,
    pub status: StandaloneChatMessageStatus,
    pub error: Option<String>,
    pub adapter: Option<AdapterKind>,
    pub model: Option<String>,
    pub effort: Option<EffortLevel>,
    pub input_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub cost_e7: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub message_kind: Option<StandaloneChatMessageKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[ts(optional)]
    pub invocation: Option<SlashInvocation>,
    pub created_at: i64,
    pub finished_at: Option<i64>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct StandaloneChatListParams {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub include_archived: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub company_id: Option<CompanyId>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub only_independent: Option<bool>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatListResult {
    pub chats: Vec<StandaloneChatSummary>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct StandaloneChatGetParams {
    pub chat_id: StandaloneChatId,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub limit: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub before_message_id: Option<StandaloneChatMessageId>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatGetResult {
    pub chat: StandaloneChatSummary,
    pub messages: Vec<StandaloneChatMessage>,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatDeleteParams {
    pub chat_id: StandaloneChatId,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StandaloneChatDeleteResult {
    pub deleted: bool,
}
