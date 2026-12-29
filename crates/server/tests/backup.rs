mod common;

use common::{TestServer, fake_agent};
use serde_json::json;
use std::time::Duration;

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
    let mut params = json!({"path":file,"password":password,"stop_runs":false});
    assert_eq!(
        client.ok("backup.start", params.clone()).await["phase"],
        "waiting_for_runs"
    );
    assert!(server.server.engine().agents_held());
    client.ok("backup.cancel", json!({})).await;
    tokio::time::timeout(Duration::from_secs(30), async {
        while client.ok("backup.status", json!({})).await["phase"] != "cancelled" {
            tokio::task::yield_now().await;
        }
    })
    .await
    .unwrap();
    assert!(!file.exists());
    assert_eq!(server.server.engine().runs_going(), 1);
    params["stop_runs"] = true.into();
    client.ok("backup.start", params).await;
    tokio::time::timeout(Duration::from_secs(180), async {
        let mut tick = tokio::time::interval(Duration::from_millis(100));
        loop {
            tick.tick().await;
            let status = client.ok("backup.status", json!({})).await;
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
    server.stop().await;
}
