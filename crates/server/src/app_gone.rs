//! A service that notices that its app is gone (`plan/61` §5, "Removing zerohead", and §13).
//!
//! Where the desktop app set up the service, dragging the app to the Bin or removing its package
//! would leave zerohead and its agents running where nobody sees them. So the server looks once a
//! minute whether the app is still where it said it is. When it is gone no new run starts, and
//! after ten minutes without it the service removes itself. The data always stays.
//!
//! Every doubt means that nothing happens: [`Seen::Unsure`] ends a wait that had begun. What each
//! look can tell is in `zerohead_runner::platform::app_place`, what the time can tell is here.

use std::collections::HashMap;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use tokio::sync::oneshot::{self, error::TryRecvError};
use zerohead_core::now_ms;
use zerohead_engine::UpdateHold;
use zerohead_runner::platform::app_place::Seen;

use crate::AppState;
use crate::update::Unit;

/// How long each thing takes. Tests make it short.
#[derive(Debug, Clone, Copy)]
pub struct Timing {
    /// How often the server looks.
    pub look: Duration,
    /// How long the app has to be gone, in looks that all came on time.
    pub wait: Duration,
    /// How long runs that were told to stop may take, and then the helper to stop this server.
    pub stopping: Duration,
}

impl Default for Timing {
    fn default() -> Self {
        Self {
            look: Duration::from_secs(60),
            wait: Duration::from_secs(10 * 60),
            stopping: Duration::from_secs(5 * 60),
        }
    }
}

/// How late a look may be, and how far the two clocks may be apart, before it counts for nothing.
const SLACK: Duration = Duration::from_secs(45);

/// The time of a look, by both clocks. The steady one stands still while the computer sleeps (on
/// macOS and Linux) and is never set. The other one is the time of day.
#[derive(Debug, Clone, Copy)]
struct Clock {
    steady: Duration,
    wall_ms: i64,
}

/// What to do after a look.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Step {
    /// The app is there, or nobody can tell: work goes on as if nothing had happened.
    GoOn,
    /// The app is gone, and not long enough: no new run starts.
    Hold,
    /// Gone for the whole time.
    Remove,
}

/// What the looks before this one said.
#[derive(Debug, Default)]
struct Watch {
    timing: Timing,
    last: Option<Clock>,
    /// The first look of an unbroken row of looks that all came on time and all said gone.
    gone_since: Option<Duration>,
}

impl Watch {
    fn after(&mut self, seen: Seen, now: Clock) -> Step {
        let on_time = self
            .last
            .is_none_or(|last| came_on_time(last, now, self.timing.look));
        self.last = Some(now);
        // A computer that just woke up may not have its disks yet, and a clock that jumped says
        // nothing about how long the app has been away. Such a look ends the wait, and the next
        // one begins a new one.
        if seen != Seen::Gone || !on_time {
            self.gone_since = None;
            return Step::GoOn;
        }
        let since = *self.gone_since.get_or_insert(now.steady);
        if now.steady.saturating_sub(since) >= self.timing.wait {
            Step::Remove
        } else {
            Step::Hold
        }
    }
}

/// Whether the computer was awake, and its clock left alone, from one look to the next.
fn came_on_time(last: Clock, now: Clock, look: Duration) -> bool {
    let Some(steady) = now.steady.checked_sub(last.steady) else {
        return false;
    };
    let wall = i128::from(now.wall_ms) - i128::from(last.wall_ms);
    let apart = (wall - steady.as_millis() as i128).unsigned_abs();
    steady <= look + SLACK && apart <= SLACK.as_millis()
}

/// The sessions that signed in with the token of `access.json`, which only programs of this user on
/// this computer can read. The app keeps one for as long as it runs, also with its window closed.
/// So while there is one the app is not gone, wherever its file is now.
#[derive(Clone, Default)]
pub(crate) struct OpenApps(Arc<Mutex<Sessions>>);

#[derive(Default)]
struct Sessions {
    next: u64,
    since: HashMap<u64, Instant>,
}

/// One of them, until it is dropped.
pub(crate) struct OpenApp {
    apps: OpenApps,
    id: u64,
}

impl OpenApps {
    pub(crate) fn enter(&self) -> OpenApp {
        let mut sessions = self.lock();
        let id = sessions.next;
        sessions.next += 1;
        sessions.since.insert(id, Instant::now());
        drop(sessions);
        OpenApp {
            apps: self.clone(),
            id,
        }
    }

    /// Whether one is open that has been for `long`. A command such as `zerohead tasks` is such a
    /// session for a second. One that a script runs again and again must not keep a service that
    /// nobody uses.
    fn open_for(&self, long: Duration) -> bool {
        self.lock().since.values().any(|at| at.elapsed() >= long)
    }

    fn lock(&self) -> MutexGuard<'_, Sessions> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

impl Drop for OpenApp {
    fn drop(&mut self) {
        self.apps.lock().since.remove(&self.id);
    }
}

/// Looks once a minute, for as long as the server runs. Does nothing unless this process is the
/// main one of a service that the app made.
pub(crate) async fn watch(state: AppState) {
    let Some(unit) = state.updates.unit_of_app() else {
        return;
    };
    let timing = unit.app_timing();
    let started = Instant::now();
    let mut watch = Watch {
        timing,
        ..Watch::default()
    };
    let mut looks = Looks {
        late: None,
        patience: SLACK / 2,
    };
    let mut hold: Option<UpdateHold> = None;
    // A removal that failed is not tried over and over: each try would stop runs again.
    let mut given_up = false;
    loop {
        tokio::select! {
            () = tokio::time::sleep(timing.look) => {}
            () = state.shutdown.cancelled() => {
                // Nothing starts any more, also not while the engine shuts down.
                std::mem::forget(hold);
                return;
            }
        }
        let seen = looks.ask(look(&state, &unit, timing)).await;
        given_up &= seen != Seen::There;
        // After the look, which may have waited for a disk.
        let now = Clock {
            steady: started.elapsed(),
            wall_ms: now_ms(),
        };
        match watch.after(seen, now) {
            Step::Hold if hold.is_none() && !given_up => {
                tracing::warn!("the app is gone, so no new run starts for now");
                hold = Some(state.engine.hold_for_update().await);
            }
            Step::Remove if !given_up => {
                let held = match hold.take() {
                    Some(held) => held,
                    None => state.engine.hold_for_update().await,
                };
                match remove(&state, &unit, timing, held, &mut looks).await {
                    Ending::Stopped => return,
                    Ending::NotNow => {}
                    Ending::Failed => given_up = true,
                }
                watch.gone_since = None;
            }
            Step::GoOn if hold.take().is_some() => {
                tracing::info!("the app may be here after all, so work goes on");
            }
            Step::GoOn | Step::Hold | Step::Remove => {}
        }
    }
}

/// An update or a saved copy that is under way comes first, whatever became of the app: the look
/// is then a doubt.
fn look(
    state: &AppState,
    unit: &Arc<dyn Unit>,
    timing: Timing,
) -> impl FnOnce() -> Seen + Send + use<> {
    let (store, updates) = (state.store.clone(), state.updates.clone());
    let app = look_for_app(state, unit, timing);
    move || {
        let going = updates.busy_itself()
            || zerohead_backup::pending(store.root())
            || !store
                .update_state()
                .is_ok_and(|state| !state.phase.is_in_progress());
        if going { Seen::Unsure } else { app() }
    }
}

/// An app that is open is here. Its file may have been moved meanwhile, as people do with an
/// AppImage in Downloads.
fn look_for_app(
    state: &AppState,
    unit: &Arc<dyn Unit>,
    timing: Timing,
) -> impl FnOnce() -> Seen + Send + use<> {
    let (unit, open) = (unit.clone(), state.open_apps.clone());
    let home = state.store.root().to_owned();
    move || {
        // Half a look: longer than any command that does not wait for a person, and short enough
        // for an app that came back after this server was started again.
        if open.open_for(timing.look / 2) {
            Seen::Unsure
        } else {
            unit.see_app(&home)
        }
    }
}

/// Looks on a thread of their own, because the folder may be on a network that does not answer.
/// Such a look is a doubt, and no other begins before it ends. The server can stop meanwhile.
struct Looks {
    late: Option<oneshot::Receiver<Seen>>,
    patience: Duration,
}

impl Looks {
    async fn ask(&mut self, look: impl FnOnce() -> Seen + Send + 'static) -> Seen {
        if let Some(late) = &mut self.late {
            // Its answer is about a time that is over.
            if !matches!(late.try_recv(), Err(TryRecvError::Empty)) {
                self.late = None;
            }
            return Seen::Unsure;
        }
        let (tell, mut told) = oneshot::channel();
        std::thread::spawn(move || {
            let _ = tell.send(look());
        });
        match tokio::time::timeout(self.patience, &mut told).await {
            Ok(seen) => seen.unwrap_or(Seen::Unsure),
            Err(_) => {
                self.late = Some(told);
                Seen::Unsure
            }
        }
    }
}

enum Ending {
    /// The helper stopped this server.
    Stopped,
    /// Something came in between. The app is looked for as before.
    NotNow,
    Failed,
}

/// Stops the runs and has the helper remove the service.
async fn remove(
    state: &AppState,
    unit: &Arc<dyn Unit>,
    timing: Timing,
    hold: UpdateHold,
    looks: &mut Looks,
) -> Ending {
    // From here on no update and no copy begins.
    let Ok(reserved) = state.updates.reserve_copy() else {
        return Ending::NotNow;
    };
    tracing::warn!("the app has been gone for a while, so zerohead removes its service");
    state.engine.stop_runs().await;
    state.backup.stop_operators.send_replace(());
    let until = tokio::time::Instant::now() + timing.stopping;
    while hold.runs_going() > 0 && tokio::time::Instant::now() < until {
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    // Runs may have taken minutes to end.
    if looks.ask(look_for_app(state, unit, timing)).await != Seen::Gone {
        return Ending::NotNow;
    }
    let started = with_unit(unit, {
        let home = state.store.root().to_owned();
        move |unit| unit.start_remover(&home)
    });
    if let Err(error) = started.await {
        tracing::error!(%error, "could not start removing the service, so it stays");
        return Ending::Failed;
    }
    let until = tokio::time::Instant::now() + timing.stopping;
    let ending = loop {
        tokio::select! {
            () = tokio::time::sleep(timing.look) => {}
            () = state.shutdown.cancelled() => {
                std::mem::forget((hold, reserved));
                return Ending::Stopped;
            }
        }
        // The helper looks for itself as well, and changes nothing when the app is back.
        if looks.ask(look_for_app(state, unit, timing)).await != Seen::Gone {
            break Ending::NotNow;
        }
        if tokio::time::Instant::now() >= until {
            tracing::error!("the service was not removed, so it stays");
            break Ending::Failed;
        }
    };
    if let Err(error) = with_unit(unit, |unit| unit.stop_remover()).await {
        tracing::error!(%error, "could not stop the helper that removes the service");
    }
    ending
}

/// Asks the service manager on a thread that may wait.
async fn with_unit(
    unit: &Arc<dyn Unit>,
    ask: impl FnOnce(&dyn Unit) -> Result<(), String> + Send + 'static,
) -> Result<(), String> {
    let unit = unit.clone();
    tokio::task::spawn_blocking(move || ask(&*unit))
        .await
        .unwrap_or_else(|error| Err(error.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Both clocks, moved by hand, and the watch they are for.
    struct Time {
        now: Clock,
        watch: Watch,
    }

    impl Time {
        fn new() -> Self {
            let now = Clock {
                steady: Duration::from_secs(5_000),
                wall_ms: 1_800_000_000_000,
            };
            let watch = Watch::default();
            Self { now, watch }
        }

        /// The next look, a minute later.
        fn look(&mut self, seen: Seen) -> Step {
            self.pass(60, 60);
            self.watch.after(seen, self.now)
        }

        fn pass(&mut self, steady: u64, wall: i64) {
            self.now.steady += Duration::from_secs(steady);
            self.now.wall_ms += wall * 1000;
        }

        /// The app stays away: how many looks say hold before one says remove.
        fn holds_before_removal(&mut self) -> usize {
            (0..100)
                .take_while(|_| match self.look(Seen::Gone) {
                    Step::Hold => true,
                    Step::Remove => false,
                    Step::GoOn => panic!("a wait that began was given up"),
                })
                .count()
        }
    }

    #[test]
    fn an_app_that_stays_away_holds_at_once_and_is_removed_after_ten_minutes() {
        let mut time = Time::new();
        assert_eq!(time.look(Seen::There), Step::GoOn);
        // The first look that misses it, then nine more: the tenth minute is the end.
        assert_eq!(time.holds_before_removal(), 10);
    }

    #[test]
    fn an_app_that_is_back_after_nine_minutes_was_never_away() {
        let mut time = Time::new();
        for _ in 0..10 {
            assert_eq!(time.look(Seen::Gone), Step::Hold);
        }
        assert_eq!(time.look(Seen::There), Step::GoOn);
        assert_eq!(time.holds_before_removal(), 10, "the whole time again");
    }

    #[test]
    fn a_doubt_in_between_ends_the_wait_and_alone_never_begins_one() {
        let mut time = Time::new();
        for _ in 0..100 {
            assert_eq!(time.look(Seen::Unsure), Step::GoOn);
        }
        for _ in 0..9 {
            assert_eq!(time.look(Seen::Gone), Step::Hold);
        }
        assert_eq!(time.look(Seen::Unsure), Step::GoOn);
        assert_eq!(time.holds_before_removal(), 10);
    }

    #[tokio::test]
    async fn a_look_that_does_not_answer_is_a_doubt_and_the_only_one() {
        let mut looks = Looks {
            late: None,
            patience: Duration::from_secs(60),
        };
        assert_eq!(looks.ask(|| Seen::Gone).await, Seen::Gone);
        let (disk, waits) = std::sync::mpsc::channel::<()>();
        looks.patience = Duration::from_millis(1);
        let hangs = move || {
            let _ = waits.recv();
            Seen::Gone
        };
        assert_eq!(looks.ask(hangs).await, Seen::Unsure);
        assert_eq!(looks.ask(|| unreachable!()).await, Seen::Unsure);
        // The disk is back. What the old look says does not count any more.
        disk.send(()).unwrap();
        while looks.late.is_some() {
            assert_eq!(looks.ask(|| unreachable!()).await, Seen::Unsure);
            std::thread::yield_now();
        }
        looks.patience = Duration::from_secs(60);
        assert_eq!(looks.ask(|| Seen::There).await, Seen::There);
    }

    #[test]
    fn sleep_and_a_clock_that_is_set_end_the_wait() {
        // Asleep for an hour, where the steady clock stands still and where it goes on. Set
        // forwards and back, by an hour. And a look that came late for no reason we know.
        for (steady, wall) in [(0, 3600), (3600, 3600), (0, -3600), (0, 7200), (120, 120)] {
            let mut time = Time::new();
            for _ in 0..9 {
                assert_eq!(time.look(Seen::Gone), Step::Hold);
            }
            time.pass(steady, wall);
            assert_eq!(time.look(Seen::Gone), Step::GoOn, "{steady} {wall}");
            assert_eq!(time.holds_before_removal(), 10, "{steady} {wall}");
        }
        // A look that is a little late, as on a busy computer, and a clock that is put right by
        // some seconds are nothing.
        for (steady, wall) in [(30, 30), (0, 20), (0, -20)] {
            let mut time = Time::new();
            assert_eq!(time.look(Seen::Gone), Step::Hold);
            time.pass(steady, wall);
            assert_eq!(time.look(Seen::Gone), Step::Hold, "{steady} {wall}");
        }
    }
}
