//! Walk only the named roots. Keep both names: the one used to open the file, and the
//! portable one inside the tar. cap-std confines subsequent opens even if a link is swapped in.

use std::collections::HashSet;
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use cap_std::fs::Dir;
use zerohead_core::{BackupPart, BackupPhase, BackupPlan, BackupRename, TaskPatchFile};
use zerohead_store::Store;

use crate::archive::{MAX_BYTES, MAX_FILES};
use crate::{Error, Progress, Result, database, private_dir};

pub(crate) struct File {
    pub name: String,
    pub path: PathBuf,
    pub copied: bool,
    pub bytes: u64,
    pub executable: bool,
}

pub(crate) struct Catalog {
    pub home: Dir,
    pub copies: Dir,
    pub plan: BackupPlan,
    pub files: Vec<File>,
    temp: tempfile::TempDir,
    count: usize,
    name_bytes: usize,
}

pub fn plan(store: &Store, progress: &Progress<'_>) -> Result<BackupPlan> {
    Ok(collect(store, progress)?.plan)
}

pub(crate) fn collect(store: &Store, progress: &Progress<'_>) -> Result<Catalog> {
    progress.send(BackupPhase::Planning, 0, 0)?;
    let root = store.root().canonicalize()?;
    let temp = private_dir(&root)?;
    let mut job = Catalog {
        home: Dir::open_ambient_dir(&root, cap_std::ambient_authority())?,
        copies: Dir::open_ambient_dir(temp.path(), cap_std::ambient_authority())?,
        temp,
        plan: BackupPlan::default(),
        files: vec![],
        count: 0,
        name_bytes: 0,
    };
    for name in [
        "connect-link.json",
        "connect-remotes.json",
        "access.json",
        "app.json",
        "app-seen.json",
        "tui-device.json",
        "cli-device.json",
        "updates",
        "tmp",
        "logs",
        "voice",
        "browser",
        "skills-index.sqlite",
    ] {
        if job.home.symlink_metadata(name).is_ok() {
            job.plan.excluded.push(name.into());
        }
    }
    let company_ids = database::snapshot(&root, job.temp.path(), progress)?;
    job.copied("instance.sqlite", "Databases")?;
    for name in [
        "skills",
        "skills-pending",
        "chats",
        "connector.key",
        "patches",
    ] {
        job.walk(Path::new(name), name, progress)?;
    }
    for id in company_ids {
        progress.poll()?;
        let base = format!("companies/{id}");
        let path = format!("{base}/company.sqlite");
        job.copied(&path, "Databases")?;
        for name in ["agents", "memory", "memory-pending", "runs", "attachments"] {
            let path = format!("{base}/{name}");
            job.walk(Path::new(&path), &path, progress)?;
        }
        for name in ["browser", "memory-index.sqlite", "tmp", "worktrees"] {
            let path = format!("{base}/{name}");
            if job.home.symlink_metadata(&path).is_ok() {
                job.plan.excluded.push(path);
            }
        }
        let (folders, tasks) = database::project_data(&job.temp.path().join(path))?;
        job.plan.folders_outside.extend(
            folders
                .into_iter()
                .filter(|p| !Path::new(&p.path).starts_with(&root)),
        );
        for (task_id, title) in tasks {
            if !safe(&task_id) {
                return Err(Error::Unsafe);
            }
            let tree = root.join(&base).join("worktrees").join(&task_id);
            if !tree.try_exists()? {
                continue;
            }
            if tree.canonicalize()? != tree || tree.join(".git").symlink_metadata()?.is_symlink() {
                return Err(Error::Unsafe);
            }
            let mut patch = format!("patches/{id}/{task_id}.patch");
            let mut serial = 1;
            while job.home.symlink_metadata(&patch).is_ok() {
                serial += 1;
                patch = format!("patches/{id}/{task_id}-{serial}.patch");
            }
            let dest = job.temp.path().join(&patch);
            fs::create_dir_all(dest.parent().ok_or(Error::Unsafe)?)?;
            if write_patch(&tree, &dest, progress)? {
                job.copied(&patch, "Uncommitted changes")?;
                job.plan.uncommitted.push(TaskPatchFile {
                    task_id,
                    title,
                    patch,
                });
            }
        }
    }
    Ok(job)
}

impl Catalog {
    fn copied(&mut self, name: &str, part: &str) -> Result<()> {
        let bytes = self.copies.metadata(name)?.len();
        self.add(
            part,
            File {
                name: name.into(),
                path: name.into(),
                copied: true,
                bytes,
                executable: false,
            },
        )
    }

    fn add(&mut self, part: &str, file: File) -> Result<()> {
        if !allowed(&file.name) {
            return Err(Error::Unsafe);
        }
        if file.bytes > MAX_BYTES - self.plan.bytes || self.files.len() >= MAX_FILES {
            return Err(Error::Limit);
        }
        self.plan.bytes += file.bytes;
        if let Some(p) = self.plan.parts.iter_mut().find(|p| p.name == part) {
            p.files += 1;
            p.bytes += file.bytes;
        } else {
            self.plan.parts.push(BackupPart {
                name: part.into(),
                files: 1,
                bytes: file.bytes,
            });
        }
        self.files.push(file);
        Ok(())
    }

    fn walk(&mut self, path: &Path, name: &str, progress: &Progress<'_>) -> Result<()> {
        progress.poll()?;
        self.count += 1;
        self.name_bytes += name.len();
        if self.count > MAX_FILES
            || self.name_bytes > 24 << 20
            || name.len() > 4096
            || name.split('/').count() > 96
        {
            return Err(Error::Limit);
        }
        let meta = match self.home.symlink_metadata(path) {
            Ok(m) => m,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(()),
            Err(e) => return Err(e.into()),
        };
        if name == "connector.key" && (!meta.is_file() || meta.len() > 128) {
            return Err(Error::Unsafe);
        }
        if (!meta.is_file() && !meta.is_dir()) || excluded(name) {
            self.plan.excluded.push(path.to_string_lossy().into_owned());
        } else if meta.is_file() {
            let part = name
                .split('/')
                .nth(2)
                .filter(|_| name.starts_with("companies/"))
                .unwrap_or_else(|| name.split('/').next().unwrap_or(name));
            #[cfg(unix)]
            let executable = {
                use cap_std::fs::PermissionsExt;
                meta.permissions().mode() & 0o100 != 0
            };
            #[cfg(not(unix))]
            let executable = false;
            self.add(
                part,
                File {
                    path: path.to_owned(),
                    name: name.into(),
                    copied: false,
                    bytes: meta.len(),
                    executable,
                },
            )?;
        } else {
            let mut entries = vec![];
            for entry in self.home.read_dir(path)? {
                if entries.len() + self.count >= MAX_FILES {
                    return Err(Error::Limit);
                }
                entries.push(entry?.file_name());
            }
            entries.sort();
            let mut used = HashSet::new();
            let mut serial = 0;
            for entry in entries {
                let next = path.join(&entry);
                let child = match entry.to_str() {
                    Some(s) if safe(s) && used.insert(s.to_lowercase()) => s.to_owned(),
                    _ => loop {
                        serial += 1;
                        let chosen = format!("saved-file-{serial}");
                        if used.insert(chosen.clone()) {
                            self.plan.renamed.push(BackupRename {
                                original: next
                                    .components()
                                    .map(|s| s.as_os_str().to_string_lossy())
                                    .collect::<Vec<_>>()
                                    .join("/"),
                                saved_as: format!("{name}/{chosen}"),
                            });
                            break chosen;
                        }
                    },
                };
                self.walk(&next, &format!("{name}/{child}"), progress)?;
            }
        }
        Ok(())
    }
}

fn excluded(name: &str) -> bool {
    (name.contains("/agents/")
        && name.split('/').any(|part| {
            matches!(part, "node_modules" | "target" | ".venv")
                || part.starts_with("memory-index.sqlite")
        }))
        || name.contains("/attachments/.uploads")
}

pub(crate) fn safe(s: &str) -> bool {
    if s.is_empty()
        || s.len() > 255
        || s.ends_with([' ', '.'])
        || s.chars()
            .any(|c| c.is_control() || "<>:\"/\\|?*".contains(c))
    {
        return false;
    }
    let stem = s
        .split('.')
        .next()
        .unwrap_or("")
        .trim_end()
        .to_ascii_uppercase();
    !matches!(
        stem.as_str(),
        "CON" | "PRN" | "AUX" | "NUL" | "CONIN$" | "CONOUT$"
    ) && !["COM", "LPT"].iter().any(|prefix| {
        stem.strip_prefix(prefix).is_some_and(|n| {
            matches!(
                n,
                "1" | "2" | "3" | "4" | "5" | "6" | "7" | "8" | "9" | "¹" | "²" | "³"
            )
        })
    })
}

pub(crate) fn allowed(name: &str) -> bool {
    if name.len() > 4096
        || !name.split('/').all(safe)
        || name.split('/').count() > 96
        || excluded(name)
    {
        return false;
    }
    let parts: Vec<_> = name.split('/').collect();
    matches!(
        parts.as_slice(),
        ["instance.sqlite" | "connector.key"]
            | ["skills" | "skills-pending" | "chats" | "patches", _, ..]
            | ["companies", _, "company.sqlite"]
            | [
                "companies",
                _,
                "agents" | "memory" | "memory-pending" | "runs" | "attachments",
                _,
                ..
            ]
    )
}

fn git(tree: &Path) -> Command {
    let mut cmd = Command::new("git");
    cmd.current_dir(tree)
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .stdout(Stdio::piped())
        .env_remove("GIT_DIR")
        .env_remove("GIT_WORK_TREE")
        .env_remove("GIT_INDEX_FILE")
        .env("GIT_OPTIONAL_LOCKS", "0")
        .env("GIT_TERMINAL_PROMPT", "0")
        .args([
            "-c",
            "core.fsmonitor=false",
            "-c",
            "core.hooksPath=",
            "--no-pager",
        ]);
    cmd
}

// Diff HEAD (both staged and unstaged), then include non-ignored new files without touching
// the owner's index. Git's no-index diff returns 1 for a difference.
fn write_patch(tree: &Path, path: &Path, progress: &Progress<'_>) -> Result<bool> {
    let mut file = fs::File::create(path)?;
    let mut diff = |new: Option<&str>| -> Result<()> {
        let mut cmd = git(tree);
        cmd.args([
            "diff",
            "--binary",
            "--no-ext-diff",
            "--no-textconv",
            "--no-color",
        ]);
        if let Some(name) = new {
            cmd.args(["--no-index", "--", "/dev/null", name]);
        } else {
            cmd.args(["HEAD", "--"]);
        }
        let mut child = cmd.spawn().map_err(|_| Error::Git)?;
        let mut stream = child.stdout.take().ok_or(Error::Git)?;
        let copy = (|| -> Result<()> {
            let mut buf = [0; 32768];
            loop {
                progress.poll()?;
                let n = stream.read(&mut buf)?;
                if n == 0 {
                    return Ok(());
                }
                file.write_all(&buf[..n])?;
            }
        })();
        if copy.is_err() {
            let _ = child.kill();
        }
        let code = child.wait()?.code();
        copy?;
        if code != Some(0) && !(new.is_some() && code == Some(1)) {
            return Err(Error::Git);
        }
        Ok(())
    };
    diff(None)?;
    let mut child = git(tree)
        .args(["ls-files", "-z", "--others", "--exclude-standard"])
        .spawn()
        .map_err(|_| Error::Git)?;
    let names = BufReader::new(child.stdout.take().ok_or(Error::Git)?);
    let result = names.split(0).try_for_each(|name| {
        let name = String::from_utf8(name?).map_err(|_| Error::Git)?;
        if !name.split('/').all(|s| !matches!(s, "" | "." | "..")) {
            return Err(Error::Unsafe);
        }
        diff(Some(&name))
    });
    if result.is_err() {
        let _ = child.kill();
    }
    let status = child.wait()?;
    result?;
    if !status.success() {
        return Err(Error::Git);
    }
    Ok(file.metadata()?.len() > 0)
}
