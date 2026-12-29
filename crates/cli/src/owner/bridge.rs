//! `zerohead bridge` (formerly `zerohead chat`). The server verifies and keeps credentials.
use std::io::{self, IsTerminal, Write};

use anyhow::{Result, ensure};
use clap::Subcommand;
use serde_json::json;
use zerohead_client::RpcClient;
use zerohead_core::{
    ChatBridgeStatus, ChatPairStartResult, ChatPlatform, ChatPlatformParams, enum_str,
};

use super::display::{row, safe};

#[derive(Subcommand)]
pub(crate) enum Action {
    /// Show the status of Telegram, Slack and WhatsApp.
    Status,
    /// Make a one-time pairing code for a configured channel.
    Pair {
        #[arg(value_parser = platform)]
        platform: ChatPlatform,
    },
    /// Disconnect the chat account but keep the channel settings.
    Unpair {
        #[arg(value_parser = platform)]
        platform: ChatPlatform,
    },
    /// Remove the saved sign-in and stop the channel.
    Remove {
        #[arg(value_parser = platform)]
        platform: ChatPlatform,
    },
    #[command(subcommand)]
    Telegram(TelegramAction),
}

#[derive(Subcommand)]
pub(crate) enum TelegramAction {
    /// Read the BotFather token from standard input and print a pairing code.
    Setup,
}

fn platform(raw: &str) -> Result<ChatPlatform, String> {
    ChatPlatform::from_str_name(&raw.trim().to_ascii_lowercase())
        .ok_or_else(|| "Choose telegram, slack or whatsapp.".into())
}

pub(super) async fn run(client: &RpcClient, cmd: Action) -> Result<()> {
    ensure!(
        client.api_level() >= 40,
        "Update the zerohead server to use the chat bridge."
    );
    match cmd {
        Action::Status => {
            let status: ChatBridgeStatus = client.call("chat.status", &json!({})).await?;
            let widths = [10, 16, 16, 16, 14];
            row(widths, ["App", "State", "Bot", "Account", "Messages"]);
            for ch in status.channels {
                row(
                    widths,
                    [
                        ch.platform.display_name(),
                        &enum_str(&ch.state).replace('_', " "),
                        ch.bot_label.as_deref().unwrap_or("not configured"),
                        ch.paired_label.as_deref().unwrap_or("not paired"),
                        if ch.config.titles_only {
                            "titles only"
                        } else {
                            "with snippets"
                        },
                    ],
                );
                if let Some(err) = ch.last_error {
                    println!("  Last error: {}", safe(&err));
                }
            }
        }
        Action::Unpair { platform } => {
            let _: ChatBridgeStatus = client
                .call("chat.unpair", &ChatPlatformParams { platform })
                .await?;
            println!("Unpaired {}.", platform.display_name());
        }
        Action::Remove { platform } => {
            let _: ChatBridgeStatus = client
                .call("chat.remove", &ChatPlatformParams { platform })
                .await?;
            println!("Removed {}.", platform.display_name());
        }
        Action::Pair { platform } => pair(client, platform).await?,
        Action::Telegram(TelegramAction::Setup) => {
            if io::stdin().is_terminal() {
                eprint!("Paste your @BotFather bot token: ");
                io::stderr().flush()?;
            }
            let mut line = String::new();
            io::stdin().read_line(&mut line)?;
            let token = line.trim();
            ensure!(!token.is_empty(), "Enter the bot token first.");
            let _: ChatBridgeStatus = client
                .call_slow(
                    "chat.configure",
                    &json!({"platform":"telegram", "bot_token":token}),
                )
                .await
                .map_err(|_| {
                    anyhow::anyhow!(
                        "Could not set up Telegram. Check the bot token and connection."
                    )
                })?;
            pair(client, ChatPlatform::Telegram).await?;
        }
    }
    Ok(())
}

async fn pair(client: &RpcClient, platform: ChatPlatform) -> Result<()> {
    let result: ChatPairStartResult = client
        .call("chat.pair_start", &ChatPlatformParams { platform })
        .await?;
    println!(
        "Send this privately to your {} bot within 10 minutes:",
        platform.display_name()
    );
    println!("  /pair {}", safe(&result.pair.code));
    Ok(())
}
