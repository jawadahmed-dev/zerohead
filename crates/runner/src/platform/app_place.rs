//! Whether the desktop app that set up the service is still on this computer (`plan/61` §13,
//! `plan/61-build-plan.md` §2, "Where the app is").
//!
//! The app writes its path to `<data dir>/app.json` at each start. [`look`] looks there. It says
//! [`Seen::Gone`] only when the system says so without a doubt, and [`Seen::Unsure`] for the rest:
//!
//! * `app.json` missing, unreadable, or of a form this version does not know;
//! * a path that cannot be looked at (no permission, an error of the disk or of a network folder,
//!   a link that leads nowhere), or a folder that cannot be listed;
//! * a disk that is not there. A look that finds the app keeps the disk it is on in
//!   [`SEEN_FILE`]: where it is mounted and its number. A folder on another disk than that, such as
//!   the empty folder a USB disk is mounted on, says nothing about the app;
//! * an app that no look of this server has found yet, because its disk is not known.
//!
//! On a Mac an app that was moved is followed by a bookmark ([`macos`]), and the Bin counts as
//! gone. On Linux nothing follows a file, so a moved AppImage is gone until the app is started
//! from its new place and writes that. Windows has an uninstaller, so there every look is unsure.

use std::path::Path;

/// What the app writes at each start.
pub const APP_FILE: &str = "app.json";
/// Where the server found the app last: for this user alone, and only about this computer.
pub const SEEN_FILE: &str = "app-seen.json";

/// What one look says about the app.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Seen {
    There,
    Gone,
    Unsure,
}

/// Looks for the app that `<data>/app.json` names.
pub fn look(data: &Path) -> Seen {
    #[cfg(unix)]
    return unix::look(data);
    #[cfg(not(unix))]
    {
        let _ = data;
        Seen::Unsure
    }
}

/// Takes away both files, once there is no app here any more. Windows has neither.
pub fn forget(data: &Path) {
    #[cfg(unix)]
    unix::forget(data);
    #[cfg(not(unix))]
    let _ = data;
}

#[cfg(target_os = "macos")]
mod macos;
#[cfg(unix)]
mod unix;
