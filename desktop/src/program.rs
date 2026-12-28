//! Asking the server program (`plan/55` §13). Each command prints one JSON object as its last
//! line. The app never opens zerohead's database: opening it would migrate it.

use std::ffi::OsString;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::Duration;

use serde::Deserialize;
use serde::de::DeserializeOwned;

/// Looking asks the login shell for its `PATH`, which can take a while.
const LOOKING: Duration = Duration::from_secs(60);
/// Installing waits for an update that is just finishing.
const CHANGING: Duration = Duration::from_secs(300);

/// What `service status --json` and `service install --json` say.
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
pub struct Status {
    /// Of the program that was asked.
    pub version: String,
    pub service: ServiceState,
    #[serde(default)]
    pub reason: Option<String>,
    pub running: bool,
    /// The service's own process holds the port.
    pub ours: bool,
    /// The version that answers at the address.
    #[serde(default)]
    pub answers: Option<String>,
    pub address: String,
    pub port: u16,
    pub home: String,
    /// The program in the usual folder.
    #[serde(default)]
    pub program: Option<Installed>,
    #[serde(default)]
    pub git: Git,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ServiceState {
    Installed,
    #[default]
    NotInstalled,
    NoManager,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct Installed {
    pub path: PathBuf,
    #[serde(default)]
    pub version: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct Git {
    pub found: bool,
}

#[derive(Deserialize)]
pub struct Removed {
    pub home: String,
}

/// No `Debug`: the code signs a device in.
#[derive(Deserialize)]
pub struct PairingCode {
    pub code: String,
}

/// Why a command gave no answer: a sentence for the person, and the raw output behind it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Failure {
    pub words: String,
    pub details: String,
}

/// A server program at a path.
#[derive(Debug, Clone)]
pub struct Program(pub PathBuf);

impl Program {
    pub async fn status(&self) -> Result<Status, Failure> {
        self.ask(&["service", "status", "--json"], LOOKING).await
    }

    pub async fn install(&self) -> Result<Status, Failure> {
        self.ask(&["service", "install", "--from-app", "--json"], CHANGING)
            .await
    }

    pub async fn uninstall(&self) -> Result<Removed, Failure> {
        self.ask(&["service", "uninstall", "--from-app", "--json"], CHANGING)
            .await
    }

    /// A one-time code. Its output is never shown or kept, because the code is in it.
    pub async fn pair(&self, home: &str, port: u16) -> Result<PairingCode, Failure> {
        let port = port.to_string();
        let place = ["--home", home, "--port", &port];
        let output = self
            .run(&[&["pair", "--json"], &place[..]].concat(), LOOKING)
            .await?;
        if let Some(answer) = output.answer() {
            return answer.map_err(|words| Failure {
                words,
                details: String::new(),
            });
        }
        // A zerohead from before the desktop app has no --json, and prints the code in words.
        let output = self.run(&[&["pair"], &place[..]].concat(), LOOKING).await?;
        code_in_words(&output.stdout)
            .map(|code| PairingCode { code })
            .ok_or_else(|| Failure {
                words: "zerohead did not give this app a code to sign in with.".into(),
                details: String::new(),
            })
    }

    /// Windows only gives a program a changed PATH when it starts again.
    #[cfg(windows)]
    pub async fn restart(&self) -> Result<(), Failure> {
        let output = self.run(&["restart"], CHANGING).await?;
        if output.ok {
            Ok(())
        } else {
            Err(output.failure("zerohead could not be restarted."))
        }
    }

    async fn ask<T: DeserializeOwned>(&self, args: &[&str], limit: Duration) -> Result<T, Failure> {
        let output = self.run(args, limit).await?;
        match output.answer() {
            Some(Ok(answer)) => Ok(answer),
            Some(Err(words)) => Err(output.failure(&words)),
            None => Err(output.failure("zerohead's own program gave no answer.")),
        }
    }

    async fn run(&self, args: &[&str], limit: Duration) -> Result<Output, Failure> {
        run(&self.0, args, limit).await
    }
}

pub struct Output {
    pub ok: bool,
    pub stdout: String,
    pub stderr: String,
}

impl Output {
    /// The JSON on the last line: `None` when there is none this app understands.
    fn answer<T: DeserializeOwned>(&self) -> Option<Result<T, String>> {
        #[derive(Deserialize)]
        struct Outcome {
            ok: bool,
            #[serde(default)]
            error: Option<String>,
        }
        let line = self
            .stdout
            .lines()
            .rev()
            .find(|line| !line.trim().is_empty())?;
        let outcome: Outcome = serde_json::from_str(line).ok()?;
        if !outcome.ok || !self.ok {
            let words = outcome.error.filter(|words| !words.trim().is_empty());
            return Some(Err(words.unwrap_or_else(|| {
                "zerohead's own program could not do this.".into()
            })));
        }
        serde_json::from_str(line).ok().map(Ok)
    }

    /// The answer itself is left out of the details: its sentence is the problem that is shown.
    pub fn failure(&self, words: &str) -> Failure {
        let said: Vec<&str> = self
            .stdout
            .lines()
            .filter(|line| !line.trim_start().starts_with("{\"ok\""))
            .collect();
        let details = [said.join("\n").trim(), self.stderr.trim()]
            .into_iter()
            .filter(|part| !part.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
        Failure {
            words: words.to_owned(),
            details,
        }
    }
}

/// Runs a program without a window and with the person's own environment.
pub async fn run(program: &Path, args: &[&str], limit: Duration) -> Result<Output, Failure> {
    let name = program
        .file_name()
        .unwrap_or(program.as_os_str())
        .to_string_lossy()
        .into_owned();
    let mut command = tokio::process::Command::new(program);
    command
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);
    clean_environment(command.as_std_mut());
    #[cfg(windows)]
    command.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    let failure = |words: String, details: String| Failure { words, details };
    match tokio::time::timeout(limit, command.output()).await {
        Ok(Ok(output)) => Ok(Output {
            ok: output.status.success(),
            stdout: String::from_utf8_lossy(&output.stdout).into_owned(),
            stderr: String::from_utf8_lossy(&output.stderr).into_owned(),
        }),
        Ok(Err(error)) => Err(failure(
            format!("{name} could not be started."),
            format!("{}: {error}", program.display()),
        )),
        Err(_) => Err(failure(
            format!("{name} took too long to answer."),
            format!("No answer after {} seconds.", limit.as_secs()),
        )),
    }
}

/// An AppImage starts with its own libraries and folders in the environment. A program outside it
/// must not get them, and neither must the service, which keeps the `PATH` it is given.
pub fn clean_environment(command: &mut std::process::Command) {
    let appimage = cfg!(target_os = "linux") && std::env::var_os("APPIMAGE").is_some();
    let Some(inside) = std::env::var_os("APPDIR").filter(|dir| appimage && !dir.is_empty()) else {
        return;
    };
    for (name, value) in std::env::vars_os() {
        match outside(&value, Path::new(&inside)) {
            Some(rest) if rest == value => {}
            Some(rest) => {
                command.env(name, rest);
            }
            None => {
                command.env_remove(name);
            }
        }
    }
    for name in ["APPDIR", "APPIMAGE", "ARGV0", "OWD"] {
        command.env_remove(name);
    }
}

/// `value` without the parts that point into `inside`, or `None` when nothing is left.
fn outside(value: &OsString, inside: &Path) -> Option<OsString> {
    let parts: Vec<PathBuf> = std::env::split_paths(value).collect();
    if !parts.iter().any(|part| part.starts_with(inside)) {
        return Some(value.clone());
    }
    let rest: Vec<_> = parts
        .into_iter()
        .filter(|part| !part.starts_with(inside) && !part.as_os_str().is_empty())
        .collect();
    if rest.is_empty() {
        return None;
    }
    std::env::join_paths(rest).ok()
}

/// The code in `Pairing code: ABCD-EFGH (works once, for 10 minutes)`.
fn code_in_words(output: &str) -> Option<String> {
    let rest = output
        .lines()
        .find_map(|line| line.trim().strip_prefix("Pairing code: "))?;
    let code = rest.split_whitespace().next()?;
    Some(code.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    const STATUS: &str = r#"{"ok":true,"version":"0.35.0","service":"installed","reason":null,"running":true,"ours":true,"answers":"0.34.0","address":"http://localhost:4801","port":4801,"home":"/tmp/z","program":{"path":"/tmp/bin/zerohead","version":"0.34.0"},"git":{"found":false,"path":null}}"#;

    fn output(ok: bool, stdout: &str) -> Output {
        Output {
            ok,
            stdout: stdout.into(),
            stderr: "a warning".into(),
        }
    }

    #[test]
    fn the_answer_is_the_last_line() {
        let out = output(true, &format!("Installing\n{STATUS}\n\n"));
        let status: Status = out.answer().unwrap().unwrap();
        assert_eq!(status.service, ServiceState::Installed);
        assert_eq!(status.answers.as_deref(), Some("0.34.0"));
        assert_eq!(status.program.unwrap().version.as_deref(), Some("0.34.0"));
        assert!(!status.git.found);
    }

    #[test]
    fn a_refusal_is_said_in_its_own_words() {
        let out = output(false, r#"{"ok":false,"error":"The port is taken."}"#);
        let answer: Option<Result<Status, String>> = out.answer();
        assert_eq!(answer.unwrap().unwrap_err(), "The port is taken.");
        let failure = out.failure("The port is taken.");
        assert_eq!(failure.details, "a warning");
    }

    #[test]
    fn words_that_are_no_json_are_no_answer() {
        for text in ["", "error: unexpected argument '--json'", "[1]"] {
            assert!(output(false, text).answer::<Status>().is_none(), "{text}");
        }
        // An answer that lacks what the app needs is none either.
        assert!(output(true, r#"{"ok":true}"#).answer::<Status>().is_none());
    }

    #[test]
    fn an_older_zerohead_says_its_code_in_words() {
        let said = "Pairing code: 7F3K-9QXW (works once, for 10 minutes)\nOpen http://localhost:4747/pair#code=7F3K-9QXW\n";
        assert_eq!(code_in_words(said).as_deref(), Some("7F3K-9QXW"));
        assert_eq!(code_in_words("no code here"), None);
    }

    #[cfg(unix)]
    #[test]
    fn the_appimages_folders_do_not_reach_other_programs() {
        let inside = Path::new("/tmp/.mount_zero");
        let clean = |value: &str| outside(&value.into(), inside);
        assert_eq!(
            clean("/tmp/.mount_zero/usr/bin:/usr/bin:/home/a/.local/bin"),
            Some("/usr/bin:/home/a/.local/bin".into())
        );
        assert_eq!(clean("/tmp/.mount_zero/usr/lib"), None);
        assert_eq!(
            clean("http://localhost:1"),
            Some("http://localhost:1".into())
        );
    }
}
