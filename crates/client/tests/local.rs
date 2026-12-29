//! Signing in to a real local server in a temporary `--home` on a free port, never touching the
//! real data folder or port 4747.

use std::net::{IpAddr, Ipv4Addr};
use std::sync::Arc;
use std::time::Duration;

use zerohead_client::{RpcClient, auth};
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
async fn the_access_file_signs_in_and_is_sent_to_its_own_server_only() {
    let (dir, server) = start_test_server().await;
    let home = dir.path().join("data");
    let addr = server.address();
    let (first, login1, _rx1, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    let (second, login2, _rx2, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    assert_eq!(login1.device.id, login2.device.id, "one entry for all");
    assert!(!auth::credential_path(&home).exists(), "nothing was paired");
    let access = auth::load_access(&home).unwrap();
    assert_eq!(access.address(), Some(addr));
    let token = |addr| auth::local_token(&home, addr).unwrap();
    assert_eq!(token(addr), Some(access.token));
    assert_eq!(token("127.0.0.1:9".parse().unwrap()), None);
    drop((first, second));
    server.shutdown().await;
    assert!(
        auth::load_access(&home).is_none(),
        "it goes with the server"
    );
}

/// As a server from before the access file.
fn without_access(home: &std::path::Path) {
    std::fs::remove_file(home.join(auth::ACCESS_FILE)).unwrap();
}

#[tokio::test]
async fn auto_pairs_reuses_credential_and_re_pairs_after_revocation() {
    let (dir, server) = start_test_server().await;
    let home = dir.path().join("data");
    let addr = server.address();
    without_access(&home);

    // First sign-in auto-pairs via instance.sqlite + POST /api/pair and writes tui-device.json.
    let (client, login1, _rx1, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    assert!(auth::credential_path(&home).is_file());
    assert!(login1.server.is_some());
    drop(client);

    // Second sign-in reuses the saved device instead of pairing a second one.
    let devices_before = server.store().list_devices().unwrap();
    assert_eq!(devices_before.len(), 1);
    let (client2, login2, _rx2, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    assert_eq!(login2.device.id, login1.device.id);
    assert_eq!(server.store().list_devices().unwrap().len(), 1);
    drop(client2);

    // If the device is revoked, connect_local automatically pairs a fresh one.
    assert!(server.store().delete_device(&login1.device.id).unwrap());
    let (_client3, login3, _rx3, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    assert_ne!(login3.device.id, login1.device.id);

    server.shutdown().await;
}

/// After this terminal's device is revoked, the shown socket's reconnect and the control socket's
/// retry both find the saved token refused. They must not each pair a device: one pairs, and the
/// other uses what the first saved (`client.rs`, `PAIRING`).
#[tokio::test(flavor = "multi_thread")]
async fn two_reconnects_after_a_revocation_pair_one_device_not_two() {
    let (dir, server) = start_test_server().await;
    let home = dir.path().join("data");
    let addr = server.address();
    without_access(&home);

    let (first, login, _events, _flags) = RpcClient::connect_local(&home, addr).await.unwrap();
    drop(first);
    assert!(server.store().delete_device(&login.device.id).unwrap());
    assert!(server.store().list_devices().unwrap().is_empty());

    let (a, b, c) = tokio::join!(
        RpcClient::connect_local(&home, addr),
        RpcClient::connect_local(&home, addr),
        RpcClient::connect_local(&home, addr),
    );
    let (a, la, _, _) = a.unwrap();
    let (b, lb, _, _) = b.unwrap();
    let (c, lc, _, _) = c.unwrap();
    assert_eq!(la.device.id, lb.device.id);
    assert_eq!(la.device.id, lc.device.id);
    assert_eq!(
        server.store().list_devices().unwrap().len(),
        1,
        "each reconnect paired a device of its own"
    );
    drop((a, b, c));
    server.shutdown().await;
}
