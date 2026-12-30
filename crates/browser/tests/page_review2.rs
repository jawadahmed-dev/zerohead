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

/// Not a test of its own, as the one above. The run is stopped while Chromium draws.
#[test]
#[ignore = "started by a test below"]
fn is_dropped_in_the_middle() {
    let page = "<p>Sample</p><script>for(;;){}</script>";
    tokio::runtime::Runtime::new().unwrap().block_on(async {
        let listens = tokio::task::spawn_blocking(|| {
            while browser(&std::env::temp_dir()).is_none() {
                std::thread::yield_now();
            }
        });
        tokio::select! {
            _ = zerohead_browser::page::pictures(page, None) => panic!("drawn before it was dropped"),
            listens = listens => listens.unwrap(),
        }
    });
}

/// Not a test of its own, as the ones above.
#[test]
#[ignore = "started by a test below"]
fn draws_an_ordinary_page() {
    let shots = tokio::runtime::Runtime::new()
        .unwrap()
        .block_on(zerohead_browser::page::pictures("<p>Sample</p>", None));
    assert_eq!(shots.unwrap().len(), 8);
}

/// Not a test of its own, as the ones above. Ten lines that unfold to a billion shapes.
#[test]
#[ignore = "started by a test below"]
fn unfolds_without_end() {
    let mut page = "<svg><defs><g id=\"a0\"><rect width=\"9\" height=\"9\"/></g>".to_owned();
    for n in 1..10 {
        let uses = format!("<use href=\"#a{}\"/>", n - 1).repeat(10);
        page.push_str(&format!("<g id=\"a{n}\">{uses}</g>"));
    }
    page.push_str("</defs><use href=\"#a9\"/></svg>");
    let started = std::time::Instant::now();
    let drawn = tokio::runtime::Runtime::new()
        .unwrap()
        .block_on(zerohead_browser::page::pictures(&page, None));
    println!("{:?} after {:?}", drawn.map(|d| d.len()), started.elapsed());
    assert!(started.elapsed() < Duration::from_secs(32));
}

// PAGE2-11: Chromium is always killed, never closed, so it does not remove the folder that it made
// for itself beside its profile. One stays in the temporary folder for every page that was drawn.
#[test]
fn review2_nothing_stays_after_a_page() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let mut wrong = Vec::new();
    for program in [
        "draws_an_ordinary_page",
        "is_dropped_in_the_middle",
        "unfolds_without_end",
    ] {
        let folder = tempfile::tempdir().unwrap();
        let ended = Command::new(std::env::current_exe().unwrap())
            .args(["--exact", program, "--ignored", "--nocapture"])
            .env("TMPDIR", folder.path())
            .status()
            .unwrap();
        if !ended.success() {
            wrong.push(format!("{program} failed"));
        }
        for entry in std::fs::read_dir(folder.path()).unwrap().flatten() {
            wrong.push(format!("{program} left {:?}", entry.file_name()));
        }
        if let Some(pid) = browser(folder.path()) {
            wrong.push(format!("{program} left the browser {pid}"));
        }
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}

// PAGE2-9: the script of a page can start more workers of its own. The frame ends only the one that
// it knows for taking too long, so a page can keep every processor busy for as long as it is open.
#[tokio::test]
async fn review2_a_page_starts_no_more_workers() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = r#"<p>Sample</p><script>
      const more = new Worker(URL.createObjectURL(new Blob(['postMessage(1)'])));
      more.onmessage = () => console.error('another worker runs');
      const end = performance.now() + 500;
      while (performance.now() < end);
    </script>"#;
    for shot in zerohead_browser::page::pictures(page, None).await.unwrap() {
        let said = shot.errors.join(", ");
        assert!(!said.contains("another worker runs"), "{said}");
    }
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
