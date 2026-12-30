//! A paired device that reaches a test server through the stand-in Connect service.

use std::collections::VecDeque;
use std::time::Duration;

use serde_json::{Value, json};
use zerohead_core::RpcError;
use zerohead_link::testing::{FakeChannel, FakeService};
use zerohead_link::{
    ConnectConfig, LoginPoll, account_info, generate_computer_keys, poll_device_login,
    register_computer, start_device_login,
};
use zerohead_server::connect_link::{self, StoredLink};

use super::{PATIENCE, TestServer};

const LAST: u8 = 0x00;

pub struct Relayed {
    pub service: FakeService,
    remote: Remote,
}

impl std::ops::Deref for Relayed {
    type Target = Remote;
    fn deref(&self) -> &Remote {
        &self.remote
    }
}

impl std::ops::DerefMut for Relayed {
    fn deref_mut(&mut self) -> &mut Remote {
        &mut self.remote
    }
}

/// One device's session with the server.
pub struct Remote {
    pub channel: FakeChannel,
    next_id: u64,
    events: VecDeque<Value>,
}

impl Relayed {
    /// Links the running server, as `zerohead connect` does, and opens a device's session to it.
    pub async fn open(server: &TestServer) -> Self {
        let service = FakeService::start().await;
        let cfg = ConnectConfig::new(service.url.clone()).unwrap();
        let login = start_device_login(&cfg).await.unwrap();
        let LoginPoll::Approved(session) = poll_device_login(&cfg, &login).await.unwrap() else {
            panic!("the stand-in approves at once");
        };
        let account = account_info(&cfg, &session).await.unwrap();
        let keys = generate_computer_keys();
        let computer = register_computer(&cfg, &session, "test computer", &keys)
            .await
            .unwrap();
        let link = StoredLink {
            service_url: service.url.as_str().trim_end_matches('/').to_owned(),
            computer,
            keys,
            account,
            linked_at: 1,
            list_id: None,
        };
        connect_link::save(&server.dir.path().join("data"), &link).unwrap();
        let mut local = server.client().await;
        tokio::time::timeout(PATIENCE, async {
            while local.ok("connect.status", json!({})).await["status"]["relay"] != "online" {
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
        })
        .await
        .expect("the relay never came online");
        let phone = service.add_device("phone");
        let channel = service.connect(&phone);
        let mut remote = Remote::new(channel);
        remote.ok("companies.list", json!({})).await;
        Self { service, remote }
    }
}

impl Remote {
    pub async fn fails(&mut self, method: &str, params: Value) -> String {
        zerohead_core::enum_str(&self.call(method, params).await.unwrap_err().code)
    }
    pub fn new(channel: FakeChannel) -> Self {
        Self {
            channel,
            next_id: 0,
            events: VecDeque::new(),
        }
    }

    async fn frames(&mut self) -> Vec<Value> {
        let mut joined = Vec::new();
        loop {
            let piece = self
                .channel
                .recv(PATIENCE)
                .await
                .expect("the channel closed");
            joined.extend_from_slice(&piece[1..]);
            if piece[0] == LAST {
                return zerohead_link::testing::envelopes(&joined).expect("an envelope or a batch");
            }
        }
    }

    pub fn send(&mut self, method: &str, params: Value) -> String {
        self.next_id += 1;
        let id = self.next_id.to_string();
        let mut message = vec![LAST];
        message.extend_from_slice(
            json!({"id": id, "method": method, "params": params})
                .to_string()
                .as_bytes(),
        );
        self.channel.send(&message);
        id
    }

    pub async fn call(&mut self, method: &str, params: Value) -> Result<Value, RpcError> {
        let id = self.send(method, params);
        self.answer(&id).await
    }

    pub async fn answer(&mut self, id: &str) -> Result<Value, RpcError> {
        loop {
            let mut answer = None;
            for frame in self.frames().await {
                if frame["id"] == id {
                    answer = Some(frame);
                } else {
                    self.events.push_back(frame);
                }
            }
            if let Some(frame) = answer {
                return match frame["ok"].as_bool() {
                    Some(true) => Ok(frame["result"].clone()),
                    _ => Err(serde_json::from_value(frame["error"].clone()).unwrap()),
                };
            }
        }
    }

    pub async fn ok(&mut self, method: &str, params: Value) -> Value {
        self.call(method, params)
            .await
            .unwrap_or_else(|error| panic!("{method} failed: {error:?}"))
    }

    /// The next event of this name. The ones before it are dropped.
    pub async fn event_named(&mut self, name: &str) -> Value {
        loop {
            while let Some(frame) = self.events.pop_front() {
                if frame["event"] == name {
                    return frame;
                }
            }
            let more = self.frames().await;
            self.events.extend(more);
        }
    }
}
