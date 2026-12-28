//! Where a service set up by the desktop app finds programs (`plan/55` §3). An app opened from
//! Finder or a menu gets a bare `PATH`, so Claude Code from Homebrew or nvm would never be found:
//! on macOS and Linux the login shell is asked for the `PATH` a terminal has. Windows gives every
//! program the user's own `PATH`, so nothing is asked there.

use std::ffi::{OsStr, OsString};
use std::path::{Path, PathBuf};
#[cfg(unix)]
use std::time::Duration;

/// How long the login shell may take. Some set-ups (nvm, conda) need a few seconds.
#[cfg(unix)]
const SHELL_LIMIT: Duration = Duration::from_secs(10);

/// The `PATH` a terminal of this user has. `None` when their shell cannot be asked, does not
/// answer in time, or has none; that is no error.
#[cfg(unix)]
pub fn login_shell_path() -> Option<OsString> {
    let shell = PathBuf::from(std::env::var_os("SHELL")?);
    shell
        .is_absolute()
        .then(|| ask_shell(&shell, SHELL_LIMIT))
        .flatten()
}

/// Runs `shell` as an interactive login shell, so that it reads every file a terminal's does, and
/// takes the `PATH` from between two marks: those files may print anything. The shell gets a
/// session of its own: without a terminal it cannot stop to ask for one, and it is ended with
/// what it started.
#[cfg(unix)]
fn ask_shell(shell: &Path, limit: Duration) -> Option<OsString> {
    use std::process::Stdio;

    use process_wrap::tokio::{CommandWrap, KillOnDrop, ProcessSession};
    use tokio::io::AsyncReadExt as _;

    let mark = format!("zerohead-path-{}", std::process::id());
    let mut command = tokio::process::Command::new(shell);
    command
        .arg("-ilc")
        .arg(format!("printf '\\n<{mark}>%s</{mark}>\\n' \"$PATH\""))
        // Plugins that would wait for an answer or start a program that never ends.
        .env("DISABLE_AUTO_UPDATE", "true")
        .env("ZSH_TMUX_AUTOSTART", "false")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    let mut command = CommandWrap::from(command);
    command.wrap(KillOnDrop).wrap(ProcessSession);
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .ok()?;
    runtime.block_on(async {
        let mut child = command.spawn().ok()?;
        let mut stdout = child.stdout().take()?;
        let mut said = Vec::new();
        let answer = tokio::time::timeout(limit, async {
            let mut piece = [0u8; 4096];
            loop {
                // Not until the end: a program the shell started may keep the output open.
                if let Some(path) = between_marks(&said, &mark) {
                    return Some(path);
                }
                match stdout.read(&mut piece).await {
                    Ok(read) if read > 0 && said.len() < 1024 * 1024 => {
                        said.extend_from_slice(&piece[..read]);
                    }
                    _ => return None,
                }
            }
        })
        .await;
        let _ = child.start_kill();
        let _ = tokio::time::timeout(Duration::from_secs(1), child.wait()).await;
        answer.ok().flatten()
    })
}

#[cfg(unix)]
fn between_marks(said: &[u8], mark: &str) -> Option<OsString> {
    use std::os::unix::ffi::OsStrExt as _;
    let find = |from: usize, what: &str| {
        let found = said[from..]
            .windows(what.len())
            .position(|piece| piece == what.as_bytes());
        found.map(|at| from + at)
    };
    let open = format!("<{mark}>");
    let start = find(0, &open)? + open.len();
    let end = find(start, &format!("</{mark}>"))?;
    (end > start).then(|| OsStr::from_bytes(&said[start..end]).to_owned())
}

/// One `PATH` from several, first come first, each folder once. Left out: what means nothing to a
/// service or cannot be written into one (a relative folder, one that is not UTF-8 or holds a
/// control character), and every folder under `not_under` (an AppImage's own, gone when it ends).
pub fn merge(paths: &[Option<OsString>], not_under: Option<&Path>) -> OsString {
    let mut folders: Vec<PathBuf> = Vec::new();
    for folder in paths.iter().flatten().flat_map(std::env::split_paths) {
        let usable = folder.is_absolute()
            && folder
                .to_str()
                .is_some_and(|text| !text.chars().any(char::is_control))
            && !not_under.is_some_and(|root| folder.starts_with(root));
        if usable && !folders.contains(&folder) {
            folders.push(folder);
        }
    }
    std::env::join_paths(folders).unwrap_or_default()
}

/// The `git` a program with this `PATH` starts. On a Mac without Apple's developer tools
/// `/usr/bin/git` is only a stand-in that opens a dialog, so that one is not Git.
pub fn find_git(path: &OsStr) -> Option<PathBuf> {
    let git = first_program(path, if cfg!(windows) { "git.exe" } else { "git" })?;
    (!cfg!(target_os = "macos") || git != Path::new("/usr/bin/git") || developer_tools())
        .then_some(git)
}

fn first_program(path: &OsStr, name: &str) -> Option<PathBuf> {
    std::env::split_paths(path)
        .filter(|folder| folder.is_absolute())
        .map(|folder| folder.join(name))
        .find(|file| {
            std::fs::metadata(file).is_ok_and(|meta| {
                #[cfg(unix)]
                let runs =
                    std::os::unix::fs::PermissionsExt::mode(&meta.permissions()) & 0o111 != 0;
                #[cfg(not(unix))]
                let runs = true;
                meta.is_file() && runs
            })
        })
}

/// Whether Apple's developer tools are installed with a Git in them. `xcode-select -p` only names
/// their folder: it opens no dialog, as running the stand-in `git` would.
fn developer_tools() -> bool {
    std::process::Command::new("/usr/bin/xcode-select")
        .arg("-p")
        .stdin(std::process::Stdio::null())
        .output()
        .is_ok_and(|output| {
            let folder = String::from_utf8_lossy(&output.stdout);
            output.status.success() && Path::new(folder.trim()).join("usr/bin/git").is_file()
        })
}

#[cfg(all(test, unix))]
mod tests {
    use std::os::unix::fs::PermissionsExt as _;
    use std::time::Instant;

    use super::*;

    fn program(file: &Path, text: &str) {
        std::fs::write(file, text).unwrap();
        std::fs::set_permissions(file, std::fs::Permissions::from_mode(0o755)).unwrap();
    }

    /// A shell that does `before`, then what it was asked, with this `PATH`.
    fn shell(dir: &Path, before: &str) -> PathBuf {
        let file = dir.join("shell");
        program(
            &file,
            &format!(
                "#!/bin/sh\n[ \"$1\" = -ilc ] || exit 9\n{before}\nPATH='/a b:/opt/x'\neval \"$2\"\n"
            ),
        );
        file
    }

    #[test]
    fn the_shells_path_is_read_from_among_what_its_files_print() {
        let dir = tempfile::tempdir().unwrap();
        let noisy = shell(dir.path(), "printf '<welcome> \\377 back'; echo oops >&2");
        assert_eq!(
            ask_shell(&noisy, SHELL_LIMIT),
            Some(OsString::from("/a b:/opt/x"))
        );
    }

    #[test]
    fn a_program_that_keeps_the_output_open_does_not_hold_up_the_answer() {
        let dir = tempfile::tempdir().unwrap();
        let started = Instant::now();
        let leaves_one = shell(dir.path(), "sleep 60 &");
        assert!(ask_shell(&leaves_one, Duration::from_secs(30)).is_some());
        assert!(started.elapsed() < Duration::from_secs(25));
    }

    #[test]
    fn a_shell_that_hangs_fails_or_is_missing_is_no_answer() {
        let dir = tempfile::tempdir().unwrap();
        let hangs = shell(dir.path(), "sleep 60");
        let started = Instant::now();
        assert_eq!(ask_shell(&hangs, Duration::from_millis(300)), None);
        assert!(started.elapsed() < Duration::from_secs(20));
        assert_eq!(ask_shell(&shell(dir.path(), "exit 3"), SHELL_LIMIT), None);
        assert_eq!(ask_shell(&dir.path().join("none"), SHELL_LIMIT), None);
    }

    #[test]
    fn paths_are_merged_in_order_without_doubles_or_folders_of_no_use() {
        let path = |text: &str| Some(OsString::from(text));
        assert_eq!(
            merge(
                &[
                    path("/shell:/usr/bin::rel/bin:."),
                    None,
                    path("/kept:/usr/bin:/tmp/.mount_x/usr/bin:/shell/"),
                    path("/usr/bin:/bin:/a\nb"),
                ],
                Some(Path::new("/tmp/.mount_x")),
            ),
            OsString::from("/shell:/usr/bin:/kept:/bin")
        );
        assert_eq!(merge(&[None], None), OsString::new());
    }

    #[test]
    fn the_first_git_that_can_run_is_the_one() {
        let dir = tempfile::tempdir().unwrap();
        let folder = |name: &str| {
            let folder = dir.path().join(name);
            std::fs::create_dir(&folder).unwrap();
            folder
        };
        let (none, plain, one, two) = (
            folder("none"),
            folder("plain"),
            folder("one"),
            folder("two"),
        );
        std::fs::write(plain.join("git"), "").unwrap();
        for at in [&one, &two] {
            program(&at.join("git"), "#!/bin/sh\n");
        }
        let path = std::env::join_paths([&none, &plain, &one, &two]).unwrap();
        assert_eq!(find_git(&path), Some(one.join("git")));
        assert_eq!(find_git(none.as_os_str()), None);
        assert_eq!(find_git(OsStr::new("")), None);
    }
}
