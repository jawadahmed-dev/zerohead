//! Invoked from outside the app directory. The version of the service is a ceiling,
//! never evidence of a valid release. No service or database access in this process.
use semver::Version;
use std::io::{self, BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};
use zerohead_update::{Outcome, Updater, desktop};

/// Beside this helper: the folders it made, and the version that could not be put in place at the end.
const FOLDERS: &str = "app-update.folders";
const FAILED: &str = "app-update.failed";
/// There while the loader is to be seen. The app takes it away once it is drawn (`AppUpdates.kt`).
const LOADER: &str = "app-update.loader";
/// What the app copies beside itself, each with its version in front.
const COPIES: [&str; 2] = ["-zerohead-app-update", "-zerohead-page"];

/// An earlier helper can still be fetching, or waiting for its app to quit. The installer
/// knows exit 6. Never time out a move itself, only the wait to start.
fn wait_for_update(lock: &std::fs::File) -> io::Result<()> {
    let until = Instant::now() + Duration::from_secs(30);
    loop {
        match lock.try_lock() {
            Ok(()) => return Ok(()),
            Err(std::fs::TryLockError::Error(error)) => return Err(error),
            Err(std::fs::TryLockError::WouldBlock) => {
                if Instant::now() >= until {
                    std::process::exit(6);
                }
                std::thread::park_timeout(Duration::from_millis(100));
            }
        }
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut args = std::env::args_os().skip(1);
    let ceiling = args.next().ok_or("missing service version")?;
    // RunOnce starts in a system directory, not where the app copied us.
    let home = if ceiling == "--clean" {
        std::env::current_dir()?
    } else {
        std::env::current_exe()?
            .parent()
            .ok_or("missing helper directory")?
            .to_owned()
    };
    if home.file_name() != Some("zerohead-desktop".as_ref()) {
        return Err("unexpected update directory".into());
    }
    let lock = std::fs::File::options()
        .create(true)
        .truncate(false)
        .write(true)
        .open(home.join("app-update.lock"))?;
    let clean = ceiling == "--clean";
    let target = args.next();
    let all = clean && args.next().is_some_and(|word| word == "all");
    #[cfg(windows)]
    let uninstall = all && args.next().is_some_and(|word| word == "uninstall");
    if all
        || matches!(
            ceiling.to_str(),
            Some("--setup-begin" | "--setup-undo" | "--setup")
        )
    {
        wait_for_update(&lock)?;
    } else if clean {
        lock.try_lock()?;
    } else {
        lock.lock()?;
    }
    #[cfg(windows)]
    if let Some(step @ ("--repair" | "--setup-begin" | "--setup-undo" | "--setup")) =
        ceiling.to_str()
    {
        return windows_step(step, target);
    }
    // Its folder looks like one of an update that is over. The app can be opened while it unpacks.
    #[cfg(windows)]
    if !uninstall && setup_runs(&home) {
        println!("nothing");
        return Ok(());
    }
    if clean {
        if let Some(path) = target {
            let app = PathBuf::from(path);
            // After a removal the app can be gone already, and what was fetched for it goes all the same.
            let gone =
                all && cfg!(target_os = "linux") && app.is_absolute() && !app.try_exists()?;
            if !gone && let Err(error) = validate(&app) {
                if all {
                    desktop::clean_elsewhere(&home.join(FOLDERS), true)?;
                }
                return Err(error);
            }
            if all {
                remove_downloads(&home, &app)?;
            } else {
                desktop::clean(&app, env!("CARGO_PKG_VERSION"))?;
                desktop::clean_elsewhere(&home.join(FOLDERS), false)?;
            }
        }
        for entry in std::fs::read_dir(&home)?.flatten() {
            let name = entry.file_name();
            let Some(name) = name.to_str() else { continue };
            let copy = name
                .strip_suffix(std::env::consts::EXE_SUFFIX)
                .and_then(|name| COPIES.iter().find_map(|copy| name.strip_suffix(copy)));
            if let Some(version) = copy
                && (all || version != env!("CARGO_PKG_VERSION"))
                && Version::parse(version).is_ok()
            {
                let _ = std::fs::remove_file(entry.path());
            }
        }
        if all {
            let _ = std::fs::remove_file(home.join(LOADER));
        }
        return Ok(());
    }
    let ceiling = Version::parse(ceiling.to_str().ok_or("invalid version")?)?;
    let updater = Updater::new(env!("CARGO_PKG_VERSION"))?
        .desktop()
        .noting(home.join(FOLDERS));
    // The app knows these words (`AppUpdates.kt`). `trying` is followed by one more line, and the others are
    // the last. No line at all is a try that failed.
    let release = match updater.check() {
        Outcome::Available(release) if release.version() <= &ceiling => release,
        _ => {
            println!("nothing");
            return Ok(());
        }
    };
    let version = release.version();
    let Some(path) = target else {
        println!("package {version}");
        return Ok(());
    };
    let app = PathBuf::from(path);
    // What the app counted of an earlier version is no reason against this one, so it names the version.
    let before = args.next().and_then(|word| word.into_string().ok());
    let before = before.as_deref().unwrap_or_default();
    if before == format!("skip={version}") {
        println!("cannot {version} tried");
        return Ok(());
    }
    let last = before == format!("last={version}");
    if let Err(error) = validate(&app) {
        println!("cannot {version} copy");
        return Err(error);
    }
    if let Some(obstacle) = desktop::obstacle(&app) {
        println!("cannot {version} {obstacle}");
        return Ok(());
    }
    let staged = updater.fetch_app(&release, &app).and_then(|_| {
        // From here on it counts, and not while it was fetched: a slow line is not the version's fault.
        println!("trying {version}");
        updater.stage_app(&release, &app)
    });
    let staged = match staged {
        Ok(staged) => staged,
        Err(error) if desktop::no_room(&error) => {
            let _ = desktop::discard(&app);
            println!("cannot {version} space");
            return Err(error.into());
        }
        Err(error) if desktop::cut_off(&error) => {
            println!("nothing");
            return Err(error.into());
        }
        Err(error) => {
            // The app gives this version up after its last try, so nothing of it is needed any more.
            if last {
                desktop::discard(&app)?;
            }
            println!("cannot {version} work");
            return Err(error.into());
        }
    };
    println!("ready {version}");
    io::stdout().flush()?;
    let answer = answer(BufReader::new(io::stdin().take(32)), || show_loader(&home))?;
    match answer {
        Answer::Remove => {
            drop(staged);
            remove_downloads(&home, &app)?;
            return Ok(());
        }
        Answer::Nothing => return Ok(()),
        Answer::Quit | Answer::Restart | Answer::Hidden => {}
    }
    #[cfg(windows)]
    let result = arrange_repair(staged.directory()).and_then(|()| staged.replace());
    #[cfg(not(windows))]
    let result = staged.replace();
    if result.is_err() {
        // The app has closed, so its next start counts this and says it.
        let _ = std::fs::write(home.join(FAILED), version.to_string());
    }
    #[cfg(windows)]
    if desktop::launcher(&app).is_file() {
        forget_repair();
        if result.is_ok() {
            let _ = registry()
                .args([
                    "add",
                    r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead",
                    "/v",
                    "DisplayVersion",
                    "/d",
                    &release.version().to_string(),
                    "/reg:64",
                    "/f",
                ])
                .status();
        }
    }
    if matches!(answer, Answer::Restart | Answer::Hidden) {
        // On failure this starts the restored copy. Do not pass the helper's pipe on.
        let mut command = Command::new(desktop::launcher(&app));
        // The app hands this folder on to what it opens, and it must not be one that is moved.
        #[cfg(windows)]
        if let Some(home) = std::env::var_os("USERPROFILE") {
            command.current_dir(home);
        }
        // It was in the tray, and an update is no reason to bring its window up.
        if answer == Answer::Hidden {
            command.arg("--hidden");
        }
        command
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        if let Err(error) = command.spawn() {
            let _ = std::fs::remove_file(home.join(LOADER));
            return Err(error.into());
        }
    }
    result?;
    Ok(())
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Answer {
    Quit,
    Restart,
    Hidden,
    Remove,
    Nothing,
}

/// What the app says, which holds only once it has closed: EOF comes after all the JVM shutdown hooks,
/// including the draft writer. A restart is said before that, so `loader` is there when the window goes.
fn answer(mut app: impl BufRead, loader: impl FnOnce()) -> io::Result<Answer> {
    let mut said = String::new();
    app.read_line(&mut said)?;
    if said == "restart\n" {
        loader();
    }
    app.read_to_string(&mut said)?;
    // A line that was cut off is no answer.
    Ok(match said.rsplit_terminator('\n').next() {
        _ if !said.ends_with('\n') => Answer::Nothing,
        Some("quit") => Answer::Quit,
        Some("restart") => Answer::Restart,
        Some("hidden") => Answer::Hidden,
        Some("remove") => Answer::Remove,
        _ => Answer::Nothing,
    })
}

/// The small window between the old app and the new one. An update never waits for it or fails with it.
fn show_loader(home: &Path) {
    let program = home.join(format!(
        "{}-zerohead-page{}",
        env!("CARGO_PKG_VERSION"),
        std::env::consts::EXE_SUFFIX
    ));
    let mark = home.join(LOADER);
    if !program.is_file() || std::fs::write(&mark, "").is_err() {
        return;
    }
    let started = Command::new(program)
        .arg("--updating")
        .arg(&mark)
        .current_dir(home)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn();
    if started.is_err() {
        let _ = std::fs::remove_file(mark);
    }
}

fn remove_downloads(home: &Path, app: &Path) -> io::Result<()> {
    let here = desktop::discard(app);
    desktop::clean_elsewhere(&home.join(FOLDERS), true)?;
    here
}

fn validate(app: &Path) -> Result<(), Box<dyn std::error::Error>> {
    #[cfg(windows)]
    if app != windows_app()? {
        return Err("unexpected installation directory".into());
    }
    if !app.is_absolute() || app.is_symlink() {
        return Err("unexpected app path".into());
    }
    if cfg!(target_os = "linux") {
        let mut header = [0; 11];
        std::fs::File::open(app)?.read_exact(&mut header)?;
        if &header[8..] != b"AI\x02" || !desktop::is_ours(app)? {
            return Err("not the AppImage of zerohead".into());
        }
    } else {
        let helper = if cfg!(windows) {
            "app/resources/zerohead-app-update.exe"
        } else {
            "Contents/app/resources/zerohead-app-update"
        };
        if std::fs::read(app.join(helper))? != std::fs::read(std::env::current_exe()?)? {
            return Err("not this installation".into());
        }
    }
    Ok(())
}

#[cfg(windows)]
const RUN_ONCE: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\RunOnce";

/// Windows deletes a value with a `!` only after its command has run, so a login that is cut short does not
/// lose the repair. An earlier version wrote it without.
#[cfg(windows)]
const REPAIR: [&str; 2] = ["!zerohead-repair", "zerohead-repair"];

/// The setup program holds this file open from its start to its end (`bundle/installer.nsi`), so nobody else
/// can open it to write.
#[cfg(windows)]
fn setup_runs(home: &Path) -> bool {
    let lock = home.join("setup.lock");
    lock.is_file() && std::fs::File::options().append(true).open(lock).is_err()
}

#[cfg(windows)]
fn windows_app() -> io::Result<PathBuf> {
    Ok(PathBuf::from(
        std::env::var_os("LOCALAPPDATA").ok_or_else(|| io::Error::other("no local app data"))?,
    )
    .join("Programs")
    .join("zerohead-desktop"))
}

#[cfg(windows)]
fn registry() -> Command {
    use std::os::windows::process::CommandExt;
    let mut command = Command::new("reg.exe");
    command.stdout(Stdio::null()).creation_flags(0x08000000); // CREATE_NO_WINDOW
    command
}

/// What the setup program and the next login after a cut need. The setup is bundle/installer.nsi.
#[cfg(windows)]
fn windows_step(
    step: &str,
    word: Option<std::ffi::OsString>,
) -> Result<(), Box<dyn std::error::Error>> {
    use std::os::windows::process::CommandExt;
    let app = windows_app()?;
    match step {
        "--repair" => {
            desktop::repair(&app, &PathBuf::from(word.ok_or("missing working folder")?))?;
            // The setup can have been cut short before it told Windows about the new app.
            if desktop::registers(&app) {
                // NSIS takes the folder only without quotes and as the last word.
                Command::new(app.join("uninstall.exe"))
                    .args(["/S", "/REGISTER"])
                    .raw_arg(format!("_?={}", app.display()))
                    .status()?;
            }
        }
        "--setup-begin" => match desktop::setup::begin(&app) {
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => std::process::exit(7),
            result => result?,
        },
        // A pending repair may belong to an earlier update. Only forget it after registration.
        "--setup-undo" => desktop::setup::undo(&app)?,
        _ => {
            let version = word.ok_or("missing version")?;
            let version = version.to_str().ok_or("invalid version")?;
            match desktop::setup::finish(&app, version, arrange_repair) {
                // The setup says these two in different words.
                Ok(false) => std::process::exit(2),
                // The login looks again until the setup has told Windows about the app.
                Ok(true) => {}
                Err(error) => {
                    if desktop::launcher(&app).is_file() {
                        forget_repair();
                    }
                    return Err(error.into());
                }
            }
        }
    }
    Ok(())
}

#[cfg(windows)]
fn forget_repair() {
    for name in REPAIR {
        let _ = registry()
            .args(["delete", RUN_ONCE, "/v", name, "/f"])
            .stderr(Stdio::null())
            .status();
    }
}

#[cfg(windows)]
fn arrange_repair(dir: &Path) -> io::Result<()> {
    let exe = std::env::current_exe()?;
    let command = format!(r#""{}" --repair "{}""#, exe.display(), dir.display());
    if command.encode_utf16().count() > 259
        || !registry()
            .args([
                "add", RUN_ONCE, "/v", REPAIR[0], "/t", "REG_SZ", "/d", &command, "/f",
            ])
            .status()?
            .success()
    {
        return Err(io::Error::other("could not arrange recovery"));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;

    #[test]
    fn the_loader_comes_only_with_a_restart_that_was_seen() {
        for (said, meant, loads) in [
            ("quit\n", Answer::Quit, false),
            ("restart\n", Answer::Restart, true),
            ("hidden\n", Answer::Hidden, false),
            ("remove\n", Answer::Remove, false),
            // zerohead is removed while the app goes: nothing may be put in place then.
            ("restart\nremove\n", Answer::Remove, true),
            ("", Answer::Nothing, false),
            ("quit", Answer::Nothing, false),
            ("rubbish\n", Answer::Nothing, false),
        ] {
            let loaded = Cell::new(false);
            let answer = answer(said.as_bytes(), || loaded.set(true)).unwrap();
            assert_eq!((answer, loaded.get()), (meant, loads), "{said:?}");
        }
    }

    /// The app is still open when it says so, and closes only after this.
    #[test]
    fn the_loader_does_not_wait_for_the_app_to_close() {
        let (app, mut end) = io::pipe().unwrap();
        let (tell, told) = std::sync::mpsc::channel();
        let helper =
            std::thread::spawn(move || answer(BufReader::new(app), || tell.send(()).unwrap()));
        end.write_all(b"restart\n").unwrap();
        told.recv_timeout(Duration::from_secs(10)).unwrap();
        assert!(!helper.is_finished());
        drop(end);
        assert_eq!(helper.join().unwrap().unwrap(), Answer::Restart);
    }
}
