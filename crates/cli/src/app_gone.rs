//! `zerohead service app-gone` (hidden): the helper that removes the service once its app is gone
//! (`plan/61` §13). The server starts it outside the service, because stopping the service ends
//! everything in it (`zerohead_server::app_gone`). It looks once more, does what
//! `service uninstall --from-app` does, and says so in a notice of the system. The data stays.
//!
//! Everything it asks of the machine is behind [`Machine`], so the tests answer it themselves.

use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use anyhow::{Result, bail};
use zerohead_runner::platform::app_place::{self, Seen};
use zerohead_runner::platform::service::Service;

pub trait Machine {
    fn seen(&self) -> Seen;
    /// An update that is under way will start the service again.
    fn updating(&self) -> bool;
    /// `service uninstall --from-app`. Answers the data folder, which stays.
    fn uninstall(&self, out: &mut dyn Write) -> Result<PathBuf>;
    fn tell(&self, title: &str, words: &str) -> Result<()>;
}

/// Removes the service, or changes nothing when there is any doubt.
pub fn remove(machine: &dyn Machine, out: &mut dyn Write) -> Result<()> {
    if machine.seen() != Seen::Gone || machine.updating() {
        writeln!(out, "The app may still be here, so nothing was changed.")?;
        return Ok(());
    }
    let home = machine.uninstall(out)?;
    // No app listens for this one. Without it zerohead is removed all the same.
    if let Err(error) = machine.tell("zerohead", &words(&home)) {
        writeln!(out, "The notice could not be shown: {error:#}")?;
    }
    Ok(())
}

fn words(home: &Path) -> String {
    format!(
        "zerohead was removed. Your companies are still in {}.",
        home.display()
    )
}

/// The user's own service manager and desktop.
pub struct SystemMachine<'a> {
    pub service: &'a Service,
    pub home: &'a Path,
}

impl Machine for SystemMachine<'_> {
    fn seen(&self) -> Seen {
        app_place::look(self.home)
    }

    fn updating(&self) -> bool {
        super::app::update_in_progress(self.home)
    }

    fn uninstall(&self, out: &mut dyn Write) -> Result<PathBuf> {
        let Some(installed) = self.service.installed()? else {
            bail!("no service called {} is installed", self.service.name);
        };
        // Since the server decided, someone may have installed zerohead by command.
        let folder = installed.program.parent();
        let (true, Some(folder)) = (installed.from_app, folder) else {
            bail!("the app did not make this service, so it stays");
        };
        let home = super::app::uninstall_from(self.service, folder, self.home, out)?;
        super::service::say_kept(&home, out)?;
        Ok(home)
    }

    fn tell(&self, title: &str, words: &str) -> Result<()> {
        let output = notice(title, words).stdin(Stdio::null()).output()?;
        if !output.status.success() {
            bail!("{}", String::from_utf8_lossy(&output.stderr).trim());
        }
        Ok(())
    }
}

/// The words are arguments and never part of a script, because a path may hold anything.
fn notice(title: &str, words: &str) -> Command {
    if cfg!(target_os = "macos") {
        let mut command = Command::new("/usr/bin/osascript");
        for line in [
            "on run argv",
            "display notification (item 2 of argv) with title (item 1 of argv)",
            "end run",
        ] {
            command.args(["-e", line]);
        }
        command.args([title, words]);
        command
    } else {
        let mut command = Command::new("notify-send");
        command.args(["--app-name=zerohead", "--", title, words]);
        command
    }
}

#[cfg(test)]
mod tests {
    use std::cell::RefCell;

    use anyhow::anyhow;

    use super::*;

    struct Fake {
        seen: Seen,
        updating: bool,
        uninstalls: bool,
        tells: bool,
        did: RefCell<Vec<String>>,
    }

    impl Fake {
        fn new(seen: Seen) -> Self {
            Self {
                seen,
                updating: false,
                uninstalls: true,
                tells: true,
                did: RefCell::default(),
            }
        }

        fn run(&self) -> (Result<()>, Vec<String>) {
            let result = remove(self, &mut Vec::new());
            (result, self.did.take())
        }
    }

    impl Machine for Fake {
        fn seen(&self) -> Seen {
            self.seen
        }

        fn updating(&self) -> bool {
            self.updating
        }

        fn uninstall(&self, _: &mut dyn Write) -> Result<PathBuf> {
            self.did.borrow_mut().push("uninstall".into());
            let home = PathBuf::from("/home/a b/data");
            self.uninstalls.then_some(home).ok_or(anyhow!("no manager"))
        }

        fn tell(&self, title: &str, words: &str) -> Result<()> {
            self.did.borrow_mut().push(format!("{title}: {words}"));
            self.tells.then_some(()).ok_or(anyhow!("no desktop"))
        }
    }

    const TOLD: &str =
        "zerohead: zerohead was removed. Your companies are still in /home/a b/data.";

    #[test]
    fn the_service_goes_first_and_then_the_notice_says_so() {
        let (result, did) = Fake::new(Seen::Gone).run();
        result.unwrap();
        assert_eq!(did, ["uninstall", TOLD]);
        // Without a desktop to say it on, it is removed all the same.
        let mute = Fake {
            tells: false,
            ..Fake::new(Seen::Gone)
        };
        assert!(mute.run().0.is_ok());
    }

    #[test]
    fn a_doubt_at_the_last_moment_changes_nothing() {
        for seen in [Seen::There, Seen::Unsure] {
            let (result, did) = Fake::new(seen).run();
            assert!(result.is_ok() && did.is_empty(), "{seen:?} {did:?}");
        }
        let updating = Fake {
            updating: true,
            ..Fake::new(Seen::Gone)
        };
        assert!(updating.run().1.is_empty());
    }

    #[test]
    fn nothing_is_said_to_be_removed_when_it_was_not() {
        let failing = Fake {
            uninstalls: false,
            ..Fake::new(Seen::Gone)
        };
        let (result, did) = failing.run();
        assert!(result.is_err());
        assert_eq!(did, ["uninstall"]);
    }

    #[test]
    fn the_words_are_an_argument_and_never_part_of_the_script() {
        let words = r#"Your companies are still in /home/"a" & do shell script "x"."#;
        let command = notice("zerohead", words);
        let args: Vec<_> = command
            .get_args()
            .map(|arg| arg.to_str().unwrap())
            .collect();
        assert_eq!(args[args.len() - 2..], ["zerohead", words]);
        assert!(
            args[..args.len() - 2]
                .iter()
                .all(|arg| !arg.contains("shell"))
        );
    }
}
