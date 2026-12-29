//! What somebody could lose with a file that was "saved and checked" (review of 2026-12-30).

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, atomic::AtomicBool};

use rusqlite::Connection;
use zerohead_backup::{Error, ExportHold, Progress, apply_pending, export, pending};
use zerohead_core::RestoreCheck;
use zerohead_store::Store;

static QUIET: AtomicBool = AtomicBool::new(false);

fn quiet() -> Progress<'static> {
    Progress {
        cancelled: &QUIET,
        report: &|_| {},
    }
}

fn save(home: &Path, file: &Path) -> Result<RestoreCheck, Error> {
    let store = Arc::new(Store::open(home).unwrap());
    let password = zerohead_store::new_token().into();
    export(&ExportHold::take(store)?, file, &password, &quiet())
}

/// A data folder with one company, and the folder of that company.
fn acme(dir: &Path) -> (PathBuf, PathBuf) {
    let home = dir.join("data");
    let store = Store::open(&home).unwrap();
    let id = store.create_company("Acme").unwrap().id;
    let company = store.company_dir(&id);
    (home, company)
}

fn names(report: &RestoreCheck, what: &str) -> bool {
    report
        .excluded
        .iter()
        .any(|name| name.replace('\\', "/").contains(what))
}

/// `zerohead export` without a server, right after an update: the server is what brings the
/// databases of the companies up to date, and here it never ran.
#[test]
fn a_company_that_no_newer_server_opened_yet_is_saved() {
    let dir = tempfile::tempdir().unwrap();
    let (home, company) = acme(dir.path());
    for name in ["company.sqlite", "company.sqlite-wal", "company.sqlite-shm"] {
        let _ = fs::remove_file(company.join(name));
    }
    let steps = Path::new(env!("CARGO_MANIFEST_DIR")).join("../store/migrations/company");
    let mut steps: Vec<PathBuf> = fs::read_dir(steps)
        .unwrap()
        .map(|step| step.unwrap().path())
        .collect();
    steps.sort();
    let db = Connection::open(company.join("company.sqlite")).unwrap();
    // Before the project trackers.
    for (at, step) in steps.iter().take(40).enumerate() {
        db.execute_batch(&fs::read_to_string(step).unwrap())
            .unwrap();
        db.pragma_update(None, "user_version", at as i64 + 1)
            .unwrap();
    }
    drop(db);
    let original = fs::read(company.join("company.sqlite")).unwrap();
    let saved = save(&home, &dir.path().join("copy.zerohead"));
    assert!(saved.is_ok(), "{:?}", saved.err());
    assert_eq!(fs::read(company.join("company.sqlite")).unwrap(), original);
}

/// What a restore made room for is the person's own, and removing zerohead with the companies
/// deletes it. The file does not have it, so its list has to say so.
#[test]
fn what_was_here_before_a_restore_is_named_when_it_stays_behind() {
    let dir = tempfile::tempdir().unwrap();
    let (home, _) = acme(dir.path());
    let before = home.join("before-restore-2026-12-29-101500/skills");
    fs::create_dir_all(&before).unwrap();
    fs::write(before.join("how-we-write.md"), "Years of it").unwrap();
    let report = save(&home, &dir.path().join("copy.zerohead")).unwrap();
    assert!(
        names(&report, "before-restore-2026-12-29-101500 (11 bytes)"),
        "{:?}",
        report.excluded
    );
}

/// `target` is an ordinary word, and most people's agents build no Rust program.
#[test]
fn a_folder_of_documents_called_target_is_saved() {
    let dir = tempfile::tempdir().unwrap();
    let (home, company) = acme(dir.path());
    let folder = company.join("agents/ada/marketing/target");
    fs::create_dir_all(&folder).unwrap();
    fs::write(folder.join("customers.md"), "Three months of interviews").unwrap();
    for name in ["node_modules", ".venv"] {
        let folder = company.join("agents/ada/marketing").join(name);
        fs::create_dir_all(&folder).unwrap();
        fs::write(folder.join("customers.md"), "Interviews").unwrap();
    }
    let source = Arc::new(Store::open(&home).unwrap());
    let password = zerohead_store::new_token().into();
    let file = dir.path().join("copy.zerohead");
    let report = export(
        &ExportHold::take(source).unwrap(),
        &file,
        &password,
        &quiet(),
    )
    .unwrap();
    assert!(!names(&report, "marketing/"), "{:?}", report.excluded);
    let to = dir.path().join("to");
    zerohead_backup::prepare(&Store::open(&to).unwrap(), &file, &password, &quiet()).unwrap();
    apply_pending(&to).unwrap();
    let restored = to
        .join(company.strip_prefix(home).unwrap())
        .join("agents/ada/marketing");
    for name in ["target", "node_modules", ".venv"] {
        assert!(restored.join(name).join("customers.md").is_file());
    }
}

/// The folder of a task never travels. What Git ignores in it is in neither the patch nor the
/// bundle, and nobody hears of it.
#[test]
fn a_file_that_git_ignores_in_the_folder_of_a_task_is_saved_or_named() {
    let dir = tempfile::tempdir().unwrap();
    let (home, company) = acme(dir.path());
    let tree = company.join("worktrees/task");
    fs::create_dir_all(tree.join("out")).unwrap();
    fs::write(tree.join(".gitignore"), "out/\n").unwrap();
    fs::write(tree.join("plan"), "First\n").unwrap();
    let git = |folder: &Path, args: &[&str]| {
        let done = std::process::Command::new("git")
            .current_dir(folder)
            .args(["-c", "user.name=a", "-c", "user.email=a@example.invalid"])
            .args(["-c", "commit.gpgsign=false"])
            .args(["-c", "protocol.file.allow=always"])
            .args(args)
            .status()
            .unwrap();
        assert!(done.success());
    };
    let child = dir.path().join("child");
    fs::create_dir(&child).unwrap();
    git(&child, &["init", "-q"]);
    fs::write(child.join("article"), "draft").unwrap();
    git(&child, &["add", "."]);
    git(&child, &["commit", "-qm", "draft"]);
    git(&tree, &["init", "-q"]);
    git(
        &tree,
        &[
            "submodule",
            "add",
            &child.to_string_lossy().replace('\\', "/"),
            "parts",
        ],
    );
    git(&tree, &["add", "."]);
    git(&tree, &["commit", "-qm", "first"]);
    git(
        &tree.join("parts"),
        &[
            "submodule",
            "add",
            &child.to_string_lossy().replace('\\', "/"),
            "more",
        ],
    );
    git(
        &tree.join("parts"),
        &["commit", "-qm", "add another module"],
    );
    fs::write(tree.join("parts/more/article"), "second draft").unwrap();
    fs::write(tree.join("parts/article"), "revised").unwrap();
    fs::write(tree.join("parts/notes"), "new").unwrap();
    fs::write(tree.join("out/report.pdf"), "What the agent made").unwrap();
    fs::write(tree.join("out/draft"), "Another file").unwrap();
    let db = Connection::open(company.join("company.sqlite")).unwrap();
    db.execute_batch("INSERT INTO projects(id,name,path,created_at,updated_at) VALUES('project','House','/gone',1,1);
        INSERT INTO tasks(id,number,title,status,kind,priority,created_by,created_at,updated_at) VALUES ('task',1,'Design','in_review','work','normal','owner',1,1);
        INSERT INTO task_worktrees(task_id,project_id,path,branch,base_branch,base_commit,created_at,updated_at) VALUES ('task','project','/gone','topic','HEAD','base',1,1)").unwrap();
    drop(db);
    let report = save(&home, &dir.path().join("copy.zerohead")).unwrap();
    assert!(
        names(&report, "worktrees/task/out: 2 files ignored by Git"),
        "{:?}",
        report.excluded
    );
    assert!(
        names(
            &report,
            "worktrees/task/parts: 3 changes in a Git submodule"
        ),
        "{:?}",
        report.excluded
    );
    assert!(
        names(
            &report,
            "worktrees/task/parts/more: 1 change in a Git submodule"
        ),
        "{:?}",
        report.excluded
    );
    assert!(!names(&report, "report.pdf"));
}

/// The undo is over and everything is back, and only the note about it cannot be written, as on a
/// full disk. A folder in its place stands for that here.
#[test]
fn an_undo_that_cannot_write_its_note_still_lets_zerohead_start() {
    let dir = tempfile::tempdir().unwrap();
    let home = dir.path();
    let job = home.join(".restore-ready");
    fs::create_dir_all(job.join("old")).unwrap();
    fs::create_dir(job.join("next")).unwrap();
    fs::write(job.join("undo"), []).unwrap();
    fs::write(job.join("old/instance.sqlite"), "old").unwrap();
    fs::create_dir(home.join(".restore-failed")).unwrap();
    apply_pending(home).unwrap();
    assert_eq!(fs::read(home.join("instance.sqlite")).unwrap(), b"old");
    assert!(!pending(home), "no start gets past this");
}

#[test]
fn a_file_created_while_saving_wins() {
    let dir = tempfile::tempdir().unwrap();
    let (home, _) = acme(dir.path());
    let file = dir.path().join("copy.zerohead");
    let store = Arc::new(Store::open(home).unwrap());
    let hold = ExportHold::take(store).unwrap();
    let password = zerohead_store::new_token().into();
    let report = |status: zerohead_core::BackupStatus| {
        if status.phase == zerohead_core::BackupPhase::Checking && !file.exists() {
            fs::write(&file, "mine").unwrap();
        }
    };
    assert!(
        export(
            &hold,
            &file,
            &password,
            &Progress {
                cancelled: &QUIET,
                report: &report
            }
        )
        .is_err()
    );
    assert_eq!(fs::read(&file).unwrap(), b"mine");
    assert!(matches!(
        export(&hold, &file, &password, &quiet()),
        Err(Error::Target)
    ));
}

/// "A USB disk … is safest", says the app. Most of them are formatted for every system.
#[cfg(target_os = "macos")]
#[test]
fn a_usb_disk_that_every_system_reads_takes_the_file() {
    use std::process::Command;
    let dir = tempfile::tempdir().unwrap();
    let (home, _) = acme(dir.path());
    let mut wrong = Vec::new();
    for kind in ["ExFAT", "MS-DOS FAT32"] {
        let image = dir.path().join(format!("{kind}.dmg"));
        let at = dir.path().join(format!("usb {kind}"));
        fs::create_dir(&at).unwrap();
        let made = Command::new("hdiutil")
            .args([
                "create", "-quiet", "-size", "200m", "-volname", "USB", "-fs", kind,
            ])
            .arg(&image)
            .status()
            .unwrap();
        assert!(made.success(), "{kind}");
        let attached = Command::new("hdiutil")
            .args(["attach", "-quiet", "-nobrowse", "-mountpoint"])
            .arg(&at)
            .arg(&image)
            .status()
            .unwrap();
        assert!(attached.success(), "{kind}");
        let file = at.join("copy.zerohead");
        let saved = save(&home, &file);
        let there = file.metadata().is_ok_and(|m| m.len() > 0);
        let _ = Command::new("hdiutil")
            .args(["detach", "-quiet", "-force"])
            .arg(&at)
            .status();
        if saved.is_err() || !there {
            wrong.push(format!("{kind}: {:?}, the file is there: {there}", saved));
        }
    }
    assert!(wrong.is_empty(), "{wrong:#?}");
}
