//! Same encrypted bytes on three OSes. Never point the fixture at an existing install.
use super::{Account, Client, TestServer, attach, local, status};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use serde_json::{Value, json};
use std::{
    path::{Path, PathBuf},
    time::Duration,
};

// Deliberately public, only for this entirely synthetic artifact.
const WORDS: &str = "synthetic-move-fixture-only";

fn test_path() -> Option<PathBuf> {
    let Some(file) = std::env::var_os("ZEROHEAD_MOVE_FILE") else {
        eprintln!("Skipping: ZEROHEAD_MOVE_FILE is unset.");
        return None;
    };
    Some(PathBuf::from(file))
}

fn samples() -> [(&'static str, &'static str, Vec<u8>); 4] {
    let mut image=b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01\x08\x02\x00\x00\x00\x90wS\xde".to_vec();
    image.extend_from_slice(&[0xab; 256]);
    let mut video = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2".to_vec();
    video.extend_from_slice(&[0xcd; 512]);
    [
        ("image", "chart.png", image),
        ("video", "sample.mp4", video),
        ("audio", "sample.flac", b"fLaC sample recording".to_vec()),
        ("document", "prices.csv", b"Item,Price\nCoffee,4\n".to_vec()),
    ]
}

async fn uploads(client: &mut Client, target: Value) -> Vec<Value> {
    let mut ids = vec![];
    for (kind, name, bytes) in samples() {
        let mut params = target.clone();
        params["kind"] = json!(kind);
        params["title"] = json!(name);
        params["file_name"] = json!(name);
        params["total_bytes"] = json!(bytes.len());
        let upload = client.ok("attachments.upload_start", params).await["upload_id"].clone();
        client
            .ok(
                "attachments.upload_chunk",
                json!({"upload_id":upload,"offset":0,"data_base64":STANDARD.encode(bytes)}),
            )
            .await;
        ids.push(upload);
    }
    ids
}

async fn until(client: &mut Client, phase: &str) {
    tokio::time::timeout(Duration::from_secs(300), async {
        let mut tick = tokio::time::interval(Duration::from_millis(100));
        loop {
            tick.tick().await;
            let value = client.ok("backup.status", json!({})).await;
            assert_ne!(value["phase"], "failed", "{value}");
            if value["phase"] == phase {
                break;
            }
        }
    })
    .await
    .unwrap();
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn move_save_on_linux() {
    let Some(file) = test_path() else { return };
    let server = TestServer::start().await;
    let mut client = local(&server).await;
    let company = client
        .ok("companies.create", json!({"name":"Sample company"}))
        .await["company"]["id"]
        .clone();
    let agent=client.ok("agents.create",json!({"company_id":company,"name":"Ada","title":"Helper","adapter":"claude_code","paused":true})).await["agent"]["id"].clone();
    client.ok("memory.write",json!({"company_id":company,"agent_id":agent,"path":"knowledge/sample.md","content":"A note for Ada","message":"Sample"})).await;
    client.ok("personal_skills.save",json!({"path":"skills/review/SKILL.md","frontmatter":{"name":"Review"},"body":"Review it."})).await;
    client.ok("routines.create",json!({"company_id":company,"title":"Morning","instructions":"Look.","agent_id":agent,"schedule":{"kind":"every_hours","hours":24},"time_zone":"UTC"})).await;
    let ids = uploads(&mut client, json!({"company_id":company})).await;
    client
        .ok(
            "tasks.create",
            json!({"company_id":company,"title":"Review these files","staged_upload_ids":ids}),
        )
        .await;
    // Rows and bytes left by a version that could write standalone chats.
    let store = server.server.store();
    let chat = store
        .create_standalone_chat(zerohead_store::NewStandaloneChat {
            title: "Saved".into(),
            adapter: zerohead_core::AdapterKind::Pi,
            model: None,
            effort: None,
            company_id: Some(zerohead_core::CompanyId::from(company.as_str().unwrap())),
        })
        .unwrap();
    let (_, owner, answer, _) = store
        .begin_standalone_chat_turn(&chat.id, "Read these", None)
        .unwrap();
    store
        .finish_standalone_chat_turn(
            &chat.id,
            &answer.id,
            zerohead_store::StandaloneChatFinish {
                content: "Done".into(),
                status: zerohead_core::StandaloneChatMessageStatus::Complete,
                error: None,
                input_tokens: None,
                output_tokens: None,
                cost_e7: None,
            },
        )
        .unwrap();
    let dir = store.standalone_chat_attachments_dir(&chat.id).unwrap();
    std::fs::create_dir_all(&dir).unwrap();
    for (kind, name, bytes) in samples().into_iter().take(3) {
        let id = zerohead_core::AttachmentId::new();
        let file = format!("{id}.{}", name.rsplit('.').next().unwrap());
        std::fs::write(dir.join(&file), &bytes).unwrap();
        store
            .insert_standalone_chat_attachment(zerohead_store::NewStandaloneChatAttachment {
                id,
                chat_id: chat.id.clone(),
                message_id: owner.id.clone(),
                kind: zerohead_core::parse_enum(kind).unwrap(),
                title: name.into(),
                caption: None,
                mime_type: Some(
                    match kind {
                        "image" => "image/png",
                        "video" => "video/mp4",
                        _ => "audio/flac",
                    }
                    .into(),
                ),
                file_name: Some(file),
                bytes: Some(bytes.len() as _),
                sha256: None,
                url: None,
            })
            .unwrap();
    }
    client
        .ok(
            "backup.start",
            json!({"path":file,"password":WORDS,"stop_runs":false}),
        )
        .await;
    until(&mut client, "done").await;
    server.stop().await;
    restore(&file).await;
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn move_restore_from_linux() {
    let Some(file) = test_path() else { return };
    restore(&file).await;
}

async fn restore(file: &Path) {
    let mut a = Account::new().await;
    let original = status(&mut a.client).await;
    let tools = a.server.server.store().list_harness_connections().unwrap();
    assert!(!tools.is_empty());
    a.client
        .ok(
            "restore.start",
            json!({"path":file,"password":WORDS,"replace":true}),
        )
        .await;
    until(&mut a.client, "restart_needed").await;
    let TestServer { server, dir } = a.server;
    server.shutdown().await;
    let home = dir.path().join("data");
    a.server = TestServer::start_unconnected_with(|c| c.home = home).await;
    a.server.dir = dir;
    a.client = local(&a.server).await;
    let client = &mut a.client;
    let account = status(client).await;
    assert_eq!(account["account_id"], original["account_id"]);
    assert_eq!(account["list_id"], original["list_id"]);
    assert_eq!(account["agents_held"], true);
    for tool in tools {
        let saved = a
            .server
            .server
            .store()
            .harness_connection(tool.harness)
            .unwrap()
            .unwrap();
        assert_eq!(saved.path, tool.path);
    }
    let company = client.ok("companies.list", json!({})).await["companies"][0]["id"].clone();
    let agent = client
        .ok("agents.list", json!({"company_id":company}))
        .await["agents"][0]["id"]
        .clone();
    let page = client
        .ok(
            "memory.read",
            json!({"company_id":company,"agent_id":agent,"path":"knowledge/sample.md"}),
        )
        .await;
    assert!(page.to_string().contains("A note for Ada"));
    assert_eq!(
        client
            .ok(
                "personal_skills.get",
                json!({"path":"skills/review/SKILL.md"})
            )
            .await["skill"]["body"]
            .as_str()
            .unwrap()
            .trim(),
        "Review it."
    );
    assert_eq!(
        client
            .ok("routines.list", json!({"company_id":company}))
            .await["routines"][0]["title"],
        "Morning"
    );
    let tasks = client.ok("tasks.list", json!({"company_id":company})).await;
    let task = tasks["tasks"]
        .as_array()
        .unwrap()
        .iter()
        .find(|task| task["title"] == "Review these files")
        .unwrap()["id"]
        .clone();
    let chat = client.ok("standalone_chat.list", json!({})).await["chats"][0]["id"].clone();
    let message = client
        .ok("standalone_chat.get", json!({"chat_id":chat}))
        .await["messages"][0]["id"]
        .clone();
    let task_files = client
        .ok(
            "attachments.list",
            json!({"company_id":company,"task_id":task}),
        )
        .await;
    let chat_files = client
        .ok(
            "standalone_chat.attachments",
            json!({"chat_id":chat,"message_id":message}),
        )
        .await;
    for (target, files, count) in [
        (json!({"company_id":company}), task_files, 4),
        (json!({"chat_id":chat}), chat_files, 3),
    ] {
        let files = files["attachments"].as_array().unwrap();
        assert_eq!(files.len(), count);
        for (kind, _, expected) in samples().into_iter().take(count) {
            let item = files.iter().find(|f| f["kind"] == kind).unwrap();
            let mut params = target.clone();
            params["attachment_id"] = item["id"].clone();
            assert_eq!(
                client.ok("attachments.read", params).await["data_base64"],
                STANDARD.encode(expected)
            );
        }
    }
    assert!(
        client
            .call("restore.start_here", json!({"confirmed":true}))
            .await
            .is_err()
    );
    attach(&a.service, client, &a.phone).await;
    assert_eq!(
        client
            .ok("restore.start_here", json!({"confirmed":true}))
            .await["held"],
        false
    );
    a.server.stop().await;
}
