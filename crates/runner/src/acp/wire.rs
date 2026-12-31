//! The connection to a tool: JSON-RPC 2.0, one message a line, over its input and output. Only the
//! few messages zerohead needs are here, over `serde_json::Value`: the protocol's Rust library
//! brings every type there is, and switches `serde_json` to another order of keys for the whole
//! program, which would change what zerohead's own checksums are made of.

use std::sync::atomic::{AtomicBool, Ordering};

use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncWriteExt, BufReader};
use tokio::process::ChildStdin;
use tokio::sync::mpsc;
use tokio::task::JoinHandle;

/// One message. A tool may send a whole file in one, so this is far above what zerohead keeps.
const MESSAGE_CAP: usize = 8 * 1024 * 1024;
/// How many messages of the tool wait to be worked through. Each can be long.
const UNHEARD: usize = 8;
/// How many messages of zerohead wait for the tool to read them. One that asks and never reads the
/// answers would otherwise fill the memory.
const UNREAD: usize = 256;
/// The longest ID a request of the tool may have. It is sent back with the answer.
const ID: usize = 1024;
/// How much of a longer message is looked at, to know what it was.
const HEAD: usize = 4 * 1024;

pub(super) const NOT_SIGNED_IN: i64 = -32000;
const NO_SUCH_METHOD: i64 = -32601;

/// What the tool said.
#[derive(Debug)]
pub(super) enum Incoming {
    Answer {
        id: u64,
        result: Result<Value, Fault>,
    },
    /// It wants an answer.
    Request {
        id: Value,
        method: String,
        params: Value,
    },
    Note {
        method: String,
        params: Value,
    },
    /// A message longer than any zerohead reads, and not one it can do without.
    TooLong,
}

/// The tool answered with an error.
#[derive(Debug, Clone)]
pub(super) struct Fault {
    pub code: i64,
    pub message: String,
}

/// `None`: not a message, or one that can be left out. A tool that prints something else between
/// its messages is not cut off for it.
fn read(line: &[u8]) -> Option<Incoming> {
    let message: Value = serde_json::from_slice(line)
        .or_else(|_| serde_json::from_slice(&without_halves(line)))
        .ok()?;
    let id = message.get("id").filter(|id| !id.is_null());
    let method = message.get("method").and_then(Value::as_str);
    let params = || message.get("params").cloned().unwrap_or(Value::Null);
    match (method, id) {
        (Some(_), Some(id)) if id.to_string().len() > ID => Some(Incoming::TooLong),
        (Some(method), Some(id)) => Some(Incoming::Request {
            id: id.clone(),
            method: method.to_owned(),
            params: params(),
        }),
        (Some(method), None) => Some(Incoming::Note {
            method: method.to_owned(),
            params: params(),
        }),
        (None, Some(id)) => {
            let result = match message.get("error").filter(|error| !error.is_null()) {
                Some(error) => Err(Fault {
                    code: error["code"].as_i64().unwrap_or_default(),
                    message: fault_words(error),
                }),
                None => Ok(message.get("result").cloned().unwrap_or(Value::Null)),
            };
            Some(Incoming::Answer {
                id: id.as_u64()?,
                result,
            })
        }
        (None, None) => None,
    }
}

/// A tool written in JavaScript that cuts a text in the middle of an emoji sends half of it
/// (`\ud83d`), which no other JSON reader takes. A question with one would never be answered.
fn without_halves(line: &[u8]) -> Vec<u8> {
    let unit = |at: usize| -> Option<u16> {
        let digits = line.get(at..at + 6)?.strip_prefix(b"\\u")?;
        u16::from_str_radix(std::str::from_utf8(digits).ok()?, 16).ok()
    };
    let mut out = Vec::with_capacity(line.len());
    let mut at = 0;
    while at < line.len() {
        let long = match (line[at], unit(at)) {
            (b'\\', Some(0xD800..=0xDBFF)) if matches!(unit(at + 6), Some(0xDC00..=0xDFFF)) => 12,
            (b'\\', Some(0xD800..=0xDFFF)) => {
                out.extend_from_slice(b"\\ufffd");
                at += 6;
                continue;
            }
            (b'\\', _) => 2,
            _ => 1,
        };
        let end = (at + long).min(line.len());
        out.extend_from_slice(&line[at..end]);
        at = end;
    }
    out
}

/// The message, and what is behind it where the message alone says nothing ("Internal error").
fn fault_words(error: &Value) -> String {
    let message = error["message"].as_str().unwrap_or_default().trim();
    let data = &error["data"];
    let more = data
        .as_str()
        .or_else(|| data["message"].as_str())
        .or_else(|| data["details"].as_str())
        .unwrap_or_default()
        .trim();
    match (message, more) {
        ("", "") => "it gave no reason".to_owned(),
        ("", only) | (only, "") => only.to_owned(),
        (message, more) if message.contains(more) => message.to_owned(),
        (message, more) => format!("{message}: {more}"),
    }
}

/// A message too long to read. A report of what the tool does can be left out. Anything else may
/// wait for an answer, which would then never come.
fn read_head(head: &[u8]) -> Option<Incoming> {
    let head = String::from_utf8_lossy(head);
    let only_a_report = head.contains("\"session/update\"") && !head.contains("request_permission");
    (!only_a_report).then_some(Incoming::TooLong)
}

pub(super) struct Link {
    out: Option<mpsc::Sender<String>>,
    full: AtomicBool,
    pub incoming: mpsc::Receiver<Incoming>,
    next_id: u64,
    tasks: Vec<JoinHandle<()>>,
}

impl Drop for Link {
    fn drop(&mut self) {
        for task in &self.tasks {
            task.abort();
        }
    }
}

impl Link {
    pub fn new(
        stdin: Option<ChildStdin>,
        stdout: Option<impl AsyncRead + Unpin + Send + 'static>,
    ) -> Self {
        let (out, lines) = mpsc::channel(UNREAD);
        let (found, incoming) = mpsc::channel(UNHEARD);
        let mut tasks = Vec::new();
        if let Some(stdin) = stdin {
            tasks.push(tokio::spawn(write(stdin, lines)));
        }
        if let Some(stdout) = stdout {
            tasks.push(tokio::spawn(listen(stdout, found)));
        }
        Self {
            out: Some(out),
            full: AtomicBool::new(false),
            incoming,
            next_id: 0,
            tasks,
        }
    }

    fn send(&self, message: &Value) {
        // A closed pipe shows as the end of what comes in.
        if let Some(out) = &self.out
            && let Err(mpsc::error::TrySendError::Full(_)) = out.try_send(message.to_string())
        {
            self.full.store(true, Ordering::Relaxed);
        }
    }

    /// The tool does not read what zerohead answers, and something could not be sent any more.
    pub fn is_full(&self) -> bool {
        self.full.load(Ordering::Relaxed)
    }

    pub fn request(&mut self, method: &str, params: Value) -> u64 {
        self.next_id += 1;
        let id = self.next_id;
        self.send(&json!({"jsonrpc": "2.0", "id": id, "method": method, "params": params}));
        id
    }

    pub fn notify(&self, method: &str, params: Value) {
        self.send(&json!({"jsonrpc": "2.0", "method": method, "params": params}));
    }

    pub fn answer(&self, id: &Value, result: Value) {
        self.send(&json!({"jsonrpc": "2.0", "id": id, "result": result}));
    }

    /// The tool asked for something zerohead does not offer: files, terminals, a form.
    pub fn refuse(&self, id: &Value, method: &str) {
        let mut method = method.to_owned();
        crate::process::truncate_to(&mut method, 100);
        self.send(&json!({
            "jsonrpc": "2.0",
            "id": id,
            "error": {"code": NO_SUCH_METHOD, "message": format!("Method not found: {method}")},
        }));
    }

    /// Nothing more comes from zerohead. The writer ends once everything is written, which closes
    /// the tool's input.
    pub fn close(&mut self) {
        self.out = None;
    }
}

async fn write(mut stdin: ChildStdin, mut lines: mpsc::Receiver<String>) {
    while let Some(mut line) = lines.recv().await {
        line.push('\n');
        if stdin.write_all(line.as_bytes()).await.is_err() || stdin.flush().await.is_err() {
            return;
        }
    }
    let _ = stdin.shutdown().await;
}

async fn listen(stdout: impl AsyncRead + Unpin, found: mpsc::Sender<Incoming>) {
    let mut reader = BufReader::with_capacity(64 * 1024, stdout);
    let mut line = Vec::new();
    let mut too_long = false;
    loop {
        let (used, ended) = {
            let Ok(buffer) = reader.fill_buf().await else {
                return;
            };
            if buffer.is_empty() {
                // A last message without a line break still counts.
                if !too_long && let Some(message) = read(&line) {
                    let _ = found.send(message).await;
                }
                return;
            }
            let end = buffer.iter().position(|byte| *byte == b'\n');
            let part = &buffer[..end.unwrap_or(buffer.len())];
            if !too_long && line.len() + part.len() > MESSAGE_CAP {
                too_long = true;
                let missing = HEAD.saturating_sub(line.len()).min(part.len());
                line.extend_from_slice(&part[..missing]);
                line.truncate(HEAD);
                line.shrink_to_fit();
            } else if !too_long {
                line.extend_from_slice(part);
            }
            (end.map_or(buffer.len(), |at| at + 1), end.is_some())
        };
        reader.consume(used);
        if !ended {
            continue;
        }
        let message = if too_long {
            read_head(&line)
        } else {
            read(&line)
        };
        line.clear();
        too_long = false;
        if let Some(message) = message
            && found.send(message).await.is_err()
        {
            return;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn heard(bytes: Vec<u8>) -> Vec<Incoming> {
        let (found, mut incoming) = mpsc::channel(64);
        listen(std::io::Cursor::new(bytes), found).await;
        let mut all = Vec::new();
        while let Some(message) = incoming.recv().await {
            all.push(message);
        }
        all
    }

    #[tokio::test]
    async fn nonsense_between_the_messages_is_passed_over() {
        let mut bytes = b"Welcome!\n\n{\"half\n[1,2]\n\"text\"\n{}\n".to_vec();
        bytes.extend([0xff, 0xfe, b'\n']);
        bytes.extend(b"{\"id\":1,\"result\":{\"a\":1}}\n{\"method\":\"x\"}");
        let all = heard(bytes).await;
        assert!(
            matches!(&all[..], [
            Incoming::Answer { id: 1, result: Ok(result) },
            Incoming::Note { method, .. },
        ] if result["a"] == 1 && method == "x"),
            "{all:?}"
        );
    }

    #[tokio::test]
    async fn a_question_with_half_an_emoji_is_heard() {
        let line =
            br#"{"id":1,"method":"q","params":["a\ud83d...","\ud83d\ude00","\\ud83d","\udc00\n"]}"#;
        let all = heard(line.to_vec()).await;
        let [Incoming::Request { params, .. }] = &all[..] else {
            panic!("{all:?}");
        };
        let words = ["a\u{FFFD}...", "\u{1F600}", "\\ud83d", "\u{FFFD}\n"];
        assert_eq!(params, &json!(words));
    }

    #[tokio::test]
    async fn a_very_long_report_is_left_out_and_a_very_long_question_is_not() {
        let filler = "x".repeat(MESSAGE_CAP);
        let line = |method: &str| {
            format!("{{\"method\":\"{method}\",\"id\":3,\"params\":\"{filler}\"}}\n").into_bytes()
        };
        let mut bytes = line("session/update");
        bytes.extend(line("session/request_permission"));
        bytes.extend(b"{\"id\":2,\"result\":null}\n");
        let all = heard(bytes).await;
        assert!(
            matches!(
                &all[..],
                [Incoming::TooLong, Incoming::Answer { id: 2, .. }]
            ),
            "{}",
            all.len()
        );
    }

    #[test]
    fn an_error_says_what_is_behind_it() {
        let words = |error: Value| fault_words(&error);
        assert_eq!(words(json!({"message": "Boom"})), "Boom");
        assert_eq!(
            words(json!({"message": "Internal error", "data": {"details": "No model"}})),
            "Internal error: No model"
        );
        assert_eq!(words(json!({"message": "A b", "data": "b"})), "A b");
        assert_eq!(words(json!({})), "it gave no reason");
    }
}
