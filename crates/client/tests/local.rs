//! Signing in to a real local server in a temporary `--home` on a free port, never touching the
//! real data folder or port 4747.

use std::net::{IpAddr, Ipv4Addr};
use std::sync::Arc;
use std::time::Duration;

use zerohead_client::{ClientError, RpcClient, auth};
use zerohead_engine::EngineConfig;
use zerohead_server::{Config, PushMessage, PushTransport, Server};

struct NoPush;

impl PushTransport for NoPush {
    fn send(&self, _: &PushMessage) -> Result<u16, String> {
        Err("tests do not contact push services".into())
    }
}

async fn start_test_server() -> (tempfile::TempDir, Server) {
    let dir = tempfile::tempdir().unwrap();
    let config = Config {
        home: dir.path().join("data"),
        bind: IpAddr::V4(Ipv4Addr::LOCALHOST),
        port: 0,
        web_dir: Some(dir.path().join("no-web-app")),
        allowed_hosts: Vec::new(),
        engine: EngineConfig {
            tick: Duration::from_millis(20),
            ..EngineConfig::default()
        },
        max_runs_override: None,
        runs_per_hour_override: None,
        run_timeout_override: None,
        push: Some(Arc::new(NoPush)),
        connect_url: None,
        update: Default::default(),
        telemetry: Default::default(),
        composio_cli: Default::default(),
        harness: zerohead_server::harness::HarnessOptions {
            home: Some(dir.path().join("home")),
            search: Some(Vec::new()),
            ..Default::default()
        },
    };
    let server = Server::start(config).await.unwrap();
    (dir, server)
}

#[tokio::test]
async fn the_access_file_signs_in_to_its_own_server_only() {
    let (dir, server) = start_test_server().await;
    let home = dir.path().join("data");
    let addr = server.address();
    let (first, login1, _rx1, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    let (second, login2, _rx2, _flags) = RpcClient::connect_here(&home).await.unwrap();
    assert_eq!(login1.device.id, login2.device.id, "one entry for all");
    assert!(server.store().list_devices().unwrap().len() <= 1);
    let access = auth::load_access(&home).unwrap();
    assert_eq!(access.address(), Some(addr));
    let elsewhere = RpcClient::connect_local(&home, "127.0.0.1:9".parse().unwrap()).await;
    assert!(matches!(elsewhere, Err(ClientError::RunsElsewhere { .. })));
    drop((first, second));

    // Another server has the port that the file names, as after a crash of the first one. It is
    // asked for a proof, and has none.
    let file = std::fs::read(home.join(auth::ACCESS_FILE)).unwrap();
    server.shutdown().await;
    assert!(
        auth::load_access(&home).is_none(),
        "it goes with the server"
    );
    let gone = RpcClient::connect_here(&home).await;
    assert!(matches!(gone, Err(ClientError::NotRunning)));
    let (_other, server) = start_test_server().await;
    let mut left: serde_json::Value = serde_json::from_slice(&file).unwrap();
    left["url"] = format!("http://{}", server.address()).into();
    std::fs::write(home.join(auth::ACCESS_FILE), left.to_string()).unwrap();
    let refused = RpcClient::connect_here(&home).await;
    assert!(matches!(refused, Err(ClientError::NotOurs { .. })));
    server.shutdown().await;
}

/// The server starts again between the moment in which the file is read and the first answer.
#[tokio::test]
async fn a_file_that_changed_meanwhile_is_read_once_more() {
    let (dir, server) = start_test_server().await;
    let home = dir.path().join("data");
    let path = home.join(auth::ACCESS_FILE);
    let right = std::fs::read(&path).unwrap();
    // Whoever has the port now hears the question, and by then the new file is there.
    let other = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mut left: serde_json::Value = serde_json::from_slice(&right).unwrap();
    left["url"] = format!("http://{}", other.local_addr().unwrap()).into();
    std::fs::write(&path, left.to_string()).unwrap();
    let written = path.clone();
    let taken = tokio::spawn(async move {
        let (socket, _) = other.accept().await.unwrap();
        std::fs::write(&written, right).unwrap();
        drop(socket);
    });
    let (client, ..) = RpcClient::connect_here(&home).await.unwrap();
    taken.await.unwrap();
    client.close();
    server.shutdown().await;
}
