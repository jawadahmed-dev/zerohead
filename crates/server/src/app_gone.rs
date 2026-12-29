//! A service that notices that its app is gone (`plan/61` §5, "Removing zerohead", and §13).
//!
//! Where the desktop app set up the service, dragging the app to the Bin or removing its package
//! would leave zerohead and its agents running where nobody sees them. So the server looks once a
//! minute whether the app is still where it said it is. When it is gone no new run starts, and
//! after ten minutes without it the service removes itself. The data always stays.
//!
//! Every doubt means that nothing happens: [`Seen::Unsure`] ends a wait that had begun. What each
//! look can tell is in `zerohead_runner::platform::app_place`, what the time can tell is here.

use std::time::Duration;

use zerohead_runner::platform::app_place::Seen;

/// How often the server looks.
const LOOK: Duration = Duration::from_secs(60);
/// How long the app has to be gone, in looks that all came on time.
const WAIT: Duration = Duration::from_secs(10 * 60);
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
    last: Option<Clock>,
    /// The first look of an unbroken row of looks that all came on time and all said gone.
    gone_since: Option<Duration>,
}

impl Watch {
    fn after(&mut self, seen: Seen, now: Clock) -> Step {
        let on_time = self.last.is_none_or(|last| came_on_time(last, now));
        self.last = Some(now);
        // A computer that just woke up may not have its disks yet, and a clock that jumped says
        // nothing about how long the app has been away. Such a look ends the wait, and the next
        // one begins a new one.
        if seen != Seen::Gone || !on_time {
            self.gone_since = None;
            return Step::GoOn;
        }
        let since = *self.gone_since.get_or_insert(now.steady);
        if now.steady.saturating_sub(since) >= WAIT {
            Step::Remove
        } else {
            Step::Hold
        }
    }
}

/// Whether the computer was awake, and its clock left alone, from one look to the next.
fn came_on_time(last: Clock, now: Clock) -> bool {
    let Some(steady) = now.steady.checked_sub(last.steady) else {
        return false;
    };
    let wall = i128::from(now.wall_ms) - i128::from(last.wall_ms);
    let apart = (wall - steady.as_millis() as i128).unsigned_abs();
    steady <= LOOK + SLACK && apart <= SLACK.as_millis()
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
