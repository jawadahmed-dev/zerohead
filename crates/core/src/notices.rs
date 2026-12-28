//! Notices over `/ws` for the desktop app (`plan/55` §13, API level 84): what Web Push sends, for
//! a program on this computer that has no push.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::ids::CompanyId;

/// `notices.status` and `notices.update` (API level 85), for the device that asks.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct NoticesStatus {
    /// Whether this device gets the alerts. The live status comes either way.
    pub alerts: bool,
    /// Whether a program of this device listens now, so that an alert would be shown.
    pub listening: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct NoticesUpdateParams {
    pub alerts: bool,
}

/// What a company is doing, as its live status says it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum LiveState {
    /// Nothing runs and nothing waits. The texts are empty, and what was shown goes away.
    Quiet,
    Working,
    Needs,
    /// Everything is held: the budget is spent, or spend could not be recorded.
    Stopped,
}

/// The data of `notice.posted`, sent only to a connection that asked with `notices.listen`.
/// `navigate` is a path in the app.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(tag = "kind", rename_all = "snake_case")]
#[ts(export)]
pub enum NoticePosted {
    /// The same alert, in the same words, that every push subscription gets.
    Alert {
        title: String,
        body: String,
        navigate: String,
    },
    /// The live status of one company: once for each at the start, then when it changes.
    Live {
        company_id: CompanyId,
        state: LiveState,
        title: String,
        body: String,
        navigate: String,
    },
}
