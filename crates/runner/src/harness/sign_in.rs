//! Signing in to an agent tool without a terminal: the tool's own sign-in command, driven for the
//! owner. The tool prints an address, the owner opens it in a browser, and the tool finishes by
//! itself, with a code it shows, or with a code the owner pastes. The commands and what they print
//! are in `ADAPTER-NOTES.md`.
//!
//! Nothing the tool prints is kept or passed on but the address and the code to type there, and
//! what the owner pastes goes only to the tool.

use std::path::Path;
use std::process::Stdio;
use std::time::Duration;

use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::sync::mpsc;
use zerohead_core::{AcpTool, AdapterKind};

use crate::platform;

/// How long the owner has. Codex's own code is good for this long.
pub(crate) const SIGN_IN_TIME: Duration = Duration::from_secs(15 * 60);

/// How the owner's browser and the tool find each other.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SignInCode {
    /// The tool hears of it by itself.
    None,
    /// The tool shows a code, and the owner types it on the page.
    Shown,
    /// The page may show a code, and the owner gives it to the tool.
    Pasted,
}

/// One tool's sign-in command.
#[derive(Debug, Clone, Copy)]
pub struct SignInPlan {
    pub args: &'static [&'static str],
    /// Keeps the tool from opening a browser on the computer: the owner may be somewhere else, and
    /// has the link.
    env: &'static [(&'static str, &'static str)],
    pub code: SignInCode,
    /// The vendor's own sites. An address anywhere else is not shown.
    hosts: &'static [&'static str],
}

/// The sign-in command of `kind`, or `None` where zerohead cannot drive one: OpenCode and Pi ask
/// questions that need a terminal.
pub fn plan(kind: AdapterKind) -> Option<SignInPlan> {
    match kind {
        AdapterKind::ClaudeCode => Some(SignInPlan {
            args: &["auth", "login", "--claudeai"],
            env: &[("BROWSER", "true")],
            code: SignInCode::Pasted,
            hosts: &["claude.ai", "claude.com", "anthropic.com"],
        }),
        AdapterKind::Codex => Some(SignInPlan {
            args: &["login", "--device-auth"],
            env: &[],
            code: SignInCode::Shown,
            hosts: &["openai.com", "chatgpt.com"],
        }),
        AdapterKind::Cursor => Some(SignInPlan {
            args: &["login"],
            env: &[("NO_OPEN_BROWSER", "1")],
            code: SignInCode::None,
            hosts: &["cursor.com"],
        }),
        AdapterKind::Antigravity => Some(SignInPlan {
            args: &["login", "--no-browser"],
            env: &[],
            code: SignInCode::Pasted,
            hosts: &["google.com", "antigravity.google"],
        }),
        AdapterKind::Acp(AcpTool::Grok) => Some(SignInPlan {
            args: &["login", "--device-auth"],
            env: &[],
            code: SignInCode::Shown,
            hosts: &["x.ai", "grok.com"],
        }),
        AdapterKind::Acp(AcpTool::Copilot) => Some(SignInPlan {
            args: &["login", "--device-code"],
            env: &[("BROWSER", "true")],
            code: SignInCode::Shown,
            hosts: &["github.com"],
        }),
        AdapterKind::Acp(AcpTool::Kimi) => Some(SignInPlan {
            args: &["login"],
            env: &[("BROWSER", "true")],
            code: SignInCode::Shown,
            hosts: &["kimi.com", "kimi.ai", "moonshot.ai", "moonshot.cn"],
        }),
        AdapterKind::Opencode
        | AdapterKind::Pi
        | AdapterKind::Http
        | AdapterKind::Process
        | AdapterKind::Acp(_) => None,
    }
}

/// How the owner signs in to a tool with zerohead's help: with the tool's own command, or through
/// the connection it is driven with.
#[derive(Debug, Clone, Copy)]
pub enum SignInMeans {
    Command(SignInPlan),
    Connection(AcpTool, crate::acp::SignInWay),
}

impl SignInMeans {
    pub fn takes_code(&self) -> bool {
        matches!(self, Self::Command(plan) if plan.code == SignInCode::Pasted)
    }

    pub fn shows_code(&self) -> bool {
        matches!(self, Self::Command(plan) if plan.code == SignInCode::Shown)
    }

    /// The page opens on the computer itself, and there is no address to give.
    pub fn on_computer(&self) -> bool {
        matches!(
            self,
            Self::Connection(_, crate::acp::SignInWay::OnComputer { .. })
        )
    }
}

/// `None` where only the tool's own terminal can do it.
pub fn means(kind: AdapterKind) -> Option<SignInMeans> {
    if let Some(plan) = plan(kind) {
        return Some(SignInMeans::Command(plan));
    }
    let AdapterKind::Acp(tool) = kind else {
        return None;
    };
    crate::acp::sign_in_way(tool).map(|way| SignInMeans::Connection(tool, way))
}

/// What the owner needs from a line the tool printed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Said {
    Url(String),
    Code(String),
}

/// Why a sign-in ended without one.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SignInFailure {
    DidNotStart,
    /// The tool ended before it gave an address: no network, or a version with other commands.
    NoAddress,
    TimedOut,
    /// The tool ended after it gave one: a wrong code, or it was refused on the page.
    Refused,
}

/// A line without the colours a tool draws it in.
fn plain(line: &str) -> String {
    let mut out = String::new();
    let mut chars = line.chars();
    while let Some(c) = chars.next() {
        if c != '\u{1b}' {
            out.push(c);
            continue;
        }
        if chars.next() == Some('[') {
            for c in chars.by_ref() {
                if ('@'..='~').contains(&c) {
                    break;
                }
            }
        }
    }
    out
}

pub(crate) fn is_vendors(url: &str, hosts: &[&str]) -> bool {
    let Some(rest) = url.strip_prefix("https://") else {
        return false;
    };
    let host = rest.split(['/', '?', '#']).next().unwrap_or_default();
    // A name or a port in front of or after the host is none of the addresses a vendor prints.
    host.chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-')
        && hosts.iter().any(|vendor| {
            host == *vendor
                || host
                    .strip_suffix(vendor)
                    .is_some_and(|sub| sub.ends_with('.'))
        })
}

/// "PYCO-LIFT3": two groups of capitals and digits.
fn is_shown_code(word: &str) -> bool {
    let group = |part: &str| {
        (3..=8).contains(&part.len())
            && part
                .chars()
                .all(|c| c.is_ascii_uppercase() || c.is_ascii_digit())
    };
    word.split_once('-')
        .is_some_and(|(a, b)| group(a) && group(b))
}

/// The address and the code a line holds. A code counts when it stands alone or right after the
/// word "code", so no other word of a sentence is taken for one.
fn read(plan: &SignInPlan, line: &str) -> Vec<Said> {
    let line = plain(line);
    let bare = |word: &str| word.trim_end_matches(['.', ',', ';', ')']).to_owned();
    let words: Vec<String> = line.split_whitespace().map(bare).collect();
    let mut found: Vec<Said> = words
        .iter()
        .find(|word| word.len() <= 4096 && is_vendors(word, plan.hosts))
        .map(|word| Said::Url(word.clone()))
        .into_iter()
        .collect();
    if plan.code == SignInCode::Shown {
        let alone = words.len() == 1;
        let code = words.iter().enumerate().find(|(at, word)| {
            is_shown_code(word)
                && (alone
                    || at.checked_sub(1).is_some_and(|before| {
                        let before = words[before].trim_end_matches(':');
                        before.eq_ignore_ascii_case("code")
                    }))
        });
        found.extend(code.map(|(_, word)| Said::Code(word.clone())));
    }
    found
}

/// Runs the sign-in of a tool until it ends, or kills it and everything it started after 15
/// minutes or when the future is dropped. `said` hears the address and the code. What comes from
/// `pasted` is given to the tool.
pub async fn run(
    plan: &SignInPlan,
    program: &Path,
    home: Option<&Path>,
    said: impl Fn(Said) + Send + Sync + 'static,
    mut pasted: mpsc::Receiver<zeroize::Zeroizing<String>>,
) -> Result<(), SignInFailure> {
    let shown = program.to_string_lossy().into_owned();
    let mut command =
        platform::command(&shown, "it is gone").map_err(|_| SignInFailure::DidNotStart)?;
    command
        .args(plan.args)
        .envs(plan.env.iter().copied())
        .stdin(if plan.code == SignInCode::Pasted {
            Stdio::piped()
        } else {
            Stdio::null()
        })
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    if let Some(home) = home {
        command.env("HOME", home);
    }
    // Not the folder the server happens to be in: a tool may read a project's settings there.
    let work = tempfile::Builder::new()
        .prefix("zerohead-sign-in-")
        .tempdir()
        .map_err(|_| SignInFailure::DidNotStart)?;
    command.current_dir(work.path());
    let mut child = platform::spawn(command).map_err(|_| SignInFailure::DidNotStart)?;
    let mut stdin = child.stdin().take();
    let (heard, mut address) = tokio::sync::watch::channel(false);
    let told = std::sync::Arc::new(move |found: Said| {
        if matches!(found, Said::Url(_)) {
            let _ = heard.send(true);
        }
        said(found);
    });
    let pipes: [Option<Box<dyn AsyncRead + Send + Unpin>>; 2] = [
        child.stdout().take().map(|pipe| Box::new(pipe) as _),
        child.stderr().take().map(|pipe| Box::new(pipe) as _),
    ];
    let mut readers = tokio::task::JoinSet::new();
    for pipe in pipes.into_iter().flatten() {
        let (told, plan) = (told.clone(), *plan);
        readers.spawn(async move {
            // Far more than any of them prints. The rest is read and dropped, so none gets stuck.
            let mut reader = BufReader::new(pipe);
            let mut text = String::new();
            loop {
                text.clear();
                match (&mut reader).take(64 * 1024).read_line(&mut text).await {
                    Ok(0) | Err(_) => break,
                    Ok(_) => {
                        for found in read(&plan, &text) {
                            told(found);
                        }
                    }
                }
            }
        });
    }
    let ended = {
        let work = async {
            loop {
                tokio::select! {
                    status = platform::wait(&mut child) => break status.ok(),
                    Some(code) = pasted.recv(), if stdin.is_some() => {
                        if let Some(pipe) = &mut stdin {
                            let _ = pipe.write_all(code.as_bytes()).await;
                            let _ = pipe.write_all(b"\n").await;
                            let _ = pipe.flush().await;
                        }
                    }
                }
            }
        };
        tokio::time::timeout(SIGN_IN_TIME, work).await
    };
    platform::kill_tree(&mut child);
    let Ok(status) = ended else {
        let _ = crate::process::reap_or_give_up(&mut child, Duration::from_secs(5)).await;
        return Err(SignInFailure::TimedOut);
    };
    if status.is_some_and(|status| status.success()) {
        return Ok(());
    }
    let _ = tokio::time::timeout(Duration::from_secs(2), async {
        while readers.join_next().await.is_some() {}
    })
    .await;
    if *address.borrow_and_update() {
        Err(SignInFailure::Refused)
    } else {
        Err(SignInFailure::NoAddress)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn heard(kind: AdapterKind, printed: &str) -> Vec<Said> {
        let plan = plan(kind).unwrap();
        printed.lines().flat_map(|line| read(&plan, line)).collect()
    }

    #[test]
    fn the_address_and_the_code_are_read_from_what_the_tools_print() {
        // As printed on 2026-12-28 with no terminal, and changed only in the parts made at random.
        assert_eq!(
            heard(
                AdapterKind::ClaudeCode,
                "Opening browser to sign in…\nIf the browser didn't open, visit:\nhttps://claude.ai/oauth/authorize?z-nYLfjg_dt\nPaste code here if prompted > "
            ),
            [Said::Url(
                "https://claude.ai/oauth/authorize?z-nYLfjg_dt".into()
            )]
        );
        assert_eq!(
            heard(
                AdapterKind::Codex,
                "Welcome to Codex [v\u{1b}[90m0.180.0\u{1b}[0m]\n1. Open this link in your browser and sign in to your account\n   \u{1b}[94mhttps://auth.openai.com/codex/device\u{1b}[0m\n2. Enter this one-time code \u{1b}[90m(expires in 15 minutes)\u{1b}[0m\n   \u{1b}[94mABCD-EFGH5\u{1b}[0m\n"
            ),
            [
                Said::Url("https://auth.openai.com/codex/device".into()),
                Said::Code("ABCD-EFGH5".into())
            ]
        );
        assert_eq!(
            heard(
                AdapterKind::Cursor,
                "Waiting for browser authentication...\nOpen a browser and navigate to this link: https://cursor.com/loginDeepControl?challenge=x&uuid=1\n"
            ),
            [Said::Url(
                "https://cursor.com/loginDeepControl?challenge=x&uuid=1".into()
            )]
        );
    }

    #[test]
    fn the_new_tools_say_the_address_and_the_code_in_a_sentence() {
        // GitHub's docs print this line. The other two tools' docs only name what is printed.
        assert_eq!(
            heard(
                AdapterKind::Acp(AcpTool::Copilot),
                "To authenticate, visit https://github.com/login/device and enter code 1234-5678.\n"
            ),
            [
                Said::Url("https://github.com/login/device".into()),
                Said::Code("1234-5678".into())
            ]
        );
        let kimi = "Open https://www.kimi.com/code/device?user_code=ABCD-1234 in your browser\nCode: ABCD-1234\n";
        assert_eq!(heard(AdapterKind::Acp(AcpTool::Kimi), kimi).len(), 2);
        assert_eq!(
            heard(AdapterKind::Acp(AcpTool::Grok), "https://x.ai.evil.test/x"),
            []
        );
    }

    #[test]
    fn a_tool_that_needs_a_terminal_offers_no_sign_in() {
        for tool in [AcpTool::Goose, AcpTool::Qwen, AcpTool::Other] {
            assert!(means(AdapterKind::Acp(tool)).is_none(), "{tool:?}");
        }
        for tool in [
            AcpTool::Gemini,
            AcpTool::Grok,
            AcpTool::Copilot,
            AcpTool::Kimi,
            AcpTool::Vibe,
        ] {
            assert!(means(AdapterKind::Acp(tool)).is_some(), "{tool:?}");
        }
        assert!(
            means(AdapterKind::Acp(AcpTool::Gemini))
                .unwrap()
                .on_computer()
        );
    }

    #[test]
    fn only_the_vendors_own_sites_are_shown() {
        for bad in [
            "http://claude.ai/x",
            "https://claude.ai.evil.test/x",
            "https://evilclaude.ai/x",
            "https://claude.ai@evil.test/x",
            "https://evil.test/?https://claude.ai/",
            "javascript:alert(1)",
        ] {
            assert_eq!(heard(AdapterKind::ClaudeCode, bad), [], "{bad}");
        }
        assert_eq!(
            heard(AdapterKind::ClaudeCode, "https://platform.claude.com/x").len(),
            1
        );
        // A code is only a code where the tool shows one, and never a word of a sentence.
        assert_eq!(heard(AdapterKind::Cursor, "ABCD-EFGH5"), []);
        assert_eq!(heard(AdapterKind::Codex, "Use ABCD-EFGH5 now"), []);
    }
}
