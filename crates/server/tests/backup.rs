mod common;

use common::{TestServer, fake_agent};
use serde_json::json;
use std::time::Duration;

#[tokio::test]
async fn an_archived_agent_from_an_old_file_can_still_be_taken_back() {
    use zerohead_backup::{ExportHold, Progress, apply_pending, export, prepare};
    use zerohead_store::Store;
    let dir = tempfile::tempdir().unwrap();
    let (from, to) = (dir.path().join("from"), dir.path().join("to"));
    let source = std::sync::Arc::new(Store::open(&from).unwrap());
    let company = source.create_company("Acme").unwrap().id;
    let folder = source.company_dir(&company);
    let archived = zerohead_core::now_ms() - 35 * 24 * 60 * 60 * 1000;
    rusqlite::Connection::open(folder.join("company.sqlite"))
        .unwrap().execute(
            "INSERT INTO agents(id,name,title,adapter,adapter_config,status,archived_at,created_at,updated_at)
             VALUES ('bo','Bo','Writer','claude_code','{}','paused',?1,1,1)",
            [archived],
        ).unwrap();
    let work = folder.join("agents/bo/novel.md");
    std::fs::create_dir_all(work.parent().unwrap()).unwrap();
    std::fs::write(&work, "Chapter one").unwrap();
    let progress = Progress {
        cancelled: &std::sync::atomic::AtomicBool::new(false),
        report: &|_| {},
    };
    let password = zerohead_store::new_token().into();
    let file = dir.path().join("copy.zerohead");
    export(
        &ExportHold::take(source).unwrap(),
        &file,
        &password,
        &progress,
    )
    .unwrap();
    let target = Store::open(&to).unwrap();
    let before = zerohead_core::now_ms();
    prepare(&target, &file, &password, &progress).unwrap();
    drop(target);
    apply_pending(&to).unwrap();
    let folder = to.join("companies").join(company.as_str());
    let since: i64 = rusqlite::Connection::open(folder.join("company.sqlite"))
        .unwrap()
        .query_row("SELECT archived_at FROM agents WHERE id='bo'", [], |row| {
            row.get(0)
        })
        .unwrap();
    assert!((before..=zerohead_core::now_ms()).contains(&since));
    let server = TestServer::start_unconnected_with(|config| config.home = to).await;
    let engine = server.server.engine();
    assert!(engine.agents_held());
    assert_eq!(
        engine
            .sweep_archived_at(since + 31 * 24 * 60 * 60 * 1000)
            .unwrap(),
        0
    );
    let mut client = server.client().await;
    client
        .ok(
            "agents.restore",
            json!({"company_id": company.as_str(), "agent_id": "bo"}),
        )
        .await;
    server.stop().await;
    assert_eq!(
        std::fs::read(folder.join("agents/bo/novel.md")).unwrap(),
        b"Chapter one"
    );
}

#[tokio::test]
async fn shutdown_releases_the_installation_before_the_next_restore() {
    let TestServer { server, dir } = TestServer::start_unconnected().await;
    let store = std::sync::Arc::downgrade(server.store());
    server.shutdown().await;
    tokio::time::timeout(Duration::from_secs(5), async {
        while store.strong_count() != 0 {
            tokio::task::yield_now().await;
        }
    })
    .await
    .expect("the old server still owns its database");
    let instance = dir.path().join("data/instance.sqlite");
    std::fs::rename(&instance, instance.with_extension("previous")).unwrap();
}

#[tokio::test]
async fn restore_marker_alone_holds_chat_check_in_and_manual_work() {
    let server = TestServer::start().await;
    let store = server.server.store();
    std::fs::write(store.root().join(zerohead_store::Store::RESTORE_HOLD), []).unwrap();
    let mut client = server.client().await;
    let company =
        client.ok("companies.create", json!({"name":"Held"})).await["company"]["id"].clone();
    let agent=client.ok("agents.create",json!({"company_id":company,"name":"Ada","title":"Helper","adapter":"claude_code","adapter_config":fake_agent("hang")})).await["agent"]["id"].clone();
    let params = json!({"company_id":company,"agent_id":agent});
    assert!(client.call("agents.run_now", params.clone()).await.is_err());
    let chat = client.ok("bot_chats.open", params).await["chat"].clone();
    client.ok("bot_chats.send",json!({"company_id":company,"task_id":chat["task_id"],"body":"Wait","generation":chat["generation"],"key":"test-1"})).await;
    server.server.engine().tick().await.unwrap();
    assert_eq!(
        client.ok("runs.list", json!({"company_id":company})).await["runs"],
        json!([])
    );
    server.stop().await;
}

#[tokio::test]
async fn a_failed_start_restores_the_old_install_and_reports_why() {
    let root = tempfile::tempdir().unwrap();
    let home = root.path();
    let old = home.join(".restore-installed/old");
    std::fs::create_dir_all(home.join(".restore-installed/next")).unwrap();
    std::fs::write(home.join(".restore-installed/placing"), []).unwrap();
    std::fs::write(home.join("instance.sqlite"), "not a database").unwrap();
    zerohead_store::Store::open(&old)
        .unwrap()
        .set_setting("old", "yes")
        .unwrap();
    std::fs::create_dir(home.join(".saving-abandoned")).unwrap();
    let server = TestServer::start_unconnected_with(|c| c.home = home.into()).await;
    assert_eq!(
        server.server.store().get_setting("old").unwrap().as_deref(),
        Some("yes")
    );
    assert!(
        zerohead_backup::checklist(server.server.store())
            .unwrap()
            .problem
            .is_some()
    );
    assert!(!home.join(".saving-abandoned").exists());
    server.stop().await;
}

#[tokio::test]
async fn changed_database_schemas_never_reach_server_start() {
    use zerohead_backup::{Error, ExportHold, Progress, export};
    let dir = tempfile::tempdir().unwrap();
    let home = dir.path().join("to");
    let target = zerohead_store::Store::open(&home).unwrap();
    for (index, company) in [false, true].into_iter().enumerate() {
        let source = std::sync::Arc::new(
            zerohead_store::Store::open(dir.path().join(index.to_string())).unwrap(),
        );
        let id = source.create_company("Rejected").unwrap().id;
        let (db, change) = if company {
            (
                source.company_dir(&id).join("company.sqlite"),
                "ALTER TABLE agents ADD COLUMN unexpected TEXT",
            )
        } else {
            (
                source.root().join("instance.sqlite"),
                "CREATE TRIGGER foreign_insert AFTER INSERT ON agent_holds BEGIN SELECT 1; END",
            )
        };
        rusqlite::Connection::open(db)
            .unwrap()
            .execute_batch(change)
            .unwrap();
        let password = zerohead_store::new_token().into();
        let file = dir.path().join(format!("{index}.age"));
        let progress = Progress {
            cancelled: &std::sync::atomic::AtomicBool::new(false),
            report: &|_| {},
        };
        let result = export(
            &ExportHold::take(source).unwrap(),
            &file,
            &password,
            &progress,
        );
        assert!(matches!(result, Err(Error::Schema(_))));
        assert!(!file.exists());
        assert!(!zerohead_backup::pending(&home));
    }
    drop(target);
    let server = TestServer::start_unconnected_with(|c| c.home = home.clone()).await;
    assert!(server.server.store().list_companies().unwrap().is_empty());
    server.stop().await;
}

#[tokio::test]
async fn export_waits_cancels_and_can_stop_the_running_agent() {
    let server = TestServer::start().await;
    // A paired browser on the same computer may neither save nor replace the data.
    let mut browser = server.client().await;
    for method in ["backup.plan", "backup.status", "restore.checklist"] {
        assert!(browser.call(method, json!({})).await.is_err(), "{method}");
    }
    let access: serde_json::Value =
        serde_json::from_slice(&std::fs::read(server.dir.path().join("data/access.json")).unwrap())
            .unwrap();
    let mut client = server.connect().await;
    client
        .ok("auth.login", json!({ "token": access["token"] }))
        .await;
    let company =
        client.ok("companies.create", json!({"name":"Acme"})).await["company"]["id"].clone();
    let agent = client.ok("agents.create",json!({"company_id":company,"name":"Ada","title":"Engineer","adapter":"claude_code","adapter_config":fake_agent("hang")})).await["agent"]["id"].clone();
    client
        .ok(
            "tasks.create",
            json!({"company_id":company,"title":"Keep going","assignee_agent_id":agent}),
        )
        .await;
    tokio::time::timeout(Duration::from_secs(30), async {
        loop {
            let runs = client.ok("runs.list", json!({"company_id":company})).await;
            if runs["runs"][0]["status"] == "running" {
                break;
            }
        }
    })
    .await
    .unwrap();
    let file = server.dir.path().join("copy.age");
    let password = zerohead_store::new_token();
    let mut params = json!({"id":"first","path":file,"password":password,"stop_runs":false});
    let started = client.ok("backup.start", params.clone()).await;
    assert_eq!(started["phase"], "waiting_for_runs");
    assert_eq!(
        (&started["id"], &started["kind"]),
        (&json!("first"), &json!("save"))
    );
    assert!(server.server.engine().agents_held());
    // A form that only counts is refused meanwhile, and closing it stops nothing but its own look.
    client.fails("backup.plan", json!({"id":"look"})).await;
    let nobody = client.ok("backup.cancel", json!({"id":"look"})).await;
    assert_eq!(
        (&nobody["id"], &nobody["phase"]),
        (&json!(""), &json!("idle"))
    );
    assert!(!client.fails("backup.cancel", json!({})).await.is_empty());
    let goes_on = client.ok("backup.status", json!({"id":"first"})).await;
    assert_eq!(goes_on["phase"], "waiting_for_runs");
    client.ok("backup.cancel", json!({"id":"first"})).await;
    tokio::time::timeout(Duration::from_secs(30), async {
        while client.ok("backup.status", json!({"id":"first"})).await["phase"] != "cancelled" {
            tokio::task::yield_now().await;
        }
    })
    .await
    .unwrap();
    assert!(!file.exists());
    assert_eq!(server.server.engine().runs_going(), 1);
    params["stop_runs"] = true.into();
    params["id"] = "second".into();
    client.ok("backup.start", params).await;
    tokio::time::timeout(Duration::from_secs(180), async {
        let mut tick = tokio::time::interval(Duration::from_millis(100));
        loop {
            tick.tick().await;
            let status = client.ok("backup.status", json!({"id":"second"})).await;
            assert_eq!(status["id"], "second", "{status}");
            assert!(!status.to_string().contains(&password));
            assert_ne!(status["phase"], "failed", "{status}");
            if status["phase"] == "done" {
                break;
            }
        }
    })
    .await
    .unwrap();
    assert!(file.is_file());
    assert_eq!(server.server.engine().runs_going(), 0);
    assert!(!server.server.engine().agents_held());
    // Whoever asks late hears about their own one, also after others.
    tokio::time::timeout(Duration::from_secs(30), async {
        // It lets go a moment after it said that it is done.
        while client
            .call("backup.plan", json!({"id":"look"}))
            .await
            .is_err()
        {
            tokio::task::yield_now().await;
        }
    })
    .await
    .unwrap();
    for (id, phase) in [("first", "cancelled"), ("second", "done"), ("look", "idle")] {
        let status = client.ok("backup.status", json!({"id":id})).await;
        assert_eq!(
            (&status["id"], &status["phase"]),
            (&json!(id), &json!(phase))
        );
    }
    let unknown = client.ok("backup.status", json!({"id":"never"})).await;
    assert_eq!(
        (&unknown["id"], &unknown["phase"]),
        (&json!(""), &json!("idle"))
    );
    server.stop().await;
}
