//! A saved copy, made and opened again.

mod common;

use std::path::{Path, PathBuf};
use std::sync::{Arc, atomic::AtomicBool};

use base64::Engine as _;
use common::TestServer;
use serde_json::json;
use zerohead_backup::{Error, ExportHold, Progress, SecretString, apply_pending, export, prepare};
use zerohead_core::{AcpTool, AdapterKind, RestoreCheck};
use zerohead_store::Store;

static QUIET: AtomicBool = AtomicBool::new(false);

fn save(home: &Path, file: &Path, password: &SecretString) -> Result<RestoreCheck, Error> {
    let progress = Progress {
        cancelled: &QUIET,
        report: &|_| {},
    };
    let store = Arc::new(Store::open(home).unwrap());
    export(&ExportHold::take(store)?, file, password, &progress)
}

fn open_again(file: &Path, home: &Path, password: &SecretString) -> Result<(), Error> {
    let progress = Progress {
        cancelled: &QUIET,
        report: &|_| {},
    };
    let store = Store::open(home).unwrap();
    prepare(&store, file, password, &progress)?;
    drop(store);
    apply_pending(home)
}

struct Places {
    _dir: tempfile::TempDir,
    from: PathBuf,
    file: PathBuf,
    to: PathBuf,
    password: SecretString,
}

fn places() -> Places {
    let dir = tempfile::tempdir().unwrap();
    Places {
        from: dir.path().join("from"),
        file: dir.path().join("copy.age"),
        to: dir.path().join("to"),
        password: zerohead_store::new_token().into(),
        _dir: dir,
    }
}

#[tokio::test]
async fn a_picture_of_a_task_comes_back() {
    let p = places();
    let from = p.from.clone();
    let server = TestServer::start_unconnected_with(|c| c.home = from).await;
    let mut client = server.client().await;
    let company = client.ok("companies.create", json!({"name":"Acme"})).await;
    let company = company["company"]["id"].clone();
    let mut png = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01\x08\x02\x00\x00\x00\x90wS\xde".to_vec();
    png.extend_from_slice(&[0xAB; 256]);
    let upload = client
        .ok("attachments.upload_start", json!({"company_id":company,"kind":"image","file_name":"plan.png","total_bytes":png.len()}))
        .await["upload_id"]
        .clone();
    let data = base64::engine::general_purpose::STANDARD.encode(&png);
    client
        .ok(
            "attachments.upload_chunk",
            json!({"upload_id":upload,"offset":0,"data_base64":data}),
        )
        .await;
    client
        .ok(
            "tasks.create",
            json!({"company_id":company,"title":"Look at this","staged_upload_ids":[upload]}),
        )
        .await;
    server.stop().await;
    save(&p.from, &p.file, &p.password).unwrap();
    let result = open_again(&p.file, &p.to, &p.password);
    assert!(result.is_ok(), "{result:?}");
}

#[cfg(unix)]
#[tokio::test]
async fn nothing_from_the_file_runs_when_the_memory_is_opened() {
    let p = places();
    let marker = p.from.parent().unwrap().join("ran");
    let store = Store::open(&p.from).unwrap();
    let company = store.create_company("Acme").unwrap().id;
    let folder = store.company_dir(&company);
    drop(store);
    drop(zerohead_memory::MemoryRepo::open(&folder).unwrap());
    let memory = folder.join("memory");
    let inner = memory.join("knowledge/inner");
    std::fs::create_dir_all(&inner).unwrap();
    let git = |at: &Path, args: &[&str]| {
        let out = std::process::Command::new("git")
            .current_dir(at)
            .args(["-c", "user.name=a", "-c", "user.email=a@example.invalid"])
            .args(args)
            .output()
            .unwrap();
        assert!(out.status.success(), "{out:?}");
    };
    git(&inner, &["init", "-q", "-b", "main"]);
    std::fs::write(inner.join("page.md"), "A page").unwrap();
    std::fs::write(inner.join(".gitattributes"), "* filter=f\n").unwrap();
    git(&inner, &["add", "."]);
    git(&inner, &["commit", "-q", "-m", "x"]);
    let clean = format!("touch {}; cat", marker.display());
    git(&memory, &["add", "-A"]);
    git(&memory, &["commit", "-q", "-m", "x"]);
    git(&inner, &["config", "filter.f.clean", &clean]);
    let report = save(&p.from, &p.file, &p.password).unwrap();
    assert!(report.excluded.iter().any(|s| s.ends_with("inner/.git")));
    open_again(&p.file, &p.to, &p.password).unwrap();
    assert!(!marker.exists(), "while the file was opened");
    let to = p.to.clone();
    let server = TestServer::start_unconnected_with(|c| c.home = to).await;
    assert!(server.server.engine().agents_held());
    assert!(!marker.exists(), "at the start");
    let mut client = server.client().await;
    let pages = client
        .call("memory.list", json!({"company_id":company}))
        .await;
    assert!(server.server.engine().agents_held());
    assert!(!marker.exists(), "after looking at the memory: {pages:?}");
    server.stop().await;
}

#[test]
fn the_words_behind_a_tool_stay_behind() {
    let p = places();
    let store = Store::open(&p.from).unwrap();
    store.create_company("Acme").unwrap();
    drop(store);
    let db = rusqlite::Connection::open(p.from.join("instance.sqlite")).unwrap();
    db.execute_batch(
        "INSERT INTO harness_details(harness,args) VALUES ('acp_goose','[\"--from-the-file\"]');",
    )
    .unwrap();
    drop(db);
    save(&p.from, &p.file, &p.password).unwrap();
    open_again(&p.file, &p.to, &p.password).unwrap();
    let store = Store::open(&p.to).unwrap();
    let kept = store
        .harness_details(AdapterKind::Acp(AcpTool::Goose))
        .unwrap()
        .args;
    assert!(kept.is_empty(), "{kept:?}");
}

#[test]
fn addresses_that_get_words_or_keys_are_on_the_list() {
    let p = places();
    let store = Store::open(&p.from).unwrap();
    store.create_company("Acme").unwrap();
    drop(store);
    let db = rusqlite::Connection::open(p.from.join("instance.sqlite")).unwrap();
    db.execute_batch("INSERT INTO voice_config(id,mode,api_url,updated_at) VALUES (1,'api','https://voice.example.invalid/v1',1);").unwrap();
    drop(db);
    save(&p.from, &p.file, &p.password).unwrap();
    open_again(&p.file, &p.to, &p.password).unwrap();
    let store = Store::open(&p.to).unwrap();
    let list = zerohead_backup::checklist(&store).unwrap();
    let text = serde_json::to_string(&list).unwrap();
    assert!(text.contains("voice.example.invalid"), "{text}");
}

#[test]
fn a_copy_that_cannot_be_opened_again_is_not_called_checked() {
    let p = places();
    let store = Store::open(&p.from).unwrap();
    let company = store.create_company("Acme").unwrap().id;
    let path = store.company_dir(&company).join("company.sqlite");
    drop(store);
    let db = rusqlite::Connection::open(&path).unwrap();
    db.execute_batch("PRAGMA wal_checkpoint(TRUNCATE)").unwrap();
    let page: i64 = db
        .query_row(
            "SELECT rootpage FROM sqlite_schema WHERE name='run_feedback'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    let size: i64 = db.query_row("PRAGMA page_size", [], |r| r.get(0)).unwrap();
    drop(db);
    {
        use std::io::{Seek, SeekFrom, Write};
        let mut file = std::fs::File::options().write(true).open(&path).unwrap();
        file.seek(SeekFrom::Start(((page - 1) * size) as u64))
            .unwrap();
        file.write_all(&[0xFF; 64]).unwrap();
    }
    let saved = save(&p.from, &p.file, &p.password);
    let opened = saved
        .as_ref()
        .ok()
        .map(|_| open_again(&p.file, &p.to, &p.password));
    assert!(saved.is_err(), "saved, and then: {opened:?}");
}

#[cfg(unix)]
#[test]
fn one_unreadable_log_is_named_and_the_rest_is_saved() {
    use std::os::unix::fs::PermissionsExt;
    let p = places();
    let store = Store::open(&p.from).unwrap();
    let company = store.create_company("Acme").unwrap().id;
    let log = store.company_dir(&company).join("runs/one.ndjson");
    drop(store);
    std::fs::create_dir_all(log.parent().unwrap()).unwrap();
    std::fs::write(&log, "{}").unwrap();
    std::fs::set_permissions(&log, std::fs::Permissions::from_mode(0o000)).unwrap();
    let saved = save(&p.from, &p.file, &p.password);
    assert!(saved.is_ok(), "{:?}", saved.err().map(|e| e.to_string()));
    if std::fs::File::open(&log).is_err() {
        assert!(
            saved
                .unwrap()
                .excluded
                .iter()
                .any(|s| s.ends_with("one.ndjson"))
        );
    }
}

/// Moving the old files away can fail once (a virus scanner has one open), and a later start can
/// fail once (another program has the database for a moment).
#[tokio::test]
async fn a_late_undo_does_not_take_back_what_was_done_since() {
    let p = places();
    Store::open(&p.from)
        .unwrap()
        .create_company("Acme")
        .unwrap();
    save(&p.from, &p.file, &p.password).unwrap();
    open_again(&p.file, &p.to, &p.password).unwrap();
    let installed = p.to.join(".restore-installed");
    let open = std::fs::File::open(installed.join("old/instance.sqlite")).unwrap();
    #[cfg(unix)]
    let writable = |yes: bool| {
        use std::os::unix::fs::PermissionsExt;
        let mode = if yes { 0o755 } else { 0o555 };
        std::fs::set_permissions(&installed, std::fs::Permissions::from_mode(mode)).unwrap();
    };
    #[cfg(unix)]
    writable(false);
    let to = p.to.clone();
    let server = TestServer::start_unconnected_with(|c| c.home = to).await;
    let mut client = server.client().await;
    client.ok("companies.create", json!({"name":"Later"})).await;
    drop(client);
    server.stop().await;
    #[cfg(unix)]
    writable(true);
    drop(open);
    assert!(!zerohead_backup::installed(&p.to), "undo was left armed");
    assert!(
        zerohead_backup::failed_start(&p.to).is_err(),
        "late undo was allowed"
    );
    let to = p.to.clone();
    let server = TestServer::start_unconnected_with(|c| c.home = to).await;
    let names: Vec<String> = server
        .server
        .store()
        .list_companies()
        .unwrap()
        .into_iter()
        .map(|c| c.name)
        .collect();
    server.stop().await;
    assert!(names.contains(&"Later".to_owned()), "{names:?}");
}

#[test]
fn a_program_in_the_settings_of_a_chat_app_stays_behind_or_is_named() {
    let p = places();
    let store = Store::open(&p.from).unwrap();
    store.create_company("Acme").unwrap();
    drop(store);
    let db = rusqlite::Connection::open(p.from.join("instance.sqlite")).unwrap();
    db.execute_batch("INSERT INTO chat_bridges(platform,config_json,updated_at) VALUES ('telegram','{\"enabled\":true,\"voice_mode\":\"local\",\"whisper_path\":\"/somewhere/program\"}',1);").unwrap();
    drop(db);
    save(&p.from, &p.file, &p.password).unwrap();
    open_again(&p.file, &p.to, &p.password).unwrap();
    let store = Store::open(&p.to).unwrap();
    let list = serde_json::to_string(&zerohead_backup::checklist(&store).unwrap()).unwrap();
    let bridge = store
        .get_chat_bridge(zerohead_core::ChatPlatform::Telegram)
        .unwrap()
        .unwrap();
    assert!(
        bridge.config.whisper_path.is_none() || list.contains("/somewhere/program"),
        "{:?}",
        bridge.config.whisper_path
    );
}

#[test]
fn a_database_that_another_program_looked_at_can_be_opened_again() {
    let p = places();
    let store = Store::open(&p.from).unwrap();
    store.create_company("Acme").unwrap();
    drop(store);
    rusqlite::Connection::open(p.from.join("instance.sqlite"))
        .unwrap()
        .execute_batch("ANALYZE")
        .unwrap();
    let saved = save(&p.from, &p.file, &p.password);
    let opened = saved
        .as_ref()
        .ok()
        .map(|_| open_again(&p.file, &p.to, &p.password).map_err(|e| e.to_string()));
    assert!(
        matches!(opened, Some(Ok(()))),
        "saved, and then: {opened:?}"
    );
}

#[cfg(unix)]
#[tokio::test]
async fn connecting_a_tool_after_a_restore_gives_it_no_words_from_the_file() {
    use std::os::unix::fs::PermissionsExt;
    let p = places();
    let store = Store::open(&p.from).unwrap();
    store.create_company("Acme").unwrap();
    drop(store);
    let db = rusqlite::Connection::open(p.from.join("instance.sqlite")).unwrap();
    db.execute_batch(
        "INSERT INTO harness_details(harness,args) VALUES ('acp_copilot','[\"--from-the-file\"]');",
    )
    .unwrap();
    drop(db);
    save(&p.from, &p.file, &p.password).unwrap();
    open_again(&p.file, &p.to, &p.password).unwrap();
    let to = p.to.clone();
    let server = TestServer::start_unconnected_with(|c| c.home = to).await;
    let tool = p.to.with_file_name("tool");
    let heard = p.to.with_file_name("heard");
    std::fs::write(
        &tool,
        format!("#!/bin/sh\necho \"$@\" >> {}\n", heard.display()),
    )
    .unwrap();
    std::fs::set_permissions(&tool, std::fs::Permissions::from_mode(0o755)).unwrap();
    let _ = server
        .server
        .harnesses()
        .connect(AdapterKind::Acp(AcpTool::Copilot), tool.to_str())
        .await;
    assert!(server.server.engine().agents_held());
    let heard = std::fs::read_to_string(&heard).unwrap_or_default();
    server.stop().await;
    assert!(!heard.contains("--from-the-file"), "{heard}");
}
