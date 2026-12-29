//! What the desktop app asks of this program (`plan/55` §3 and §13): `service status --json`,
//! `service install --from-app --json`, `service uninstall --from-app --json` and `pair --json`.
//! The app runs the copy it carries. With `--from-app` that copy puts itself where
//! `site/public/install.sh` and `install.ps1` put the program, so the app and the commands are two
//! doors to one install. Nothing here opens a database but `pair`, and that one is asked of the
//! installed program.

use std::ffi::OsString;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, anyhow, bail};
use semver::Version;
use serde_json::{Value, json};
use zerohead_core::update::UpdatePhase;
use zerohead_runner::platform::service::{InstalledCommand, Service, ServiceCommand, ServiceState};
use zerohead_runner::platform::{app_place, program, search_path, user_path};
use zerohead_store::Store;
use zerohead_update::{DOWNLOAD_FILE, NEW_FILE, PREVIOUS_FILE, PROGRAM_FILE};

use crate::delete_data;
use crate::service::{self, How, Wanted};

/// How long a program may take to say its version. Windows and macOS check a new one first.
const VERSION_LIMIT: Duration = Duration::from_secs(30);
/// How long an update that is on its way gets before this program goes on without it.
const UPDATE_LIMIT: Duration = Duration::from_secs(120);

/// Runs a command that writes for a person to stdout, or with `json` to stderr, so that the last
/// line of stdout is its answer.
pub fn said(json: bool, work: impl FnOnce(&mut dyn Write) -> Result<Value>) -> Result<()> {
    if json {
        answer(work(&mut std::io::stderr()))
    } else {
        work(&mut std::io::stdout()).map(drop)
    }
}

/// Prints the answer as one line. A failure is `{"ok":false,"error":"…"}` and exit code 1.
pub fn answer(result: Result<Value>) -> Result<()> {
    let failed = result.is_err();
    let value = result.unwrap_or_else(|error| {
        eprintln!("Error: {}", crate::owner::safe_lines(&format!("{error:?}")));
        json!({ "ok": false, "error": sentence(&format!("{error:#}")) })
    });
    let mut out = std::io::stdout();
    writeln!(out, "{value}")?;
    out.flush()?;
    if failed {
        std::process::exit(1);
    }
    Ok(())
}

/// An error as a sentence for a person: a capital first and a full stop last. A name such as
/// `zerohead` keeps its own spelling.
fn sentence(error: &str) -> String {
    let error = error.trim();
    let mut text = match error.chars().next() {
        Some(first) if !error.starts_with("zerohead") => {
            first.to_uppercase().collect::<String>() + &error[first.len_utf8()..]
        }
        _ => error.to_owned(),
    };
    if !text.ends_with(['.', '!', '?', '`']) {
        text.push('.');
    }
    text
}

/// `pair --json`.
pub fn pair(home: &Path, port: u16) -> Result<Value> {
    let lifetime = zerohead_server::PAIRING_CODE_LIFETIME;
    let code = Store::open(home)?.create_pairing_code(lifetime)?;
    Ok(json!({
        "ok": true,
        "url": super::pairing_url(port, &code),
        "code": code,
        "port": port,
        "expires_in_s": lifetime.as_secs(),
    }))
}

/// Where `install.sh` and `install.ps1` put the program.
fn usual_folder() -> Result<PathBuf> {
    let variable = |name: &str| {
        std::env::var_os(name)
            .filter(|value| !value.is_empty())
            .map(PathBuf::from)
    };
    let folder = match variable("ZEROHEAD_INSTALL_DIR") {
        Some(folder) => folder,
        None if cfg!(windows) => variable("LOCALAPPDATA")
            .context("LOCALAPPDATA is not set")?
            .join("Programs")
            .join("zerohead"),
        None => variable("HOME")
            .context("HOME is not set")?
            .join(".local")
            .join("bin"),
    };
    Ok(std::path::absolute(folder)?)
}

/// A program that runs and says it is zerohead.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Program {
    path: PathBuf,
    version: Version,
}

fn program_at(path: PathBuf) -> Option<Program> {
    if !path.is_file() {
        return None;
    }
    let said = zerohead_update::program_says(&path, VERSION_LIMIT)?;
    let version = Version::parse(said.strip_prefix("zerohead ")?).ok()?;
    Some(Program { path, version })
}

/// `service status --json`. Reads the service, the port and the programs, and no database.
pub fn status(service: &Service, wanted: &Wanted) -> Result<Value> {
    let installed = service.installed()?;
    let unit = service::unit_settings(service)?.unwrap_or_default();
    let (home, bind, port, _) = service::resolve(wanted, &unit);
    let (state, reason, running) = match service.state()? {
        ServiceState::Installed { active, .. } => ("installed", None, active == "active"),
        ServiceState::NoManager { reason, .. } => ("no_manager", Some(reason), false),
        ServiceState::NotInstalled => match Service::manager() {
            Ok(()) => ("not_installed", None, false),
            Err(reason) => ("no_manager", Some(reason), false),
        },
    };
    let answers = super::health(super::local_address(bind, port))
        .and_then(|body| serde_json::from_str::<Value>(&body).ok())
        .and_then(|health| Some(health.get("version")?.as_str()?.to_owned()));
    let program = program_at(usual_folder()?.join(PROGRAM_FILE));
    let runs = installed.as_ref().and_then(|installed| match &program {
        Some(usual) if same_file(&usual.path, &installed.program) => Some(usual.clone()),
        _ => program_at(installed.program.clone()),
    });
    let named = |program: Program| {
        json!({
            "path": program.path.display().to_string(),
            "version": program.version.to_string(),
        })
    };
    let git = search_path::find_git(&service_path(installed.as_ref()));
    Ok(json!({
        "ok": true,
        "version": zerohead_core::version(),
        "service": state,
        "reason": reason.as_deref().map(sentence),
        "running": running,
        "ours": running && service::ours(service, port)?,
        "from_app": installed.as_ref().is_some_and(|installed| installed.from_app),
        "answers": answers,
        "address": format!("http://localhost:{port}"),
        "port": port,
        "home": std::path::absolute(home)?.display().to_string(),
        "program": program.map(named),
        // What the service runs, which can be in another folder.
        "runs": runs.map(named),
        "git": {
            "found": git.is_some(),
            "path": git.map(|git| git.display().to_string()),
        },
    }))
}

/// The `PATH` the service has, or the one it would get.
fn service_path(installed: Option<&InstalledCommand>) -> OsString {
    if cfg!(windows) {
        return user_path::current()
            .or_else(|| std::env::var_os("PATH"))
            .unwrap_or_default();
    }
    match installed.and_then(|installed| installed.path.clone()) {
        Some(path) => path,
        None => wanted_path(None).all,
    }
}

/// The `PATH` for the service: what a terminal has, then what the service had, then this
/// process's. On Windows a service gets the user's own, whatever is given here.
fn wanted_path(installed: Option<&InstalledCommand>) -> Paths {
    let own = std::env::var_os("PATH");
    #[cfg(windows)]
    {
        let _ = installed;
        Paths {
            needed: None,
            all: own.unwrap_or_default(),
        }
    }
    #[cfg(not(windows))]
    {
        // An AppImage's own folders are gone when the app is closed.
        let mounted = std::env::var_os("APPDIR").map(PathBuf::from);
        let merge = |paths: &[Option<OsString>]| search_path::merge(paths, mounted.as_deref());
        let login = search_path::login_shell_path();
        let had = installed.and_then(|installed| installed.path.clone());
        Paths {
            needed: Some(merge(&[login.clone(), had.clone()])),
            all: merge(&[login, had, own]),
        }
    }
}

struct Paths {
    /// What the service cannot do without: a running one is started again only for this.
    needed: Option<OsString>,
    all: OsString,
}

/// `service install --from-app`: the program in its usual folder, then the service that runs it.
/// It never goes back to an older version, and it restarts nothing that is already as it should be:
/// a restart ends the runs that are going.
pub fn install(service: &Service, wanted: &Wanted, out: &mut dyn Write) -> Result<()> {
    let unit = service::unit_settings(service)?.unwrap_or_default();
    let (home, bind, port, _) = service::resolve(wanted, &unit);
    let home = std::path::absolute(home)?;
    // The app is here, so nobody goes on removing the service because it was gone. What was removed
    // already is put back below.
    let _ = service.stop_remover();
    wait_for_update(service, &home, out)?;

    let installed = service.installed()?;
    let running = is_running(service)?;
    let own = own_program()?;
    let usual = program_at(usual_folder()?.join(PROGRAM_FILE));
    let elsewhere = installed
        .as_ref()
        .map(|installed| installed.program.clone())
        .filter(|path| !same_file(path, &own.path))
        .filter(|path| {
            usual
                .as_ref()
                .is_none_or(|usual| !same_file(path, &usual.path))
        })
        .and_then(program_at);
    let choice = choose(own, usual, elsewhere, running);
    let (program, moved) = match choice {
        Choice::LeaveToUpdater { version } => {
            writeln!(
                out,
                "zerohead {version} runs already. It updates itself when no agent is at work."
            )?;
            return Ok(());
        }
        Choice::Use(program) => (program, false),
        Choice::Place(source) => {
            let address = super::local_address(bind, port);
            if !service::ours(service, port)? && super::health(address).is_some() {
                bail!(taken(port));
            }
            (place(&source, &usual_folder()?, out)?, true)
        }
    };
    if user_path::add(&usual_folder()?)? {
        writeln!(out, "Added {} to your PATH.", usual_folder()?.display())?;
    }

    let paths = wanted_path(installed.as_ref());
    let command = service::command_for(
        service,
        program.path.clone(),
        paths.needed,
        (&home, bind, port),
    );
    if !moved
        && running
        && service::ours(service, port)?
        && installed
            .as_ref()
            .is_some_and(|installed| runs(installed, &command))
    {
        writeln!(out, "zerohead {} runs already.", program.version)?;
        return Ok(());
    }
    if !service::ours(service, port)? && super::health(super::local_address(bind, port)).is_some() {
        bail!(taken(port));
    }
    // Only a service that the app sets up itself is the app's: one that a command made, or an
    // older version of the app, stays as it is.
    let from_app = !cfg!(windows)
        && installed
            .as_ref()
            .is_none_or(|installed| installed.from_app);
    let how = How {
        from_app,
        no_pairing_link: true,
    };
    service::install_program(service, wanted, program.path, Some(paths.all), how, out)
}

fn taken(port: u16) -> String {
    format!(
        "Something else already answers at http://localhost:{port}, so zerohead could not start there. Stop it, then try again."
    )
}

fn is_running(service: &Service) -> Result<bool> {
    Ok(matches!(service.state()?, ServiceState::Installed { ref active, .. } if active == "active"))
}

/// Whether the installed service already runs exactly this.
fn runs(installed: &InstalledCommand, command: &ServiceCommand) -> bool {
    let args = installed.args.iter().map(OsString::from);
    installed.program == command.program
        && args.eq(command.args.iter().cloned())
        // Windows keeps no PATH in the service.
        && (cfg!(windows) || installed.path == command.path)
}

/// This program, the one the app carries.
fn own_program() -> Result<Program> {
    let path = std::env::current_exe()
        .and_then(zerohead_runner::platform::canonicalize)
        .context("cannot find this program's own file")?;
    let version = Version::parse(zerohead_core::version()).context("cannot read this version")?;
    Ok(Program { path, version })
}

fn same_file(one: &Path, other: &Path) -> bool {
    let real = |path: &Path| zerohead_runner::platform::canonicalize(path);
    one == other || matches!((real(one), real(other)), (Ok(one), Ok(other)) if one == other)
}

#[derive(Debug, PartialEq, Eq)]
enum Choice {
    /// An older one runs. The updater replaces it once no agent is at work.
    LeaveToUpdater { version: Version },
    /// The usual folder has the program to run.
    Use(Program),
    /// This program has to be copied to the usual folder first.
    Place(Program),
}

/// What the service will run: the newest of this program, the one in the usual folder and the one
/// the service runs from another folder, because an older program refuses the data of a newer.
fn choose(
    own: Program,
    usual: Option<Program>,
    elsewhere: Option<Program>,
    running: bool,
) -> Choice {
    // The one that runs decides, not another copy beside it.
    if running
        && let Some(current) = elsewhere.as_ref().or(usual.as_ref())
        && current.version < own.version
    {
        return Choice::LeaveToUpdater {
            version: current.version.clone(),
        };
    }
    let newest = match elsewhere {
        Some(other) if other.version > own.version => other,
        _ => own,
    };
    match usual {
        Some(usual) if usual.version >= newest.version => Choice::Use(usual),
        _ => Choice::Place(newest),
    }
}

/// Copies `source` beside the program in `folder`, checks there that it runs, and only then puts
/// it in place, as `install.sh` and `install.ps1` do.
fn place(source: &Program, folder: &Path, out: &mut dyn Write) -> Result<Program> {
    std::fs::create_dir_all(folder)
        .with_context(|| format!("the folder {} could not be made", folder.display()))?;
    let new = folder.join(NEW_FILE);
    let target = folder.join(PROGRAM_FILE);
    let placed = (|| {
        copy_program(&source.path, &new)
            .with_context(|| format!("zerohead could not be copied to {}", folder.display()))?;
        if program_at(new.clone()).is_none_or(|copy| copy.version != source.version) {
            bail!(
                "zerohead {} does not run on this computer, so nothing was installed",
                source.version
            );
        }
        if cfg!(windows) && target.exists() {
            // A program that runs cannot be replaced there, only renamed.
            program::swap(&target, &new, &folder.join(PREVIOUS_FILE))
                .map_err(|error| anyhow!(error.error))
        } else {
            program::put_in_place(&new, &target).map_err(Into::into)
        }
        .with_context(|| format!("zerohead could not be put in {}", folder.display()))
    })();
    if let Err(error) = placed {
        let _ = std::fs::remove_file(&new);
        return Err(error);
    }
    writeln!(
        out,
        "Installed zerohead {} as {}.",
        source.version,
        target.display()
    )?;
    Ok(Program {
        path: target,
        version: source.version.clone(),
    })
}

/// Copies the bytes alone. `std::fs::copy` on a Mac also copies the mark of a downloaded file, and
/// macOS would then refuse to start the service.
fn copy_program(from: &Path, to: &Path) -> std::io::Result<()> {
    match std::fs::remove_file(to) {
        Err(error) if error.kind() != std::io::ErrorKind::NotFound => return Err(error),
        _ => {}
    }
    let mut options = std::fs::OpenOptions::new();
    options.write(true).create_new(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o755);
    let mut copy = options.open(to)?;
    std::io::copy(&mut std::fs::File::open(from)?, &mut copy)?;
    copy.sync_all()
}

/// An update's helper stops the service, changes the program and starts it again. Meddling then
/// would take the old program for a stopped one, so this waits for the end. A helper that died is
/// not waited for forever: the service is down, and setting it up again is what repairs it.
fn wait_for_update(service: &Service, home: &Path, out: &mut dyn Write) -> Result<()> {
    let started = Instant::now();
    let mut told = false;
    while update_in_progress(home) {
        if !told {
            writeln!(out, "zerohead is finishing an update. Waiting for it.")?;
            told = true;
        }
        if started.elapsed() > UPDATE_LIMIT {
            if is_running(service)? {
                bail!("zerohead is still finishing an update. Try again in a few minutes");
            }
            service.stop_helper()?;
            return Ok(());
        }
        std::thread::sleep(Duration::from_secs(1));
    }
    Ok(())
}

/// Only looks: a database that is missing, or of another version, says nothing.
pub fn update_in_progress(home: &Path) -> bool {
    home.join("instance.sqlite").is_file()
        && Store::open_read_only(home)
            .and_then(|store| store.update_state())
            .is_ok_and(|state| {
                matches!(
                    state.phase,
                    UpdatePhase::Restarting { .. } | UpdatePhase::Trial { .. }
                )
            })
}

/// `service uninstall --from-app`: the service, the installed program, what updates left beside it
/// and the `PATH` entry on Windows. Works when the program is already gone. Answers the data
/// folder, where only the two notes about where the app was go.
pub fn uninstall(service: &Service, home: &Path, out: &mut dyn Write) -> Result<PathBuf> {
    let home = uninstall_from(service, &usual_folder()?, home, out)?;
    service::say_kept(&home, out)?;
    Ok(home)
}

/// `service uninstall --from-app --delete-data`: the same, and then the data. Answers the folder
/// and what is left in it. A folder that may not be deleted from is refused before anything goes.
pub fn uninstall_with_data(
    service: &Service,
    wanted: &Wanted,
    out: &mut dyn Write,
) -> Result<(PathBuf, Vec<String>)> {
    crate::owner::require_owner()?;
    let home = std::path::absolute(&wanted.home)?;
    let used = service::unit_settings(service)?.and_then(|unit| unit.home);
    if let Some(used) = &used
        && wanted.home_given
        && !same_file(used, &home)
    {
        bail!(
            "the service {} keeps its data in {}, not in {}. Nothing was changed",
            service.name,
            used.display(),
            home.display()
        );
    }
    delete_data::check(used.as_deref().unwrap_or(&home))?;
    let home = uninstall_from(service, &usual_folder()?, &home, out)?;
    let left = delete_data::delete(&home)?;
    writeln!(out, "Deleted the data in {}.", home.display())?;
    for name in &left {
        writeln!(out, "Left there: {name}")?;
    }
    Ok((home, left))
}

/// The same for a program in `folder`.
pub fn uninstall_from(
    service: &Service,
    folder: &Path,
    home: &Path,
    out: &mut dyn Write,
) -> Result<PathBuf> {
    // An update on its way would install the service again.
    let _ = service.stop_helper();
    let home = service::uninstall(service, home, out)?;
    app_place::forget(&home);
    remove_program(folder, out)?;
    if user_path::remove(folder)? {
        writeln!(out, "Removed {} from your PATH.", folder.display())?;
    }
    if cfg!(windows) {
        // Only when nothing else is in it.
        let _ = std::fs::remove_dir(folder);
    }
    Ok(std::path::absolute(home)?)
}

fn remove_program(folder: &Path, out: &mut dyn Write) -> Result<()> {
    let target = folder.join(PROGRAM_FILE);
    // Windows may hold the program for a moment after its process ended.
    let started = Instant::now();
    loop {
        match std::fs::remove_file(&target) {
            Ok(()) => {
                writeln!(out, "Removed {}.", target.display())?;
                break;
            }
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => break,
            Err(_) if cfg!(windows) && started.elapsed() < Duration::from_secs(10) => {
                std::thread::sleep(Duration::from_millis(500));
            }
            Err(error) => {
                return Err(error).with_context(|| {
                    format!(
                        "the service was removed, but {} could not be deleted",
                        target.display()
                    )
                });
            }
        }
    }
    for name in LEFTOVERS {
        let _ = std::fs::remove_file(folder.join(name));
    }
    Ok(())
}

/// What `install.sh` and `install.ps1` remove beside the program.
const LEFTOVERS: [&str; 6] = [
    PREVIOUS_FILE,
    NEW_FILE,
    DOWNLOAD_FILE,
    ".zerohead.copy",
    ".zerohead.previous",
    ".zerohead.new",
];

#[cfg(test)]
mod tests {
    use super::*;

    fn program(path: &str, version: &str) -> Program {
        Program {
            path: path.into(),
            version: Version::parse(version).unwrap(),
        }
    }

    #[test]
    fn an_older_program_never_replaces_a_newer_one() {
        let own = || program("/app/zerohead", "0.34.0");
        let usual = |version| Some(program("/bin/zerohead", version));
        let other = |version| Some(program("/other/zerohead", version));
        for running in [false, true] {
            assert_eq!(choose(own(), None, None, running), Choice::Place(own()));
            for version in ["0.34.0", "0.100.0"] {
                assert_eq!(
                    choose(own(), usual(version), None, running),
                    Choice::Use(usual(version).unwrap())
                );
            }
        }
        // An older one that is stopped is replaced. One that runs is the updater's.
        assert_eq!(
            choose(own(), usual("0.9.0"), None, false),
            Choice::Place(own())
        );
        let left = |version| Choice::LeaveToUpdater {
            version: Version::parse(version).unwrap(),
        };
        assert_eq!(choose(own(), usual("0.9.0"), None, true), left("0.9.0"));
        assert_eq!(
            choose(own(), usual("0.34.0"), other("0.33.0"), true),
            left("0.33.0")
        );
        // The service runs a newer one from another folder: that one goes to the usual folder.
        for there in [None, usual("0.34.0")] {
            assert_eq!(
                choose(own(), there, other("0.35.0"), false),
                Choice::Place(other("0.35.0").unwrap())
            );
        }
        assert_eq!(
            choose(own(), usual("0.35.0"), other("0.33.0"), false),
            Choice::Use(usual("0.35.0").unwrap())
        );
    }

    #[test]
    fn an_error_reads_as_a_sentence() {
        for (error, said) in [
            ("the port is taken", "The port is taken."),
            ("zerohead does not run", "zerohead does not run."),
            ("Try again. ", "Try again."),
            ("", "."),
        ] {
            assert_eq!(sentence(error), said);
        }
    }

    #[test]
    fn a_service_that_already_runs_this_is_told_apart_from_one_that_does_not() {
        let service = Service::new("zerohead-test", true).unwrap();
        let bind = service::DEFAULT_BIND;
        let command = |port, path: &str| {
            service::command_for(
                &service,
                "/bin/zerohead".into(),
                Some(path.into()),
                (Path::new("/data"), bind, port),
            )
        };
        let one = command(5000, "/usr/bin");
        let installed = InstalledCommand {
            program: one.program.clone(),
            args: one
                .args
                .iter()
                .map(|arg| arg.to_str().unwrap().to_owned())
                .collect(),
            path: one.path.clone(),
            from_app: false,
        };
        assert!(runs(&installed, &one));
        assert!(!runs(&installed, &command(5001, "/usr/bin")));
        assert_eq!(runs(&installed, &command(5000, "/bin")), cfg!(windows));
    }
}
