//! Install-wide run limits (`max_runs`, `runs_per_hour`, `run_minutes`) and whether work goes on by
//! itself once when its time runs out, persisted in `instance.sqlite` and broadcast to signed-in
//! sessions when changed (API levels 60, 69 and 87).

use std::ops::RangeInclusive;
use std::sync::Mutex;
use std::time::Duration;

use tokio::sync::broadcast;
use zerohead_core::TimeZoneSource;
use zerohead_core::{
    DEFAULT_MAX_RUNS, DEFAULT_RUN_MINUTES, DEFAULT_RUNS_PER_HOUR, InstanceSettings,
    InstanceSettingsUpdateParams, MAX_MAX_RUNS, MAX_RUN_MINUTES, MAX_RUNS_PER_HOUR, MIN_MAX_RUNS,
    MIN_RUN_MINUTES, MIN_RUNS_PER_HOUR, MaxRunsSource, RpcError,
};
use zerohead_engine::{Engine, time_zone};
use zerohead_store::{Store, StoreError};

/// Setting keys in `instance.sqlite`'s `settings` table.
pub const MAX_RUNS_SETTING: &str = "max_runs";
pub const RUNS_PER_HOUR_SETTING: &str = "runs_per_hour";
pub const RUN_MINUTES_SETTING: &str = "run_minutes";
pub const CONTINUE_AFTER_TIME_LIMIT_SETTING: &str = "continue_after_time_limit";

/// An explicit startup override of a run limit, winning over `instance.sqlite` for this process.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StartupOverride<T> {
    /// Set via the CLI flag (`--max-runs`, `--runs-per-hour`, `--run-timeout-s`).
    Flag(T),
    /// Set via the environment variable (`ZEROHEAD_MAX_RUNS`, `ZEROHEAD_RUNS_PER_HOUR`,
    /// `ZEROHEAD_RUN_TIMEOUT_S`).
    Env(T),
}

pub type MaxRunsOverride = StartupOverride<usize>;
pub type RunsPerHourOverride = StartupOverride<u32>;
/// In seconds, as the flag and the variable give it.
pub type RunTimeoutOverride = StartupOverride<u64>;

impl<T> StartupOverride<T> {
    fn into_parts(self) -> (T, MaxRunsSource) {
        match self {
            Self::Flag(value) => (value, MaxRunsSource::Flag),
            Self::Env(value) => (value, MaxRunsSource::Env),
        }
    }
}

/// Resolves the startup `max_runs` value and its source using:
/// 1. Explicit `--max-runs` / `ZEROHEAD_MAX_RUNS` override.
/// 2. Saved `instance.sqlite` setting `max_runs` (must parse as `1..=64`; invalid values warn and
///    fall back to the default).
/// 3. `default_max_runs` (from `EngineConfig.max_runs`, defaulting to `2`).
pub(crate) fn resolve_startup_max_runs(
    store: &Store,
    override_value: Option<MaxRunsOverride>,
    default_max_runs: usize,
) -> Result<(usize, MaxRunsSource), StoreError> {
    if let Some(over) = override_value {
        return Ok(over.into_parts());
    }
    Ok(
        match saved_limit(store, MAX_RUNS_SETTING, MIN_MAX_RUNS..=MAX_MAX_RUNS)? {
            Some(value) => (value as usize, MaxRunsSource::Setting),
            None => (default_max_runs, MaxRunsSource::Default),
        },
    )
}

/// The same for `runs_per_hour` (saved as `1..=240`). An override may be `0`, which starts no runs.
pub(crate) fn resolve_startup_runs_per_hour(
    store: &Store,
    override_value: Option<RunsPerHourOverride>,
    default_runs_per_hour: u32,
) -> Result<(u32, MaxRunsSource), StoreError> {
    if let Some(over) = override_value {
        return Ok(over.into_parts());
    }
    let range = MIN_RUNS_PER_HOUR..=MAX_RUNS_PER_HOUR;
    Ok(match saved_limit(store, RUNS_PER_HOUR_SETTING, range)? {
        Some(value) => (value, MaxRunsSource::Setting),
        None => (default_runs_per_hour, MaxRunsSource::Default),
    })
}

/// The same for the time limit of a run (saved as `5..=240` minutes). An override is in seconds and
/// can be any time from one second on.
pub(crate) fn resolve_startup_run_timeout(
    store: &Store,
    override_value: Option<RunTimeoutOverride>,
    default_run_timeout: Duration,
) -> Result<(Duration, MaxRunsSource), StoreError> {
    if let Some(over) = override_value {
        let (seconds, source) = over.into_parts();
        return Ok((Duration::from_secs(seconds.max(1)), source));
    }
    let range = MIN_RUN_MINUTES..=MAX_RUN_MINUTES;
    Ok(match saved_limit(store, RUN_MINUTES_SETTING, range)? {
        Some(minutes) => (minutes_long(minutes), MaxRunsSource::Setting),
        None => (default_run_timeout, MaxRunsSource::Default),
    })
}

/// Whether work goes on by itself once when its time runs out. A saved value that cannot be read
/// starts nothing by itself.
pub(crate) fn resolve_startup_continue(store: &Store, default: bool) -> Result<bool, StoreError> {
    Ok(
        match store.get_setting(CONTINUE_AFTER_TIME_LIMIT_SETTING)? {
            Some(saved) => saved.trim() == "true",
            None => default,
        },
    )
}

fn minutes_long(minutes: u32) -> Duration {
    Duration::from_secs(u64::from(minutes) * 60)
}

/// A saved limit within `range`; anything else is said in the log and ignored.
fn saved_limit(
    store: &Store,
    key: &str,
    range: RangeInclusive<u32>,
) -> Result<Option<u32>, StoreError> {
    let Some(raw) = store.get_setting(key)? else {
        return Ok(None);
    };
    match raw.trim().parse::<u32>() {
        Ok(value) if range.contains(&value) => Ok(Some(value)),
        _ => {
            tracing::warn!(
                key,
                value = %raw,
                "ignoring invalid saved run limit; expected integer in {range:?}"
            );
            Ok(None)
        }
    }
}

#[derive(Clone, Copy)]
struct Sources {
    max_runs: MaxRunsSource,
    runs_per_hour: MaxRunsSource,
    run_minutes: MaxRunsSource,
}

/// Serializes writes to the run limits and broadcasts [`InstanceSettings`] snapshots.
pub(crate) struct InstanceSettingsRuntime {
    sources: Mutex<Sources>,
    events: broadcast::Sender<InstanceSettings>,
}

impl InstanceSettingsRuntime {
    pub(crate) fn new(
        max_runs: MaxRunsSource,
        runs_per_hour: MaxRunsSource,
        run_minutes: MaxRunsSource,
    ) -> Self {
        let (events, _) = broadcast::channel(16);
        Self {
            sources: Mutex::new(Sources {
                max_runs,
                runs_per_hour,
                run_minutes,
            }),
            events,
        }
    }

    pub(crate) fn subscribe(&self) -> broadcast::Receiver<InstanceSettings> {
        self.events.subscribe()
    }

    pub(crate) fn current(&self, engine: &Engine) -> InstanceSettings {
        snapshot(engine, *self.lock())
    }

    /// Changes the limits given. Everything is checked before anything is saved.
    pub(crate) fn update(
        &self,
        store: &Store,
        engine: &Engine,
        params: &InstanceSettingsUpdateParams,
    ) -> Result<InstanceSettings, RpcError> {
        if *params == InstanceSettingsUpdateParams::default() {
            return Err(RpcError::invalid("give a setting to change"));
        }
        let mut sources = self.lock();
        let named =
            |name: &str| time_zone::named(name).map_err(|e| RpcError::invalid(e.to_string()));
        let choice = params
            .time_zone
            .as_ref()
            .map(|choice| choice.as_deref().map(named).transpose())
            .transpose()?;
        if let Some(report) = &params.desktop_time_zone {
            let zone = named(report)?;
            if *params
                != (InstanceSettingsUpdateParams {
                    desktop_time_zone: Some(report.clone()),
                    ..Default::default()
                })
            {
                return Err(RpcError::invalid(
                    "Report the desktop time zone on its own.",
                ));
            }
            let mut zones = engine.time_zones();
            if zones.desktop.as_ref() == Some(&zone) {
                return Ok(snapshot(engine, *sources));
            }
            save(store, time_zone::DESKTOP, time_zone::name(&zone))?;
            zones.desktop = Some(zone);
            engine.set_time_zones(zones);
        }
        if let Some(value) = params.max_runs {
            check(
                value,
                sources.max_runs,
                MIN_MAX_RUNS..=MAX_MAX_RUNS,
                "max_runs",
                ["Runs at once", "--max-runs", "ZEROHEAD_MAX_RUNS"],
            )?;
        }
        if let Some(value) = params.runs_per_hour {
            check(
                value,
                sources.runs_per_hour,
                MIN_RUNS_PER_HOUR..=MAX_RUNS_PER_HOUR,
                "runs_per_hour",
                [
                    "Runs per agent per hour",
                    "--runs-per-hour",
                    "ZEROHEAD_RUNS_PER_HOUR",
                ],
            )?;
        }
        if let Some(value) = params.run_minutes {
            check(
                value,
                sources.run_minutes,
                MIN_RUN_MINUTES..=MAX_RUN_MINUTES,
                "run_minutes",
                [
                    "Time limit of one run",
                    "--run-timeout-s",
                    "ZEROHEAD_RUN_TIMEOUT_S",
                ],
            )?;
        }
        if let Some(value) = params.max_runs {
            save(store, MAX_RUNS_SETTING, value)?;
            engine.set_max_runs(value as usize);
            sources.max_runs = MaxRunsSource::Setting;
        }
        if let Some(value) = params.runs_per_hour {
            save(store, RUNS_PER_HOUR_SETTING, value)?;
            engine.set_runs_per_hour(value);
            sources.runs_per_hour = MaxRunsSource::Setting;
        }
        if let Some(value) = params.run_minutes {
            save(store, RUN_MINUTES_SETTING, value)?;
            engine.set_run_timeout(minutes_long(value));
            sources.run_minutes = MaxRunsSource::Setting;
        }
        if let Some(on) = params.continue_after_time_limit {
            save(store, CONTINUE_AFTER_TIME_LIMIT_SETTING, on)?;
            engine.set_continue_after_time_limit(on);
        }
        if let Some(choice) = choice {
            save(
                store,
                time_zone::CHOSEN,
                choice.as_ref().map(time_zone::name).unwrap_or_default(),
            )?;
            engine.set_time_zones(time_zone::TimeZones {
                chosen: choice,
                ..engine.time_zones()
            });
        }
        let settings = snapshot(engine, *sources);
        let _ = self.events.send(settings.clone());
        Ok(settings)
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Sources> {
        self.sources
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

fn snapshot(engine: &Engine, sources: Sources) -> InstanceSettings {
    let zones = engine.time_zones();
    let automatic = zones.automatic();
    InstanceSettings {
        time_zone: time_zone::name(zones.chosen.as_ref().unwrap_or(&automatic)).to_owned(),
        time_zone_source: if zones.chosen.is_some() {
            TimeZoneSource::Chosen
        } else {
            TimeZoneSource::Automatic
        },
        automatic_time_zone: time_zone::name(&automatic).to_owned(),
        max_runs: u32::try_from(engine.max_runs()).unwrap_or(u32::MAX),
        default_max_runs: DEFAULT_MAX_RUNS,
        min_max_runs: MIN_MAX_RUNS,
        max_max_runs: MAX_MAX_RUNS,
        max_runs_source: sources.max_runs,
        runs_per_hour: engine.runs_per_hour(),
        default_runs_per_hour: DEFAULT_RUNS_PER_HOUR,
        min_runs_per_hour: MIN_RUNS_PER_HOUR,
        max_runs_per_hour: MAX_RUNS_PER_HOUR,
        runs_per_hour_source: sources.runs_per_hour,
        run_minutes: u32::try_from(engine.run_timeout().as_secs().div_ceil(60)).unwrap_or(u32::MAX),
        default_run_minutes: DEFAULT_RUN_MINUTES,
        min_run_minutes: MIN_RUN_MINUTES,
        max_run_minutes: MAX_RUN_MINUTES,
        run_minutes_source: sources.run_minutes,
        continue_after_time_limit: engine.continue_after_time_limit(),
    }
}

/// Refuses a limit this process was started with, and a value outside `range`.
fn check(
    value: u32,
    source: MaxRunsSource,
    range: RangeInclusive<u32>,
    field: &str,
    [label, flag, variable]: [&str; 3],
) -> Result<(), RpcError> {
    let by = match source {
        MaxRunsSource::Flag => Some(flag),
        MaxRunsSource::Env => Some(variable),
        MaxRunsSource::Default | MaxRunsSource::Setting => None,
    };
    if let Some(by) = by {
        return Err(RpcError::conflict(format!(
            "{label} is overridden by {by} for this process."
        )));
    }
    if !range.contains(&value) {
        return Err(RpcError::invalid(format!(
            "{field} must be between {} and {}",
            range.start(),
            range.end()
        )));
    }
    Ok(())
}

fn save(store: &Store, key: &str, value: impl ToString) -> Result<(), RpcError> {
    store.set_setting(key, &value.to_string()).map_err(|error| {
        tracing::error!(%error, key, "could not save a setting");
        RpcError::internal("internal error")
    })
}
