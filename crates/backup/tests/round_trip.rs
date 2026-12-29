use rusqlite::Connection;
use std::fs;
use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};
use zerohead_backup::*;
use zerohead_connectors::{Secret, SecretKey, open_zeroizing, seal};
use zerohead_core::{BackupPhase, HoldReason};
use zerohead_memory::{Author, MemoryRepo};
use zerohead_store::Store;

#[test]
fn a_copy_travels_and_stays_held_until_confirmed() {
    let temp = tempfile::tempdir().unwrap();
    let source = Arc::new(Store::open(temp.path().join("from")).unwrap());
    let id = source.create_company("Acme").unwrap().id;
    source.create_company("Second").unwrap();
    let company = source.company_dir(&id);
    let project = source
        .company(&id)
        .unwrap()
        .create_project("House", "/another/folder")
        .unwrap();
    let key = SecretKey::load_or_create(&source.root().join("connector.key")).unwrap();
    let secret = zerohead_store::new_token();
    let context = &["instance", "openrouter_key"];
    source
        .set_openrouter_key(&seal(&key, context, &Secret::new(&secret)).unwrap(), 123)
        .unwrap();
    source.add_device("Private phone name").unwrap();
    let db = Connection::open(source.root().join("instance.sqlite")).unwrap();
    db.execute_batch("INSERT INTO standalone_chats(id,title,adapter,created_at,updated_at,last_message_at) VALUES ('chat','History','pi',1,1,1);
        INSERT INTO standalone_chat_messages(id,chat_id,role,content,status,created_at) VALUES ('msg','chat','user','Hello','complete',1);
        INSERT INTO harness_connections(harness,path,version,connected_at) VALUES ('pi','/old/pi','1',1);
        INSERT INTO voice_config(id,mode,whisper_path,updated_at) VALUES(1,'local','/old/whisper',1);") .unwrap();
    let author = Author {
        name: "Ada".into(),
        id: "agent:ada".into(),
    };
    MemoryRepo::open(&company)
        .unwrap()
        .write("knowledge/idea.md", "An idea", &author, "Keep this")
        .unwrap();
    let agent = company.join("agents/ada");
    let worktree = company.join("worktrees/task");
    fs::create_dir_all(&worktree).unwrap();
    let git = |args: &[&str]| {
        let result = std::process::Command::new("git")
            .current_dir(&worktree)
            .args([
                "-c",
                "user.name=Test",
                "-c",
                "user.email=test@example.invalid",
                "-c",
                "commit.gpgsign=false",
                "-c",
                "core.hooksPath=",
            ])
            .args(args)
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
    };
    git(&["init"]);
    fs::write(worktree.join("plan"), "First\n").unwrap();
    git(&["add", "plan"]);
    git(&["commit", "-m", "initial"]);
    fs::write(worktree.join("plan"), "Second\n").unwrap();
    fs::write(worktree.join("new"), "Another\n").unwrap();
    let company_db = Connection::open(company.join("company.sqlite")).unwrap();
    company_db.execute("INSERT INTO tasks(id,number,title,status,kind,priority,created_by,created_at,updated_at) VALUES ('task',1,'Design','todo','work','normal','owner',1,1)",[]).unwrap();
    company_db.execute("INSERT INTO task_worktrees(task_id,project_id,path,branch,base_branch,base_commit,created_at,updated_at) VALUES ('task',?1,?2,'topic','main','base',1,1)", [project.id.as_str(),worktree.to_str().unwrap()]).unwrap();
    company_db.execute("INSERT INTO attachments(id,task_id,kind,title,mime_type,file_name,bytes,created_at) VALUES ('file','task','image','Sample','image/png','test.png',27,1)",[]).unwrap();
    for directory in ["node_modules", "sub/target", ".venv"] {
        fs::create_dir_all(agent.join(directory)).unwrap();
        fs::write(agent.join(directory).join("out"), "ignore").unwrap();
    }
    fs::write(agent.join("work"), vec![31; 200_000]).unwrap();
    #[cfg(unix)]
    {
        fs::write(agent.join("con.txt"), "bad name").unwrap();
        std::os::unix::fs::symlink(temp.path(), agent.join("escape")).unwrap();
    }
    for part in [
        "attachments/images/test.png",
        "runs/one.ndjson",
        "browser/profile",
    ] {
        let f = company.join(part);
        fs::create_dir_all(f.parent().unwrap()).unwrap();
        fs::write(f, part).unwrap();
    }
    let password = password(zerohead_store::new_token()).unwrap();
    let target = temp.path().join("copy.age");
    let cancel = AtomicBool::new(false);
    let progress = Progress {
        cancelled: &cancel,
        report: &|_| {},
    };
    let info = export(
        &ExportHold::take(source.clone()).unwrap(),
        &target,
        &password,
        &progress,
    )
    .unwrap();
    for skipped in ["node_modules", "sub/target", ".venv"] {
        assert!(
            info.excluded
                .iter()
                .any(|s| s.replace('\\', "/").ends_with(skipped))
        );
    }
    assert!(source.agent_holds().unwrap().is_empty());
    assert_eq!(info.uncommitted.len(), 1);
    assert_eq!(info.uncommitted[0].task_id, "task");
    assert!(matches!(
        check(&target, &zerohead_store::new_token().into(), &progress),
        Err(Error::Password)
    ));
    assert!(matches!(
        prepare(&source, &target, &password, &progress),
        Err(Error::Companies)
    ));
    let home = temp.path().join("to");
    let empty = Store::open(&home).unwrap();
    empty.set_setting("existing", "here").unwrap();
    fs::write(home.join("connect-link.json"), "old host").unwrap();
    let damaged = temp.path().join("damaged");
    let data = fs::read(&target).unwrap();
    assert!(data.starts_with(b"age-encryption.org/v1"));
    fs::write(&damaged, &data[..data.len() - 1]).unwrap();
    assert!(matches!(
        prepare(&empty, &damaged, &password, &progress),
        Err(Error::Damaged)
    ));
    assert!(!pending(&home));
    assert_eq!(
        empty.get_setting("existing").unwrap().as_deref(),
        Some("here")
    );
    prepare(&empty, &target, &password, &progress).unwrap();
    assert!(empty.create_company("Race").is_err());
    drop(empty);
    apply_pending(&home).unwrap();
    apply_pending(&home).unwrap();
    let restored = Store::open(&home).unwrap();
    let list = checklist(&restored).unwrap();
    assert!(list.held && list.whisper && list.ai_tools.contains(&"pi".to_owned()));
    assert_eq!(list.project_folders[0].path, "/another/folder");
    assert_eq!(restored.list_companies().unwrap().len(), 2);
    assert_eq!(
        restored
            .company(&id)
            .unwrap()
            .get_project(&project.id)
            .unwrap()
            .path,
        ""
    );
    assert!(restored.list_devices().unwrap().is_empty());
    assert!(!home.join("connect-link.json").exists());
    let company = restored.company_dir(&id);
    assert!(!company.join("memory-index.sqlite").exists());
    assert!(!company.join("browser").exists());
    assert!(!company.join("agents/ada/escape").exists());
    #[cfg(unix)]
    assert_eq!(
        fs::read_to_string(home.join(&list.renamed[0].saved_as)).unwrap(),
        "bad name"
    );
    assert!(company.join("attachments/images/test.png").is_file());
    let patch = fs::read_to_string(home.join(&list.uncommitted[0].patch)).unwrap();
    assert!(patch.contains("+Second") && patch.contains("+Another"));
    assert!(!company.join("worktrees").exists());
    assert_eq!(
        Connection::open(company.join("company.sqlite"))
            .unwrap()
            .query_row("SELECT file_name FROM attachments", [], |r| r
                .get::<_, String>(0))
            .unwrap(),
        "test.png"
    );
    let memory = MemoryRepo::open(&company).unwrap();
    assert_eq!(memory.read("knowledge/idea.md").unwrap().content, "An idea");
    assert_eq!(memory.changes(1, None).unwrap()[0].message, "Keep this");
    let key = SecretKey::load_or_create(&home.join("connector.key")).unwrap();
    let sealed = restored
        .get_openrouter_config()
        .unwrap()
        .api_key_sealed
        .unwrap();
    assert_eq!(
        open_zeroizing(&key, context, &sealed).unwrap().as_str(),
        secret
    );
    let db = Connection::open(home.join("instance.sqlite")).unwrap();
    assert_eq!(
        db.query_row("SELECT content FROM standalone_chat_messages", [], |r| {
            r.get::<_, String>(0)
        })
        .unwrap(),
        "Hello"
    );
    assert!(matches!(start_here(&restored, false), Err(Error::Confirm)));
    let started = start_here(&restored, true).unwrap();
    assert!(!started.held);
    assert_eq!(started.epoch, info.epoch + 1);
    assert_eq!(started.server_id, info.server_id);
    assert_eq!(start_here(&restored, true).unwrap().epoch, started.epoch);
    completed_start(&home).unwrap();
}

#[test]
fn cancel_mid_write_publishes_nothing_and_keeps_other_holds() {
    let temp = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(temp.path().join("data")).unwrap());
    store.hold_agents(HoldReason::SignedOut, None).unwrap();
    let cancel = AtomicBool::new(false);
    let progress = Progress {
        cancelled: &cancel,
        report: &|s| {
            if s.phase == BackupPhase::Copying && s.bytes > 0 {
                cancel.store(true, Ordering::Release);
            }
        },
    };
    let result = export(
        &ExportHold::take(store.clone()).unwrap(),
        &temp.path().join("file"),
        &zerohead_store::new_token().into(),
        &progress,
    );
    assert!(matches!(result, Err(Error::Cancelled)));
    assert_eq!(fs::read_dir(temp.path()).unwrap().count(), 1);
    let holds = store.agent_holds().unwrap();
    assert!(holds.len() == 1 && holds[0].reason == HoldReason::SignedOut);
}
