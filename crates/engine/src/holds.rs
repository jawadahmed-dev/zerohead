//! What keeps every agent from starting for longer than an update does (`plan/61` §2 of the build
//! plan): the rows of `agent_holds` in `instance.sqlite`, so that a restart does not end it. While
//! there is one the scheduler claims nothing, routines and triggers make nothing, and Run now
//! answers a conflict. A wake-up that waits stays as it is, as for a paused agent.

use zerohead_core::HoldReason;

use crate::{Engine, Result, lock};

/// What Run now says while the agents are on hold.
pub const ON_HOLD: &str = "Your agents are on hold, so nothing starts.";

impl Engine {
    /// Whether something keeps every agent from starting. When that cannot be read, nothing
    /// starts either.
    pub fn agents_held(&self) -> bool {
        if self.inner.store.restore_marked() {
            return true;
        }
        match self.inner.store.agent_holds() {
            Ok(holds) => !holds.is_empty(),
            Err(error) => {
                tracing::error!(%error, "could not read what holds the agents; no runs will start");
                true
            }
        }
    }

    /// Puts every agent on hold and, with `stop`, ends the runs that are going.
    pub async fn hold_agents(
        &self,
        reason: HoldReason,
        detail: Option<&str>,
        stop: bool,
    ) -> Result<()> {
        self.inner.store.hold_agents(reason, detail)?;
        if stop {
            self.stop_runs().await;
        }
        Ok(())
    }

    /// Ends every run that is going. Call it after the hold is stored: a pass that had read
    /// before that is over then, and the runs it claimed are among those that end.
    pub async fn stop_runs(&self) {
        let _between_passes = self.inner.tick_lock.lock().await;
        for run in lock(&self.inner.active).values() {
            run.cancel.cancel();
        }
    }

    /// Ends one reason. `false` when it was not there. Agents start again with the last one.
    pub fn release_hold(&self, reason: HoldReason) -> Result<bool> {
        let released = self.inner.store.release_hold(reason)?;
        if released {
            self.look_again();
        }
        Ok(released)
    }

    /// Runs the scheduler now instead of at its next turn.
    pub fn look_again(&self) {
        self.inner.wake_scheduler.notify_one();
    }
}
