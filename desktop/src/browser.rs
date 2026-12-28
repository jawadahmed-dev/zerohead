//! Opening things outside the app: a website in the person's own browser, and the folder of a
//! downloaded file. Neither goes through a shell, and a file itself is never opened.

use std::path::Path;
use std::process::{Command, Stdio};

use tauri::Url;

pub const WEBSITE: &str = "https://zerohead.app";
#[cfg(windows)]
pub const GIT_WEBSITE: &str = "https://git-scm.com/downloads/win";

pub fn open(url: &Url) {
    if !matches!(url.scheme(), "http" | "https") {
        return;
    }
    #[cfg(windows)]
    let command = {
        let mut command = Command::new(system32("rundll32.exe"));
        command.arg("url.dll,FileProtocolHandler").arg(url.as_str());
        command
    };
    #[cfg(target_os = "macos")]
    let command = {
        let mut command = Command::new("/usr/bin/open");
        command.arg(url.as_str());
        command
    };
    #[cfg(target_os = "linux")]
    let command = {
        let mut command = Command::new("xdg-open");
        command.arg(url.as_str());
        command
    };
    start(command);
}

pub fn website() {
    open(&Url::parse(WEBSITE).expect("a fixed address"));
}

/// Shows the folder a file is in.
pub fn folder_of(file: &Path) {
    #[cfg(windows)]
    let command = {
        use std::os::windows::process::CommandExt as _;
        let mut command = Command::new(
            std::path::PathBuf::from(
                std::env::var_os("SystemRoot").unwrap_or("C:\\Windows".into()),
            )
            .join("explorer.exe"),
        );
        // Explorer reads its own line: the quotes go around the path alone. A path has none.
        command.raw_arg(format!("/select,\"{}\"", file.display()));
        command
    };
    #[cfg(target_os = "macos")]
    let command = {
        let mut command = Command::new("/usr/bin/open");
        command.arg("-R").arg(file);
        command
    };
    #[cfg(target_os = "linux")]
    let command = {
        let Some(folder) = file.parent() else { return };
        let mut command = Command::new("xdg-open");
        command.arg(folder);
        command
    };
    start(command);
}

#[cfg(windows)]
fn system32(name: &str) -> std::path::PathBuf {
    std::path::PathBuf::from(std::env::var_os("SystemRoot").unwrap_or("C:\\Windows".into()))
        .join("System32")
        .join(name)
}

fn start(mut command: Command) {
    command
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());
    crate::program::clean_environment(&mut command);
    match command.spawn() {
        // Waited for, so that it does not stay behind as a finished process.
        Ok(mut child) => {
            std::thread::spawn(move || child.wait());
        }
        Err(error) => eprintln!("Nothing could be opened outside the app: {error}"),
    }
}
