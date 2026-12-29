//! Where a tool's questions go (`plan/61` §16): the tool of an agent that is set to ask waits here
//! until the owner has answered in the Inbox. The run goes on meanwhile. After ten minutes it ends,
//! and his answer starts another one, which may do exactly that action once.

use std::time::Duration;

use async_trait::async_trait;
use sha2::{Digest, Sha256};
use zerohead_core::{ApprovalId, Event, RunId};
use zerohead_runner::acp::{DeskAnswer, OwnerDesk, ToolAsk};
use zerohead_store::{ExternalRequest, TOOL_ACTION, ToolAnswer};

use crate::approvals::ApprovalAsk;
use crate::{Engine, EngineError, RunContext};

/// How long a run waits for the owner.
pub(crate) const WAIT: Duration = Duration::from_secs(10 * 60);
/// A decision is heard at once. This is for one made while nobody listened.
const LOOK_AGAIN: Duration = Duration::from_secs(5);
/// The details an app shows before it has every word (`approvals.payload`).
const DETAILS: usize = 18_000;

pub(crate) struct ToolDesk {
    pub engine: Engine,
    pub context: RunContext,
    /// The tool, as the owner knows it.
    pub label: String,
}

/// The same action in the same words, in another run too. The words hold everything the owner
/// reads, the folder among them.
fn digest(ask: &ToolAsk) -> String {
    let mut hash = Sha256::new();
    hash.update(ask.exact.to_be_bytes());
    for text in ask.parts.iter().flat_map(|(label, text)| [label, text]) {
        hash.update((text.len() as u64).to_be_bytes());
        hash.update(text.as_bytes());
    }
    hash.finalize()
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect()
}

fn details(ask: &ToolAsk) -> String {
    let mut text = ask
        .parts
        .iter()
        .map(|(label, text)| format!("{label}:\n{text}"))
        .collect::<Vec<_>>()
        .join("\n\n");
    if text.chars().count() > DETAILS {
        text = text.chars().take(DETAILS).collect();
        text.push_str("\n\n… There is more. Open this in zerohead to read all of it.");
    }
    text
}

/// Takes the question back when nobody waits for its answer any more.
struct Held {
    engine: Engine,
    context: RunContext,
    id: ApprovalId,
    done: bool,
}

impl Drop for Held {
    fn drop(&mut self) {
        if self.done {
            return;
        }
        let (engine, context, id) = (self.engine.clone(), self.context.clone(), self.id.clone());
        let back = move || engine.take_tool_questions_back(&context, Some(&id));
        match tokio::runtime::Handle::try_current() {
            Ok(runtime) => drop(runtime.spawn_blocking(back)),
            // The end of the run does it.
            Err(_) => tracing::debug!("a tool's question stays until its run is over"),
        }
    }
}

enum Asked {
    /// The owner said yes to exactly this before, after its run had ended.
    AlreadyYes,
    Waits(ApprovalId),
}

impl ToolDesk {
    fn begin(&self, ask: &ToolAsk) -> crate::Result<Asked> {
        let (engine, run) = (&self.engine, &self.context);
        let digest = digest(ask);
        let kind = "action";
        if let Some((id, _)) =
            engine.usable_external_approval(run, TOOL_ACTION, kind, &digest, None)?
            && engine.claim_external_approval(run, &id)?
        {
            return Ok(Asked::AlreadyYes);
        }
        let parts = ask
            .parts
            .iter()
            .map(|(label, text)| serde_json::json!({"label": label, "text": text}))
            .collect();
        let approval = engine.hold_tool_question(
            run,
            ApprovalAsk {
                agent_id: run.agent_id.clone(),
                run_id: run.run_id.clone(),
                task_id: run.task_id.clone(),
                title: ask.title.clone(),
                details: details(ask),
                kind: None,
            },
            &ExternalRequest {
                source_note_path: None,
                agent_id: run.agent_id.to_string(),
                connector_id: TOOL_ACTION.into(),
                connector_name: self.label.clone(),
                tool: kind.into(),
                exposed_name: self.label.clone(),
                arguments: serde_json::Value::Array(parts),
                arguments_digest: digest,
                arguments_summary: ask
                    .parts
                    .first()
                    .map(|(_, text)| text.chars().take(500).collect())
                    .unwrap_or_default(),
            },
        )?;
        Ok(Asked::Waits(approval))
    }
}

async fn blocking<T: Send + 'static>(
    work: impl FnOnce() -> crate::Result<T> + Send + 'static,
) -> crate::Result<T> {
    tokio::task::spawn_blocking(work)
        .await
        .map_err(|error| EngineError::Internal(error.to_string()))?
}

#[async_trait]
impl OwnerDesk for ToolDesk {
    async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
        let desk = Self {
            engine: self.engine.clone(),
            context: self.context.clone(),
            label: self.label.clone(),
        };
        let id = match blocking(move || desk.begin(&ask)).await {
            Ok(Asked::AlreadyYes) => return DeskAnswer::Yes,
            Ok(Asked::Waits(id)) => id,
            // What cannot be asked is not allowed.
            Err(error) => return DeskAnswer::CannotAsk(error.to_string()),
        };
        let mut held = Held {
            engine: self.engine.clone(),
            context: self.context.clone(),
            id: id.clone(),
            done: false,
        };
        let deadline = tokio::time::Instant::now() + self.engine.inner.config.tool_question_wait;
        loop {
            let decided = self.engine.inner.tool_answers.notified();
            tokio::pin!(decided);
            decided.as_mut().enable();
            let over = tokio::time::Instant::now() >= deadline;
            let (engine, context, asked) = (self.engine.clone(), self.context.clone(), id.clone());
            let answer = blocking(move || {
                let db = engine.inner.store.company(&context.company_id)?;
                let run = &context.run_id;
                let answer = if over {
                    db.let_tool_question_go(&asked, run)?
                } else {
                    db.tool_answer(&asked, run)?
                };
                if over && answer == ToolAnswer::Waiting {
                    engine.publish_task(&context, &db)?;
                }
                Ok(answer)
            })
            .await;
            match answer {
                Ok(ToolAnswer::Waiting) if !over => {}
                Ok(answer) => {
                    held.done = true;
                    return match answer {
                        ToolAnswer::Yes => DeskAnswer::Yes,
                        ToolAnswer::No => DeskAnswer::No,
                        ToolAnswer::Waiting => DeskAnswer::Later,
                    };
                }
                Err(error) => {
                    tracing::error!(approval = %id, %error, "could not read the answer to a tool's question");
                    return DeskAnswer::CannotAsk("The answer could not be read.".into());
                }
            }
            tokio::select! {
                () = &mut decided => {}
                () = tokio::time::sleep(LOOK_AGAIN) => {}
                () = tokio::time::sleep_until(deadline) => {}
            }
        }
    }
}

impl Engine {
    fn hold_tool_question(
        &self,
        run: &RunContext,
        mut ask: ApprovalAsk,
        external: &ExternalRequest,
    ) -> crate::Result<ApprovalId> {
        ask.kind = Some(zerohead_core::EXTERNAL_ACTION_KIND.to_owned());
        let request = crate::approvals::checked_request(ask)?;
        let db = self.inner.store.company(&run.company_id)?;
        let (approval, created) = db.hold_tool_question(&request, external)?;
        if created {
            self.announce_requested(&run.company_id, &db, &approval);
        }
        Ok(approval.id)
    }

    /// Answers what a run still held with no, and tells the apps. Wakes nobody.
    pub(crate) fn take_tool_questions_back(&self, run: &RunContext, only: Option<&ApprovalId>) {
        self.take_back(&run.company_id, &run.run_id, only);
    }

    pub(crate) fn take_back(
        &self,
        company_id: &zerohead_core::CompanyId,
        run: &RunId,
        only: Option<&ApprovalId>,
    ) {
        let taken = self
            .inner
            .store
            .company(company_id)
            .and_then(|db| Ok((db.take_tool_questions_back(run, only)?, db)));
        let ((approvals, tasks), db) = match taken {
            Ok(taken) => taken,
            Err(error) => {
                tracing::error!(%run, %error, "could not take a tool's question back");
                return;
            }
        };
        for approval in approvals {
            self.publish(company_id, Event::ApprovalDecided { approval });
        }
        for task in tasks {
            if let Ok(task) = db.get_task(&task) {
                self.publish(company_id, Event::TaskUpdated { task });
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ask(parts: &[(&str, &str)]) -> ToolAsk {
        ToolAsk {
            title: "Run a command: make".into(),
            exact: 1,
            parts: parts
                .iter()
                .map(|(label, text)| ((*label).to_owned(), (*text).to_owned()))
                .collect(),
        }
    }

    #[test]
    fn another_word_or_another_folder_is_another_action() {
        let one = digest(&ask(&[("Command", "make"), ("Folder", "/a")]));
        assert_eq!(one, digest(&ask(&[("Command", "make"), ("Folder", "/a")])));
        for other in [
            [("Command", "make "), ("Folder", "/a")],
            [("Command", "make"), ("Folder", "/b")],
            [("Command", "makeF"), ("older", "/a")],
        ] {
            assert_ne!(one, digest(&ask(&other)));
        }
    }
}
