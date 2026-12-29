//! What the desktop app asks of the real program (`plan/55` §13): `service … --json`, `--from-app`
//! and `pair --json`. As in `scripts/test-install.sh`, everything is in a temporary home, on a free
//! port, with a test service of its own name that is gone at the end. Where there is no service
//! manager, the tests that need one say so and pass.
#![cfg(unix)]

use std::io::{Read as _, Write as _};
use std::net::TcpListener;
use std::os::unix::fs::PermissionsExt as _;
use std::path::{Path, PathBuf};
use std::process::{Command, Output};

use serde_json::{Value, json};
use zerohead_runner::platform::app_place::{self, Seen};
use zerohead_runner::platform::service::{HelperCommand, Service};
use zerohead_store::Store;

const REAL: &str = env!("CARGO_BIN_EXE_zerohead");
const VERSION: &str = env!("CARGO_PKG_VERSION");

struct Place {
    dir: tempfile::TempDir,
    service: Service,
    port: u16,
}

impl Place {
    fn new(name: &str) -> Self {
        let dir = tempfile::tempdir().unwrap();
        for folder in ["home", "tools"] {
            std::fs::create_dir(dir.path().join(folder)).unwrap();
        }
        // The login shell of this home: its files print something, and a terminal's PATH has a
        // folder of its own first.
        script(
            &dir.path().join("shell"),
            &format!(
                "echo Welcome\nPATH='{}':/usr/bin:/bin\neval \"$2\"",
                dir.path().join("tools").display()
            ),
        );
        script(&dir.path().join("tools/git"), "exit 0");
        let service = format!("zerohead-apptest-{}-{name}", std::process::id());
        Self {
            dir,
            service: Service::new(&service, true).unwrap(),
            port: free_port(),
        }
    }

    fn path(&self, name: &str) -> PathBuf {
        self.dir.path().join(name)
    }

    fn installed(&self) -> PathBuf {
        self.path("home/.local/bin/zerohead")
    }

    fn data(&self) -> PathBuf {
        self.path("home/data")
    }

    fn command(&self, args: &[&str]) -> Command {
        let mut command = Command::new(REAL);
        for (name, _) in std::env::vars_os() {
            let name = name.to_string_lossy().into_owned();
            if name.starts_with("ZEROHEAD_")
                || name.starts_with("XDG_") && name != "XDG_RUNTIME_DIR"
            {
                command.env_remove(name);
            }
        }
        command
            .env("HOME", self.path("home"))
            .env("SHELL", self.path("shell"))
            .env("ZEROHEAD_SERVICE_NAME", &self.service.name)
            .env("ZEROHEAD_SERVICE_RUNTIME", "1")
            .arg("--home")
            .arg(self.data())
            .args(["--port", &self.port.to_string()])
            .args(args);
        command
    }

    fn json(&self, args: &[&str]) -> Value {
        let (code, answer) = read(self.command(args).output().unwrap());
        assert_eq!(code, 0, "{args:?}: {answer}");
        assert_eq!(answer["ok"], true, "{answer}");
        answer
    }
}

impl Drop for Place {
    fn drop(&mut self) {
        let _ = self.command(&["service", "uninstall"]).output();
    }
}

/// The exit code and the JSON object, which is all that stdout may hold.
fn read(output: Output) -> (i32, Value) {
    let (out, err) = (
        String::from_utf8(output.stdout).unwrap(),
        String::from_utf8_lossy(&output.stderr),
    );
    assert_eq!(out.lines().count(), 1, "stdout: {out}\nstderr: {err}");
    let answer = serde_json::from_str(out.trim_end()).unwrap_or_else(|_| panic!("{out}\n{err}"));
    (output.status.code().unwrap(), answer)
}

fn script(file: &Path, text: &str) {
    let _ = std::fs::remove_file(file);
    std::fs::write(file, format!("#!/bin/sh\n{text}\n")).unwrap();
    std::fs::set_permissions(file, std::fs::Permissions::from_mode(0o755)).unwrap();
}

/// This program under another version.
fn stand_in(file: &Path, version: &str) {
    script(
        file,
        &format!(
            "[ \"$1\" = --version ] && echo 'zerohead {version}' && exit\nexec '{REAL}' \"$@\""
        ),
    );
}

fn free_port() -> u16 {
    loop {
        let port = TcpListener::bind("127.0.0.1:0")
            .unwrap()
            .local_addr()
            .unwrap()
            .port();
        if port != 4747 {
            return port;
        }
    }
}

fn no_manager() -> bool {
    let missing = Service::manager().err();
    if let Some(reason) = &missing {
        eprintln!("skipped: {reason}");
    }
    missing.is_some()
}

#[test]
fn pair_answers_with_a_code_that_works_and_says_it_nowhere_else() {
    let place = Place::new("pair");
    let output = place.command(&["pair", "--json"]).output().unwrap();
    assert!(output.stderr.is_empty(), "a code is not for a log");
    let (code, answer) = read(output);
    assert_eq!((code, &answer["ok"]), (0, &Value::Bool(true)));
    let pairing = answer["code"].as_str().unwrap();
    assert_eq!(
        answer["url"],
        format!("http://localhost:{}/pair#code={pairing}", place.port)
    );
    assert_eq!(answer["port"], place.port);
    assert_eq!(answer["expires_in_s"], 600);
    assert!(
        Store::open(place.data())
            .unwrap()
            .redeem_pairing_code(pairing)
            .unwrap()
    );
}

#[test]
fn status_of_a_new_computer_makes_nothing() {
    let place = Place::new("status");
    let answer = place.json(&["service", "status", "--json"]);
    let expected = if Service::manager().is_ok() {
        "not_installed"
    } else {
        "no_manager"
    };
    assert_eq!(answer["service"], expected);
    assert_eq!(answer["version"], VERSION);
    for no in ["running", "ours"] {
        assert_eq!(answer[no], false, "{no}");
    }
    for null in ["answers", "program", "runs"] {
        assert_eq!(answer[null], Value::Null, "{null}");
    }
    assert_eq!(answer["reason"].is_null(), expected == "not_installed");
    assert_eq!(
        answer["address"],
        format!("http://localhost:{}", place.port)
    );
    assert_eq!(answer["home"], place.data().display().to_string());
    // Found on the PATH the login shell has, not on this process's.
    assert_eq!(answer["git"]["found"], true);
    assert_eq!(
        answer["git"]["path"],
        place.path("tools/git").display().to_string()
    );
    assert!(!place.data().exists() && !place.installed().exists());
}

#[test]
fn something_else_on_the_port_is_a_failure_in_words_and_installs_nothing() {
    let mut place = Place::new("taken");
    let other = TcpListener::bind("127.0.0.1:0").unwrap();
    place.port = other.local_addr().unwrap().port();
    std::thread::spawn(move || {
        for mut stream in other.incoming().flatten() {
            let _ = stream.read(&mut [0; 1024]);
            let body = r#"{"ok":true,"version":"0.1.0"}"#;
            let _ = write!(
                stream,
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                body.len()
            );
        }
    });
    let status = place.json(&["service", "status", "--json"]);
    assert_eq!(
        (&status["answers"], &status["ours"]),
        (&"0.1.0".into(), &false.into())
    );
    let (code, answer) = read(
        place
            .command(&["service", "install", "--from-app", "--json"])
            .output()
            .unwrap(),
    );
    assert_eq!((code, &answer["ok"]), (1, &Value::Bool(false)));
    let error = answer["error"].as_str().unwrap();
    assert!(
        error.starts_with("Something else already answers"),
        "{error}"
    );
    assert!(!place.installed().exists());
}

/// Linux without systemd: the program is installed, and the answer says why nothing runs.
#[cfg(target_os = "linux")]
#[test]
fn without_a_service_manager_the_answer_says_so() {
    let place = Place::new("nomanager");
    let (code, answer) = read(
        place
            .command(&["service", "install", "--from-app", "--json"])
            .env("PATH", place.path("tools"))
            .output()
            .unwrap(),
    );
    assert_eq!((code, &answer["ok"]), (0, &Value::Bool(true)), "{answer}");
    assert_eq!(answer["service"], "no_manager");
    assert!(
        answer["reason"].as_str().unwrap().contains("systemd"),
        "{answer}"
    );
    assert_eq!(answer["program"]["version"], VERSION);
}

#[test]
fn the_app_installs_repairs_and_removes_the_service() {
    if no_manager() {
        return;
    }
    let place = Place::new("round");
    let install = || place.json(&["service", "install", "--from-app", "--json"]);
    let pid = || place.service.main_pid().unwrap();

    let first = install();
    assert_eq!(first["service"], "installed", "{first}");
    assert_eq!(
        (&first["running"], &first["ours"]),
        (&true.into(), &true.into())
    );
    assert_eq!(first["answers"], VERSION);
    let program = place.installed().display().to_string();
    assert_eq!(first["program"]["path"], program.as_str());
    assert_eq!(first["program"]["version"], VERSION);
    assert_eq!(first["runs"], first["program"]);
    assert!(place.data().join("instance.sqlite").is_file());
    let unit = std::fs::read_to_string(unit_file(&place)).unwrap();
    assert!(unit.contains(&program) && !unit.contains(REAL), "{unit}");
    assert!(
        unit.contains(&place.path("tools").display().to_string()),
        "{unit}"
    );

    // Again, with nothing to do: the server is not started again, which would end its runs.
    let server = pid();
    assert_ne!(server, 0);
    install();
    assert_eq!(pid(), server);

    // An older one that runs is the updater's.
    stand_in(&place.installed(), "0.1.0");
    assert_eq!(install()["runs"]["version"], "0.1.0");
    assert_eq!(pid(), server);

    // One that is stopped is replaced and started.
    place.service.stop().unwrap();
    assert_eq!(
        place.json(&["service", "status", "--json"])["running"],
        false
    );
    let repaired = install();
    assert_eq!(repaired["program"]["version"], VERSION);
    assert_eq!(repaired["running"], true);

    // A newer one stays, and is started.
    place.service.stop().unwrap();
    stand_in(&place.installed(), "99.0.0");
    let newer = install();
    assert_eq!(newer["program"]["version"], "99.0.0");
    assert_eq!(newer["running"], true);

    // Removed with what updates leave, and the data stays. Also when there is nothing any more.
    for left in [".zerohead.previous", ".zerohead.new", ".zerohead.download"] {
        std::fs::write(place.path("home/.local/bin").join(left), "").unwrap();
    }
    std::fs::write(place.path("home/.local/bin/other"), "").unwrap();
    for _ in 0..2 {
        let removed = place.json(&["service", "uninstall", "--from-app", "--json"]);
        assert_eq!(removed["home"], place.data().display().to_string());
        let left: Vec<_> = std::fs::read_dir(place.path("home/.local/bin"))
            .unwrap()
            .map(|entry| entry.unwrap().file_name())
            .collect();
        assert_eq!(left, ["other"]);
        assert!(!unit_file(&place).exists());
        assert!(place.data().join("instance.sqlite").is_file());
    }
    assert_eq!(pid(), 0);
}

#[test]
fn a_service_whose_program_is_gone_is_removed() {
    if no_manager() {
        return;
    }
    let place = Place::new("gone");
    place.json(&["service", "install", "--from-app", "--json"]);
    std::fs::remove_file(place.installed()).unwrap();
    place.json(&["service", "uninstall", "--from-app", "--json"]);
    assert!(!unit_file(&place).exists());
}

/// Only the app's own install says that the service is the app's, and an update keeps what was said.
#[test]
fn a_service_knows_whether_the_app_made_it() {
    if no_manager() {
        return;
    }
    let place = Place::new("whose");
    let whose = || place.json(&["service", "status", "--json"])["from_app"].clone();
    assert_eq!(whose(), false);
    let install = |args: &[&str]| {
        let done = place
            .command(&[&["service", "install"], args].concat())
            .output()
            .unwrap();
        assert!(done.status.success(), "{done:?}");
    };
    install(&["--from-app"]);
    assert_eq!(whose(), true);
    // What the helper of an update runs.
    install(&["--no-pairing-link"]);
    assert_eq!(whose(), true);
    // A person's own command takes the service over, and the app does not take it back.
    install(&[]);
    assert_eq!(whose(), false);
    install(&["--no-pairing-link"]);
    assert_eq!(whose(), false);
    place.service.stop().unwrap();
    install(&["--from-app"]);
    assert_eq!(whose(), false);
}

/// The helper alone, as the server starts it once the app was gone for ten minutes.
#[test]
fn an_app_that_is_gone_takes_its_service_with_it_and_leaves_the_data() {
    if no_manager() {
        return;
    }
    let place = Place::new("appgone");
    let (app, kind) = if cfg!(target_os = "macos") {
        (place.path("home/zerohead.app"), "mac_app")
    } else {
        (place.path("home/zerohead.AppImage"), "appimage")
    };
    std::fs::create_dir(&app).unwrap();
    place.json(&["service", "install", "--from-app", "--json"]);
    let said = json!({ "version": 1, "kind": kind, "path": app });
    std::fs::write(place.data().join("app.json"), said.to_string()).unwrap();
    let helper = || {
        let done = place.command(&["service", "app-gone"]).output().unwrap();
        assert!(done.status.success(), "{done:?}");
    };
    // As the server does each minute.
    assert_eq!(app_place::look(&place.data()), Seen::There);
    helper();
    assert_ne!(place.service.main_pid().unwrap(), 0, "the app is here");

    // Now as a job of its own, because it ends the service that starts it.
    std::fs::remove_dir(&app).unwrap();
    let env = [
        ("HOME", place.path("home").into()),
        ("PATH", std::env::var_os("PATH").unwrap()),
    ];
    let job = HelperCommand {
        program: place.installed(),
        args: zerohead_server::update::remover_args(&place.service, &place.data()),
        env: env.map(|(name, value)| (name.to_owned(), value)).to_vec(),
        log: Some(place.service.remover_log_file(&place.data())),
    };
    place.service.start_remover(&job).unwrap();
    let started = std::time::Instant::now();
    while unit_file(&place).exists() || place.installed().exists() {
        let log = std::fs::read_to_string(job.log.as_ref().unwrap());
        assert!(started.elapsed().as_secs() < 90, "not removed: {log:?}");
        std::thread::sleep(std::time::Duration::from_millis(200));
    }
    assert_eq!(place.service.main_pid().unwrap(), 0);
    assert!(place.data().join("instance.sqlite").is_file());
    assert!(!place.data().join("app.json").exists());
}

/// Everything that a server made, and nothing else.
#[test]
fn the_data_goes_only_when_it_is_asked_for() {
    if no_manager() {
        return;
    }
    let place = Place::new("data");
    let delete = [
        "service",
        "uninstall",
        "--from-app",
        "--delete-data",
        "--json",
    ];
    place.json(&["service", "install", "--from-app", "--json"]);
    drop(
        Store::open(place.data())
            .unwrap()
            .create_company("Acme")
            .unwrap(),
    );
    // Not without the app's own way of removing, and not from inside an agent's run.
    let plain = place.command(&["service", "uninstall", "--delete-data"]);
    assert!(!{ plain }.output().unwrap().status.success());
    let mut inside = place.command(&delete);
    inside.env("ZEROHEAD_AGENT_SESSION", place.path("session"));
    assert_eq!(read(inside.output().unwrap()).1["ok"], false);
    // Another folder than the service's.
    let mut other = place.command(&delete);
    other.arg("--home").arg(place.path("home/other"));
    assert_eq!(read(other.output().unwrap()).1["ok"], false);
    assert!(place.data().join("instance.sqlite").is_file());

    place.json(&["service", "install", "--from-app", "--json"]);
    // Not zerohead's, and it does not make the folder a person's own.
    std::fs::write(place.data().join(".DS_Store"), "").unwrap();
    let removed = place.json(&delete);
    assert_eq!(removed["home"], place.data().display().to_string());
    assert_eq!(removed["left"], json!([".DS_Store"]));
    assert!(!unit_file(&place).exists() && !place.installed().exists());
    let left: Vec<_> = std::fs::read_dir(place.data())
        .unwrap()
        .map(|entry| entry.unwrap().file_name())
        .collect();
    assert_eq!(left, [".DS_Store"]);
}

fn unit_file(place: &Place) -> PathBuf {
    if cfg!(target_os = "macos") {
        return place.path(&format!(
            "home/Library/LaunchAgents/{}.plist",
            place.service.launchd_label()
        ));
    }
    PathBuf::from(std::env::var_os("XDG_RUNTIME_DIR").unwrap())
        .join("systemd/user")
        .join(format!("{}.service", place.service.name))
}
