use std::time::Duration;

use anyhow::{Result, bail, ensure};
use serde_json::json;
use zerohead_core::{
    BotChatsContentResult, BotChatsListResult, BotChatsOpenResult, BotChatsSendResult,
    BotEntriesPage, BotEntry, BotEntryKind, BotWait, CommentId, Purpose, ThreadState,
};

use super::{
    Owner,
    display::{json_line, safe, words},
};

impl Owner<'_> {
    async fn full_text(&self, entry: &BotEntry) -> Result<String> {
        if !entry.more {
            return Ok(entry.text.clone().unwrap_or_default());
        }
        let mut text = String::new();
        let mut offset = 0;
        loop {
            let part: BotChatsContentResult = self.client.call("bot_chats.content",&json!({
                "company_id":self.company.id,"task_id":entry.task_id,"seq":entry.seq,"offset":offset})).await?;
            text.push_str(&part.text);
            let Some(next) = part.next_offset else {
                return Ok(text);
            };
            ensure!(next > offset, "Could not read the rest of the reply.");
            offset = next;
        }
    }

    pub(super) async fn replies(&self, agent: Option<&str>, json: bool) -> Result<()> {
        let mut params = json!({"company_id":self.company.id});
        if let Some(name) = agent {
            params["agent_ids"] = json!([self.agent(name).await?.id]);
        }
        let list: BotChatsListResult = self.client.call("bot_chats.list", &params).await?;
        ensure!(list.ready, "Chats are unavailable on this computer.");
        ensure!(
            agent.is_none() || !list.bots.is_empty(),
            "That agent has no chat."
        );
        let mut replies = Vec::new();
        for bot in list.bots {
            // Don't open an empty chat or mark anything read.
            let Some(task) = bot.task_id else {
                continue;
            };
            let page: BotEntriesPage = self
                .client
                .call(
                    "bot_chats.entries",
                    &json!({"company_id":self.company.id,"task_id":task}),
                )
                .await?;
            for entry in page
                .entries
                .into_iter()
                .rev()
                .filter(|e| e.kind == BotEntryKind::Reply)
                .take(10)
            {
                replies.push((entry, bot.agent_id.clone(), bot.name.clone()));
            }
        }
        replies.sort_by_key(|(e, _, _)| std::cmp::Reverse((e.at, e.seq)));
        let mut rows = Vec::new();
        if replies.is_empty() && !json {
            println!("No recent replies.");
        }
        for (entry, id, name) in replies.into_iter().take(10) {
            let text = self.full_text(&entry).await?;
            if json {
                rows.push(json!({"agent_id":id,"agent":name,"task_id":entry.task_id,"seq":entry.seq,"at":entry.at,"text":text}));
            } else {
                println!("{} · Message {}", safe(&name), entry.seq);
                words(&text);
            }
        }
        if json {
            json_line(json!({"company_id":self.company.id,"replies":rows}));
        }
        Ok(())
    }

    pub(super) async fn ask(&self, agent: &str, body: &str, wait: bool) -> Result<()> {
        let agent = self.agent(agent).await?;
        let opened: BotChatsOpenResult = self
            .client
            .call(
                "bot_chats.open",
                &json!({"company_id":self.company.id,"agent_id":agent.id}),
            )
            .await?;
        let chat = opened.chat;
        let sent: BotChatsSendResult = self.client.call("bot_chats.send",&json!({"company_id":self.company.id,
            "task_id":chat.task_id,"generation":chat.generation,"body":body,"key":CommentId::new()})).await?;
        println!("Sent to {} · Message {}", safe(&agent.name), sent.entry.seq);
        if sent.entry.kind != BotEntryKind::Owner {
            words(&self.full_text(&sent.entry).await?);
            return Ok(());
        }
        if !wait {
            return Ok(());
        }

        // Only the reply seen *before* sending is certainly an earlier turn. The scheduler
        // may admit this message between the two reads that build the send response.
        let previous = chat.reply.as_ref();
        let mut after = sent.entry.seq - 1;
        loop {
            let page: BotEntriesPage = self
                .client
                .call(
                    "bot_chats.entries",
                    &json!({"company_id":self.company.id,
                "task_id":chat.task_id,"after_seq":after}),
                )
                .await?;
            ensure!(
                page.chat.generation == chat.generation,
                "The chat started fresh before the reply arrived."
            );
            let mut waiting = false;
            for entry in &page.entries {
                if entry.seq == sent.entry.seq {
                    ensure!(
                        entry.comment_id == sent.entry.comment_id
                            && entry.kind == BotEntryKind::Owner,
                        "That message was taken back or cleared."
                    );
                    waiting = entry.waiting;
                    if waiting {
                        // Re-read the message while it can still be taken back. Any completed
                        // replies on this page belong to earlier messages.
                        break;
                    }
                }
                after = entry.seq;
                let Some(run) = &entry.run else {
                    continue;
                };
                if run.created_at < sent.entry.at
                    || previous.is_some_and(|r| r.id == run.id)
                    || run.purpose == Some(Purpose::Summary)
                    || run.retried
                {
                    continue;
                }
                match entry.kind {
                    BotEntryKind::Reply => {
                        words(&self.full_text(entry).await?);
                        return Ok(());
                    }
                    BotEntryKind::Failure => bail!(
                        "No reply: {}",
                        run.error.as_deref().unwrap_or("the run stopped.")
                    ),
                    _ => (),
                }
            }
            if !waiting && (page.has_after || page.chat.last_seq > after) {
                continue;
            }
            if page.chat.state == ThreadState::Stopped {
                bail!("The chat stopped.");
            }
            ensure!(page.chat.closed.is_none(), "This chat is now closed.");
            if page.chat.reply.is_none()
                && (page.chat.state == ThreadState::Needs
                    || matches!(
                        page.chat.wait,
                        Some(
                            BotWait::Paused
                                | BotWait::NotConnected { .. }
                                | BotWait::KeyMissing
                                | BotWait::SandboxRequired
                        )
                    ))
            {
                bail!(
                    "Message sent. The agent needs you before it can reply. Check `zerohead inbox` and the agent's settings."
                );
            }
            tokio::time::sleep(Duration::from_millis(500)).await;
        }
    }
}
