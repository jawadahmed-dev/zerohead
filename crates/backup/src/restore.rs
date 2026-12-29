//! A restart boundary, not a hot swap of open SQLite files. The marker and both sets of
//! files are on the data volume. Each rename is replayable in either direction; the service
//! lock lives beside them and never moves. No path in the journal comes from the archive.

use std::fs::{self, File};
use std::path::Path;

use zerohead_core::{HoldReason, RestoreCheck, RestoreChecklist};
use zerohead_store::Store;

use crate::{Error, Progress, Result, SecretString, archive, database, private_dir};

const READY: &str = ".restore-ready";
const INSTALLED: &str = ".restore-installed";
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
    "connect-link.json",
    "connect-remotes.json",
    "access.json",
    "tui-device.json",
    "instance.sqlite-wal",
    "instance.sqlite-shm",
    "instance.sqlite-journal",
    "instance.sqlite",
];

pub fn pending(home: &Path) -> bool {
    home.join(READY).symlink_metadata().is_ok()
}

/// Publish only after all checks, migrations and resets. For a live server the next step is
/// a restart. A command with exclusive access can close the store and do it immediately.
pub fn prepare(
    store: &Store,
    path: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    if !store.list_companies()?.is_empty() {
        return Err(Error::Companies);
    }
    let home = store.root();
    if pending(home) || home.join(INSTALLED).try_exists()? {
        return Err(Error::Pending);
    }
    let dir = private_dir(home)?;
    let next = dir.path().join("next");
    fs::create_dir(&next)?;
    zerohead_runner::platform::private::make_private(&next)?;
    fs::create_dir(dir.path().join("old"))?;
    let info = archive::read(&File::open(path)?, password, Some(&next), progress)?;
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
    database::migrate(&next, &info, progress)?;
    progress.poll()?;
    File::create_new(dir.path().join("taking"))?.sync_all()?;
    if !store.publish_restore(dir.path())? {
        return Err(Error::Companies);
    }
    Ok(info)
}

fn reset_memory(folder: &Path) -> Result<()> {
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
    fs::write(
        git.join("config"),
        b"[core]\nrepositoryformatversion = 0\nbare = false\nfilemode = false\n",
    )?;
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
    Ok(())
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
    for folder in [&dir, &old, &next] {
        directory(folder)?;
    }
    let taking = dir.join("taking");
    let placing = dir.join("placing");
    let removing = dir.join("removing");
    let undo = dir.join("undo");
    let install = || -> Result<()> {
        if taking.try_exists()? {
            move_items(home, &old)?;
            fs::rename(&taking, &placing)?;
        }
        if placing.try_exists()? {
            move_items(&next, home)?;
            if !home.join("instance.sqlite").is_file() {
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
    fs::remove_dir_all(dir)?;
    result
}

/// Only after the server has started with all the restored data, including its new hold.
pub fn completed_start(home: &Path) -> Result<()> {
    let dir = home.join(INSTALLED);
    if dir.try_exists()? {
        directory(&dir)?;
        fs::remove_dir_all(dir)?;
    }
    Ok(())
}

pub fn checklist(store: &Store) -> Result<RestoreChecklist> {
    let identity = store.server_identity()?;
    let mut list: RestoreChecklist = match store.get_setting("restore_checklist")? {
        Some(json) => serde_json::from_str(&json).map_err(|_| Error::Damaged)?,
        None => RestoreChecklist::default(),
    };
    list.held = store.restore_marked() || store
        .agent_holds()?
        .iter()
        .any(|h| h.reason == HoldReason::Restored);
    list.server_id = identity.server_id;
    list.epoch = identity.epoch;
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
    if checklist(store)?.held && !store.start_restored(next_epoch(store)?)? {
        return Err(Error::Account);
    }
    if store.restore_marked() { fs::remove_file(store.root().join(Store::RESTORE_HOLD))?; }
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
}
