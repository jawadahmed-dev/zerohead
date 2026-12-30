//! What stays when the program that draws a page is ended in the middle.
#![cfg(target_os = "linux")]
use std::{path::Path, process::Command, time::Duration};

/// Not a test of its own: the test below starts it as a program and ends it.
#[test]
#[ignore = "started by the test below"]
fn draws_until_it_is_ended() {
    let page = "<p>Sample</p><script>for(;;){}</script>";
    let _ = tokio::runtime::Runtime::new()
        .unwrap()
        .block_on(zerohead_browser::page::pictures(page, None));
}

/// The browser whose profile is in `folder`, once it listens.
fn browser(folder: &Path) -> Option<u32> {
    let profile = std::fs::read_dir(folder)
        .ok()?
        .flatten()
        .map(|entry| entry.path())
        .find(|path| path.join("DevToolsActivePort").is_file())?;
    let argument = format!("--user-data-dir={}", profile.display());
    std::fs::read_dir("/proc")
        .ok()?
        .flatten()
        .find_map(|entry| {
            let pid = entry.file_name().to_str()?.parse().ok()?;
            let line = std::fs::read(entry.path().join("cmdline")).ok()?;
            let line = String::from_utf8_lossy(&line).into_owned();
            (line.contains(&argument) && !line.contains("--type=")).then_some(pid)
        })
}

// PAGE2-3: zerohead is killed (or crashes) while a page is drawn. Nobody ends the Chromium that
// it had started, and no later start of zerohead looks for it.
#[test]
fn review2_no_browser_outlives_a_killed_server() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let folder = tempfile::tempdir().unwrap();
    let mut server = Command::new(std::env::current_exe().unwrap())
        .args(["--exact", "draws_until_it_is_ended", "--ignored"])
        .env("TMPDIR", folder.path())
        .spawn()
        .unwrap();
    let started = std::time::Instant::now();
    let pid = loop {
        if let Some(pid) = browser(folder.path()) {
            break pid;
        }
        assert!(started.elapsed() < Duration::from_secs(15), "no browser");
        std::thread::yield_now();
    };
    server.kill().unwrap();
    server.wait().unwrap();
    // `tail --pid` ends with that process, and `timeout` says with 124 that it never did.
    let pid = pid.to_string();
    let waited = Command::new("timeout")
        .args(["10", "tail", &format!("--pid={pid}"), "-f", "/dev/null"])
        .status()
        .unwrap();
    if waited.code() == Some(124) {
        let _ = Command::new("kill").args(["-9", &pid]).status();
    }
    assert!(
        waited.success(),
        "Chromium was still there after 10 seconds"
    );
}
