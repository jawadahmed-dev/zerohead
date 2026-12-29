//! What the app and this program say to each other: one JSON object on a line. A password is the
//! one exception. It is a line of its own that is never parsed as JSON, kept in one buffer and
//! wiped.

use std::io::{self, Read, Write};
use std::path::PathBuf;

use serde::{Deserialize, Serialize};
use zeroize::{Zeroize as _, Zeroizing};

use crate::file::{Bytes, Key};

/// Eight entries of the trust list as base64 fit in it with room to spare.
pub(crate) const MAX_LINE: usize = 128 * 1024;
pub(crate) const MAX_MESSAGES: usize = 8;
/// An entry has at most 8192 bytes (PROTOCOL.md §17.2), and the label comes before it.
const MAX_MESSAGE: usize = 8192 + LABEL.len();
/// What everything this key signs begins with. A program that asks for a signature over anything
/// else is refused before the person is asked.
pub(crate) const LABEL: &[u8] = b"zerohead-trust-v1\0";
const MAX_REASON: usize = 200;

#[derive(Debug, Deserialize)]
#[serde(tag = "command", rename_all = "snake_case", deny_unknown_fields)]
pub(crate) enum Request {
    /// The ways this computer has, and what is known about the key in `file`. Asks nobody.
    Status { id: u64, file: Option<PathBuf> },
    Create {
        id: u64,
        file: PathBuf,
        way: Kind,
        window: Option<u64>,
        /// Whether the `sign` that comes next may use the new key without asking again.
        #[serde(default)]
        sign_once: bool,
    },
    Sign {
        id: u64,
        file: PathBuf,
        /// The key the app expects, so a file that was swapped is noticed before a prompt.
        public_key: Bytes,
        reason: String,
        messages: Vec<Bytes>,
        window: Option<u64>,
    },
    Forget { id: u64, file: PathBuf },
}

impl Request {
    pub(crate) fn id(&self) -> u64 {
        match self {
            Self::Status { id, .. }
            | Self::Create { id, .. }
            | Self::Sign { id, .. }
            | Self::Forget { id, .. } => *id,
        }
    }

    /// Whether it asks for something this program does. Said before anything is read or asked.
    pub(crate) fn valid(&self) -> bool {
        let file = match self {
            Self::Status { file, .. } => file.as_ref(),
            Self::Create { file, .. } | Self::Sign { file, .. } | Self::Forget { file, .. } => {
                Some(file)
            }
        };
        if file.is_some_and(|file| !file.is_absolute()) {
            return false;
        }
        match self {
            Self::Sign {
                public_key,
                reason,
                messages,
                ..
            } => {
                public_key.0.len() == 65
                    && readable(reason)
                    && (1..=MAX_MESSAGES).contains(&messages.len())
                    && messages.iter().all(|message| {
                        message.0.starts_with(LABEL)
                            && (LABEL.len() + 1..=MAX_MESSAGE).contains(&message.0.len())
                    })
            }
            _ => true,
        }
    }
}

/// The system shows the reason on its own prompt, so it must be words and nothing that can hide
/// or turn them around.
fn readable(reason: &str) -> bool {
    !reason.trim().is_empty()
        && reason.chars().count() <= MAX_REASON
        && !reason.chars().any(|c| {
            c.is_control()
                || matches!(c, '\u{ad}' | '\u{61c}' | '\u{180e}' | '\u{200b}'..='\u{200f}'
                    | '\u{2028}'..='\u{202e}' | '\u{2060}'..='\u{206f}' | '\u{feff}'
                    | '\u{fff9}'..='\u{fffb}' | '\u{e0000}'..='\u{e007f}')
        })
}

/// What a new key is protected by.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Kind {
    /// The system's own way, whichever [`Way`] that is here.
    System,
    Password,
}

/// How the person is asked.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Way {
    #[cfg_attr(not(any(target_os = "macos", test)), allow(dead_code))]
    TouchId,
    #[cfg_attr(not(any(target_os = "macos", test)), allow(dead_code))]
    MacPassword,
    WindowsHello,
    Password,
}

/// Why nothing was signed or made. `ok` is the only other outcome.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum Failure {
    /// The person said no, or closed the question.
    Cancelled,
    /// This computer cannot ask in this way, at least not now.
    Unavailable,
    WrongPassword { wait_seconds: u64 },
    /// Too many wrong tries. The system does not say how long its own lock lasts.
    Locked { wait_seconds: Option<u64> },
    Failed(Detail),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Detail {
    /// The request itself is wrong: a mistake in the app.
    BadRequest,
    /// The new password is too short or cannot be typed again.
    BadPassword,
    /// `create`: there is a key in this file already.
    Exists,
    /// There is no key in this file.
    Missing,
    /// The file is not what this program wrote.
    Damaged,
    /// The file holds another key than the app expects.
    OtherKey,
    /// The system's part of the key is gone for good: Windows Hello was reset, or the file comes
    /// from another computer.
    Gone,
    /// The file could not be read, written or made private.
    File,
    /// The system answered with an error, or there is not enough memory.
    System,
}

#[derive(Debug, Default, Serialize)]
pub(crate) struct Answer {
    /// Null when the request could not be read.
    pub(crate) id: Option<u64>,
    /// Instead of an outcome: the app sends a line, and then the outcome follows.
    #[serde(skip_serializing_if = "Option::is_none")]
    need: Option<&'static str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    outcome: Option<&'static str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    detail: Option<Detail>,
    #[serde(skip_serializing_if = "Option::is_none")]
    wait_seconds: Option<u64>,
    #[serde(flatten)]
    pub(crate) result: Extra,
}

/// What `ok` comes with.
#[derive(Debug, Default, Serialize)]
#[serde(untagged)]
pub(crate) enum Extra {
    #[default]
    Nothing,
    Status {
        ways: Vec<Way>,
        key: Option<KeyStatus>,
    },
    Created {
        public_key: Bytes,
        way: Way,
        /// The next request, when it is `sign` for this key and comes in time, asks nobody.
        sign_once: bool,
    },
    Signed { signatures: Vec<Bytes> },
}

/// What can be said about a key without asking the person.
#[derive(Debug, Serialize)]
pub(crate) struct KeyStatus {
    /// Null when the file cannot be read.
    pub(crate) public_key: Option<Bytes>,
    /// How this key asks, also when it cannot just now. Null when the file cannot be read.
    pub(crate) way: Option<Way>,
    /// Whether this computer can ask in that way now.
    pub(crate) ready: bool,
    /// Not zero after too many wrong passwords.
    pub(crate) wait_seconds: u64,
    /// Why it will never sign again, as far as that shows without a prompt.
    pub(crate) problem: Option<Detail>,
}

impl Answer {
    pub(crate) fn ok(id: u64, result: Extra) -> Self {
        Self {
            id: Some(id),
            outcome: Some("ok"),
            result,
            ..Self::default()
        }
    }

    pub(crate) fn password(id: u64) -> Self {
        Self {
            id: Some(id),
            need: Some("password"),
            ..Self::default()
        }
    }

    pub(crate) fn failure(id: Option<u64>, failure: &Failure) -> Self {
        let (outcome, detail, wait_seconds) = match failure {
            Failure::Cancelled => ("cancelled", None, None),
            Failure::Unavailable => ("unavailable", None, None),
            Failure::WrongPassword { wait_seconds } => {
                ("wrong_password", None, Some(*wait_seconds))
            }
            Failure::Locked { wait_seconds } => ("locked", None, *wait_seconds),
            Failure::Failed(detail) => ("failed", Some(*detail), None),
        };
        Self {
            id,
            outcome: Some(outcome),
            detail,
            wait_seconds,
            ..Self::default()
        }
    }
}

pub(crate) fn write(output: &mut impl Write, answer: &Answer) -> io::Result<()> {
    let mut line = serde_json::to_vec(answer)?;
    line.push(b'\n');
    output.write_all(&line)?;
    output.flush()
}

pub(crate) type Signature = [u8; 64];

/// `Ok(None)` at the end of the input.
pub(crate) type Line = io::Result<Option<Zeroizing<Vec<u8>>>>;

/// Reads lines and keeps no copy of what it gave out.
pub(crate) struct Lines<R> {
    input: R,
    buffer: Zeroizing<[u8; 4096]>,
    start: usize,
    end: usize,
}

impl<R: Read> Lines<R> {
    pub(crate) fn new(input: R) -> Self {
        Self {
            input,
            buffer: Zeroizing::new([0; 4096]),
            start: 0,
            end: 0,
        }
    }

    /// The next line without its end, or an error when it is longer than `limit`: what comes
    /// after such a line cannot be told apart, so the caller stops.
    pub(crate) fn next(&mut self, limit: usize) -> Line {
        // Its full size from the start, because a vector that grows leaves copies behind.
        let mut line = Zeroizing::new(Vec::with_capacity(limit));
        loop {
            if self.start == self.end {
                self.start = 0;
                self.end = self.input.read(&mut self.buffer[..])?;
                if self.end == 0 {
                    return if line.is_empty() {
                        Ok(None)
                    } else {
                        Err(io::ErrorKind::UnexpectedEof.into())
                    };
                }
            }
            let here = &mut self.buffer[self.start..self.end];
            let newline = here.iter().position(|&byte| byte == b'\n');
            let part = newline.unwrap_or(here.len());
            let fits = line.len() + part <= limit;
            if fits {
                line.extend_from_slice(&here[..part]);
            }
            here[..part].zeroize();
            self.start += part + usize::from(newline.is_some());
            if !fits {
                return Err(io::ErrorKind::InvalidData.into());
            }
            if newline.is_some() {
                if line.last() == Some(&b'\r') {
                    line.pop();
                }
                return Ok(Some(line));
            }
        }
    }

    #[cfg(test)]
    pub(crate) fn holds(&self, bytes: &[u8]) -> bool {
        self.buffer
            .windows(bytes.len())
            .any(|window| window == bytes)
    }
}

impl From<Key> for Bytes {
    fn from(key: Key) -> Self {
        Self(key.to_vec())
    }
}
