//! Looking at a tool, and signing in to it, without a prompt: neither costs anything.

use std::path::Path;
use std::time::Duration;

use serde_json::json;
use zerohead_core::{AcpTool, ModelOption, ToolAbilities};

use super::session::{Answers, Session, Trouble};
use super::wire::Link;
use super::{command_for, in_folder, own_folder, spawn};
use crate::process::{REAP_DEADLINE, Tree, reap_or_give_up};

/// How long a look may take altogether. A tool that starts for the first time sets itself up.
const LOOK: Duration = Duration::from_secs(45);
/// After a look or a sign-in the tool has this long to end by itself.
const LEAVE: Duration = Duration::from_secs(2);

/// What a tool said about itself.
#[derive(Debug, Clone, Default)]
pub struct Found {
    pub name: Option<String>,
    pub version: Option<String>,
    pub abilities: ToolAbilities,
    /// `None`: it did not say.
    pub signed_in: Option<bool>,
    pub models: Vec<ModelOption>,
    /// Why it opened no session, when that has another reason than the sign-in.
    pub problem: Option<String>,
}

/// Starts the tool, hears what it can do, opens a session in an empty folder to see its models,
/// and ends it. `Err` says in words why it is no tool zerohead can use.
pub async fn probe(
    kind: AcpTool,
    program: &Path,
    args: &[String],
    home: Option<&Path>,
) -> Result<Found, String> {
    let folder = own_folder()?;
    let mut command =
        command_for(kind, &program.to_string_lossy(), args).map_err(|error| error.to_string())?;
    in_folder(&mut command, folder.path(), home);
    let mut tree = Tree::new(spawn(command).map_err(|error| error.to_string())?);
    let mut session = quiet_session(kind, &mut tree, folder.path());
    let mut found = Found::default();
    let look = async {
        session.hello().await.map_err(words)?;
        found.name = session.name.clone();
        found.version = session.version.clone();
        found.abilities = session.abilities.clone();
        let is_set = |name: &str| std::env::var_os(name).is_some_and(|value| !value.is_empty());
        match session.open(None, None, None, None, &is_set).await {
            Ok(_) => {
                found.signed_in = super::tool(kind).needs_sign_in.then_some(true);
                found.models = session.offers.catalog();
            }
            Err(Trouble::NotSignedIn) => found.signed_in = Some(false),
            Err(trouble) => found.problem = Some(words(trouble)),
        }
        Ok(())
    };
    let looked = tokio::time::timeout(LOOK, look).await;
    session.leave(LEAVE).await;
    end(&mut tree).await;
    match looked {
        Ok(Ok(())) => Ok(found),
        Ok(Err(why)) => Err(why),
        Err(_) => Err(format!("it took longer than {} seconds", LOOK.as_secs())),
    }
}

fn quiet_session(kind: AcpTool, tree: &mut Tree, folder: &Path) -> Session {
    // Read and thrown away, so the tool never waits for somebody to read it.
    if let Some(mut stderr) = tree.child.stderr().take() {
        tokio::spawn(async move {
            let _ = tokio::io::copy(&mut stderr, &mut tokio::io::sink()).await;
        });
    }
    let link = Link::new(tree.child.stdin().take(), tree.child.stdout().take());
    Session::new(kind, None, link, None, Vec::new(), folder, Answers::No)
}

async fn end(tree: &mut Tree) {
    tree.kill();
    let _ = reap_or_give_up(&mut tree.child, REAP_DEADLINE).await;
}

/// The words of a trouble behind "… did not run, so it was not connected: ".
fn words(trouble: Trouble) -> String {
    let text = match trouble {
        Trouble::Plain(words) => words,
        Trouble::NotSignedIn => "It is not signed in".to_owned(),
        Trouble::Waits { .. } => "It asked something".to_owned(),
    };
    let text = text.trim_end_matches('.');
    match text.strip_prefix("It ") {
        Some(rest) => format!("it {rest}"),
        None => text.to_owned(),
    }
}

/// How the owner signs in through the tool's own connection, where it has a way that works without
/// a terminal.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SignInWay {
    /// The tool gives an address, and hears by itself when the owner is done.
    Address {
        id: &'static str,
        hosts: &'static [&'static str],
    },
    /// The tool opens its page in the browser of the computer it runs on.
    OnComputer { id: &'static str },
}

pub const fn sign_in_way(kind: AcpTool) -> Option<SignInWay> {
    match kind {
        AcpTool::Gemini => Some(SignInWay::OnComputer {
            id: "oauth-personal",
        }),
        AcpTool::Vibe => Some(SignInWay::Address {
            id: "browser-auth-delegated",
            hosts: &["mistral.ai"],
        }),
        _ => None,
    }
}

/// Signs in. `address` hears the page to open, once. Dropping the future ends the tool.
pub async fn sign_in(
    kind: AcpTool,
    way: SignInWay,
    program: &Path,
    args: &[String],
    home: Option<&Path>,
    address: impl Fn(String),
) -> Result<(), crate::harness::sign_in::SignInFailure> {
    use crate::harness::sign_in::{SignInFailure, is_vendors};
    let folder = own_folder().map_err(|_| SignInFailure::DidNotStart)?;
    let mut command = command_for(kind, &program.to_string_lossy(), args)
        .map_err(|_| SignInFailure::DidNotStart)?;
    in_folder(&mut command, folder.path(), home);
    let mut tree = Tree::new(spawn(command).map_err(|_| SignInFailure::DidNotStart)?);
    let mut session = quiet_session(kind, &mut tree, folder.path());
    let done = async {
        session
            .hello()
            .await
            .map_err(|_| SignInFailure::DidNotStart)?;
        match way {
            SignInWay::OnComputer { id } => {
                if !session.has_way(id) {
                    return Err(SignInFailure::NoAddress);
                }
                session
                    .authenticate(json!({"methodId": id}))
                    .await
                    .map_err(|_| SignInFailure::Refused)?;
            }
            SignInWay::Address { id, hosts } => {
                if !session.has_way(id) {
                    return Err(SignInFailure::NoAddress);
                }
                let start = json!({"methodId": id, "_meta": {"action": "start"}});
                let answer = session
                    .authenticate(start)
                    .await
                    .map_err(|_| SignInFailure::NoAddress)?;
                let given = &answer["_meta"][id];
                let (Some(url), Some(attempt)) =
                    (given["signInUrl"].as_str(), given["attemptId"].as_str())
                else {
                    return Err(SignInFailure::NoAddress);
                };
                if !is_vendors(url, hosts) {
                    return Err(SignInFailure::NoAddress);
                }
                address(url.to_owned());
                let wait = json!({
                    "methodId": id,
                    "_meta": {"action": "complete", "attemptId": attempt},
                });
                session
                    .authenticate(wait)
                    .await
                    .map_err(|_| SignInFailure::Refused)?;
            }
        }
        Ok(())
    };
    let ended = tokio::time::timeout(crate::harness::sign_in::SIGN_IN_TIME, done)
        .await
        .unwrap_or(Err(SignInFailure::TimedOut));
    session.leave(LEAVE).await;
    end(&mut tree).await;
    ended
}
