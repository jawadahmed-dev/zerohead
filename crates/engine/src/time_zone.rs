//! The owner's clock. A desktop report survives Quit and stays current even under a choice.

use jiff::{Timestamp, tz::TimeZone};
use std::fmt::Write;
use zerohead_store::{Store, StoreError};

use crate::{Engine, EngineError, Result, lock};

pub const CHOSEN: &str = "time_zone";
pub const DESKTOP: &str = "desktop_time_zone";

#[derive(Clone, Default, PartialEq, Eq)]
pub struct TimeZones {
    pub chosen: Option<TimeZone>,
    pub desktop: Option<TimeZone>,
}

pub fn named(name: &str) -> Result<TimeZone> {
    let zone = crate::zone_of(name)?;
    if zone.iana_name().is_none() || name.eq_ignore_ascii_case("Factory") {
        return Err(EngineError::Invalid(
            "Choose a time zone such as Europe/London.".into(),
        ));
    }
    Ok(zone)
}

pub fn name(zone: &TimeZone) -> &str {
    zone.iana_name().unwrap_or("UTC")
}

fn system() -> TimeZone {
    TimeZone::system()
        .iana_name()
        .and_then(|s| named(s).ok())
        .unwrap_or(TimeZone::UTC)
}

impl TimeZones {
    pub fn load(store: &Store) -> std::result::Result<Self, StoreError> {
        let read = |key| {
            store
                .get_setting(key)
                .map(|saved| saved.and_then(|s| named(&s).ok()))
        };
        Ok(Self {
            chosen: read(CHOSEN)?,
            desktop: read(DESKTOP)?,
        })
    }

    pub fn automatic(&self) -> TimeZone {
        self.desktop.clone().unwrap_or_else(system)
    }
}

impl Engine {
    pub fn time_zones(&self) -> TimeZones {
        lock(&self.inner.time_zones).clone()
    }

    pub fn set_time_zones(&self, zones: TimeZones) {
        *lock(&self.inner.time_zones) = zones;
    }

    pub fn time_zone(&self) -> TimeZone {
        let zones = self.time_zones();
        zones.chosen.clone().unwrap_or_else(|| zones.automatic())
    }
}

/// One snapshot for the whole prompt, including any shorter versions for a tool.
#[derive(Clone, Copy)]
pub(crate) struct Clock<'a> {
    pub zone: &'a TimeZone,
    pub now: i64,
}

impl Clock<'_> {
    pub fn when(self, ms: i64) -> String {
        words(self.zone, ms, "%F %H:%M")
    }

    pub fn tell(self, prompt: &mut String) {
        let Ok(at) = Timestamp::from_millisecond(self.now) else {
            return;
        };
        let at = at.to_zoned_datetime(self.zone.clone());
        let _ = writeln!(
            prompt,
            "\n## The owner's time\n\nIt is {} in {} (UTC{}).\n\
            Use this time zone for times you say or write. It gives a sense of where the owner is \
            based for working days, seasons and what is nearby. Ask for the exact location when it matters.",
            at.strftime("%A, %F %H:%M"),
            name(self.zone),
            at.strftime("%:z")
        );
    }
}

fn words(zone: &TimeZone, ms: i64, pattern: &str) -> String {
    let Ok(at) = Timestamp::from_millisecond(ms) else {
        return "unknown time".into();
    };
    format!(
        "{} {}",
        at.to_zoned_datetime(zone.clone()).strftime(pattern),
        name(zone)
    )
}

/// When the day of `ms` began there.
pub fn day_began(zone: &TimeZone, ms: i64) -> i64 {
    Timestamp::from_millisecond(ms)
        .and_then(|at| at.to_zoned_datetime(zone.clone()).start_of_day())
        .map_or(ms, |day| day.timestamp().as_millisecond())
}

pub fn time_in_words(zone: &TimeZone, ms: i64) -> String {
    words(zone, ms, "%F %T")
}

pub(crate) fn program_zone(zone: &TimeZone, saved: &serde_json::Value) -> Option<String> {
    program_zone_for(zone, saved, &system())
}

fn program_zone_for(
    zone: &TimeZone,
    saved: &serde_json::Value,
    system: &TimeZone,
) -> Option<String> {
    (cfg!(any(target_os = "linux", target_os = "macos"))
        && saved.pointer("/env/TZ").is_none()
        && zone != system)
        .then(|| name(zone).to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn the_desktop_and_a_programs_own_environment_can_differ_from_the_host() {
        let zone = named("Asia/Kuala_Lumpur").unwrap();
        let host = TimeZone::UTC;
        assert_eq!(
            program_zone_for(&zone, &json!({}), &host).as_deref(),
            cfg!(any(target_os = "linux", target_os = "macos")).then_some("Asia/Kuala_Lumpur")
        );
        assert_eq!(
            program_zone_for(&zone, &json!({"env":{"TZ":"Europe/Paris"}}), &host),
            None
        );
        assert_eq!(program_zone_for(&host, &json!({}), &host), None);
    }

    #[test]
    fn a_day_begins_at_the_owners_midnight() {
        let at = |s: &str| s.parse::<Timestamp>().unwrap().as_millisecond();
        let zone = named("America/New_York").unwrap();
        assert_eq!(
            day_began(&zone, at("2026-07-01T03:45:00Z")),
            at("2026-06-30T04:00:00Z")
        );
    }

    #[test]
    fn each_message_uses_the_offset_at_its_own_date() {
        let zone = named("America/New_York").unwrap();
        let at = |s: &str| s.parse::<Timestamp>().unwrap().as_millisecond();
        let clock = Clock {
            zone: &zone,
            now: at("2026-07-01T03:45:00Z"),
        };
        let mut prompt = String::new();
        clock.tell(&mut prompt);
        assert!(prompt.contains("Tuesday, 2026-06-30 23:45 in America/New_York (UTC-04:00)"));
        let winter = at("2026-01-01T03:45:12Z");
        assert_eq!(clock.when(winter), "2025-12-31 22:45 America/New_York");
        assert_eq!(
            time_in_words(&zone, winter),
            "2025-12-31 22:45:12 America/New_York"
        );
    }
}
