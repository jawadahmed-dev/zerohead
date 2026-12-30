//! The owner's clock. A desktop report survives Quit and stays current even under a choice.

use jiff::tz::TimeZone;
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
