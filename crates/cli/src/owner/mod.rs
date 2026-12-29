//! Local commands for the owner. Only the client knows how to sign in. Never retry a write.

mod approval;
mod bridge;
mod chat;
mod display;
mod work;

use std::{net::SocketAddr, path::Path};

use anyhow::{Result, bail, ensure};
use clap::{Args, Subcommand};
use serde_json::json;
use zerohead_client::{ClientError, RpcClient};
use zerohead_core::{
    Agent, Company, HANDOFFS_API_LEVEL, InboxItem, InboxListResult,
    rpc::{AgentsListResult, CompaniesListResult},
};

pub(crate) use display::{json_line, safe, safe_lines};

#[derive(Args)]
pub(super) struct Scope {
    /// Company name or ID. Omit when there is only one.
    #[arg(long)]
    company: Option<String>,
}

#[derive(Args)]
pub(super) struct Read {
    #[command(flatten)]
    scope: Scope,
    /// Print one JSON object for a program.
    #[arg(long)]
    json: bool,
}

#[derive(Args)]
pub(super) struct Decision {
    #[command(flatten)]
    scope: Scope,
    /// The item ID from `zerohead inbox`, or a unique prefix.
    item: String,
    /// Skip the question. Requires the full ID. Never for deleting an agent.
    #[arg(long)]
    yes: bool,
}

#[derive(Subcommand)]
pub(super) enum Action {
    /// List the team and what each agent does.
    Agents(Read),
    /// Show tasks and who has them.
    Tasks(Read),
    /// Read one task, its latest result and comments.
    Task {
        #[command(flatten)]
        read: Read,
        #[arg(value_parser = clap::value_parser!(i64).range(1..))]
        number: i64,
    },
    /// Show open Inbox items, including their IDs.
    Inbox(Read),
    /// Read recent replies in the main chats.
    Replies {
        #[command(flatten)]
        read: Read,
        agent: Option<String>,
    },
    /// Show every run going now.
    Running(Read),
    /// Send a message in an agent's main chat.
    Ask {
        #[command(flatten)]
        scope: Scope,
        agent: String,
        words: String,
        /// Stay for the reply. Leaving does not stop the run.
        #[arg(long)]
        wait: bool,
    },
    /// Answer an Inbox question or choose one of its options.
    Reply {
        #[command(flatten)]
        scope: Scope,
        item: String,
        words: String,
    },
    /// Review and approve a request once.
    Approve(Decision),
    /// Review and refuse a request.
    Refuse(Decision),
    /// Stop the runs of one task or agent, or all runs in the company.
    Stop {
        #[command(flatten)]
        scope: Scope,
        #[arg(required_unless_present = "all", conflicts_with = "all")]
        target: Option<String>,
        #[arg(long)]
        all: bool,
    },
    /// Create an agent that runs a program or calls a web service.
    AgentNew {
        #[command(flatten)]
        scope: Scope,
        name: String,
        /// What the agent does.
        #[arg(long)]
        title: String,
        /// Path to the program or script.
        #[arg(long, required_unless_present = "http", conflicts_with = "http")]
        process: Option<String>,
        /// Address of the web service.
        #[arg(long)]
        http: Option<String>,
        #[arg(long)]
        paused: bool,
    },
    /// Configure and inspect the chat bridge (Telegram, Slack and WhatsApp).
    #[command(subcommand)]
    Bridge(bridge::Action),
    #[command(subcommand, hide = true, about = "Use `zerohead bridge` instead.")]
    Chat(bridge::Action),
}

pub(super) fn require_owner() -> Result<()> {
    ensure!(
        std::env::var_os("ZEROHEAD_AGENT_SESSION").is_none(),
        "Only the owner can use this command. It cannot run inside an agent's run."
    );
    Ok(())
}

#[derive(Debug)]
struct Usage(String);
impl std::fmt::Display for Usage {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}
impl std::error::Error for Usage {}

pub(super) fn run(home: &Path, addr: SocketAddr, action: Action) -> Result<()> {
    if matches!(action, Action::Chat(_)) {
        eprintln!("`zerohead chat` is now `zerohead bridge`.");
    }
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    if let Err(error) = runtime.block_on(execute(home, addr, action)) {
        let code = match error.downcast_ref::<ClientError>() {
            Some(ClientError::ServerUnreachable { .. } | ClientError::NotRunning) => {
                eprintln!("No zerohead server is running here. Start `zerohead serve` first.");
                std::process::exit(3);
            }
            Some(ClientError::Rpc { error, .. }) => {
                eprintln!("{}", safe(&error.message));
                1
            }
            _ => {
                eprintln!("{}", safe(&error.to_string()));
                if error.is::<Usage>() { 2 } else { 1 }
            }
        };
        std::process::exit(code);
    }
    Ok(())
}

async fn execute(home: &Path, addr: SocketAddr, action: Action) -> Result<()> {
    use Action::*;
    ensure!(
        addr.ip().is_loopback(),
        Usage("Use this command on the computer running zerohead.".into())
    );
    let (client, login, _events, _flags) = RpcClient::connect_local(home, addr).await?;
    ensure!(
        !client.is_remote() && login.remote.is_none(),
        "This command needs a local connection."
    );
    if let Bridge(cmd) | Chat(cmd) = action {
        return bridge::run(&client, cmd).await;
    }
    ensure!(
        client.api_level() >= HANDOFFS_API_LEVEL,
        "Update the zerohead server to use these commands."
    );
    let companies: CompaniesListResult = client.call("companies.list", &json!({})).await?;
    let owner = |scope: &Scope| -> Result<Owner<'_>> {
        let company = select_company(&companies.companies, scope.company.as_deref())?;
        Ok(Owner {
            client: &client,
            company,
        })
    };
    match action {
        Agents(r) => owner(&r.scope)?.show_agents(r.json).await,
        Tasks(r) => owner(&r.scope)?.show_tasks(r.json).await,
        Task { number, read } => owner(&read.scope)?.show_task(number, read.json).await,
        Inbox(r) => owner(&r.scope)?.show_inbox(r.json).await,
        Replies { agent, read } => {
            owner(&read.scope)?
                .replies(agent.as_deref(), read.json)
                .await
        }
        Running(r) => owner(&r.scope)?.show_running(r.json).await,
        Ask {
            agent,
            words,
            wait,
            scope,
        } => owner(&scope)?.ask(&agent, &words, wait).await,
        Reply { item, words, scope } => owner(&scope)?.reply(&item, &words).await,
        Approve(d) => owner(&d.scope)?.decide(d, true).await,
        Refuse(d) => owner(&d.scope)?.decide(d, false).await,
        Stop { target, scope, .. } => owner(&scope)?.stop(target.as_deref()).await,
        AgentNew {
            name,
            title,
            process,
            http,
            paused,
            scope,
        } => {
            owner(&scope)?
                .create(name, title, process, http, paused)
                .await
        }
        Bridge(_) | Chat(_) => unreachable!(),
    }
}

fn select_company<'a>(companies: &'a [Company], name: Option<&str>) -> Result<&'a Company> {
    ensure!(!companies.is_empty(), "Create a company in zerohead first.");
    let mut matches = companies
        .iter()
        .filter(|c| name.is_none_or(|n| n == c.name || n == c.id.as_str()));
    if let (Some(company), None) = (matches.next(), matches.next()) {
        return Ok(company);
    }
    let choices = companies
        .iter()
        .map(|c| format!("{} ({})", safe(&c.name), c.id))
        .collect::<Vec<_>>();
    bail!(Usage(format!(
        "Choose one company with --company <name or ID>: {}",
        choices.join(", ")
    )))
}

struct Owner<'a> {
    client: &'a RpcClient,
    company: &'a Company,
}

impl Owner<'_> {
    async fn agents(&self) -> Result<Vec<Agent>> {
        let result: AgentsListResult = self
            .client
            .call("agents.list", &json!({"company_id": self.company.id}))
            .await?;
        Ok(result.agents)
    }

    async fn agent(&self, name: &str) -> Result<Agent> {
        let mut found = self
            .agents()
            .await?
            .into_iter()
            .filter(|a| name == a.name || name == a.id.as_str());
        match (found.next(), found.next()) {
            (Some(agent), None) => Ok(agent),
            (None, _) => bail!(Usage("No such agent. Check `zerohead agents`.".into())),
            _ => bail!(Usage(
                "Several agents match. Use the ID from `zerohead agents --json`.".into()
            )),
        }
    }

    async fn inbox(&self) -> Result<Vec<InboxItem>> {
        let result: InboxListResult = self
            .client
            .call(
                "inbox.list",
                &json!({"company_id": self.company.id, "include_earlier":false}),
            )
            .await?;
        Ok(result
            .items
            .into_iter()
            .filter(|item| item.done_at.is_none())
            .collect())
    }
}
