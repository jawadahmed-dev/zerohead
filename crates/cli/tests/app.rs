//! The transition from an installed desktop app, on every system.

#[cfg(unix)]
#[path = "app/unix.rs"]
mod unix;

use std::process::{Command, Stdio};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use serde_json::{Value, json};
use tokio_tungstenite::tungstenite::Message;

#[tokio::test]
async fn the_installed_app_can_learn_the_running_version_after_a_server_update() {
    let dir = tempfile::tempdir().unwrap();
    let (_, token) = zerohead_store::Store::open(dir.path())
        .unwrap()
        .add_device("Previous app")
        .unwrap();
    let web = dir.path().join("web");
    std::fs::create_dir(&web).unwrap();
    std::fs::write(web.join("index.html"), "old window").unwrap();
    let mut command = Command::new(env!("CARGO_BIN_EXE_zerohead"));
    command
        .arg("--home")
        .arg(dir.path())
        .args([
            "--bind",
            "127.0.0.1",
            "--port",
            "0",
            "serve",
            "--no-pairing-code",
        ])
        .env("ZEROHEAD_WEB_DIR", &web)
        .env_remove("ZEROHEAD_SERVICE_NAME")
        .current_dir(dir.path())
        .stdin(Stdio::null())
        .stdout(Stdio::piped());
    let mut server = tokio::process::Command::from(command)
        .kill_on_drop(true)
        .spawn()
        .unwrap();
    use tokio::io::{AsyncBufReadExt, BufReader};
    let mut lines = BufReader::new(server.stdout.take().unwrap()).lines();
    let address = tokio::time::timeout(Duration::from_secs(30), async {
        loop {
            let line = lines.next_line().await.unwrap().expect("server stopped");
            if let Some(address) = line.strip_prefix("zerohead is listening on http://") {
                break address.to_owned();
            }
        }
    })
    .await
    .unwrap();
    let page = ureq::get(format!("http://{address}/?check=123"))
        .call()
        .unwrap()
        .body_mut()
        .read_to_string()
        .unwrap();
    assert!(page.contains("Close its window.") && !page.contains("old window"));
    let (mut ws, _) = tokio_tungstenite::connect_async(format!("ws://{address}/ws"))
        .await
        .unwrap();
    for (method, params) in [
        ("auth.login", json!({"token":token})),
        ("update.status", json!({})),
        ("notices.listen", json!({})),
    ] {
        let request = json!({"id":method,"method":method,"params":params});
        ws.send(Message::text(request.to_string())).await.unwrap();
        let frame = tokio::time::timeout(Duration::from_secs(10), ws.next())
            .await
            .unwrap()
            .unwrap()
            .unwrap();
        let reply: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
        assert_eq!(reply["id"], method);
        match method {
            "auth.login" => assert_eq!(
                reply["result"]["server"]["api_level"],
                zerohead_core::API_LEVEL
            ),
            "update.status" => {
                assert_eq!(reply["result"]["running"], env!("CARGO_PKG_VERSION"));
                assert!(reply["result"]["mode"].is_string());
            }
            _ => assert_eq!(reply["error"]["code"], "forbidden"),
        }
    }
    server.kill().await.unwrap();
}
