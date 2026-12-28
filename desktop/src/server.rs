//! Talking to the server as a device of its own: pairing, and one connection for notices.

use std::time::Duration;

use futures_util::stream::FuturesUnordered;
use futures_util::{SinkExt as _, StreamExt as _};
use serde::Deserialize;
use serde_json::{Value, json};
use tokio::net::TcpStream;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::{MaybeTlsStream, WebSocketStream};

use crate::store::Credential;

const PATIENCE: Duration = Duration::from_secs(10);
const HEAD_START: Duration = Duration::from_millis(250);

/// The version that answers at `address`.
pub async fn health(address: &str) -> Option<String> {
    #[derive(Deserialize)]
    struct Health {
        version: String,
    }
    let answer = http()
        .get(format!("{address}/api/health"))
        .send()
        .await
        .ok()?;
    Some(answer.json::<Health>().await.ok()?.version)
}

/// Exchanges a one-time code for a credential. The error is a sentence for the person, and holds
/// neither the code nor what was sent.
pub async fn pair(address: &str, code: &str, home: Option<&str>) -> Result<Credential, String> {
    #[derive(Deserialize)]
    struct Paired {
        token: String,
        device_id: String,
    }
    let answer = http()
        .post(format!("{address}/api/pair"))
        .json(&json!({ "code": code, "device_name": device_name(&computer()) }))
        .send()
        .await
        .map_err(|_| "zerohead did not answer.".to_owned())?;
    match answer.status().as_u16() {
        200 => {}
        401 => return Err("That code is wrong, already used or too old.".into()),
        429 => return Err("Too many wrong codes. Wait a minute, then try again.".into()),
        _ => return Err("zerohead did not accept this app.".into()),
    }
    let paired: Paired = answer
        .json()
        .await
        .map_err(|_| "zerohead gave an answer this app does not understand.".to_owned())?;
    Ok(Credential {
        device_id: paired.device_id,
        token: paired.token,
        address: address.to_owned(),
        home: home.map(str::to_owned),
        delivered: false,
    })
}

/// Straight to this computer, whatever proxy the person has set.
fn http() -> reqwest::Client {
    // Only the first call sets it. This client speaks plain HTTP to this computer alone.
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();
    reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(PATIENCE)
        .build()
        .expect("a plain HTTP client needs nothing from the system")
}

fn computer() -> String {
    gethostname::gethostname().to_string_lossy().into_owned()
}

/// What Settings → Paired devices calls this app. The server takes 100 characters.
fn device_name(computer: &str) -> String {
    let name: String = computer
        .chars()
        .filter(|c| !c.is_control())
        .take(60)
        .collect();
    match name.trim() {
        "" => "Desktop app".into(),
        name => format!("Desktop app ({name})"),
    }
}

pub enum SignIn {
    In(Box<Connection>),
    /// The device was revoked, or the server does not know it.
    Out,
    /// It could not be asked.
    Unknown,
}

pub struct Connection {
    socket: WebSocketStream<MaybeTlsStream<TcpStream>>,
    pub api_level: u64,
    next: u64,
    /// Frames that came while an answer was waited for.
    kept: Vec<Value>,
}

async fn open(address: &str) -> Option<WebSocketStream<MaybeTlsStream<TcpStream>>> {
    let url = reqwest::Url::parse(address).ok()?;
    let host = url.host_str()?.trim_matches(['[', ']']);
    let places = tokio::net::lookup_host((host, url.port_or_known_default()?))
        .await
        .ok()?;
    let stream = first(places.map(TcpStream::connect)).await?;
    let socket = format!("{}/ws", address.replacen("http://", "ws://", 1));
    let stream = MaybeTlsStream::Plain(stream);
    let (socket, _) = tokio_tungstenite::client_async(socket, stream).await.ok()?;
    Some(socket)
}

/// The first attempt that works, each begun a moment after the one before, as browsers do. On
/// Windows `localhost` is `::1` before `127.0.0.1`, and with zerohead inside WSL (mirrored
/// networking) `::1` never answers, not even with a refusal.
async fn first<T, E>(
    attempts: impl Iterator<Item = impl Future<Output = Result<T, E>>>,
) -> Option<T> {
    let mut attempts: FuturesUnordered<_> = attempts
        .zip(0u32..)
        .map(|(attempt, place)| async move {
            tokio::time::sleep(HEAD_START * place).await;
            attempt.await
        })
        .collect();
    while let Some(done) = attempts.next().await {
        if let Ok(done) = done {
            return Some(done);
        }
    }
    None
}

pub async fn sign_in(credential: &Credential) -> SignIn {
    let connecting = open(&credential.address);
    let Ok(Some(socket)) = tokio::time::timeout(PATIENCE, connecting).await else {
        return SignIn::Unknown;
    };
    let mut connection = Connection {
        socket,
        api_level: 0,
        next: 0,
        kept: Vec::new(),
    };
    match connection
        .call("auth.login", json!({ "token": credential.token }))
        .await
    {
        Ok(login) => {
            connection.api_level = login["server"]["api_level"].as_u64().unwrap_or(0);
            SignIn::In(Box::new(connection))
        }
        Err(Refusal::Code(code)) if code == "unauthenticated" => SignIn::Out,
        Err(_) => SignIn::Unknown,
    }
}

pub enum Refusal {
    Code(String),
    Closed,
}

impl Connection {
    pub async fn call(&mut self, method: &str, params: Value) -> Result<Value, Refusal> {
        self.next += 1;
        let id = self.next.to_string();
        let frame = json!({ "id": id, "method": method, "params": params }).to_string();
        self.socket
            .send(Message::text(frame))
            .await
            .map_err(|_| Refusal::Closed)?;
        let answer = async {
            loop {
                let mut frame = self.receive().await.ok_or(Refusal::Closed)?;
                if frame["id"].as_str() != Some(&id) {
                    self.kept.push(frame);
                } else if frame["ok"] == true {
                    return Ok(frame["result"].take());
                } else {
                    let code = frame["error"]["code"].as_str().unwrap_or_default();
                    return Err(Refusal::Code(code.to_owned()));
                }
            }
        };
        tokio::time::timeout(PATIENCE, answer)
            .await
            .unwrap_or(Err(Refusal::Closed))
    }

    /// The next frame that answers nothing. `None` when the connection is over.
    pub async fn event(&mut self) -> Option<Value> {
        if !self.kept.is_empty() {
            return Some(self.kept.remove(0));
        }
        self.receive().await
    }

    async fn receive(&mut self) -> Option<Value> {
        loop {
            match self.socket.next().await?.ok()? {
                Message::Text(text) => {
                    if let Ok(frame) = serde_json::from_str(&text) {
                        return Some(frame);
                    }
                }
                Message::Close(_) => return None,
                _ => {}
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt as _, AsyncWriteExt as _};
    use tokio::net::TcpListener;

    #[test]
    fn the_device_has_the_computers_name() {
        assert_eq!(device_name("ada-laptop"), "Desktop app (ada-laptop)");
        assert_eq!(device_name(" \n"), "Desktop app");
        assert!(device_name(&"é".repeat(300)).chars().count() <= 100);
    }

    #[tokio::test]
    async fn an_address_that_never_answers_does_not_keep_the_app_from_the_next() {
        use futures_util::future::{BoxFuture, pending, ready};
        let all: Vec<BoxFuture<Result<u8, ()>>> = vec![
            Box::pin(pending()),
            Box::pin(ready(Err(()))),
            Box::pin(ready(Ok(3))),
        ];
        let found = tokio::time::timeout(PATIENCE, first(all.into_iter())).await;
        assert_eq!(found, Ok(Some(3)));
        let none = first([ready(Err::<u8, _>(())), ready(Err(()))].into_iter()).await;
        assert_eq!(none, None);
    }

    /// A stand-in server for one request. Returns its address and what it was sent.
    async fn answering(status: &str, body: &str) -> (String, tokio::task::JoinHandle<String>) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        let answer = format!(
            "HTTP/1.1 {status}\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}",
            body.len()
        );
        let seen = tokio::spawn(async move {
            let (mut stream, _) = listener.accept().await.unwrap();
            let mut got = Vec::new();
            let mut part = [0; 4096];
            while !String::from_utf8_lossy(&got).ends_with('}') {
                let read = stream.read(&mut part).await.unwrap();
                got.extend_from_slice(&part[..read]);
            }
            stream.write_all(answer.as_bytes()).await.unwrap();
            String::from_utf8(got).unwrap()
        });
        (address, seen)
    }

    #[tokio::test]
    async fn a_code_becomes_a_credential_that_the_page_does_not_have_yet() {
        let (address, seen) = answering("200 OK", r#"{"token":"t-1","device_id":"d-1"}"#).await;
        let credential = pair(&address, "ABCD", Some("/z")).await.unwrap();
        assert!(!credential.delivered);
        assert!(credential.is_for(&address, Some("/z")));
        let request = seen.await.unwrap();
        assert!(request.starts_with("POST /api/pair HTTP/1.1"), "{request}");
        assert!(request.contains("Desktop app"), "{request}");
    }

    #[tokio::test]
    async fn a_refused_code_is_said_without_the_code() {
        let (address, _seen) = answering("401 Unauthorized", "{}").await;
        let error = pair(&address, "ABCD", None).await.unwrap_err();
        assert_eq!(error, "That code is wrong, already used or too old.");
    }

    /// Answers `auth.login` as the server does, with an event before the answer to a later call.
    async fn socket_server(login: Value) -> String {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move {
            let (stream, _) = listener.accept().await.unwrap();
            let mut socket = tokio_tungstenite::accept_async(stream).await.unwrap();
            while let Some(Ok(Message::Text(text))) = socket.next().await {
                let frame: Value = serde_json::from_str(&text).unwrap();
                let mut answer = if frame["method"] == "auth.login" {
                    login.clone()
                } else {
                    let event = json!({"event":"notice.posted","data":{}});
                    socket.send(Message::text(event.to_string())).await.unwrap();
                    json!({"ok":true,"result":{"mode":"notify"}})
                };
                answer["id"] = frame["id"].clone();
                socket
                    .send(Message::text(answer.to_string()))
                    .await
                    .unwrap();
            }
        });
        address
    }

    fn credential(address: String) -> Credential {
        Credential {
            device_id: "d".into(),
            token: "t".into(),
            address,
            home: None,
            delivered: true,
        }
    }

    #[tokio::test]
    async fn an_event_that_comes_before_an_answer_is_not_lost() {
        let login = json!({"ok":true,"result":{"server":{"api_level":84}}});
        let credential = credential(socket_server(login).await);
        let SignIn::In(mut connection) = sign_in(&credential).await else {
            panic!("not signed in");
        };
        assert_eq!(connection.api_level, 84);
        let Ok(status) = connection.call("update.status", json!({})).await else {
            panic!("no answer");
        };
        assert_eq!(status["mode"], "notify");
        assert_eq!(connection.event().await.unwrap()["event"], "notice.posted");
    }

    #[tokio::test]
    async fn a_revoked_device_and_a_server_that_is_away_are_told_apart() {
        let refused = json!({"ok":false,"error":{"code":"unauthenticated","message":"x"}});
        let revoked = credential(socket_server(refused).await);
        assert!(matches!(sign_in(&revoked).await, SignIn::Out));
        let gone = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", gone.local_addr().unwrap());
        drop(gone);
        assert!(matches!(
            sign_in(&credential(address)).await,
            SignIn::Unknown
        ));
    }
}
