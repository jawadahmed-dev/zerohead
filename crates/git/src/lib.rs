//! Policy shared by Git callers. Do not interpret program-bearing repository configuration,
//! even for a local status query. Git's own config parser reads one explicitly named file
//! without following includes. An agent can change the file between operations.
#![forbid(unsafe_code)]

use std::{
    fs, io,
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

pub fn isolate(command: &mut Command) {
    for (key, _) in std::env::vars_os().filter(|(key, _)| {
        key.to_string_lossy()
            .to_ascii_uppercase()
            .starts_with("GIT_")
    }) {
        command.env_remove(key);
    }
    command
        .env("GIT_CONFIG_NOSYSTEM", "1")
        .env("GIT_CONFIG_GLOBAL", "")
        .env("GIT_TERMINAL_PROMPT", "0")
        .env("GIT_NO_LAZY_FETCH", "1")
        .env("LC_ALL", "C")
        .args([
            "--no-pager",
            "-c",
            "core.fsmonitor=false",
            "-c",
            "core.hooksPath=/dev/null",
            "-c",
            "submodule.recurse=false",
            "-c",
            "diff.ignoreSubmodules=all",
            "-c",
            "commit.gpgsign=false",
            "-c",
            "tag.gpgsign=false",
            "-c",
            "maintenance.auto=false",
            "-c",
            "gc.auto=0",
            "-c",
            "protocol.allow=never",
            "-c",
            "protocol.file.allow=always",
        ]);
}

/// Only commands which support the flag get it. Other plumbing uses the configuration
/// above. In particular `git add` and `read-tree` do not accept --ignore-submodules.
pub fn args(command: &mut Command, args: &[&str]) {
    if let Some((op, rest)) = args.split_first() {
        command.arg(op);
        if matches!(*op, "diff" | "log" | "show" | "status" | "diff-tree") {
            command.arg("--ignore-submodules=all");
            if *op != "status" {
                command.args(["--no-ext-diff", "--no-textconv"]);
            }
        }
        command.args(rest);
    }
}

fn refused() -> io::Error {
    io::Error::new(
        io::ErrorKind::InvalidData,
        "Git settings in this folder could start another program. Check the repository settings.",
    )
}

fn plain_file(path: &Path) -> io::Result<bool> {
    match path.symlink_metadata() {
        Ok(meta) if meta.is_file() && meta.len() <= 1 << 20 => Ok(true),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(false),
        _ => Err(refused()),
    }
}

fn check_config(path: &Path, program: &Path, submodule: bool) -> io::Result<()> {
    if !plain_file(path)? {
        return Ok(());
    }
    // Most memory operations run many Git queries. Avoid another process for the exact
    // simple subset Git writes on init. Subsections, escaping and includes take the long path.
    let text = fs::read_to_string(path)?;
    if text.lines().all(|line| {
        let line = line.trim();
        line.is_empty()
            || line == "[core]"
            || line == "[extensions]"
            || line.split_once('=').is_some_and(|(k, v)| {
                matches!(
                    k.trim(),
                    "repositoryformatversion"
                        | "filemode"
                        | "bare"
                        | "logallrefupdates"
                        | "ignorecase"
                        | "precomposeunicode"
                        | "symlinks"
                        | "objectformat"
                        | "refstorage"
                ) && v.trim().chars().all(|c| c.is_ascii_alphanumeric())
            })
    }) {
        return Ok(());
    }
    let mut cmd = Command::new(program);
    isolate(&mut cmd);
    let out = cmd
        .args([
            "config",
            "--no-includes",
            "--null",
            "--name-only",
            "--list",
            "--file",
        ])
        .arg(path)
        .stdin(Stdio::null())
        .output()?;
    if !out.status.success() {
        return Err(refused());
    }
    for raw in out.stdout.split(|b| *b == 0).filter(|s| !s.is_empty()) {
        let key = std::str::from_utf8(raw)
            .map_err(|_| refused())?
            .to_ascii_lowercase();
        let safe = matches!(
            key.as_str(),
            "core.repositoryformatversion"
                | "core.filemode"
                | "core.bare"
                | "core.logallrefupdates"
                | "core.ignorecase"
                | "core.precomposeunicode"
                | "core.symlinks"
                | "core.autocrlf"
                | "core.longpaths"
                | "core.hookspath"
                | "core.fsmonitor"
                | "core.excludesfile"
                | "core.eol"
                | "core.safecrlf"
                | "user.name"
                | "user.email"
                | "user.signingkey"
                | "commit.gpgsign"
                | "tag.gpgsign"
                | "extensions.objectformat"
                | "extensions.refstorage"
                | "extensions.worktreeconfig"
                | "index.version"
        ) || (submodule && key == "core.worktree")
            || (key.starts_with("submodule.")
                && matches!(key.rsplit('.').next(), Some("active" | "url")))
            || (key.starts_with("remote.")
                && matches!(
                    key.rsplit('.').next(),
                    Some("url" | "pushurl" | "fetch" | "tagopt")
                ))
            || (key.starts_with("branch.")
                && matches!(
                    key.rsplit('.').next(),
                    Some("remote" | "merge" | "rebase" | "description" | "vscode-merge-base")
                ));
        if !safe {
            return Err(refused());
        }
    }
    Ok(())
}

fn pointer(path: &Path, prefix: &str) -> io::Result<PathBuf> {
    if !plain_file(path)? {
        return Err(refused());
    }
    let raw = fs::read_to_string(path)?;
    let name = raw
        .trim()
        .strip_prefix(prefix)
        .filter(|s| !s.is_empty())
        .ok_or_else(refused)?;
    Ok(path.parent().ok_or_else(refused)?.join(name))
}

/// A managed repository must have its own .git directory. A project can be a linked
/// worktree: check its private settings and those of the common directory.
pub fn check(repo: &Path, program: &Path, managed: bool) -> io::Result<()> {
    let mut dir = repo.join(".git");
    let meta = dir.symlink_metadata()?;
    if !managed && meta.is_file() {
        dir = pointer(&dir, "gitdir: ")?;
    }
    if !dir.symlink_metadata()?.is_dir() {
        return Err(refused());
    }
    let common = dir.join("commondir");
    if plain_file(&common)? {
        if managed {
            return Err(refused());
        }
        check_config(&dir.join("config.worktree"), program, false)?;
        dir = pointer(&common, "")?;
    }
    if !dir.symlink_metadata()?.is_dir() {
        return Err(refused());
    }
    check_config(&dir.join("config"), program, false)?;
    check_config(&dir.join("config.worktree"), program, false)
}

/// A submodule's repository normally lives in the parent's Git directory. Ignore its
/// core.worktree setting: only inspect the folder the caller checked.
pub fn inspect_submodule(repo: &Path, program: &Path) -> io::Result<Command> {
    let marker = repo.join(".git");
    let dir = if marker.symlink_metadata()?.is_file() {
        pointer(&marker, "gitdir: ")?
    } else {
        marker
    };
    if !dir.symlink_metadata()?.is_dir() || plain_file(&dir.join("commondir"))? {
        return Err(refused());
    }
    check_config(&dir.join("config"), program, true)?;
    check_config(&dir.join("config.worktree"), program, true)?;
    let mut cmd = Command::new(program);
    isolate(&mut cmd);
    cmd.current_dir(repo)
        .env("GIT_DIR", dir)
        .env("GIT_WORK_TREE", ".")
        .env("GIT_OPTIONAL_LOCKS", "0")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    Ok(cmd)
}

/// Never descend into a submodule or a second work tree as part of managed memory.
pub fn git_name(name: &str) -> bool {
    let plain = name.trim_end_matches([' ', '.']);
    plain.eq_ignore_ascii_case(".git") || plain.eq_ignore_ascii_case("git~1")
}

pub fn check_tree(root: &Path) -> io::Result<()> {
    let mut stack = vec![root.to_owned()];
    while let Some(dir) = stack.pop() {
        for item in fs::read_dir(&dir)? {
            let item = item?;
            if dir == root && item.file_name() == ".git" {
                continue;
            }
            if git_name(&item.file_name().to_string_lossy()) {
                return Err(refused());
            }
            if item.file_type()?.is_dir() {
                stack.push(item.path());
            }
        }
    }
    Ok(())
}
