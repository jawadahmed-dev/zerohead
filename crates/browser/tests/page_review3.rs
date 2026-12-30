//! Third review: the way the server draws a page (with a data folder), on every system. The tests
//! of the second review use `pictures`, which keeps no record, and run on Linux only.
use std::path::Path;
use std::process::{Child, Command};
use std::time::{Duration, Instant};
use zerohead_browser::page::{recover, turn};

const ENDLESS: &str = "<p>Sample</p><script>for(;;){}</script>";

fn home() -> std::path::PathBuf {
    std::env::var_os("ZEROHEAD_REVIEW_HOME").unwrap().into()
}

fn run<T>(work: impl Future<Output = T>) -> T {
    tokio::runtime::Runtime::new().unwrap().block_on(work)
}

fn markers(home: &Path) -> Vec<std::path::PathBuf> {
    std::fs::read_dir(home.join("browser/runtime/pages"))
        .map(|all| all.flatten().map(|entry| entry.path()).collect())
        .unwrap_or_default()
}

/// The process of a complete record.
fn recorded(home: &Path) -> Option<u32> {
    markers(home).iter().find_map(|marker| {
        let bytes = std::fs::read(marker.join("renderer.json")).ok()?;
        let record: serde_json::Value = serde_json::from_slice(&bytes).ok()?;
        record["pid"].as_u64()?.try_into().ok()
    })
}

/// Not tests of their own: the tests below start them as programs with a temporary folder.
#[test]
#[ignore = "started by a test below"]
fn draws() {
    let drawn = run(async {
        let turn = turn().await.unwrap();
        turn.pictures(&home(), "<p>Sample</p>", None).await
    });
    assert_eq!(drawn.map(|shots| shots.len()), Ok(8));
}

#[test]
#[ignore = "started by a test below"]
fn draws_without_end() {
    let _ = run(async {
        let turn = turn().await.unwrap();
        turn.pictures(&home(), ENDLESS, None).await
    });
}

#[test]
#[ignore = "started by a test below"]
fn is_dropped() {
    run(async {
        let turn = turn().await.unwrap();
        let folder = home();
        let begun = tokio::task::spawn_blocking(move || {
            let started = Instant::now();
            while recorded(&folder).is_none() && started.elapsed() < Duration::from_secs(20) {
                std::thread::yield_now();
            }
        });
        let folder = home();
        tokio::select! {
            _ = turn.pictures(&folder, ENDLESS, None) => panic!("ended before it was dropped"),
            begun = begun => begun.unwrap(),
        }
    });
}

#[test]
#[ignore = "started by a test below"]
fn recovers() {
    recover(&home());
}

fn program(name: &str, home: &Path, temp: &Path) -> Child {
    Command::new(std::env::current_exe().unwrap())
        .args(["--exact", name, "--ignored", "--nocapture"])
        .env("ZEROHEAD_REVIEW_HOME", home)
        .envs(["TMPDIR", "TEMP", "TMP"].map(|name| (name, temp)))
        .spawn()
        .unwrap()
}

fn exists(pid: u32) -> bool {
    let pid = sysinfo::Pid::from_u32(pid);
    let mut system = sysinfo::System::new().unwrap();
    system.refresh_processes(sysinfo::ProcessesToUpdate::Some(&[pid]), true);
    system.process(pid).is_some()
}

fn left(home: &Path, temp: &Path) -> Vec<String> {
    let mut names: Vec<_> = markers(home)
        .iter()
        .map(|path| {
            let words = std::fs::read_to_string(path.join("renderer.json"));
            format!("record {}: {words:?}", path.display())
        })
        .collect();
    for entry in std::fs::read_dir(temp).unwrap().flatten() {
        names.push(format!("folder {}", entry.path().display()));
        for inner in std::fs::read_dir(entry.path())
            .into_iter()
            .flatten()
            .flatten()
        {
            names.push(format!("  {}", inner.file_name().display()));
            if inner.file_name() == "renderer.json" {
                names.push(format!("  = {:?}", std::fs::read_to_string(inner.path())));
            }
        }
    }
    names
}

// The ordinary way, on each system.
#[test]
fn review3_a_drawn_page_leaves_nothing_on_any_system() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let home = tempfile::tempdir().unwrap();
    let temp = tempfile::tempdir().unwrap();
    let temp = std::fs::canonicalize(temp.path()).map(plain).unwrap();
    let ended = program("draws", home.path(), &temp).wait().unwrap();
    assert!(ended.success(), "no pictures on this system");
    let left = left(home.path(), &temp);
    assert!(left.is_empty(), "{left:#?}");
}

// A drawing that is dropped, and a server that is killed. The next start ends the job.
#[test]
fn review3_the_next_start_removes_what_a_cut_drawing_left() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let mut wrong = Vec::new();
    // Several times, because Chromium is at another place in its start each time.
    for name in ["is_dropped", "draws_without_end"].repeat(8) {
        let home = tempfile::tempdir().unwrap();
        let temp = tempfile::tempdir().unwrap();
        let temp = std::fs::canonicalize(temp.path()).map(plain).unwrap();
        let mut server = program(name, home.path(), &temp);
        let started = Instant::now();
        let mut pid = None;
        while pid.is_none() && started.elapsed() < Duration::from_secs(20) {
            pid = recorded(home.path());
            if server.try_wait().unwrap().is_some() {
                break;
            }
            std::thread::yield_now();
        }
        if name == "draws_without_end" {
            assert!(pid.is_some(), "Chromium was never recorded");
            server.kill().unwrap();
        }
        server.wait().unwrap();
        // The first start may find a process that is still ending. The second comes when it is gone.
        for again in [false, true] {
            if let Some(pid) = pid.filter(|_| again) {
                let started = Instant::now();
                while exists(pid) && started.elapsed() < Duration::from_secs(20) {
                    std::thread::yield_now();
                }
                println!("{name}: {pid} was gone after {:?}", started.elapsed());
            }
            assert!(
                program("recovers", home.path(), &temp)
                    .wait()
                    .unwrap()
                    .success()
            );
            println!("{name}: {:?}", left(home.path(), &temp));
        }
        let left = left(home.path(), &temp);
        if !left.is_empty() {
            wrong.push(format!("{name} left {left:#?}"));
        }
        if let Some(pid) = pid {
            let pid = sysinfo::Pid::from_u32(pid);
            let mut system = sysinfo::System::new().unwrap();
            system.refresh_processes(sysinfo::ProcessesToUpdate::Some(&[pid]), true);
            let runs = system.process(pid).is_some_and(|process| {
                process.status() != sysinfo::ProcessStatus::Zombie
                    && process
                        .cmd()
                        .iter()
                        .any(|part| part.to_string_lossy().contains("zerohead-page-"))
            });
            if runs {
                wrong.push(format!("{name} left the browser {pid}"));
            }
        }
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}

/// `\\?\C:\x` is `C:\x`, as a temporary folder is written.
fn plain(path: std::path::PathBuf) -> std::path::PathBuf {
    match path.to_str().and_then(|text| text.strip_prefix(r"\\?\")) {
        Some(text) => text.into(),
        None => path,
    }
}

// PAGE3-10: the constructors of workers are gone, but others start work beside the script as well.
// While it goes on the script itself stands still, so the time limit never sees it.
#[tokio::test]
async fn review3_a_page_does_not_work_on_several_processors_at_once() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = r#"<p>Sample</p><script>
      // Say `ready` only when the measurement is over, or its words come too late to be reported.
      const say = self.postMessage.bind(self);
      self.postMessage = data => { if (!data.ready) say(data); };
      (async () => {
        if (!self.crypto?.subtle) { console.error('no subtle'); return; }
        const key = await crypto.subtle.importKey('raw', new Uint8Array(16), 'PBKDF2', false, ['deriveBits']);
        const one = () => crypto.subtle.deriveBits({name:'PBKDF2',hash:'SHA-256',salt:new Uint8Array(16),iterations:250000}, key, 256);
        await one();
        let from = performance.now();
        await one();
        const alone = performance.now() - from;
        from = performance.now();
        await Promise.all([one(), one(), one()]);
        const three = performance.now() - from;
        console.error((three < 2 * alone ? 'at once' : 'in turn') + ' ' + Math.round(alone) + ' ' + Math.round(three));
      })().catch(e => console.error('failed ' + e)).finally(() => say({ready:true}));
    </script>"#;
    let mut said = Vec::new();
    for shot in zerohead_browser::page::pictures(page, None).await.unwrap() {
        said.push(shot.errors.join(", "));
    }
    println!("{said:#?}");
    assert!(!said.iter().any(|one| one.contains("at once")), "{said:#?}");
}
