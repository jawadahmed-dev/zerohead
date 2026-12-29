//! Async WebSocket JSON-RPC client for `/ws`.

use std::collections::HashMap;
use std::net::SocketAddr;
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;
use tokio::sync::{Mutex, mpsc, oneshot};
use tokio_tungstenite::tungstenite::Message;
use zerohead_core::rpc::{AuthLoginParams, AuthLoginResult};
use zerohead_core::{ErrorCode, EventFrame, InstallEventFrame, RemoteId, Request, Response};

use crate::ClientError;
use crate::auth;

/// Held while this terminal pairs itself as a device of the local server (`connect_local`).
static PAIRING: Mutex<()> = Mutex::const_new(());
const CALL_TIMEOUT: Duration = Duration::from_secs(15);
/// A connector test connects, then lists tools, each with its own 15 second limit on the server.
const SLOW_CALL_TIMEOUT: Duration = Duration::from_secs(45);

#[derive(Debug, Clone)]
pub enum ServerMessage {
    Event(Box<EventFrame>),
    InstallEvent(Box<InstallEventFrame>),
    Closed,
}

type PendingMap = Arc<Mutex<HashMap<String, oneshot::Sender<Result<Value, ClientError>>>>>;

/// Shared with the socket reader. A full event channel sets `overflow` and drops the frame.
/// `closed` is set when the socket ends, even if the event channel cannot take `Closed`.
#[derive(Debug, Default)]
pub struct SocketFlags {
    pub overflow: AtomicBool,
    pub closed: AtomicBool,
    /// The code and reason of the close frame the other side sent, when it sent one.
    pub close: std::sync::Mutex<Option<(u16, String)>>,
}

impl SocketFlags {
    /// What the socket was closed with, once it has been. Taken, so it is read once.
    pub fn take_close(&self) -> Option<(u16, String)> {
        self.close.lock().ok().and_then(|mut close| close.take())
    }
}

fn deliver(event_tx: &mpsc::Sender<ServerMessage>, flags: &SocketFlags, message: ServerMessage) {
    match event_tx.try_send(message) {
        Ok(()) => {}
        Err(mpsc::error::TrySendError::Full(_)) => flags.overflow.store(true, Ordering::Relaxed),
        Err(mpsc::error::TrySendError::Closed(_)) => flags.closed.store(true, Ordering::Relaxed),
    }
}

/// The reader and writer tasks of one socket. The last clone of a client to be dropped ends
/// them, so a socket nobody can use any more (a result sent to a channel that was replaced)
/// does not stay open.
struct TaskGuard([tokio::task::AbortHandle; 2]);

impl TaskGuard {
    fn abort(&self) {
        for task in &self.0 {
            task.abort();
        }
    }
}

impl Drop for TaskGuard {
    fn drop(&mut self) {
        self.abort();
    }
}

#[derive(Clone)]
pub struct RpcClient {
    outbound: mpsc::UnboundedSender<String>,
    pending: PendingMap,
    next_id: Arc<AtomicU64>,
    /// True when this socket is bound to a remembered Connect computer OR connected to a
    /// non-loopback address.
    is_remote: bool,
    api_level: u32,
    /// The reader and writer tasks, so `close` can end the socket.
    tasks: Arc<TaskGuard>,
}

impl RpcClient {
    /// Connects to `ws://<addr>/ws` and authenticates with `auth.login {token}`.
    pub async fn connect_with_token(
        addr: SocketAddr,
        token: &str,
    ) -> Result<
        (
            Self,
            AuthLoginResult,
            mpsc::Receiver<ServerMessage>,
            Arc<SocketFlags>,
        ),
        ClientError,
    > {
        Self::connect_bound(addr, token, None).await
    }

    /// Connects and signs in, bound to a remembered computer when `remote_id` is given
    /// (`plan/08` §4.1). The local server dials that computer before it answers, so the answer
    /// can be slow, and a failed dial is a close frame whose code says why (`ClientError::Closed`).
    pub async fn connect_bound(
        addr: SocketAddr,
        token: &str,
        remote_id: Option<RemoteId>,
    ) -> Result<
        (
            Self,
            AuthLoginResult,
            mpsc::Receiver<ServerMessage>,
            Arc<SocketFlags>,
        ),
        ClientError,
    > {
        let url = format!("ws://{addr}/ws");
        let (socket, _) = tokio_tungstenite::connect_async(&url)
            .await
            .map_err(|_| ClientError::ServerUnreachable { addr })?;
        let (mut writer, mut reader) = socket.split();

        let (outbound_tx, mut outbound_rx) = mpsc::unbounded_channel::<String>();
        let (event_tx, event_rx) = mpsc::channel::<ServerMessage>(256);
        let pending: PendingMap = Arc::new(Mutex::new(HashMap::new()));
        let flags = Arc::new(SocketFlags::default());

        let write_task = tokio::spawn(async move {
            while let Some(text) = outbound_rx.recv().await {
                if writer.send(Message::text(text)).await.is_err() {
                    break;
                }
            }
        });
        let write_abort = write_task.abort_handle();

        let pending_reader = Arc::clone(&pending);
        let flags_reader = Arc::clone(&flags);
        let read_task = tokio::spawn(async move {
            while let Some(item) = reader.next().await {
                match item {
                    Ok(Message::Text(text)) => {
                        dispatch_frame(text.as_str(), &pending_reader, &event_tx, &flags_reader)
                            .await;
                    }
                    Ok(Message::Close(frame)) => {
                        if let Some(frame) = frame
                            && let Ok(mut close) = flags_reader.close.lock()
                        {
                            *close = Some((u16::from(frame.code), frame.reason.to_string()));
                        }
                        break;
                    }
                    Err(_) => break,
                    Ok(_) => {}
                }
            }
            write_task.abort();
            let mut map = pending_reader.lock().await;
            for (_, tx) in map.drain() {
                let _ = tx.send(Err(ClientError::ConnectionClosed));
            }
            flags_reader.closed.store(true, Ordering::Relaxed);
            let _ = event_tx.try_send(ServerMessage::Closed);
        });

        let bound = remote_id.is_some();
        let mut client = Self {
            outbound: outbound_tx,
            pending,
            next_id: Arc::new(AtomicU64::new(0)),
            is_remote: bound || !addr.ip().is_loopback(),
            api_level: 0,
            tasks: Arc::new(TaskGuard([read_task.abort_handle(), write_abort])),
        };

        let params = AuthLoginParams {
            token: token.to_owned(),
            remote_id,
        };
        let limit = if bound {
            SLOW_CALL_TIMEOUT
        } else {
            CALL_TIMEOUT
        };
        let login: AuthLoginResult = match client.call_within("auth.login", &params, limit).await {
            Ok(login) => login,
            // The dial failed: the server closed the socket with the reason as the code.
            Err(ClientError::ConnectionClosed) if bound => {
                // The reader records a close frame before it fails the waiting calls.
                let (code, reason) = flags.take_close().unwrap_or((1006, String::new()));
                client.close();
                return Err(ClientError::Closed { code, reason });
            }
            Err(error) => {
                client.close();
                return Err(error);
            }
        };

        client.api_level = login.server.as_ref().map_or(0, |server| server.api_level);
        Ok((client, login, event_rx, flags))
    }

    /// Signs in to the local server with its access file. Without one that works, with
    /// `<home>/tui-device.json`, pairing once if no credential is saved or if the saved device was
    /// revoked.
    pub async fn connect_local(
        home: &Path,
        addr: SocketAddr,
    ) -> Result<
        (
            Self,
            AuthLoginResult,
            mpsc::Receiver<ServerMessage>,
            Arc<SocketFlags>,
        ),
        ClientError,
    > {
        // A server from before the access file, or one that did not get to remove it, is signed in
        // to as a device of its own.
        if let Some(token) = auth::access_token(home, addr) {
            match Self::connect_with_token(addr, &token).await {
                Err(ClientError::Rpc { error, .. }) if error.code == ErrorCode::Unauthenticated => {
                }
                other => return other,
            }
        }
        let mut refused = None;
        if let Some(device) = auth::load_device(home)? {
            match Self::connect_with_token(addr, &device.token).await {
                Ok(connected) => return Ok(connected),
                // Saved device was revoked or DB was reset: pair again, once (below).
                Err(ClientError::Rpc { error, .. }) if error.code == ErrorCode::Unauthenticated => {
                    refused = Some(device.token);
                }
                Err(other) => return Err(other),
            }
        }

        // One pairing at a time. A revocation closes the shown socket and the control socket
        // together, and both reconnect: the one that waits here finds the token the other saved
        // and uses it, instead of pairing a second device.
        let _pairing = PAIRING.lock().await;
        if let Some(device) = auth::load_device(home)?
            && refused.as_deref() != Some(device.token.as_str())
        {
            return Self::connect_with_token(addr, &device.token).await;
        }
        let _ = auth::remove_device(home);
        let home_owned = home.to_path_buf();
        let name = auth::default_device_name();
        let paired =
            tokio::task::spawn_blocking(move || auth::pair_local(&home_owned, addr, &name))
                .await
                .map_err(|error| {
                    ClientError::Protocol(format!("pairing task failed: {error}"))
                })??;
        Self::connect_with_token(addr, &paired.token).await
    }

    /// True when this socket targets a remote Connect computer or a non-loopback server host.
    pub fn is_remote(&self) -> bool {
        self.is_remote
    }

    /// The computer's `api_level`, as its answer to `auth.login` said it. 0 when it said none.
    pub fn api_level(&self) -> u32 {
        self.api_level
    }

    /// Ends the socket: both of its tasks stop and the connection is dropped. Every clone of
    /// this client is closed with it, and any request still waiting fails.
    pub fn close(&self) {
        self.tasks.abort();
    }

    pub async fn call<P: Serialize, R: DeserializeOwned>(
        &self,
        method: &str,
        params: &P,
    ) -> Result<R, ClientError> {
        self.call_within(method, params, CALL_TIMEOUT).await
    }

    /// `connectors.test`, which waits on an outside server.
    pub async fn call_slow<P: Serialize, R: DeserializeOwned>(
        &self,
        method: &str,
        params: &P,
    ) -> Result<R, ClientError> {
        self.call_within(method, params, SLOW_CALL_TIMEOUT).await
    }

    pub async fn call_within<P: Serialize, R: DeserializeOwned>(
        &self,
        method: &str,
        params: &P,
        limit: Duration,
    ) -> Result<R, ClientError> {
        let id = self.next_id.fetch_add(1, Ordering::Relaxed) + 1;
        let id_str = id.to_string();
        let params_val = serde_json::to_value(params)
            .map_err(|error| ClientError::Protocol(format!("encode {method}: {error}")))?;
        let request = Request {
            id: id_str.clone(),
            method: method.to_owned(),
            params: Some(params_val),
        };
        let encoded = serde_json::to_string(&request)
            .map_err(|error| ClientError::Protocol(format!("encode {method}: {error}")))?;

        let (tx, rx) = oneshot::channel();
        self.pending.lock().await.insert(id_str.clone(), tx);

        if self.outbound.send(encoded).is_err() {
            self.pending.lock().await.remove(&id_str);
            return Err(ClientError::ConnectionClosed);
        }

        let result = match tokio::time::timeout(limit, rx).await {
            Ok(Ok(Ok(value))) => Ok(value),
            Ok(Ok(Err(error))) => Err(error),
            Ok(Err(_)) => Err(ClientError::ConnectionClosed),
            Err(_) => {
                self.pending.lock().await.remove(&id_str);
                Err(ClientError::Protocol(format!("{method} timed out")))
            }
        }?;

        serde_json::from_value(result)
            .map_err(|error| ClientError::Protocol(format!("decode {method}: {error}")))
    }
}

async fn dispatch_frame(
    text: &str,
    pending: &PendingMap,
    event_tx: &mpsc::Sender<ServerMessage>,
    flags: &SocketFlags,
) {
    let Ok(raw) = serde_json::from_str::<Value>(text) else {
        return;
    };
    if raw.get("event").is_some() {
        if raw.get("company_id").is_some() {
            if let Ok(frame) = serde_json::from_value::<EventFrame>(raw) {
                deliver(event_tx, flags, ServerMessage::Event(Box::new(frame)));
            }
        } else if let Ok(frame) = serde_json::from_value::<InstallEventFrame>(raw) {
            deliver(
                event_tx,
                flags,
                ServerMessage::InstallEvent(Box::new(frame)),
            );
        }
        return;
    }

    if let Ok(response) = serde_json::from_value::<Response>(raw) {
        match response {
            Response::Success { id, result, .. } => {
                if let Some(tx) = pending.lock().await.remove(&id) {
                    let _ = tx.send(Ok(result));
                }
            }
            Response::Failure { id, error, .. } => {
                if let Some(tx) = pending.lock().await.remove(&id) {
                    let _ = tx.send(Err(ClientError::Rpc {
                        method: format!("request #{id}"),
                        error,
                    }));
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use zerohead_core::{Company, CompanyId};

    use super::*;

    #[tokio::test]
    async fn a_full_event_channel_still_delivers_the_rpc_response() {
        let (event_tx, _event_rx) = mpsc::channel(1);
        event_tx.try_send(ServerMessage::Closed).unwrap();
        let flags = SocketFlags::default();
        let pending: PendingMap = Arc::new(Mutex::new(HashMap::new()));
        let (tx, rx) = oneshot::channel();
        pending.lock().await.insert("7".into(), tx);

        let response = r#"{"id":"7","ok":true,"result":{"ready":true}}"#;
        let dispatched = tokio::time::timeout(
            Duration::from_millis(200),
            dispatch_frame(response, &pending, &event_tx, &flags),
        )
        .await;
        assert!(
            dispatched.is_ok(),
            "a full event channel must not stall the reader"
        );
        let value = rx.await.unwrap().unwrap();
        assert_eq!(value["ready"], true);

        deliver(
            &event_tx,
            &flags,
            ServerMessage::Event(Box::new(EventFrame {
                company_id: CompanyId::from("c1"),
                seq: 1,
                event: zerohead_core::Event::CompanyUpdated {
                    company: Company {
                        id: CompanyId::from("c1"),
                        name: "Acme".into(),
                        created_at: 0,
                        updated_at: 0,
                    },
                },
            })),
        );
        assert!(flags.overflow.load(Ordering::Relaxed));
    }
}
