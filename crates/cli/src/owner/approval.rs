//! An Inbox ID is the handle. Bind the question to one approval and read it again
//! (including the full outbound text) before sending the decision for that ID.
use std::io::{self, Write};

use anyhow::{Result, bail, ensure};
use serde_json::json;
use zerohead_core::{
    ASK_BOT_KIND, Approval, ApprovalId, ApprovalPayload, ApprovalResult, ApprovalStatus,
    DELETE_AGENT_KIND, EXTERNAL_ACTION_KIND, HIRE_AGENT_KIND, InboxAnswerResult, InboxItem,
    InboxItemKind, TRACKER_WRITE_KIND, enum_str,
};

use super::{
    Decision, Owner, Usage,
    display::{json_line, row, safe, words},
};

const CHANGED: &str = "That request changed or was answered. Check `zerohead inbox` again.";

impl Owner<'_> {
    pub(super) async fn show_inbox(&self, json: bool) -> Result<()> {
        let items = self.inbox().await?;
        if json {
            let rows: Vec<_> = items.iter().map(|i| json!({"id":i.id,"kind":i.kind,"title":i.title,
                "body":i.body,"options":i.options,"agent_id":i.agent_id,"task_id":i.task_id,"approval_id":i.approval_id})).collect();
            json_line(json!({"company_id":self.company.id,"items":rows}));
        } else {
            let widths = [36, 14, 26];
            row(widths, ["Item ID", "What", "Title"]);
            for item in items {
                row(
                    widths,
                    [
                        item.id.as_str(),
                        &enum_str(&item.kind).replace('_', " "),
                        &item.title,
                    ],
                );
                if !item.body.is_empty() {
                    words(&item.body);
                }
                for choice in item.options {
                    println!("  • {}", safe(&choice));
                }
            }
        }
        Ok(())
    }

    async fn item(&self, key: &str) -> Result<InboxItem> {
        let mut items = self.inbox().await?.into_iter().filter(|i| {
            !key.is_empty()
                && (i.id.as_str().starts_with(key)
                    || i.approval_id.as_ref().is_some_and(|id| id.as_str() == key))
        });
        match (items.next(), items.next()) {
            (Some(item), None) => Ok(item),
            (None, _) => bail!("No such open item. Check `zerohead inbox`."),
            _ => bail!(Usage(
                "Several items match. Use the full ID from `zerohead inbox`.".into()
            )),
        }
    }

    pub(super) async fn reply(&self, key: &str, text: &str) -> Result<()> {
        let item = self.item(key).await?;
        ensure!(
            matches!(
                item.kind,
                InboxItemKind::Question | InboxItemKind::ActionNeeded | InboxItemKind::Decision
            ),
            Usage("Only a question, action needed or decision takes a reply.".into())
        );
        let mut params = json!({"company_id":self.company.id,"item_id":item.id});
        if item.kind == InboxItemKind::Decision && item.options.iter().any(|s| s == text.trim()) {
            params["choice"] = json!(text.trim());
        } else {
            params["body"] = json!(text);
        }
        let _: InboxAnswerResult = self.client.call("inbox.answer", &params).await?;
        println!("Answered.");
        Ok(())
    }

    async fn request(&self, id: &ApprovalId) -> Result<(Approval, Option<ApprovalPayload>)> {
        let mut params = json!({"company_id":self.company.id,"approval_id":id});
        let ApprovalResult { approval } = self.client.call("approvals.get", &params).await?;
        ensure!(
            approval.id == *id && approval.status == ApprovalStatus::Pending,
            CHANGED
        );
        let complete = match approval.kind.as_str() {
            ASK_BOT_KIND => approval.ask.is_some(),
            HIRE_AGENT_KIND => approval.hire.is_some(),
            DELETE_AGENT_KIND => approval.delete.is_some(),
            EXTERNAL_ACTION_KIND => approval.external.is_some(),
            _ => true, // ordinary approvals have an agent-supplied kind
        };
        ensure!(
            complete,
            "Cannot show the whole request. Open it in zerohead."
        );
        let payload = if approval.external.is_some() || approval.kind == TRACKER_WRITE_KIND {
            params["whole"] = json!(true);
            let payload: ApprovalPayload = self.client.call("approvals.payload", &params).await?;
            ensure!(
                !payload.more && !payload.hidden,
                "Cannot show everything this would send. Open the request in zerohead."
            );
            Some(payload)
        } else {
            None
        };
        Ok((approval, payload))
    }

    pub(super) async fn decide(&self, d: Decision, approve: bool) -> Result<()> {
        let item = self.item(&d.item).await?;
        let Some(id) = item
            .approval_id
            .filter(|_| item.kind == InboxItemKind::Approval)
        else {
            bail!(Usage(
                "That item is not an approval. Check `zerohead inbox`.".into()
            ));
        };
        ensure!(
            !d.yes || d.item == item.id.as_str() || d.item == id.as_str(),
            Usage("--yes needs the full item ID.".into())
        );
        let shown = self.request(&id).await?;
        let (approval, payload) = &shown;
        if let Some(payload) = payload
            && payload.only_no == Some(true)
        {
            ensure!(
                !approve,
                "{}",
                safe(
                    payload
                        .missing
                        .as_deref()
                        .unwrap_or("This can only be refused.")
                )
            );
        }
        ensure!(
            !d.yes || (approval.kind != DELETE_AGENT_KIND && approval.delete.is_none()),
            Usage("A request to delete an agent always needs an answer. Leave out --yes.".into())
        );
        println!(
            "{} · Request {}",
            safe(&self.company.name),
            safe(id.as_str())
        );
        println!("{}", safe(&approval.title));
        words(&approval.details);
        if let Some(external) = &approval.external {
            println!(
                "App: {} · {}",
                safe(&external.connector_name),
                safe(&external.tool)
            );
            if let Some(note) = &external.source_note_path {
                println!("From note: {}", safe(note));
            }
        }
        if let Some(work) = &approval.handoff {
            println!("Task #{}: {}", work.task_number, safe(&work.task_title));
            for agent in &work.asked_by {
                println!(
                    "Requested by {} ({})",
                    safe(&agent.name),
                    safe(agent.agent_id.as_str())
                );
            }
            if let Some(destination) = &work.destination {
                println!("To: {}", safe(destination));
            }
        }
        if let Some(ask) = &approval.ask {
            println!(
                "Ask {} ({}) once:",
                safe(&ask.bot_name),
                safe(ask.bot_id.as_str())
            );
            words(&ask.brief);
            if let Some(done) = &ask.done_when {
                println!("Done when:");
                words(done);
            }
            println!("Reply: {}", enum_str(&ask.reply).replace('_', " "));
            for file in &ask.files {
                println!("{}: {}", enum_str(&file.kind), safe(&file.title));
                for text in [&file.caption, &file.url].into_iter().flatten() {
                    words(text);
                }
            }
        }
        if let Some(hire) = &approval.hire {
            println!("Hire {} as {}", safe(&hire.name), safe(&hire.title));
            words(&hire.reason);
            println!("Instructions:");
            words(&hire.instructions);
            // Keep every proposed setting, including ones this version doesn't label.
            let mut settings = json!(hire);
            if let Some(fields) = settings.as_object_mut() {
                for key in ["name", "title", "instructions", "reason"] {
                    fields.remove(key);
                }
            }
            println!("Settings:");
            words(&serde_json::to_string_pretty(&settings)?);
        }
        if let Some(delete) = &approval.delete {
            println!(
                "Delete for good: {} · {} ({})",
                safe(&delete.name),
                safe(&delete.title),
                safe(delete.agent_id.as_str())
            );
        }
        if let Some(payload) = payload {
            println!("What will be sent:");
            for part in &payload.parts {
                if let Some(label) = &part.label {
                    println!("  {}:", safe(label));
                }
                words(&part.text);
            }
            if let Some(missing) = &payload.missing {
                println!("{}", safe(missing));
            }
        }
        if !d.yes {
            let verb = if approve { "Approve" } else { "Refuse" };
            println!("{verb} this request? Type yes to confirm.");
        }
        io::stdout().flush()?;
        if !d.yes {
            let mut answer = String::new();
            io::stdin().read_line(&mut answer)?;
            ensure!(answer.trim() == "yes", "No decision sent.");
        }
        let current = self
            .item(item.id.as_str())
            .await
            .map_err(|_| anyhow::anyhow!(CHANGED))?;
        ensure!(
            current.approval_id.as_ref() == Some(&id)
                && current.kind == InboxItemKind::Approval
                && self.request(&id).await? == shown,
            CHANGED
        );
        let (method, decision) = match (approval.ask.is_some(), approve) {
            (true, true) => ("handoffs.decide", "once"),
            (true, false) => ("handoffs.decide", "no"),
            (false, true) => ("approvals.decide", "approved"),
            (false, false) => ("approvals.decide", "rejected"),
        };
        let result: ApprovalResult = self
            .client
            .call_slow(
                method,
                &json!({"company_id":self.company.id,"approval_id":id,"decision":decision}),
            )
            .await?;
        let expected = if approve {
            ApprovalStatus::Approved
        } else {
            ApprovalStatus::Rejected
        };
        if let Some(reason) = &result.approval.reason {
            words(reason);
        }
        ensure!(
            result.approval.id == id && result.approval.status == expected,
            CHANGED
        );
        println!("{}", if approve { "Approved." } else { "Refused." });
        Ok(())
    }
}
