//! The account a zerohead server belongs to (`plan/61`), as the app beside it sees it, and what
//! keeps every agent of the server from starting.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

/// `closed` and `removed` only after an entry that verifies says so.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum AccountState {
    /// No list. The server may still have a link from before, whose account is shown then.
    None,
    Attached,
    /// Two entries claim the same place in the list. Until a person at the computer chooses one
    /// (`account.choose_branch`), only devices that are in both versions come in from afar.
    Branch,
    /// A trusted device took this computer out of the account.
    Removed,
    /// The service has another list for the account. This server goes on with its own until a
    /// person at the computer accepts the new one (`account.trust_new_list`).
    NewList,
    /// The account was deleted.
    Closed,
}

/// The account, and the list of it when there was one, that the data here was used with last.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountBelongsTo {
    pub account_id: String,
    pub list_id: Option<String>,
    /// The newest entry of it that was seen here.
    pub head: Option<String>,
}

/// One version of the list, for the person who has to choose.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountBranch {
    pub head: String,
    pub count: u32,
    pub devices: Vec<AccountBranchDevice>,
    /// The names of its computers. Whoever signed them chose them, so show them as plain text.
    pub computers: Vec<String>,
    /// In this version the account was deleted.
    pub account_closed: bool,
    /// In this version this computer was taken out of the account.
    pub computer_removed: bool,
    /// In this version another computer runs this data.
    pub runs_elsewhere: bool,
    /// Choosing this version ends what the agents here do.
    pub stops_agents: bool,
}

/// A device from before the account had a list. It goes on working here with every right.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountOldDevice {
    /// For `connect.refuse`, which turns it away for good.
    pub connect_device_id: String,
    pub name: String,
}

/// The file with this computer's sign-in and what is known of the account do not belong together.
/// Nobody comes in through it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum AccountLinkProblem {
    /// This computer is signed out, and the file is still there. Signing out again deletes it, or
    /// says that it cannot.
    LeftOver,
    /// This computer is in the account, but its own sign-in is gone. Signing in again helps.
    Missing,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountBranchDevice {
    pub key_id: String,
    pub name: String,
    pub platform: String,
    pub may_approve: bool,
}

/// Answer of `account.status` and of every method that changes the account. Hashes are hex, keys
/// base64url.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountStatus {
    pub state: AccountState,
    pub service: Option<String>,
    pub account_id: Option<String>,
    pub email: Option<String>,
    pub list_id: Option<String>,
    /// The newest entry this server has.
    pub head: Option<String>,
    pub computer_id: Option<String>,
    pub server_id: String,
    pub host_key: Option<String>,
    pub name: String,
    pub platform: String,
    pub epoch: u32,
    /// The list says that another computer runs this data now.
    pub runs_elsewhere: bool,
    /// Agents start nothing. `agents.hold_status` says why.
    pub agents_held: bool,
    /// The list the service has instead, while `state` is `new_list`.
    pub new_list_id: Option<String>,
    /// Attaching to another account or list needs `account.trust_new_list` first.
    pub belongs_to: Option<AccountBelongsTo>,
    /// Both versions while `state` is `branch`, the one this server goes by first. Else empty.
    pub branches: Vec<AccountBranch>,
    pub devices_from_before: Vec<AccountOldDevice>,
    /// The commands on this computer are a trusted device themselves, from the time when they
    /// began the account's list. Every program of this user can use their key. It gives itself up
    /// once another device may approve.
    pub commands_may_approve: bool,
    pub link_problem: Option<AccountLinkProblem>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct AccountHostOfferParams {
    pub service: String,
    /// The key ID of the app that asks, in hex. When this server is in the list already, it tells
    /// the service that this app is on this computer, which is good for ten minutes. Without it
    /// the service refuses that the app joins the computer.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub app: Option<String>,
    /// The person at this computer said that another account may use what is here. The answer is
    /// then an offer for that account, also while this server is still in the one before, which
    /// goes on until `account.attach`. Not together with `app`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub anew: Option<bool>,
}

/// What this server offered to the service is over, for good: the next offer has a new key, and no
/// list that has the old one is taken. After a number that did not match, and whenever a list has
/// the offered key although nobody at this computer said that the numbers match.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct AccountWithdrawOfferParams {
    pub service: String,
    /// As it was in `account.host_offer`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub anew: Option<bool>,
}

/// What a trusted device signs for this server.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountHostOffer {
    pub server_id: String,
    /// Only when this server is in the list already. An app that comes later signs this same
    /// record with itself as the `app`, and both count as one device.
    pub computer_id: Option<String>,
    /// The 65-byte public key, base64url.
    pub host_key: String,
    pub epoch: u32,
    pub name: String,
    pub platform: String,
}

#[derive(Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountAttachParams {
    pub service: String,
    pub account_id: String,
    pub email: String,
    pub computer_id: String,
    /// The computer's `zhc_…`. Kept in the server's private file and never sent back.
    pub credential: String,
    /// The whole list from its start, base64url.
    pub entries: Vec<String>,
}

impl std::fmt::Debug for AccountAttachParams {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("AccountAttachParams")
            .field("service", &self.service)
            .field("account_id", &self.account_id)
            .field("computer_id", &self.computer_id)
            .field("entries", &self.entries.len())
            .finish_non_exhaustive()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountDetachParams {
    pub stop_agents: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountTrustNewListParams {
    pub account_id: String,
    pub list_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountChooseBranchParams {
    /// The head of one of the two, as `account.status` has it.
    pub head: String,
}

#[derive(Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AccountLinkCredential {
    pub service: String,
    pub account_id: String,
    pub computer_id: String,
    pub credential: String,
}

impl std::fmt::Debug for AccountLinkCredential {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("AccountLinkCredential")
            .field("computer_id", &self.computer_id)
            .finish_non_exhaustive()
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct TrustEntriesParams {
    /// The number of the newest entry the caller has. Left out for all.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub after: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TrustEntriesResult {
    /// At most 200, base64url.
    pub entries: Vec<String>,
    pub more: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TrustFollowParams {
    /// In order, base64url. They may begin before the newest one here.
    pub entries: Vec<String>,
}

/// The list here afterwards. While there are two versions the answer is a conflict whose message
/// is `branch`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct TrustFollowResult {
    pub head: String,
    pub count: u32,
}

/// Why no agent of this server starts.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum HoldReason {
    SignedOut,
    Removed,
    Closed,
    /// Another computer runs this data now.
    Elsewhere,
    /// Set up from a saved file, and nobody started the agents here yet.
    Restored,
    /// A file with everything is being written.
    Export,
}

impl HoldReason {
    /// Whether it also ends the runs that are going. An export waits for them instead, and data
    /// from a saved file has none.
    pub fn stops_runs(self) -> bool {
        match self {
            Self::SignedOut | Self::Removed | Self::Closed | Self::Elsewhere => true,
            Self::Restored | Self::Export => false,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AgentsHold {
    pub reason: HoldReason,
    pub since: i64,
    pub detail: Option<String>,
}

/// Answer of `agents.hold_status` and `agents.release_hold`. Agents start when it is empty.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AgentsHoldStatus {
    pub holds: Vec<AgentsHold>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct AgentsReleaseHoldParams {
    pub reason: HoldReason,
}
