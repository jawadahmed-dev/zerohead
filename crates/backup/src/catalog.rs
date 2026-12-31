//! Walk only the named roots. Keep both names: the one used to open the file, and the
//! portable one inside the tar. cap-std confines subsequent opens even if a link is swapped in.

use std::collections::{BTreeMap, HashSet};
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use cap_std::fs::Dir;
use zerohead_core::{BackupPart, BackupPhase, BackupPlan, BackupRename, TaskPatchFile};
use zerohead_runner::platform::plain_path;
use zerohead_store::Store;

use crate::archive::{MAX_BYTES, MAX_FILES};
use crate::{Error, Progress, Result, database, private_dir};

pub(crate) struct File {
    pub name: String,
    pub path: PathBuf,
    pub copied: bool,
    pub bytes: u64,
    pub executable: bool,
    pub directory: bool,
}

pub(crate) struct Catalog {
    pub identity: zerohead_store::ServerIdentity,
    pub home: Dir,
    pub copies: Dir,
    pub plan: BackupPlan,
    pub files: Vec<File>,
    pub temp: tempfile::TempDir,
    count: usize,
    name_bytes: usize,
    page_ids: HashSet<String>,
}

pub fn plan(store: &Store, progress: &Progress<'_>) -> Result<BackupPlan> {
    Ok(collect(store.root(), BackupPhase::Planning, progress)?.plan)
}

/// `phase` is what the counting belongs to. In a save it is a part of the save: an app that follows it
/// takes `planning` for a look that writes nothing, and so for the end of its save.
pub(crate) fn collect(home: &Path, phase: BackupPhase, progress: &Progress<'_>) -> Result<Catalog> {
    progress.send(phase, 0, 0)?;
    let root = home.canonicalize()?;
    let temp = private_dir(&root)?;
    let (identity, company_ids) = database::snapshot(&root, temp.path(), progress)?;
    let mut job = Catalog {
        identity,
        home: Dir::open_ambient_dir(&root, cap_std::ambient_authority())?,
        copies: Dir::open_ambient_dir(temp.path(), cap_std::ambient_authority())?,
        temp,
        plan: BackupPlan::default(),
        files: vec![],
        count: 0,
        name_bytes: 0,
        page_ids: HashSet::new(),
    };
    let db = rusqlite::Connection::open(job.temp.path().join("instance.sqlite"))?;
    let mut key_needed: bool = db.query_row(
        "SELECT EXISTS(SELECT 1 FROM openrouter_config WHERE api_key_sealed IS NOT NULL)
         OR EXISTS(SELECT 1 FROM composio_config WHERE api_key_sealed IS NOT NULL)
         OR EXISTS(SELECT 1 FROM voice_config WHERE api_key_sealed IS NOT NULL)
         OR EXISTS(SELECT 1 FROM chat_bridges WHERE secrets_sealed IS NOT NULL OR voice_api_key_sealed IS NOT NULL)",
        [], |r| r.get(0),
    )?;
    job.plan.companies = database::strings(&db, "SELECT name FROM companies ORDER BY id")?;
    job.plan.linked_skills = database::strings(&db, "SELECT path FROM personal_skill_sources")?;
    drop(db);
    for item in fs::read_dir(&root)? {
        let item = item?;
        let name = item.file_name().to_string_lossy().into_owned();
        if crate::names::previous(&name) {
            let size = crate::restore::describe(&item.path())
                .map(|part| format!("{} bytes", part.bytes))
                .unwrap_or_else(|_| "size unknown".into());
            job.plan
                .excluded
                .push(format!("Previous data: {name} ({size})"));
        } else if name != "server.lock" && crate::names::ours(&name).is_none() {
            job.plan.excluded.push(name);
        }
    }
    for item in fs::read_dir(root.join("companies"))? {
        let name = item?.file_name().to_string_lossy().into_owned();
        if !company_ids.contains(&name) {
            job.plan.excluded.push(format!("companies/{name}"));
        }
    }
    job.copied("instance.sqlite", "Databases")?;
    for name in crate::names::saved(false)
        .into_iter()
        .chain(["connector.key"])
    {
        job.walk(Path::new(name), name, false, progress)?;
    }
    for id in company_ids {
        progress.poll()?;
        let base = format!("companies/{id}");
        let path = format!("{base}/company.sqlite");
        job.copied(&path, "Databases")?;
        // Use the snapshot that goes into this archive, never a later live card list.
        let db = rusqlite::Connection::open(job.temp.path().join(&path))?;
        job.page_ids = database::strings(&db, "SELECT id FROM ui_blocks WHERE kind='page'")?
            .into_iter()
            .collect();
        for name in crate::names::saved(true) {
            let path = format!("{base}/{name}");
            job.walk(Path::new(&path), &path, false, progress)?;
        }
        for item in fs::read_dir(root.join(&base))? {
            let name = item?.file_name().to_string_lossy().into_owned();
            if crate::names::ours_of_company(&name).is_none() {
                job.plan.excluded.push(format!("{base}/{name}"));
            }
        }
        key_needed |= db.query_row(
            "SELECT EXISTS(SELECT 1 FROM connectors WHERE credential_sealed IS NOT NULL)
             OR EXISTS(SELECT 1 FROM connector_sign_ins) OR EXISTS(SELECT 1 FROM tracker_integrations)",
            [], |r| r.get::<_,bool>(0),
        )?;
        job.plan
            .linked_skills
            .extend(database::strings(&db, "SELECT path FROM skill_sources")?);
        drop(db);
        let (folders, tasks) = database::project_data(&job.temp.path().join(path))?;
        job.plan.folders_outside.extend(
            folders
                .into_iter()
                .filter(|p| !Path::new(&p.path).starts_with(&root)),
        );
        for database::Changes {
            id: task_id,
            title,
            project,
            base: branch,
        } in tasks
        {
            if !safe(&task_id) {
                return Err(Error::Unsafe);
            }
            let tree = root.join(&base).join("worktrees").join(&task_id);
            if !tree.try_exists()? {
                continue;
            }
            let project_path = plain_path(tree.clone());
            let label = format!("{project} / {title} ({})", project_path.display());
            if tree.canonicalize()? != tree
                || tree
                    .join(".git")
                    .symlink_metadata()
                    .map_or(true, |m| m.is_symlink())
            {
                job.plan.excluded.push(label);
                continue;
            }
            let mut patch = format!("patches/{id}/{task_id}.patch");
            let mut serial = 1;
            while job.home.symlink_metadata(&patch).is_ok()
                || job
                    .home
                    .symlink_metadata(patch.replace(".patch", ".bundle"))
                    .is_ok()
            {
                serial += 1;
                patch = format!("patches/{id}/{task_id}-{serial}.patch");
            }
            let dest = job.temp.path().join(&patch);
            // Git for Windows also reads the config path as a command argument. Keep
            // the verbatim path for the filesystem checks, not for Git or the report.
            if let Err(error) = zerohead_runner::git::check(&project_path, Path::new("git"), false)
            {
                job.plan.excluded.push(format!("{label}: {error}"));
                continue;
            }
            match omitted_work(&project_path, progress, &mut job.plan.excluded) {
                Ok(()) => (),
                Err(Error::Cancelled) => return Err(Error::Cancelled),
                Err(_) => job.plan.excluded.push(format!(
                    "{label}: Could not check ignored files and submodules. Copy this folder separately."
                )),
            }
            fs::create_dir_all(dest.parent().ok_or(Error::Unsafe)?)?;
            let changes = match write_patch(&tree, &dest, progress, &mut job.plan.excluded) {
                Ok(true) => {
                    job.copied(&patch, "Uncommitted changes")?;
                    Some(patch.clone())
                }
                Ok(false) => None,
                Err(Error::Cancelled) => return Err(Error::Cancelled),
                Err(_) => {
                    job.plan
                        .excluded
                        .push(format!("{label}: Check the project folder and Git."));
                    None
                }
            };
            let bundle = patch.replace(".patch", ".bundle");
            let bundle = match write_bundle(&tree, &dest.with_extension("bundle"), &branch) {
                Ok(true) => {
                    job.copied(&bundle, "Task commits")?;
                    Some(bundle)
                }
                Ok(false) => None,
                Err(_) => {
                    job.plan
                        .excluded
                        .push(format!("{label}: Could not save the task's commits."));
                    None
                }
            };
            if changes.is_some() || bundle.is_some() {
                job.plan.uncommitted.push(TaskPatchFile {
                    task_id,
                    title,
                    patch: changes,
                    project,
                    bundle,
                });
            }
        }
    }
    if key_needed && !job.files.iter().any(|file| file.name == "connector.key") {
        return Err(Error::Source("connector.key".into()));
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
                directory: false,
            },
        )
    }

    fn add(&mut self, part: &str, file: File) -> Result<()> {
        if !allowed(&file.name, file.directory) {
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

    fn walk(
        &mut self,
        path: &Path,
        name: &str,
        copied: bool,
        progress: &Progress<'_>,
    ) -> Result<()> {
        match self.visit(path, name, copied, progress) {
            Err(Error::Io(_) | Error::Git) if optional(name) => {
                self.plan.excluded.push(name.into());
                Ok(())
            }
            Err(Error::Limit) if optional(name) => {
                self.plan.excluded.push(format!(
                    "{name}: too many files or too large. Copy this folder separately."
                ));
                Ok(())
            }
            Err(Error::Io(_) | Error::Git) => Err(Error::Source(name.into())),
            result => result,
        }
    }

    fn visit(
        &mut self,
        path: &Path,
        name: &str,
        copied: bool,
        progress: &Progress<'_>,
    ) -> Result<()> {
        progress.poll()?;
        let mut parts = name.split('/');
        if let (Some("companies"), Some(_), Some("attachments"), Some("pages"), Some(id)) = (
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
        ) && !self.page_ids.contains(id)
        {
            return Ok(());
        }
        // Reserve room for the remaining databases and managed repositories. A large
        // generated folder must not consume their budget and stop the save later.
        let spare = if optional(name) { 50_000 } else { 0 };
        if self.count >= MAX_FILES - spare
            || self.name_bytes + name.len() > (128 << 20) - spare * 256
            || name.len() > 4096
            || name.split('/').count() > 96
        {
            return Err(Error::Limit);
        }
        self.count += 1;
        self.name_bytes += name.len();
        let source = if copied { &self.copies } else { &self.home };
        let meta = match source.symlink_metadata(path) {
            Ok(m) => m,
            Err(e)
                if e.kind() == std::io::ErrorKind::NotFound
                    && (name.split('/').count() == 1
                        || (name.starts_with("companies/") && name.split('/').count() == 3)) =>
            {
                return Ok(());
            }
            Err(e) => return Err(e.into()),
        };
        if name == "connector.key" && (!meta.is_file() || meta.len() > 128) {
            return Err(Error::Source(name.into()));
        }
        if name == "connector.key" {
            let mut text = String::new();
            source.open(path)?.take(129).read_to_string(&mut text)?;
            zerohead_connectors::SecretKey::decode(&text)
                .map_err(|_| Error::Source(name.into()))?;
        }
        if managed_root(name) && !meta.is_dir() {
            return Err(Error::Source(name.into()));
        }
        if name.contains("/attachments/.uploads")
            || name
                .rsplit('/')
                .next()
                .is_some_and(|s| s.starts_with("memory-index.sqlite"))
        {
            return Ok(());
        }
        if meta.is_dir() && generated_folder(source, path, name) {
            self.plan.excluded.push(path.to_string_lossy().into_owned());
        } else if !meta.is_file() && !meta.is_dir() {
            self.plan
                .excluded
                .push(format!("{name}: link or special file"));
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
                    copied,
                    bytes: meta.len(),
                    executable,
                    directory: false,
                },
            )?;
        } else {
            let mut entries = vec![];
            for entry in source.read_dir(path)? {
                if entries.len() + self.count >= MAX_FILES - spare {
                    return Err(Error::Limit);
                }
                entries.push(entry?.file_name());
            }
            entries.sort();
            self.add(
                "Folders",
                File {
                    path: path.to_owned(),
                    name: name.into(),
                    copied,
                    bytes: 0,
                    executable: false,
                    directory: true,
                },
            )?;
            let mut used = HashSet::new();
            let mut serial = 0;
            for entry in entries {
                let next = path.join(&entry);
                if nested_git(&format!("{name}/{}", entry.to_string_lossy())) {
                    self.plan.excluded.push(next.to_string_lossy().into_owned());
                    continue;
                }
                let child = match entry.to_str() {
                    Some(s) if safe(s) && used.insert(s.to_lowercase()) => s.to_owned(),
                    _ => loop {
                        serial += 1;
                        let extension = next
                            .extension()
                            .and_then(|s| s.to_str())
                            .filter(|s| {
                                s.len() <= 20 && s.chars().all(|c| c.is_ascii_alphanumeric())
                            })
                            .map(|s| format!(".{s}"))
                            .unwrap_or_default();
                        let chosen = format!("saved-file-{serial}{extension}");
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
                let saved = format!("{name}/{child}");
                if managed_root(name) && child == ".git" {
                    let root = self.temp.path().parent().ok_or(Error::Unsafe)?;
                    snapshot_git(&root.join(path), &self.temp.path().join(&next)).map_err(|e| {
                        if matches!(e, Error::MissingGit) {
                            e
                        } else {
                            Error::Source(saved.clone())
                        }
                    })?;
                    self.walk(&next, &saved, true, progress)?;
                } else {
                    self.walk(&next, &saved, copied, progress)?;
                }
            }
        }
        Ok(())
    }
}

fn managed_root(name: &str) -> bool {
    matches!(
        name.split('/').collect::<Vec<_>>().as_slice(),
        ["skills"] | ["companies", _, "memory"] | ["companies", _, "agents", _, "memory"]
    )
}

pub(crate) fn ordinary(name: &str) -> bool {
    matches!(name.split('/').collect::<Vec<_>>().as_slice(),["companies",_,"agents",_,part,..] if !matches!(*part,"memory"|"memory-pending"))
}

pub(crate) fn optional(name: &str) -> bool {
    ordinary(name)
        || name == "chats"
        || name.starts_with("chats/")
        || matches!(name.split('/').nth(2), Some("runs" | "attachments"))
            && name.starts_with("companies/")
}

fn nested_git(name: &str) -> bool {
    if !name.split('/').any(zerohead_runner::git::git_name) {
        return false;
    }
    let lower = name.to_ascii_lowercase();
    let components = lower.split('/').collect::<Vec<_>>();
    let inner = match components.as_slice() {
        ["skills", rest @ ..]
        | ["companies", _, "memory", rest @ ..]
        | ["companies", _, "agents", _, "memory", rest @ ..] => rest,
        _ => return false,
    };
    inner.iter().enumerate().any(|(i, part)| {
        zerohead_runner::git::git_name(part)
            && !(i == 0 && name.split('/').nth(components.len() - inner.len()) == Some(".git"))
    })
}

// This is a choice made on the source disk only. An ordinary folder with the same
// name in a saved file must be accepted by the reader as well.
fn generated_folder(source: &Dir, path: &Path, name: &str) -> bool {
    if !ordinary(name) || name.split('/').any(|s| s == ".git") {
        return false;
    }
    let Some(parent) = path.parent() else {
        return false;
    };
    let file = |p: PathBuf| source.symlink_metadata(p).is_ok_and(|m| m.is_file());
    match name.rsplit('/').next() {
        Some("target") => file(parent.join("Cargo.toml")) || file(path.join("CACHEDIR.TAG")),
        Some("node_modules") => {
            file(parent.join("package.json")) || file(path.join(".package-lock.json"))
        }
        Some(".venv") => file(path.join("pyvenv.cfg")),
        _ => false,
    }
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

pub(crate) fn allowed(name: &str, directory: bool) -> bool {
    if name.len() > 4096
        || !name.split('/').all(safe)
        || name.split('/').count() > 96
        || name.contains("/attachments/.uploads")
        || (ordinary(name)
            && !name.split('/').any(|s| s == ".git")
            && name
                .rsplit('/')
                .next()
                .is_some_and(|s| s.starts_with("memory-index.sqlite")))
        || nested_git(name)
    {
        return false;
    }
    let parts: Vec<_> = name.split('/').collect();
    if directory
        && matches!(
            parts.as_slice(),
            ["skills" | "skills-pending" | "chats" | "patches"]
                | [
                    "companies",
                    _,
                    "agents" | "memory" | "memory-pending" | "runs" | "attachments"
                ]
        )
    {
        return true;
    }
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

pub(crate) fn git(tree: &Path) -> Command {
    let mut cmd = Command::new("git");
    zerohead_runner::git::isolate(&mut cmd);
    cmd.current_dir(plain_path(tree.to_owned()))
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .stdout(Stdio::piped())
        .env("GIT_OPTIONAL_LOCKS", "0")
        .args(["-c", "core.longpaths=true"]);
    cmd
}

// Fetch reachable objects for one advertised set of refs. Do not walk the live objects
// directory, use hard links, or check out anything. The ordinary walk carries working files.
fn snapshot_git(tree: &Path, dest: &Path) -> Result<()> {
    let source = tree.join(".git");
    if !source.symlink_metadata()?.is_dir() || source.canonicalize()? != source {
        return Err(Error::Unsafe);
    }
    check_links(&source)?;
    zerohead_runner::git::check(tree, Path::new("git"), true)?;
    fs::create_dir_all(dest.parent().ok_or(Error::Unsafe)?)?;
    if !git(tree)
        .args([
            "-c",
            "protocol.allow=never",
            "-c",
            "protocol.file.allow=always",
            "clone",
            "--quiet",
            "--bare",
            "--no-local",
            "--template=",
            "--",
        ])
        .arg("./.git")
        .arg(plain_path(dest.to_owned()))
        .status()
        .map_err(|e| {
            if e.kind() == std::io::ErrorKind::NotFound {
                Error::MissingGit
            } else {
                e.into()
            }
        })?
        .success()
    {
        return Err(Error::Git);
    }
    // Do not archive the local URL. Restore recreates an index from the snapshot.
    crate::restore::reset_memory(dest.parent().ok_or(Error::Unsafe)?)?;
    Ok(())
}

fn check_links(path: &Path) -> Result<()> {
    let mut queue = vec![path.to_owned()];
    while let Some(dir) = queue.pop() {
        for item in fs::read_dir(dir)? {
            let item = item?;
            let kind = item.file_type()?;
            if kind.is_symlink()
                || item.path().ends_with("objects/info/alternates")
                || item.path().ends_with("objects/info/http-alternates")
            {
                return Err(Error::Unsafe);
            }
            if kind.is_dir() {
                queue.push(item.path());
            }
        }
    }
    Ok(())
}

fn write_bundle(tree: &Path, dest: &Path, base: &str) -> Result<bool> {
    if !base.is_empty()
        && !base.starts_with('-')
        && git(tree)
            .args(["merge-base", "--is-ancestor", "HEAD", base])
            .status()?
            .success()
    {
        return Ok(false);
    }
    if !git(tree)
        .args(["bundle", "create"])
        .arg(plain_path(dest.to_owned()))
        .arg("HEAD")
        .status()?
        .success()
    {
        return Err(Error::Git);
    }
    Ok(true)
}

// Stream NUL-terminated records. A large ignored build tree must not turn into
// one in-memory listing or an entry per file in the owner's report.
fn records(
    mut cmd: Command,
    args: &[&str],
    progress: &Progress<'_>,
    mut visit: impl FnMut(&[u8]) -> Result<()>,
) -> Result<()> {
    let mut child = cmd.args(args).spawn()?;
    let names = BufReader::new(child.stdout.take().ok_or(Error::Git)?);
    let result = names.split(0).try_for_each(|record| {
        progress.poll()?;
        visit(&record?)
    });
    if result.is_err() {
        let _ = child.kill();
    }
    let status = child.wait()?;
    result?;
    if !status.success() {
        return Err(Error::Git);
    }
    Ok(())
}

fn omitted_work(tree: &Path, progress: &Progress<'_>, excluded: &mut Vec<String>) -> Result<()> {
    let mut ignored = BTreeMap::new();
    records(
        git(tree),
        &[
            "ls-files",
            "-z",
            "--others",
            "--ignored",
            "--exclude-standard",
        ],
        progress,
        |raw| {
            let name = String::from_utf8_lossy(raw);
            let folder = name.split_once('/').map_or("", |(dir, _)| dir);
            let folder = if ignored.len() < 1000 || ignored.contains_key(folder) {
                folder
            } else {
                ""
            };
            *ignored.entry(folder.to_owned()).or_insert(0u64) += 1;
            Ok(())
        },
    )?;
    for (folder, count) in ignored {
        let noun = if count == 1 { "file" } else { "files" };
        excluded.push(format!(
            "{}: {count} {noun} ignored by Git",
            tree.join(folder).display()
        ));
    }

    // Never have the parent run Git recursively with an unchecked child's settings.
    // Inspect nested submodules independently, too, with a bound on the whole task.
    let mut pending = vec![(tree.to_owned(), 0)];
    let mut remaining = 1000;
    while let Some((parent, depth)) = pending.pop() {
        let inspect = || {
            if depth == 0 {
                Ok(git(&parent))
            } else {
                zerohead_runner::git::inspect_submodule(&parent, Path::new("git"))
            }
        };
        for (name, [head, index]) in gitlinks(inspect, progress)? {
            if remaining == 0 || depth == 32 {
                return Err(Error::Limit);
            }
            remaining -= 1;
            progress.poll()?;
            let path = parent.join(name);
            let changed = head != index;
            let count = match submodule_changes(&path, head.as_deref(), progress) {
                Ok(Some(n)) => {
                    pending.push((path.clone(), depth + 1));
                    n
                }
                Ok(None) => 0,
                Err(Error::Cancelled) => return Err(Error::Cancelled),
                Err(_) => {
                    excluded.push(format!(
                        "{}: Could not check this Git submodule. Copy it separately.",
                        path.display()
                    ));
                    continue;
                }
            };
            if changed || count != 0 {
                let count = count.max(1);
                let noun = if count == 1 { "change" } else { "changes" };
                excluded.push(format!(
                    "{}: {count} {noun} in a Git submodule",
                    path.display()
                ));
            }
        }
    }
    Ok(())
}

// Both HEAD and the index: a staged deletion has no entry in the latter.
type Gitlinks = BTreeMap<String, [Option<Vec<u8>>; 2]>;
fn gitlinks(
    inspect: impl Fn() -> std::io::Result<Command>,
    progress: &Progress<'_>,
) -> Result<Gitlinks> {
    let mut links = Gitlinks::new();
    for (side, args) in [["ls-tree", "-rz", "HEAD"], ["ls-files", "-z", "--stage"]]
        .iter()
        .enumerate()
    {
        records(inspect()?, args, progress, |raw| {
            if let Some(record) = raw.strip_prefix(b"160000 ") {
                let tab = record.iter().position(|b| *b == b'\t').ok_or(Error::Git)?;
                // ls-tree: "commit <id>"; ls-files: "<id> <stage>".
                let hash = record[..tab]
                    .split(|b| *b == b' ')
                    .nth(1 - side)
                    .ok_or(Error::Git)?;
                let name = std::str::from_utf8(&record[tab + 1..]).map_err(|_| Error::Git)?;
                if !name.split('/').all(safe) || links.len() >= 1000 {
                    return Err(Error::Git);
                }
                links.entry(name.to_owned()).or_default()[side] = Some(hash.to_vec());
            }
            Ok(())
        })?;
    }
    Ok(links)
}

fn submodule_changes(
    path: &Path,
    head: Option<&[u8]>,
    progress: &Progress<'_>,
) -> Result<Option<u64>> {
    if !path.try_exists()? {
        return Ok(None);
    }
    if zerohead_runner::platform::canonicalize(path)? != path {
        return Err(Error::Unsafe);
    }
    if fs::read_dir(path)?.next().is_none() {
        return Ok(None);
    }
    let inspect = || zerohead_runner::git::inspect_submodule(path, Path::new("git"));
    let commit = inspect()?
        .args(["rev-parse", "--verify", "HEAD"])
        .output()?;
    if !commit.status.success() {
        return Err(Error::Git);
    }
    let mut count = u64::from(Some(commit.stdout.trim_ascii()) != head);
    records(
        inspect()?,
        &[
            "status",
            "--porcelain=v1",
            "-z",
            "--no-renames",
            "--ignore-submodules=all",
            "--untracked-files=all",
            "--ignored",
        ],
        progress,
        |_| {
            count += 1;
            Ok(())
        },
    )?;
    Ok(Some(count))
}

// Diff HEAD (both staged and unstaged), then include non-ignored new files without touching
// the owner's index. Git's no-index diff returns 1 for a difference.
fn write_patch(
    tree: &Path,
    path: &Path,
    progress: &Progress<'_>,
    excluded: &mut Vec<String>,
) -> Result<bool> {
    let mut file = fs::File::create(path)?;
    let mut diff = |new: Option<&str>| -> Result<()> {
        let mut cmd = git(tree);
        cmd.args([
            "diff",
            "--ignore-submodules=all",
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
    records(
        git(tree),
        &["ls-files", "-z", "--others", "--exclude-standard"],
        progress,
        |raw| {
            let name = std::str::from_utf8(raw).map_err(|_| Error::Git)?;
            if name.ends_with('/') {
                excluded.push(tree.join(name).display().to_string());
                return Ok(());
            }
            if !name.split('/').all(|s| !matches!(s, "" | "." | "..")) {
                return Err(Error::Unsafe);
            }
            diff(Some(name))
        },
    )?;
    Ok(file.metadata()?.len() > 0)
}
