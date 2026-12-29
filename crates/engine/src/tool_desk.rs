//! Where a tool's questions go (`plan/61` §16): the tool of an agent that is set to ask waits here
//! until the owner has answered in the Inbox. The run goes on meanwhile. After nine minutes, or
//! before its own time is up, it ends, and his answer starts another one, which may do exactly that
//! action once.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use async_trait::async_trait;
use tokio::task::JoinHandle;
use zerohead_core::{Approval, ApprovalId, Event, RunId};
use zerohead_runner::acp::{DeskAnswer, OwnerDesk, ToolAsk};
use zerohead_store::{CompanyDb, ExternalRequest, LeftOut, TOOL_ACTION, ToolAnswer};

use crate::approvals::ApprovalAsk;
use crate::{Engine, EngineError, RunContext};

/// How long a run waits for the owner. Less than a reply in a chat may take
/// (`zerohead_store::TALK_LIMIT_MS`).
pub(crate) const WAIT: Duration = Duration::from_secs(9 * 60);
/// A question lets go this long before the time limit of its run. A run that ends at its limit
/// could go on by itself (`plan/57`), and nobody would hear the answer.
const BEFORE_THE_END: Duration = Duration::from_secs(60);
/// A decision is heard at once. This is for one made while nobody listened.
const LOOK_AGAIN: Duration = Duration::from_secs(5);
/// How often the same question is asked again when it was gone and nobody had said no to it.
const AGAIN: u8 = 20;
/// The details an app shows before it has every word (`approvals.payload`).
const DETAILS: usize = 18_000;

pub(crate) struct ToolDesk {
    pub engine: Engine,
    pub context: RunContext,
    /// The tool, as the owner knows it.
    pub label: String,
    /// When it lets go at the latest.
    pub until: tokio::time::Instant,
    /// Questions that are being taken back. The next one waits for them, or it would be taken for
    /// the one that goes.
    pub going: Arc<Mutex<Vec<JoinHandle<()>>>>,
    /// Each yes that was taken for this run, by the digest of its question. One the tool never heard
    /// is given back.
    pub taken: Arc<Mutex<HashMap<String, ApprovalId>>>,
}

/// When the questions of a run that starts now let go.
pub(crate) fn lets_go_at(time_limit: Duration) -> tokio::time::Instant {
    tokio::time::Instant::now() + time_limit.saturating_sub(BEFORE_THE_END.min(time_limit / 2))
}

/// Every word under its name. Each line of a text is marked, so none can pass for a name.
pub(crate) fn in_words<'a>(parts: impl Iterator<Item = (&'a str, &'a str)>) -> String {
    let quoted = |text: &str| {
        let lines = text.lines().map(|line| format!("> {line}"));
        lines.collect::<Vec<_>>().join("\n")
    };
    parts
        .map(|(label, text)| format!("{label}:\n{}", quoted(text)))
        .collect::<Vec<_>>()
        .join("\n\n")
}

fn details(ask: &ToolAsk) -> String {
    let parts = ask.parts.iter();
    let mut text = in_words(parts.map(|(label, text)| (label.as_str(), text.as_str())));
    if let Some(missing) = &ask.missing {
        text = format!("{}\n\n{text}", missing.words);
    }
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
    going: Arc<Mutex<Vec<JoinHandle<()>>>>,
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
            Ok(runtime) => crate::lock(&self.going).push(runtime.spawn_blocking(back)),
            // The end of the run does it.
            Err(_) => tracing::debug!("a tool's question stays until its run is over"),
        }
    }
}

/// A question that is on its way to the owner. When nobody waits for it any more it is taken back
/// as soon as it is there.
struct Beginning {
    engine: Engine,
    context: RunContext,
    going: Arc<Mutex<Vec<JoinHandle<()>>>>,
    task: Option<JoinHandle<crate::Result<Asked>>>,
}

impl Drop for Beginning {
    fn drop(&mut self) {
        let Some(task) = self.task.take() else { return };
        let (engine, context) = (self.engine.clone(), self.context.clone());
        // Without a runtime the end of the run does it.
        if let Ok(runtime) = tokio::runtime::Handle::try_current() {
            crate::lock(&self.going).push(runtime.spawn(async move {
                if let Ok(Ok(Asked::Waits(id))) = task.await {
                    let back = move || engine.take_tool_questions_back(&context, Some(&id));
                    let _ = tokio::task::spawn_blocking(back).await;
                }
            }));
        }
    }
}

enum Asked {
    /// The owner said yes to exactly this before, after its run had ended.
    AlreadyYes(ApprovalId),
    Waits(ApprovalId),
}

impl ToolDesk {
    fn begin(&self, ask: &ToolAsk) -> crate::Result<Asked> {
        let begun = self.asked(ask)?;
        if let Some(before) = &ask.instead_of {
            let db = self.engine.inner.store.company(&self.context.company_id)?;
            db.tool_question_changed(&self.context.run_id, before)?;
        }
        Ok(begun)
    }

    fn asked(&self, ask: &ToolAsk) -> crate::Result<Asked> {
        let (engine, run) = (&self.engine, &self.context);
        let digest = ask.digest.clone();
        let kind = "action";
        if let Some((id, _)) =
            engine.usable_external_approval(run, TOOL_ACTION, kind, &digest, None)?
            && engine.claim_external_approval(run, &id)?
        {
            return Ok(Asked::AlreadyYes(id));
        }
        let left_out = ask.missing.as_ref().map(|missing| LeftOut {
            words: missing.words.clone(),
            only_no: missing.only_no,
        });
        let parts = ask
            .parts
            .iter()
            .map(|(label, text)| serde_json::json!({"label": label, "text": text}))
            .chain(left_out.map(|left_out| left_out.to_part()))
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

impl ToolDesk {
    /// Asks once. `None`: the question is gone, and nobody said no to it.
    async fn ask_once(&self, ask: &ToolAsk) -> Option<DeskAnswer> {
        let desk = Self {
            engine: self.engine.clone(),
            context: self.context.clone(),
            label: self.label.clone(),
            until: self.until,
            going: self.going.clone(),
            taken: self.taken.clone(),
        };
        let going = std::mem::take(&mut *crate::lock(&self.going));
        for one in going {
            let _ = one.await;
        }
        let about = ask.clone();
        let mut beginning = Beginning {
            engine: self.engine.clone(),
            context: self.context.clone(),
            going: self.going.clone(),
            task: Some(tokio::task::spawn_blocking(move || desk.begin(&about))),
        };
        let begun = match beginning.task.as_mut() {
            Some(task) => task.await,
            None => {
                return Some(DeskAnswer::CannotAsk("zerohead could not ask you.".into()));
            }
        };
        beginning.task = None;
        let id = match begun {
            Ok(Ok(Asked::AlreadyYes(id))) => {
                crate::lock(&self.taken).insert(ask.digest.clone(), id);
                return Some(DeskAnswer::Yes);
            }
            Ok(Ok(Asked::Waits(id))) => id,
            // What cannot be asked is not allowed.
            Ok(Err(error)) => return Some(DeskAnswer::CannotAsk(error.to_string())),
            Err(error) => return Some(DeskAnswer::CannotAsk(error.to_string())),
        };
        let mut held = Held {
            engine: self.engine.clone(),
            context: self.context.clone(),
            id: id.clone(),
            going: self.going.clone(),
            done: false,
        };
        let wait = self.engine.inner.config.tool_question_wait;
        let deadline = self.until.min(tokio::time::Instant::now() + wait);
        loop {
            let decided = self.engine.inner.tool_answers.notified();
            tokio::pin!(decided);
            decided.as_mut().enable();
            let over = tokio::time::Instant::now() >= deadline;
            let (engine, context, asked) = (self.engine.clone(), self.context.clone(), id.clone());
            let (taken, digest) = (self.taken.clone(), ask.digest.clone());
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
                if answer == ToolAnswer::Yes {
                    crate::lock(&taken).insert(digest, asked);
                }
                Ok(answer)
            })
            .await;
            match answer {
                Ok(ToolAnswer::Waiting) if !over => {}
                Ok(answer) => {
                    held.done = true;
                    return match answer {
                        ToolAnswer::Yes => Some(DeskAnswer::Yes),
                        ToolAnswer::No => Some(DeskAnswer::No),
                        ToolAnswer::Waiting => Some(DeskAnswer::Later),
                        ToolAnswer::Gone => None,
                    };
                }
                Err(error) => {
                    tracing::error!(approval = %id, %error, "could not read the answer to a tool's question");
                    return Some(DeskAnswer::CannotAsk(
                        "The answer could not be read.".into(),
                    ));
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

#[async_trait]
impl OwnerDesk for ToolDesk {
    async fn ask(&self, ask: ToolAsk) -> DeskAnswer {
        for _ in 0..AGAIN {
            if let Some(answer) = self.ask_once(&ask).await {
                return answer;
            }
        }
        DeskAnswer::CannotAsk("The question was gone again and again.".into())
    }

    async fn give_back(&self, ask: &ToolAsk) {
        let Some(id) = crate::lock(&self.taken).remove(&ask.digest) else {
            return;
        };
        let (engine, context, asked) = (self.engine.clone(), self.context.clone(), id.clone());
        let given = blocking(move || {
            let db = engine.inner.store.company(&context.company_id)?;
            Ok(db.give_tool_answer_back(&asked, &context.run_id)?)
        })
        .await;
        if let Err(error) = given {
            tracing::error!(approval = %id, %error, "could not give a yes back that the tool never heard");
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

/// What the agent may do now, for the run that is told of a late yes: all of it, since only exactly
/// that is allowed without another question.
pub(crate) fn whole_words(db: &CompanyDb, approval: &mut Approval) -> crate::Result<()> {
    let of_a_tool = approval
        .external
        .as_ref()
        .is_some_and(|call| call.connector_id.as_str() == TOOL_ACTION);
    if of_a_tool && let Some(call) = db.external_request(&approval.id)? {
        let parts = call.arguments.as_array().map(Vec::as_slice);
        let text = |part: &'_ serde_json::Value, key: &str| {
            part[key].as_str().unwrap_or_default().to_owned()
        };
        let parts: Vec<_> = parts
            .unwrap_or_default()
            .iter()
            .filter(|part| part["label"].is_string())
            .map(|part| (text(part, "label"), text(part, "text")))
            .collect();
        approval.details = in_words(parts.iter().map(|(a, b)| (a.as_str(), b.as_str())));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn no_word_of_the_tool_passes_for_a_name() {
        let parts = [("File", "a.md\n\nCommand:\nls"), ("New text", "b")];
        assert_eq!(
            in_words(parts.into_iter()),
            "File:\n> a.md\n> \n> Command:\n> ls\n\nNew text:\n> b"
        );
    }

    #[test]
    fn a_question_lets_go_before_its_run_is_out_of_time() {
        let left = |limit: u64| {
            let limit = Duration::from_secs(limit);
            let end = tokio::time::Instant::now() + limit;
            end.duration_since(lets_go_at(limit)).as_secs_f64().round()
        };
        assert_eq!(left(3600), 60.0);
        assert_eq!(left(600), 60.0);
        assert_eq!(left(60), 30.0);
    }
}
