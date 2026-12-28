//! Usage statistics (`plan/54`): the owner's choice, the install ID, and the counts of a message.
//! The state is one JSON value in `settings`, because the command line changes it while the server
//! runs.

use rusqlite::{OptionalExtension, TransactionBehavior, params};
use serde::{Deserialize, Serialize};
use zerohead_core::{
    AdapterKind, TELEMETRY_ON_BY_DEFAULT, TelemetryFeature, TelemetryNotice, now_ms,
};

use crate::{Result, Store};

const SETTING: &str = "telemetry";

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct TelemetryState {
    /// The owner's choice. `None`: none yet.
    pub choice: Option<bool>,
    /// Only while on, and only once the notice was shown.
    pub install_id: Option<String>,
    pub notice_shown_at: Option<i64>,
    pub notice_closed: bool,
    /// When the last message arrived. The next one counts from here.
    pub sent_at: Option<i64>,
}

impl TelemetryState {
    pub fn enabled(&self) -> bool {
        self.choice.unwrap_or(TELEMETRY_ON_BY_DEFAULT)
    }

    pub fn set_enabled(&mut self, on: bool) {
        let was_on = self.enabled();
        self.choice = Some(on);
        // A choice is an answer to the notice.
        self.notice(TelemetryNotice::Closed);
        if on && !was_on {
            // What was done while it was off is never counted.
            self.notice_shown_at = Some(now_ms());
        }
        if !on {
            self.install_id = None;
            self.sent_at = None;
        }
    }

    pub fn notice(&mut self, notice: TelemetryNotice) {
        self.notice_shown_at.get_or_insert_with(now_ms);
        self.notice_closed |= notice == TelemetryNotice::Closed;
    }

    /// The next message counts what happened after this. `None`: nothing may be sent.
    pub fn since(&self) -> Option<i64> {
        self.enabled()
            .then_some(self.sent_at.or(self.notice_shown_at))
            .flatten()
    }
}

/// Counts and kinds only. No name, title or text is read.
#[derive(Debug, Default)]
pub struct TelemetryCounts {
    pub opened: bool,
    pub companies: u32,
    pub agents: u32,
    pub asked: u32,
    pub runs: u32,
    pub runs_failed: u32,
    pub tools: Vec<AdapterKind>,
    pub features: Vec<TelemetryFeature>,
}

impl Store {
    pub fn telemetry(&self) -> Result<TelemetryState> {
        Ok(parse(self.get_setting(SETTING)?))
    }

    /// Changes the state in one step, also against another process.
    pub fn change_telemetry(
        &self,
        change: impl FnOnce(&mut TelemetryState),
    ) -> Result<TelemetryState> {
        self.writable()?;
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let saved = tx
            .query_row(
                "SELECT value FROM settings WHERE key = ?1",
                [SETTING],
                |row| row.get(0),
            )
            .optional()?;
        let mut state = parse(saved);
        change(&mut state);
        let value = serde_json::to_string(&state).expect("plain data");
        tx.execute(
            "INSERT INTO settings (key, value, created_at, updated_at) VALUES (?1, ?2, ?3, ?3)
             ON CONFLICT (key) DO UPDATE SET value = ?2, updated_at = ?3",
            params![SETTING, value, now_ms()],
        )?;
        tx.commit()?;
        Ok(state)
    }

    pub fn telemetry_counts(&self, since: i64) -> Result<TelemetryCounts> {
        let (opened, bridge) = self.conn().query_row(
            "SELECT EXISTS (SELECT 1 FROM devices WHERE last_seen_at > ?1),
                    EXISTS (SELECT 1 FROM chat_bridges WHERE enabled = 1 AND paired_at IS NOT NULL)",
            [since],
            |row| Ok((row.get(0)?, row.get::<_, bool>(1)?)),
        )?;
        let mut counts = TelemetryCounts {
            opened,
            ..TelemetryCounts::default()
        };
        if bridge {
            counts.features.push(TelemetryFeature::ChatBridge);
        }
        for company in self.list_companies()? {
            counts.companies += 1;
            self.company(&company.id)?
                .add_telemetry(since, &mut counts)?;
        }
        Ok(counts)
    }
}

/// A value nobody can read is an owner who said no.
fn parse(saved: Option<String>) -> TelemetryState {
    let Some(saved) = saved else {
        return TelemetryState::default();
    };
    serde_json::from_str(&saved).unwrap_or(TelemetryState {
        choice: Some(false),
        notice_closed: true,
        ..TelemetryState::default()
    })
}
