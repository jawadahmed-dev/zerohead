//! What the app found on this computer, and so what it does (the table in `plan/54` §3).

use crate::program::{ServiceState, Status};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Found {
    /// zerohead answers, and it is the service's own. Older and newer ones are used as they are.
    Ready,
    /// The service runs and does not answer yet.
    Starting,
    /// Nothing is installed.
    Nothing,
    /// Installed, and not running.
    Stopped,
    /// Another zerohead answers on the port, as one inside WSL does on Windows.
    Another { version: String },
    /// This computer has nothing that runs a program in the background for one user.
    NoManager { reason: String },
}

pub fn look(status: &Status) -> Found {
    if let Some(version) = &status.answers {
        return if status.ours {
            Found::Ready
        } else {
            Found::Another {
                version: version.clone(),
            }
        };
    }
    match status.service {
        ServiceState::NoManager => Found::NoManager {
            reason: status.reason.clone().unwrap_or_default(),
        },
        ServiceState::NotInstalled => Found::Nothing,
        ServiceState::Installed if status.running => Found::Starting,
        ServiceState::Installed => Found::Stopped,
    }
}

/// Which program may be asked for a pairing code. Another version than the one that runs would
/// change the database, so the carried one is asked only when it is the same.
pub fn program_for_pairing(
    status: &Status,
    carried: &std::path::Path,
) -> Option<std::path::PathBuf> {
    if let Some(program) = &status.program {
        return Some(program.path.clone());
    }
    (status.answers.as_deref() == Some(status.version.as_str())).then(|| carried.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::program::Installed;

    fn status(service: ServiceState, running: bool, ours: bool, answers: Option<&str>) -> Status {
        Status {
            version: "0.35.0".into(),
            service,
            running,
            ours,
            answers: answers.map(str::to_owned),
            address: "http://localhost:4747".into(),
            port: 4747,
            ..Status::default()
        }
    }

    #[test]
    fn every_row_of_the_table() {
        use ServiceState::*;
        let another = Found::Another {
            version: "0.34.0".into(),
        };
        for (found, expected) in [
            (status(NotInstalled, false, false, None), Found::Nothing),
            (status(Installed, false, false, None), Found::Stopped),
            (status(Installed, true, false, None), Found::Starting),
            (status(Installed, true, true, None), Found::Starting),
            // The same, an older and a newer version: used, whatever the app carries.
            (status(Installed, true, true, Some("0.35.0")), Found::Ready),
            (status(Installed, true, true, Some("0.34.0")), Found::Ready),
            (status(Installed, true, true, Some("0.36.0")), Found::Ready),
            // Something else on the port, also beside a service of this computer's own.
            (
                status(NotInstalled, false, false, Some("0.34.0")),
                another.clone(),
            ),
            (
                status(Installed, false, false, Some("0.34.0")),
                another.clone(),
            ),
            (status(NoManager, false, false, Some("0.34.0")), another),
            (
                status(NoManager, false, false, None),
                Found::NoManager {
                    reason: String::new(),
                },
            ),
        ] {
            assert_eq!(look(&found), expected, "{found:?}");
        }
    }

    #[test]
    fn only_the_same_version_may_open_the_database() {
        let carried = std::path::Path::new("/app/zerohead");
        let mut found = status(ServiceState::Installed, true, true, Some("0.34.0"));
        assert_eq!(program_for_pairing(&found, carried), None);
        found.answers = Some("0.35.0".into());
        assert_eq!(program_for_pairing(&found, carried), Some(carried.into()));
        found.program = Some(Installed {
            path: "/home/a/.local/bin/zerohead".into(),
            version: Some("0.34.0".into()),
        });
        assert_eq!(
            program_for_pairing(&found, carried),
            Some("/home/a/.local/bin/zerohead".into())
        );
    }
}
