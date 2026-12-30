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
    source
        .set_setting("desktop_time_zone", "Asia/Tokyo")
        .unwrap();
    source.set_setting("time_zone", "Europe/London").unwrap();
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
    db.execute_batch("INSERT INTO chat_kept_hooks(body,received_at) VALUES(x'1234',1);
        INSERT INTO standalone_chats(id,title,adapter,created_at,updated_at,last_message_at) VALUES ('chat','History','pi',1,1,1);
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
    let packed = std::process::Command::new("git")
        .current_dir(company.join("memory"))
        .args(["gc", "--quiet"])
        .status()
        .unwrap();
    assert!(packed.success());
    fs::create_dir_all(agent.join("empty")).unwrap();
    fs::write(agent.join("changing"), "before").unwrap();
    fs::write(agent.join("gone"), "remove me").unwrap();
    fs::write(source.root().join("extra.data"), "outside").unwrap();
    fs::create_dir_all(source.root().join("companies/orphan")).unwrap();
    fs::create_dir_all(agent.join("repo/.git/refs/heads")).unwrap();
    fs::write(agent.join("repo/.git/refs/heads/target"), "branch").unwrap();
    source
        .set_update_mode(zerohead_core::UpdateMode::Off)
        .unwrap();
    source
        .change_telemetry(|s| s.install_id = Some("old".into()))
        .unwrap();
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
    git(&["branch", "base"]);
    git(&["commit", "--allow-empty", "-m", "task only"]);
    git(&["init", "nested"]);
    fs::write(worktree.join("plan"), "Second\n").unwrap();
    fs::write(worktree.join("new"), "Another\n").unwrap();
    let company_db = Connection::open(company.join("company.sqlite")).unwrap();
    company_db.execute_batch(r#"
        INSERT INTO agents(id,name,title,adapter,adapter_config,heartbeat_interval_s,created_at,updated_at)
         VALUES ('helper','Helper','Test','process','{"command":["program","--check","two words"],"env":{"TEST_NAME":"never-print-this"}}',3600,1,1);
        UPDATE projects SET environment='ssh',environment_config='{"host":"remote.example.invalid","remote_path":"/work","identity_file":"/old/key"}';
        INSERT INTO connectors(id,slug,name,url,auth,approval,created_at,updated_at) VALUES ('mcp','custom','Reports','https://reports.example.invalid/tools','none','always',1,1);
    "#).unwrap();
    company_db.execute("INSERT INTO tasks(id,number,title,status,kind,priority,created_by,created_at,updated_at) VALUES ('task',1,'Design','todo','work','normal','owner',1,1)",[]).unwrap();
    company_db.execute("INSERT INTO task_worktrees(task_id,project_id,path,branch,base_branch,base_commit,created_at,updated_at) VALUES ('task',?1,?2,'topic','main','base',1,1)", [project.id.as_str(),worktree.to_str().unwrap()]).unwrap();
    company_db
        .execute_batch(
            "UPDATE tasks SET status='done'; UPDATE task_worktrees SET base_branch='base';",
        )
        .unwrap();
    company_db.execute("INSERT INTO attachments(id,task_id,kind,title,mime_type,file_name,bytes,created_at) VALUES ('file','task','image','Sample','image/png','test.png',27,1)",[]).unwrap();
    company_db.execute(r#"INSERT INTO ui_blocks(id,company_id,task_id,kind,status,payload_json,entity_hashes_json,created_at)
        VALUES ('sample',?1,'task','page','active','{"kind":"page","title":"Sample","about":"An order","pictures":[]}','{}',1)"#,[id.as_str()]).unwrap();
    for directory in ["node_modules", "sub/target", ".venv"] {
        fs::create_dir_all(agent.join(directory)).unwrap();
        fs::write(agent.join(directory).join("out"), "ignore").unwrap();
    }
    fs::write(agent.join("package.json"), "{}").unwrap();
    fs::write(agent.join("sub/Cargo.toml"), "[workspace]").unwrap();
    fs::write(agent.join(".venv/pyvenv.cfg"), "home = python").unwrap();
    fs::write(agent.join("work"), vec![31; 200_000]).unwrap();
    #[cfg(unix)]
    {
        fs::write(agent.join("con.txt"), "bad name").unwrap();
        std::os::unix::fs::symlink(temp.path(), agent.join("escape")).unwrap();
    }
    for part in [
        "attachments/images/test.png",
        "attachments/pages/sample/source",
        "attachments/pages/unfinished/source",
        "attachments/pages/sample/360-dark.png",
        "attachments/pages/sample/photocopy-728-light.png",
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
    let changed = std::cell::Cell::new(false);
    let during = |s: zerohead_core::BackupStatus| {
        if s.phase == BackupPhase::Copying && s.total_bytes > 0 && !changed.replace(true) {
            fs::write(agent.join("changing"), "after and longer").unwrap();
            fs::remove_file(agent.join("gone")).unwrap();
            MemoryRepo::open(&company)
                .unwrap()
                .write("knowledge/later.md", "another", &author, "Later")
                .unwrap();
        }
    };
    let info = export(
        &ExportHold::take(source.clone()).unwrap(),
        &target,
        &password,
        &Progress {
            cancelled: &cancel,
            report: &during,
        },
    )
    .unwrap();
    for skipped in [
        "node_modules",
        "sub/target",
        ".venv",
        "changing",
        "gone",
        "extra.data",
        "companies/orphan",
    ] {
        assert!(
            info.excluded
                .iter()
                .any(|s| s.replace('\\', "/").ends_with(skipped))
        );
    }
    assert!(source.agent_holds().unwrap().is_empty());
    assert_eq!(info.uncommitted.len(), 1);
    assert_eq!(info.uncommitted[0].task_id, "task");
    assert_eq!(info.uncommitted[0].project, "House");
    assert!(info.uncommitted[0].bundle.is_some());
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
    empty
        .set_setting("desktop_time_zone", "Europe/Paris")
        .unwrap();
    Connection::open(home.join("instance.sqlite")).unwrap().execute_batch(r#"
        INSERT INTO harness_connections(harness,path,version,connected_at) VALUES ('acp_copilot','/here/copilot','1',1);
        INSERT INTO harness_details(harness,args) VALUES ('acp_copilot','["--here"]');
        INSERT INTO browser_config(id,binary_path,updated_at) VALUES(1,'/here/browser',1);
        INSERT INTO voice_config(id,mode,whisper_path,updated_at) VALUES(1,'local','/here/voice',1);
    "#).unwrap();
    empty.set_setting("existing", "here").unwrap();
    fs::write(home.join("connect-link.json"), "old host").unwrap();
    let damaged = temp.path().join("damaged");
    let data = fs::read(&target).unwrap();
    assert!(data.starts_with(b"age-encryption.org/v1"));
    let decrypted = age::Decryptor::new(data.as_slice())
        .unwrap()
        .decrypt(std::iter::once(
            &age::scrypt::Identity::new(password.clone()) as &dyn age::Identity,
        ))
        .unwrap();
    let raw = temp.path().join("saved.sqlite");
    let mut tar = tar::Archive::new(decrypted);
    let mut entry = tar.entries().unwrap().next().unwrap().unwrap();
    assert_eq!(
        entry.path().unwrap().as_ref(),
        std::path::Path::new("instance.sqlite")
    );
    std::io::copy(&mut entry, &mut fs::File::create(&raw).unwrap()).unwrap();
    let saved = Connection::open(raw).unwrap();
    assert!(
        !saved
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM settings WHERE key='desktop_time_zone')",
                [],
                |r| r.get::<_, bool>(0)
            )
            .unwrap()
    );
    let count = "SELECT count(*) FROM chat_kept_hooks";
    assert_eq!(
        saved.query_row(count, [], |r| r.get::<_, i64>(0)).unwrap(),
        0
    );
    assert_eq!(db.query_row(count, [], |r| r.get::<_, i64>(0)).unwrap(), 1);
    fs::write(&damaged, &data[..data.len() - 1]).unwrap();
    assert!(matches!(
        prepare_replacing(&empty, &damaged, &password, &progress, true),
        Err(Error::Damaged)
    ));
    assert!(!pending(&home));
    assert_eq!(
        empty.get_setting("existing").unwrap().as_deref(),
        Some("here")
    );
    assert!(matches!(
        prepare(&empty, &target, &password, &progress),
        Err(Error::Replace)
    ));
    prepare_replacing(&empty, &target, &password, &progress, true).unwrap();
    assert!(Store::open(&home).is_err());
    assert!(empty.create_company("Race").is_err());
    drop(empty);
    apply_pending(&home).unwrap();
    apply_pending(&home).unwrap();
    let restored = Store::open(&home).unwrap();
    assert_eq!(
        restored
            .get_setting("desktop_time_zone")
            .unwrap()
            .as_deref(),
        Some("Europe/Paris")
    );
    assert_eq!(
        restored.get_setting("time_zone").unwrap().as_deref(),
        Some("Europe/London")
    );
    let list = checklist(&restored).unwrap();
    assert!(
        list.programs
            .iter()
            .any(|s| s.contains("program") && s.contains("two words"))
    );
    assert!(
        list.programs
            .iter()
            .any(|s| s.contains("/here/copilot") && s.contains("--acp") && s.contains("--here"))
    );
    assert!(list.programs.iter().any(|s| s == "/here/browser"));
    assert!(list.programs.iter().any(|s| s == "/here/voice"));
    assert!(
        list.addresses
            .iter()
            .any(|s| s.contains("remote.example.invalid"))
    );
    assert!(
        list.addresses
            .iter()
            .any(|s| s.contains("reports.example.invalid/tools"))
    );
    assert!(list.routines.iter().any(|s| s.contains("3600")));
    assert!(
        list.environment_names
            .iter()
            .any(|s| s.contains("TEST_NAME"))
    );
    assert!(
        !serde_json::to_string(&list)
            .unwrap()
            .contains("never-print-this")
    );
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
    assert_eq!(
        fs::read_to_string(home.join("connect-link.json")).unwrap(),
        "old host"
    );
    assert!(restored.telemetry().unwrap().install_id.is_none());
    assert_eq!(
        restored.update_state().unwrap().mode,
        Some(zerohead_core::UpdateMode::Off)
    );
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
    assert!(company.join("attachments/pages/sample/source").is_file());
    assert!(!company.join("attachments/pages/unfinished").exists());
    assert!(
        company
            .join("attachments/pages/sample/photocopy-728-light.png")
            .is_file()
    );
    assert!(
        company
            .join("attachments/pages/sample/360-dark.png")
            .is_file()
    );
    assert!(company.join("agents/ada/empty").is_dir());
    assert!(
        company
            .join("agents/ada/repo/.git/refs/heads/target")
            .is_file()
    );
    let patch = fs::read_to_string(home.join(list.uncommitted[0].patch.as_ref().unwrap())).unwrap();
    assert!(
        home.join(list.uncommitted[0].bundle.as_ref().unwrap())
            .is_file()
    );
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
    assert_eq!(db.query_row(count, [], |r| r.get::<_, i64>(0)).unwrap(), 0);
    assert_eq!(
        db.query_row("SELECT content FROM standalone_chat_messages", [], |r| {
            r.get::<_, String>(0)
        })
        .unwrap(),
        "Hello"
    );
    assert!(matches!(start_here(&restored, false), Err(Error::Confirm)));
    let started = start_here(&restored, true).unwrap();
    restored.hold_agents(HoldReason::SignedOut, None).unwrap();
    assert!(!restored.can_restore().unwrap());
    assert!(matches!(
        prepare_replacing(&restored, &target, &password, &progress, true),
        Err(Error::Companies)
    ));
    restored.release_hold(HoldReason::SignedOut).unwrap();
    assert!(!started.held);
    assert_eq!(started.epoch, info.epoch + 1);
    assert_eq!(started.server_id, info.server_id);
    assert_eq!(start_here(&restored, true).unwrap().epoch, started.epoch);
    completed_start(&home).unwrap();
    let previous = checklist(&restored).unwrap().previous;
    assert_eq!(previous.len(), 1);
    assert!(previous[0].bytes > 0);
}

#[test]
fn another_file_is_allowed_only_before_the_first_start() {
    let temp = tempfile::tempdir().unwrap();
    let home = temp.path().join("to");
    let p = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    let password = zerohead_store::new_token().into();
    for label in ["First", "Second"] {
        let source = Arc::new(Store::open(temp.path().join(label)).unwrap());
        source.create_company(label).unwrap();
        if label == "First" {
            Connection::open(source.root().join("instance.sqlite"))
                .unwrap()
                .execute("INSERT INTO had_list VALUES (1,'source','list')", [])
                .unwrap();
        }
        let file = temp.path().join(format!("{label}.age"));
        export(&ExportHold::take(source).unwrap(), &file, &password, &p).unwrap();
        let store = Store::open(&home).unwrap();
        if label == "Second" {
            assert!(matches!(
                prepare(&store, &file, &password, &p),
                Err(Error::Replace)
            ));
        }
        prepare_replacing(&store, &file, &password, &p, true).unwrap();
        drop(store);
        apply_pending(&home).unwrap();
        completed_start(&home).unwrap();
        let store = Store::open(&home).unwrap();
        assert_eq!(store.list_companies().unwrap()[0].name, label);
        assert_eq!(
            store.account_last().unwrap().had,
            Some(("source".into(), "list".into()))
        );
        assert!(store.can_restore().unwrap());
    }
    let store = Store::open(&home).unwrap();
    start_here(&store, true).unwrap();
    store.hold_agents(HoldReason::Elsewhere, None).unwrap();
    assert!(!store.can_restore().unwrap());
    assert_eq!(checklist(&store).unwrap().previous.len(), 2);
}

#[test]
fn cancel_mid_write_publishes_nothing_and_keeps_other_holds() {
    let temp = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(temp.path().join("data")).unwrap());
    store.create_company("Cancel").unwrap();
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

/// An app follows a save by its phase. `planning` is the look before a save, which writes nothing, so an app
/// that sees it takes the save for one that is over.
#[test]
fn the_counting_of_a_save_is_part_of_the_save() {
    let temp = tempfile::tempdir().unwrap();
    let store = Arc::new(Store::open(temp.path().join("data")).unwrap());
    store.create_company("Counted").unwrap();
    let cancel = AtomicBool::new(false);
    let said = std::cell::RefCell::new(Vec::new());
    let progress = Progress {
        cancelled: &cancel,
        report: &|s| {
            said.borrow_mut().push((s.phase, s.total_bytes, s.message));
        },
    };
    plan(&store, &progress).unwrap();
    assert_eq!(
        said.take(),
        [(BackupPhase::Planning, 0, "Counting files…".to_owned())]
    );
    export(
        &ExportHold::take(store).unwrap(),
        &temp.path().join("file"),
        &zerohead_store::new_token().into(),
        &progress,
    )
    .unwrap();
    let said = said.take();
    assert_eq!(
        said[0],
        (BackupPhase::Copying, 0, "Counting files…".to_owned())
    );
    assert_eq!(said[1].2, "Saving your data…");
    assert!(said[1].1 > 0);
    let phases = [BackupPhase::Copying, BackupPhase::Checking];
    assert!(said.iter().all(|(phase, ..)| phases.contains(phase)));
}

#[test]
fn a_missing_project_is_reported_with_its_task_and_a_linked_memory_stops_the_copy() {
    let dir = tempfile::tempdir().unwrap();
    let store = Store::open(dir.path()).unwrap();
    let company = store.create_company("Papers").unwrap();
    let root = store.company_dir(&company.id);
    let tree = root.join("worktrees/task");
    fs::create_dir_all(&tree).unwrap();
    fs::write(tree.join(".git"), "gitdir: ../missing").unwrap();
    let db = Connection::open(root.join("company.sqlite")).unwrap();
    db.execute_batch("INSERT INTO projects(id,name,path,created_at,updated_at) VALUES('project','House','/gone',1,1);
      INSERT INTO tasks(id,number,title,status,kind,priority,created_by,created_at,updated_at) VALUES ('task',1,'Design','cancelled','work','normal','owner',1,1);
      INSERT INTO task_worktrees(task_id,project_id,path,branch,base_branch,base_commit,created_at,updated_at) VALUES ('task','project','/gone','topic','base','base',1,1)").unwrap();
    let p = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    let report = plan(&store, &p).unwrap();
    assert!(report.excluded.iter().any(|s| s.contains("House / Design")));
    #[cfg(unix)]
    {
        std::os::unix::fs::symlink(dir.path(), root.join("memory")).unwrap();
        assert!(matches!(plan(&store,&p),Err(Error::Source(name)) if name.ends_with("/memory")));
    }
}

#[test]
fn password_suggestions_have_six_groups_and_short_passwords_are_refused() {
    assert!(matches!(
        password("eleven!!!!!".into()),
        Err(Error::ShortPassword)
    ));
    let suggestion = suggest_password().unwrap();
    assert_eq!(suggestion.split('-').count(), 6);
    assert_ne!(suggestion, suggest_password().unwrap());
    assert!(password(suggestion).is_ok());
}

#[test]
fn missing_or_unreadable_key_names_the_file_instead_of_saving_unusable_credentials() {
    let temp = tempfile::tempdir().unwrap();
    let store = Store::open(temp.path()).unwrap();
    store.create_company("Test").unwrap();
    let context = &["instance", "openrouter_key"];
    let value = Secret::new(zerohead_store::new_token());
    store
        .set_openrouter_key(&seal(&SecretKey::generate(), context, &value).unwrap(), 1)
        .unwrap();
    let progress = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    for broken in [false, true] {
        if broken {
            fs::write(temp.path().join("connector.key"), "damaged").unwrap();
        }
        assert!(matches!(plan(&store,&progress),Err(Error::Source(name)) if name=="connector.key"));
    }
}
