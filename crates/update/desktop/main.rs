//! Invoked from outside the app directory. The version of the service is a ceiling,
//! never evidence of a valid release. No service or database access in this process.
use semver::Version;
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use zerohead_update::{Outcome, Updater, desktop};

/// Beside this helper: the folders it made, and the version that could not be put in place at the end.
const FOLDERS: &str = "app-update.folders";
const FAILED: &str = "app-update.failed";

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
    if ceiling == "--clean" {
        lock.try_lock()?;
    } else {
        lock.lock()?;
    }
    #[cfg(windows)]
    if let Some(step @ ("--repair" | "--setup-begin" | "--setup-undo" | "--setup")) =
        ceiling.to_str()
    {
        return windows_step(step, args.next());
    }
    // Its folder looks like one of an update that is over. The app can be opened while it unpacks.
    #[cfg(windows)]
    if setup_runs(&home) {
        println!("nothing");
        return Ok(());
    }
    if ceiling == "--clean" {
        if let Some(path) = args.next() {
            let app = PathBuf::from(path);
            let all = args.next().is_some_and(|word| word == "all");
            // After a removal the app can be gone already, and what was fetched for it goes all the same.
            let valid = validate(&app);
            if valid.is_ok() {
                if all {
                    desktop::discard(&app)?;
                } else {
                    desktop::clean(&app, env!("CARGO_PKG_VERSION"))?;
                }
            }
            if all || valid.is_ok() {
                desktop::clean_elsewhere(&home.join(FOLDERS), all)?;
            }
            valid?;
        }
        for entry in std::fs::read_dir(&home)?.flatten() {
            let name = entry.file_name();
            let Some(name) = name.to_str() else { continue };
            let suffix = if cfg!(windows) {
                "-zerohead-app-update.exe"
            } else {
                "-zerohead-app-update"
            };
            if let Some(version) = name.strip_suffix(suffix)
                && version != env!("CARGO_PKG_VERSION")
                && Version::parse(version).is_ok()
            {
                let _ = std::fs::remove_file(entry.path());
            }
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
    let Some(path) = args.next() else {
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
    // EOF comes after all the JVM shutdown hooks, including the draft writer.
    let mut answer = String::new();
    io::stdin().take(16).read_to_string(&mut answer)?;
    if answer == "remove\n" {
        drop(staged);
        desktop::discard(&app)?;
        desktop::clean_elsewhere(&home.join(FOLDERS), true)?;
        return Ok(());
    }
    if answer != "quit\n" && answer != "restart\n" {
        return Ok(());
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
    if answer == "restart\n" {
        // On failure this starts the restored copy. Do not pass the helper's pipe on.
        let mut command = Command::new(desktop::launcher(&app));
        // The app hands this folder on to what it opens, and it must not be one that is moved.
        #[cfg(windows)]
        if let Some(home) = std::env::var_os("USERPROFILE") {
            command.current_dir(home);
        }
        command
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()?;
    }
    result?;
    Ok(())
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
        "--setup-begin" => desktop::setup::begin(&app)?,
        "--setup-undo" => {
            desktop::setup::undo(&app)?;
            forget_repair();
        }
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
