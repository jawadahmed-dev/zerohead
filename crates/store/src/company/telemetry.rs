//! What a message of usage statistics counts in one company (`plan/54`).

use zerohead_core::TelemetryFeature;

use super::CompanyDb;
use crate::{Result, TelemetryCounts};

impl CompanyDb {
    /// Adds this company to a message of usage statistics.
    pub(crate) fn add_telemetry(&self, since: i64, counts: &mut TelemetryCounts) -> Result<()> {
        let conn = self.conn();
        conn.query_row(
            "SELECT (SELECT count(*) FROM agents WHERE archived_at IS NULL AND deleted_at IS NULL),
                    (SELECT count(*) FROM tasks
                      WHERE created_by = 'user' AND kind = 'work' AND created_at > ?1)
                  + (SELECT count(*) FROM task_comments WHERE author = 'user' AND created_at > ?1),
                    (SELECT count(*) FROM runs WHERE finished_at > ?1),
                    (SELECT count(*) FROM runs
                      WHERE finished_at > ?1 AND status IN ('failed', 'timed_out'))",
            [since],
            |row| {
                counts.agents += row.get::<_, u32>(0)?;
                counts.asked += row.get::<_, u32>(1)?;
                counts.runs += row.get::<_, u32>(2)?;
                counts.runs_failed += row.get::<_, u32>(3)?;
                Ok(())
            },
        )?;
        let mut statement = conn.prepare(
            "SELECT DISTINCT coalesce(r.effective_adapter, a.adapter)
             FROM runs r JOIN agents a ON a.id = r.agent_id WHERE r.finished_at > ?1",
        )?;
        for kind in statement.query_map([since], |row| row.get::<_, String>(0))? {
            if let Ok(kind) = serde_json::from_value(serde_json::Value::String(kind?))
                && !counts.tools.contains(&kind)
            {
                counts.tools.push(kind);
            }
        }
        use TelemetryFeature as F;
        for (feature, exists) in [
            (
                F::Browser,
                "agents WHERE browser_enabled = 1 AND archived_at IS NULL AND deleted_at IS NULL",
            ),
            (F::Budgets, "budgets"),
            (F::Connectors, "connectors WHERE enabled = 1"),
            (F::Projects, "projects"),
            (F::Routines, "routines WHERE paused = 0"),
            (F::Teams, "teams"),
            (F::Trackers, "tracker_integrations"),
            (F::Triggers, "triggers WHERE paused = 0"),
        ] {
            if !counts.features.contains(&feature)
                && conn.query_row(
                    &format!("SELECT EXISTS (SELECT 1 FROM {exists})"),
                    [],
                    |row| row.get(0),
                )?
            {
                counts.features.push(feature);
            }
        }
        Ok(())
    }
}
