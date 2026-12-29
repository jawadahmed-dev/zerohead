//! A restart boundary, not a hot swap of open SQLite files. The marker and both sets of
//! files are on the data volume. Each rename is replayable in either direction; the service
//! lock lives beside them and never moves. No path in the journal comes from the archive.

use std::fs::{self, File};
use std::path::Path;

use zerohead_core::{BackupPart, HoldReason, RestoreCheck, RestoreChecklist};
use zerohead_store::Store;

use crate::{Error, Progress, Result, SecretString, archive, database, private_dir};

const READY: &str = ".restore-ready";
const INSTALLED: &str = ".restore-installed";
const ACCEPTED: &str = ".restore-accepted";
const FAILED: &str = ".restore-failed";
const PREVIOUS: &str = "before-restore-";
const ITEMS: &[&str] = &[
    Store::RESTORE_HOLD,
    "companies",
    "chats",
    "skills",
    "skills-pending",
    "skills-index.sqlite",
    "skills-index.sqlite-wal",
    "skills-index.sqlite-shm",
    "patches",
    "connector.key",
    "instance.sqlite-wal",
    "instance.sqlite-shm",
    "instance.sqlite-journal",
    "instance.sqlite",
];

pub fn pending(home: &Path) -> bool {
    home.join(READY).symlink_metadata().is_ok()
}

pub fn installed(home: &Path) -> bool {
    home.join(INSTALLED).join("old").is_dir() && !home.join(ACCEPTED).try_exists().unwrap_or(true)
}

pub fn sweep(home: &Path) -> Result<()> {
    if home.join(ACCEPTED).try_exists()? {
        completed_start(home)?;
    }
    for item in fs::read_dir(home)? {
        let item = item?;
        if item.file_type()?.is_dir() && item.file_name().to_string_lossy().starts_with(".saving-")
        {
            fs::remove_dir_all(item.path())?;
        }
    }
    Ok(())
}

pub(crate) fn describe(path: &Path) -> Result<BackupPart> {
    let mut part = BackupPart {
        name: path
            .file_name()
            .ok_or(Error::Unsafe)?
            .to_string_lossy()
            .into_owned(),
        ..Default::default()
    };
    let mut queue = vec![path.to_owned()];
    while let Some(path) = queue.pop() {
        let meta = path.symlink_metadata()?;
        if meta.is_dir() {
            for child in fs::read_dir(path)? {
                queue.push(child?.path());
            }
        } else {
            part.files = part.files.saturating_add(1);
            part.bytes = part.bytes.saturating_add(meta.len());
        }
    }
    Ok(part)
}

fn replacements(home: &Path) -> Result<Vec<BackupPart>> {
    let mut out = Vec::new();
    for name in ITEMS {
        let path = home.join(name);
        if !path.try_exists()?
            || name.starts_with("instance.sqlite-")
            || name.starts_with("skills-index.")
        {
            continue;
        }
        if *name == "instance.sqlite" && !database::contains_data(&path)? {
            continue;
        }
        let mut part = describe(&path)?;
        part.name = match *name {
            "instance.sqlite" => "Settings, saved connections and chat history",
            "companies" => "Previously restored companies and their work",
            "connector.key" => "Keys for saved connections",
            "chats" => "Files from old chats",
            "skills" => "Personal skills",
            "skills-pending" => "Pending skill changes",
            "patches" => "Saved changes to projects",
            _ => continue,
        }
        .into();
        if part.files != 0 {
            out.push(part);
        }
    }
    Ok(out)
}

pub fn preview(
    store: &Store,
    path: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    if !store.can_restore()? {
        return Err(Error::Companies);
    }
    let mut info = archive::check(path, password, progress)?;
    info.replaces = replacements(store.root())?;
    Ok(info)
}

/// Publish only after all checks, migrations and resets. For a live server the next step is
/// a restart. A command with exclusive access can close the store and do it immediately.
pub fn prepare(
    store: &Store,
    path: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    prepare_replacing(store, path, password, progress, false)
}

pub fn prepare_replacing(
    store: &Store,
    path: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
    replace: bool,
) -> Result<RestoreCheck> {
    if !store.can_restore()? {
        return Err(Error::Companies);
    }
    let home = store.root();
    if installed(home) && store.restore_marked() {
        completed_start(home)?;
    }
    if home.join(ACCEPTED).try_exists()? {
        completed_start(home)?;
    }
    if pending(home) || home.join(INSTALLED).try_exists()? {
        return Err(Error::Pending);
    }
    if !replace && !replacements(home)?.is_empty() {
        return Err(Error::Replace);
    }
    if fs2::available_space(home)? < path.metadata()?.len() {
        return Err(Error::Space(home.display().to_string()));
    }
    let dir = private_dir(home)?;
    // On macOS even the system temporary folder is under /var -> /private/var.
    // Resolve the trusted parent, keeping SQLITE_OPEN_NOFOLLOW for the contents.
    let next = dir.path().canonicalize()?.join("next");
    fs::create_dir(&next)?;
    zerohead_runner::platform::private::make_private(&next)?;
    fs::create_dir(dir.path().join("old"))?;
    let info = archive::read(&File::open(path)?, password, &next, true, progress)?;
    validate(&next, &info, progress)?;
    sync_tree(&next)?;
    progress.poll()?;
    File::create_new(dir.path().join("taking"))?.sync_all()?;
    if !store.publish_restore(dir.path())? {
        return Err(Error::Companies);
    }
    crate::sync_folder(home)?;
    Ok(info)
}

/// The exact same checks run on the decrypted, finished export and on restore.
pub(crate) fn validate(next: &Path, info: &RestoreCheck, progress: &Progress<'_>) -> Result<()> {
    let key = next.join("connector.key");
    if key.try_exists()? {
        zerohead_connectors::SecretKey::load_or_create(&key).map_err(|_| Error::Damaged)?;
    }
    // Managed Git repositories travel as history and pages. A local Git config can refer
    // to another disk or launch a program. Recreate only the local repository settings.
    reset_memory(&next.join("skills"))?;
    let companies = next.join("companies");
    if companies.is_dir() {
        for company in fs::read_dir(companies)? {
            let folder = company?.path();
            reset_memory(&folder.join("memory"))?;
            let agents = folder.join("agents");
            if agents.is_dir() {
                for agent in fs::read_dir(agents)? {
                    reset_memory(&agent?.path().join("memory"))?;
                }
            }
        }
    }
    database::migrate(next, info, progress)
}

fn sync_tree(root: &Path) -> Result<()> {
    #[cfg(target_os = "linux")]
    rustix::fs::syncfs(File::open(root)?).map_err(std::io::Error::from)?;
    #[cfg(windows)]
    {
        // Large payloads used write-through handles. The marker is the last write.
        File::options()
            .write(true)
            .open(root.join(Store::RESTORE_HOLD))?
            .sync_all()?;
    }
    #[cfg(all(unix, not(target_os = "linux")))]
    {
        let mut dirs = vec![root.to_path_buf()];
        while let Some(dir) = dirs.pop() {
            for item in fs::read_dir(&dir)? {
                let item = item?;
                if item.file_type()?.is_dir() {
                    dirs.push(item.path());
                }
            }
            crate::sync_folder(&dir)?;
        }
    }
    Ok(())
}

pub(crate) fn reset_memory(folder: &Path) -> Result<()> {
    if folder.is_dir() {
        zerohead_runner::git::check_tree(folder).map_err(|_| Error::Unsafe)?;
    }
    let git = folder.join(".git");
    if !git.try_exists()? {
        return Ok(());
    }
    directory(&git)?;
    for file in [
        "commondir",
        "objects/info/alternates",
        "objects/info/http-alternates",
        "config.worktree",
    ] {
        if git.join(file).try_exists()? {
            return Err(Error::Unsafe);
        }
    }
    for hooks in ["hooks", "zerohead-hooks"] {
        let path = git.join(hooks);
        if path.is_dir() {
            fs::remove_dir_all(&path)?;
        } else if path.exists() {
            fs::remove_file(&path)?;
        }
    }
    fs::create_dir(git.join("zerohead-hooks"))?;
    fs::write(git.join("zerohead-empty-config"), [])?;
    let config = git.join("config");
    // Read only inert format declarations, never include paths, commands or remotes.
    let mut extensions = String::new();
    if config.exists() {
        if config.metadata()?.len() > 65536 {
            return Err(Error::Unsafe);
        }
        let mut section = false;
        for line in fs::read_to_string(&config)?.lines() {
            let line = line.trim().to_ascii_lowercase();
            if line.starts_with('[') {
                section = line == "[extensions]";
                continue;
            }
            if section && !line.is_empty() && !line.starts_with(['#', ';']) {
                let (key, value) = line.split_once('=').ok_or(Error::Unsafe)?;
                let (key, value) = (key.trim(), value.trim());
                if !matches!(
                    (key, value),
                    ("objectformat", "sha1" | "sha256") | ("refstorage", "files" | "reftable")
                ) {
                    return Err(Error::Source(config.display().to_string()));
                }
                extensions.push_str(&format!("{key} = {value}\n"));
            }
        }
    }
    let format = u8::from(!extensions.is_empty());
    fs::write(
        config,
        format!(
            "[core]\nrepositoryformatversion = {format}\nbare = false\nfilemode = false\n[extensions]\n{extensions}"
        ),
    )?;
    fs::create_dir_all(git.join("refs"))?;
    fs::create_dir_all(git.join("objects"))?;
    if git.join("index").is_file() {
        fs::remove_file(git.join("index"))?;
    }
    let run = |args: &[&str]| -> Result<bool> {
        Ok(crate::catalog::git(folder)
            .env("GIT_DIR", ".git")
            .env("GIT_WORK_TREE", ".")
            .stdout(std::process::Stdio::null())
            .args(args)
            .status()
            .map_err(|err| {
                if err.kind() == std::io::ErrorKind::NotFound {
                    Error::MissingGit
                } else {
                    err.into()
                }
            })?
            .success())
    };
    if !run(&["fsck", "--full", "--no-dangling"])?
        || (run(&["rev-parse", "--verify", "HEAD"])? && !run(&["read-tree", "HEAD"])?)
    {
        return Err(Error::Source(folder.display().to_string()));
    }
    Ok(())
}

fn directory(path: &Path) -> Result<()> {
    if !path.symlink_metadata()?.is_dir() {
        return Err(Error::Unsafe);
    }
    Ok(())
}

fn move_items(from: &Path, to: &Path) -> Result<()> {
    for item in ITEMS {
        let source = from.join(item);
        match source.symlink_metadata() {
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => continue,
            Err(e) => return Err(e.into()),
            Ok(_) => (),
        }
        let dest = to.join(item);
        if dest.symlink_metadata().is_ok() {
            return Err(Error::Unsafe);
        }
        fs::rename(source, dest)?;
    }
    crate::sync_folder(from)?;
    crate::sync_folder(to)
}

fn discard(home: &Path, dir: &Path) -> Result<()> {
    // Rename first: a cut during deletion can never leave a live journal half removed.
    let garbage = home.join(format!(".saving-{}", zerohead_core::DeviceId::new()));
    fs::rename(dir, &garbage)?;
    crate::sync_folder(home)?;
    let _ = fs::remove_dir_all(garbage);
    Ok(())
}

fn report_failure(home: &Path) {
    // The data is already back. A full disk must not leave the undo pending.
    let _ = fs::write(
        home.join(FAILED),
        b"Restore did not finish. Your previous data is back in place.",
    );
}

fn retain_recovery(home: &Path, dir: &Path) -> Result<()> {
    // Even if the undo was interrupted after the last old file came back, the other
    // tree might contain newer work. It is never part of the temporary-file sweep.
    let path = home.join(format!(
        "{PREVIOUS}recovery-{}",
        zerohead_core::DeviceId::new()
    ));
    fs::rename(dir, path)?;
    crate::sync_folder(home)
}

/// Called after dropping every handle opened by a failed start, still under server.lock.
pub fn failed_start(home: &Path) -> Result<()> {
    if !installed(home) {
        return Err(Error::Pending);
    }
    let dir = home.join(INSTALLED);
    directory(&dir)?;
    if dir.join("placing").try_exists()? {
        fs::rename(dir.join("placing"), dir.join("removing"))?;
    }
    fs::rename(dir, home.join(READY))?;
    apply_pending(home)
}

/// With server.lock, before opening *any* database. A crash resumes from the last phase.
/// If placing the new files fails, move those already placed back first, then put the old
/// files back. Failure to undo leaves the rollback marker in place for the next start.
pub fn apply_pending(home: &Path) -> Result<()> {
    if !pending(home) {
        return Ok(());
    }
    let dir = home.join(READY);
    let old = dir.join("old");
    let next = dir.join("next");
    directory(&dir)?;
    // A pre-journal-format rollback may have been interrupted while cleaning up. With
    // no remaining old files and the live database back, only its debris remains.
    if home.join("instance.sqlite").is_file()
        && (!old.try_exists()?
            || (old.symlink_metadata()?.is_dir() && fs::read_dir(&old)?.next().is_none()))
        && !dir.join("taking").try_exists()?
        && !dir.join("placing").try_exists()?
    {
        report_failure(home);
        return retain_recovery(home, &dir);
    }
    for folder in [&old, &next] {
        directory(folder)?;
    }
    let taking = dir.join("taking");
    let placing = dir.join("placing");
    let keeping = dir.join("keeping");
    let removing = dir.join("removing");
    let undo = dir.join("undo");
    let install = || -> Result<()> {
        if taking.try_exists()? {
            move_items(home, &old)?;
            fs::rename(&taking, &keeping)?;
        }
        if keeping.try_exists()? {
            database::keep_account(&old, &next)?;
            fs::rename(&keeping, &placing)?;
        }
        if placing.try_exists()? {
            move_items(&next, home)?;
            if !home.join("instance.sqlite").is_file() || !home.join(Store::RESTORE_HOLD).is_file()
            {
                return Err(Error::Damaged);
            }
            fs::rename(&dir, home.join(INSTALLED))?;
        }
        Ok(())
    };
    let result = install();
    if !pending(home) {
        return result;
    }
    if taking.try_exists()? {
        fs::rename(&taking, &undo)?;
    }
    if keeping.try_exists()? {
        fs::rename(&keeping, &undo)?;
    }
    if placing.try_exists()? {
        fs::rename(&placing, &removing)?;
    }
    if removing.try_exists()? {
        move_items(home, &next)?;
        fs::rename(&removing, &undo)?;
    }
    if !undo.try_exists()? {
        return Err(Error::Damaged);
    }
    move_items(&old, home)?;
    report_failure(home);
    // An interrupted start may have written useful data. Never put that tree into the
    // disposable staging sweep. Keep both versions if anything was placed at all.
    retain_recovery(home, &dir)?;
    result
}

/// Last fallible step before exposing any running server. The file lives *outside* the
/// journal: a locked old file cannot keep rollback armed after first successful use.
pub fn accept_start(home: &Path) -> Result<()> {
    if installed(home) {
        File::create_new(home.join(ACCEPTED))?.sync_all()?;
        crate::sync_folder(home)?;
    }
    Ok(())
}

/// Only after the server has started with all the restored data, including its new hold.
pub fn completed_start(home: &Path) -> Result<()> {
    accept_start(home)?;
    let dir = home.join(INSTALLED);
    if dir.try_exists()? {
        directory(&dir)?;
        let old = dir.join("old");
        if old.try_exists()? {
            let date = jiff::Timestamp::now().strftime("%Y-%m-%d-%H%M%S");
            let mut dest = home.join(format!("{PREVIOUS}{date}"));
            if dest.try_exists()? {
                dest = home.join(format!("{PREVIOUS}{date}-{}", zerohead_core::now_ms()));
            }
            zerohead_runner::platform::private::make_private(&old)?;
            fs::rename(old, dest)?;
        }
        let _ = fs::remove_file(home.join(FAILED));
        discard(home, &dir)?;
    }
    if home.join(ACCEPTED).try_exists()? {
        fs::remove_file(home.join(ACCEPTED))?;
        crate::sync_folder(home)?;
    }
    Ok(())
}

pub fn checklist(store: &Store) -> Result<RestoreChecklist> {
    let identity = store.server_identity()?;
    let mut list: RestoreChecklist = match store.get_setting("restore_checklist")? {
        Some(json) => serde_json::from_str(&json).map_err(|_| Error::Damaged)?,
        None => RestoreChecklist::default(),
    };
    if store.root().join(ACCEPTED).is_file() && store.root().join(INSTALLED).join("old").is_dir() {
        let mut previous = describe(&store.root().join(INSTALLED).join("old"))?;
        previous.name = format!("{INSTALLED}/old");
        list.previous.push(previous);
    }
    list.held = store.restore_marked()
        || store
            .agent_holds()?
            .iter()
            .any(|h| h.reason == HoldReason::Restored);
    list.server_id = identity.server_id;
    list.epoch = identity.epoch;
    list.problem = fs::remove_file(store.root().join(FAILED))
        .is_ok()
        .then(|| "Restore did not finish. Your previous data is back in place.".into());
    for entry in fs::read_dir(store.root())? {
        let entry = entry?;
        if entry.file_type()?.is_dir() && entry.file_name().to_string_lossy().starts_with(PREVIOUS)
        {
            list.previous.push(describe(&entry.path())?);
        }
    }
    Ok(list)
}

/// P2's account attachment records a *verified* host entry and its epoch in one transaction.
/// Use the returned value in a host offer, then retry start_here after that attachment.
pub fn next_epoch(store: &Store) -> Result<u32> {
    let json = store
        .get_setting("restore_checklist")?
        .ok_or(Error::Damaged)?;
    let saved: RestoreChecklist = serde_json::from_str(&json).map_err(|_| Error::Damaged)?;
    if saved.server_id != store.server_identity()?.server_id {
        return Err(Error::Damaged);
    }
    saved.epoch.checked_add(1).ok_or(Error::Limit)
}

pub fn start_here(store: &Store, confirmed: bool) -> Result<RestoreChecklist> {
    if !confirmed {
        return Err(Error::Confirm);
    }
    if pending(store.root()) {
        return Err(Error::Pending);
    }
    if store.restore_marked()
        || store
            .agent_holds()?
            .iter()
            .any(|h| h.reason == HoldReason::Restored)
    {
        let next = next_epoch(store)?;
        if let Some(account) = store.account()? {
            let entries = store.trust_entries()?;
            let list = zerohead_trust::TrustList::verify(entries.iter().map(Vec::as_slice))
                .map_err(|_| Error::Account)?;
            let identity = store.server_identity()?;
            let host = list
                .host_of_server(&identity.server_id)
                .ok_or(Error::Account)?;
            if list.account_id() != account.account_id
                || list.service() != account.service
                || list.closed().is_some()
                || host.record.computer_id != account.computer_id
                || host.record.epoch != identity.epoch
                || host.record.epoch < next
                || !store.trust_branch()?.is_empty()
            {
                return Err(Error::Account);
            }
        }
        if !store.start_restored(next)? {
            return Err(Error::Account);
        }
    }
    if store.restore_marked() {
        fs::remove_file(store.root().join(Store::RESTORE_HOLD))?;
        crate::sync_folder(store.root())?;
    }
    checklist(store)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn restart_resumes_a_partial_swap_and_a_failed_swap_rolls_back() {
        for broken in [true, false] {
            let folder = tempfile::tempdir().unwrap();
            let home = folder.path();
            let dir = home.join(READY);
            let old = dir.join("old");
            let next = dir.join("next");
            fs::create_dir_all(&old).unwrap();
            fs::create_dir(&next).unwrap();
            fs::write(dir.join("placing"), []).unwrap();
            fs::write(home.join(Store::RESTORE_HOLD), []).unwrap();
            fs::write(old.join("instance.sqlite"), "old").unwrap();
            fs::write(old.join("connector.key"), "before").unwrap();
            fs::write(home.join("connector.key"), "after").unwrap();
            if !broken {
                fs::write(next.join("instance.sqlite"), "new").unwrap();
            }
            assert_eq!(apply_pending(home).is_err(), broken);
            assert_eq!(
                fs::read_to_string(home.join("instance.sqlite")).unwrap(),
                if broken { "old" } else { "new" }
            );
            assert_eq!(
                fs::read_to_string(home.join("connector.key")).unwrap(),
                if broken { "before" } else { "after" }
            );
            assert_eq!(home.join(INSTALLED).is_dir(), !broken);
            assert!(!pending(home));
        }
    }

    #[test]
    fn a_command_cannot_introduce_an_instance_at_any_cut_of_the_swap_or_undo() {
        for phase in ["taking", "keeping", "placing", "removing", "undo"] {
            for cut in 0..=ITEMS.len() {
                let temp = tempfile::tempdir().unwrap();
                let home = temp.path();
                let dir = home.join(READY);
                let next = dir.join("next");
                let old = dir.join("old");
                fs::create_dir_all(&old).unwrap();
                fs::create_dir(&next).unwrap();
                fs::write(dir.join(phase), []).unwrap();
                let forward = matches!(phase, "placing");
                for (i, item) in ITEMS.iter().enumerate() {
                    // At taking/keeping, deliberately give the new database invalid contents
                    // so that recovery follows the error path back to the old files.
                    let old_here = (phase == "taking" && i >= cut) || (phase == "undo" && i < cut);
                    let new_here =
                        (phase == "placing" && i < cut) || (phase == "removing" && i >= cut);
                    fs::write(if old_here { home } else { &old }.join(item), "old").unwrap();
                    fs::write(if new_here { home } else { &next }.join(item), "new").unwrap();
                }
                assert!(Store::open(home).is_err());
                assert!(Store::open_read_only(home).is_err());
                let _ = apply_pending(home);
                assert!(!pending(home), "{phase} after {cut} moves");
                for item in ITEMS {
                    assert_eq!(
                        fs::read_to_string(home.join(item)).unwrap(),
                        if forward { "new" } else { "old" },
                        "{phase}: {cut} / {item}"
                    );
                }
            }
        }
    }

    #[test]
    fn abandoned_cleanup_cannot_block_a_start() {
        for marker in [true, false] {
            let temp = tempfile::tempdir().unwrap();
            let home = temp.path();
            fs::write(home.join("instance.sqlite"), "old").unwrap();
            let dir = home.join(READY);
            fs::create_dir_all(dir.join("old")).unwrap();
            if marker {
                fs::write(dir.join("undo"), []).unwrap();
            }
            apply_pending(home).unwrap();
            assert!(!pending(home));
            assert_eq!(
                fs::read_to_string(home.join("instance.sqlite")).unwrap(),
                "old"
            );
        }
    }

    #[test]
    fn managed_repositories_keep_no_hooks_and_never_discover_a_parent() {
        let root = tempfile::tempdir().unwrap();
        let repo = root.path();
        assert!(
            crate::catalog::git(repo)
                .arg("init")
                .stdout(std::process::Stdio::null())
                .status()
                .unwrap()
                .success()
        );
        for folder in ["hooks", "zerohead-hooks"] {
            let hooks = repo.join(".git").join(folder);
            fs::create_dir_all(&hooks).unwrap();
            fs::write(hooks.join("pre-commit"), "unexpected").unwrap();
        }
        reset_memory(repo).unwrap();
        assert!(!repo.join(".git/hooks").exists());
        assert!(
            fs::read_dir(repo.join(".git/zerohead-hooks"))
                .unwrap()
                .next()
                .is_none()
        );
        let child = repo.join("memory");
        fs::create_dir_all(child.join(".git")).unwrap();
        assert!(reset_memory(&child).is_err());
    }
}
