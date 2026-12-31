//! What an agent's tool asks before it does something (`plan/61` §16). The question is an approval
//! of kind `external_action` for the connector ID [`TOOL_ACTION`], with every word of the action.
//!
//! While the run waits it holds the question: the task is not blocked, and a decision goes to the
//! run and wakes nobody. When the run has waited long enough it lets go. Then the approval is like
//! any other one: it blocks its task, and the decision wakes the agent once. When the run ends in
//! any other way, what it still held is taken back.

use rusqlite::{OptionalExtension, Transaction, TransactionBehavior, params};
use zerohead_core::{
    Actor, Approval, ApprovalId, ApprovalStatus, EXTERNAL_APPROVAL_TTL_MS, RunId, TaskId, now_ms,
};

use super::approvals::{approval_from_row, retire_in};
use super::{ApprovalRequest, CompanyDb, ExternalRequest};
use crate::db::get_id;
use crate::{Result, StoreError};

/// The connector ID of an action of the agent's own tool, which goes to no connector.
pub const TOOL_ACTION: &str = "__tool__";

/// Why a question ended whose place another one took. The answer to that one is what counts.
const CHANGED: &str = "The tool changed what it wants to do, so you were asked again.";

/// Why a question ended that the tool took back while the run went on.
const TAKEN_BACK: &str = "It was taken back before you answered.";

/// How a question stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ToolAnswer {
    Waiting,
    /// Yes, for this one action. It is used up now.
    Yes,
    No,
    /// It is over, and nobody said no: the same thing was asked twice at once, and his yes went to
    /// the other one, or it was taken back with that one. So it is asked again.
    Gone,
}

fn read(tx: &Transaction<'_>, id: &ApprovalId) -> Result<Option<Approval>> {
    Ok(tx
        .query_row(
            "SELECT * FROM approvals WHERE id = ?1",
            [id.as_str()],
            approval_from_row,
        )
        .optional()?)
}

/// Takes the answer for the run that holds the question. A yes is spent in this step, and both
/// count as told, so no later run hears of them again.
fn take(tx: &Transaction<'_>, id: &ApprovalId, run: &RunId, now: i64) -> Result<ToolAnswer> {
    let Some(approval) = read(tx, id)? else {
        return Ok(ToolAnswer::No);
    };
    let used = approval
        .external
        .as_ref()
        .is_some_and(|call| call.used_at.is_some());
    // Anything else that ends a question, such as a stop of the work, is a no.
    let by_nobody = approval.decided_by.as_deref() == Some(Actor::System.to_string().as_str())
        && [Some(TAKEN_BACK), Some(CHANGED)].contains(&approval.reason.as_deref());
    let answer = match approval.status {
        ApprovalStatus::Pending => return Ok(ToolAnswer::Waiting),
        ApprovalStatus::Rejected if by_nobody => return Ok(ToolAnswer::Gone),
        ApprovalStatus::Rejected => ToolAnswer::No,
        ApprovalStatus::Approved if used => return Ok(ToolAnswer::Gone),
        ApprovalStatus::Approved
            if approval.external.is_none()
                || approval
                    .decided_at
                    .is_none_or(|at| at + EXTERNAL_APPROVAL_TTL_MS < now)
                || super::guard::refusal(tx, id, Some(run))?.is_some() =>
        {
            ToolAnswer::No
        }
        ApprovalStatus::Approved => ToolAnswer::Yes,
    };
    let changed = tx.execute(
        "UPDATE approvals SET held_by = NULL, updated_at = ?3,
             used_at = CASE WHEN status = 'approved' THEN coalesce(used_at, ?3) ELSE used_at END,
             included_in_run_id = coalesce(included_in_run_id, ?2)
         WHERE id = ?1 AND held_by = ?2",
        params![id.as_str(), run.as_str(), now],
    )?;
    Ok(match answer {
        // Somebody else has it.
        ToolAnswer::Yes if changed != 1 => ToolAnswer::Gone,
        answer => answer,
    })
}

impl CompanyDb {
    /// Asks the owner, and holds the question for the run. The same action that waits already is
    /// asked once (`false`), also when an earlier run asked it.
    pub fn hold_tool_question(
        &self,
        request: &ApprovalRequest,
        external: &ExternalRequest,
    ) -> Result<(Approval, bool)> {
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let going: bool = tx.query_row(
            "SELECT EXISTS (SELECT 1 FROM runs WHERE id = ?1 AND status IN ('queued', 'running'))",
            [request.run_id.as_str()],
            |row| row.get(0),
        )?;
        if !going {
            return Err(StoreError::Conflict(
                "The run is over, so nobody would hear your answer.".into(),
            ));
        }
        let (approval, created) =
            Self::insert_approval_in(&tx, request, Some(external), None, None)?;
        if !created {
            tx.execute(
                "UPDATE approvals SET held_by = ?2 WHERE id = ?1 AND status = 'pending'",
                params![approval.id.as_str(), request.run_id.as_str()],
            )?;
        }
        tx.commit()?;
        Ok((approval, created))
    }

    /// The runs that are over and still hold a question. A crash can leave one.
    pub fn runs_that_left_questions(&self) -> Result<Vec<RunId>> {
        let conn = self.conn();
        let mut statement = conn.prepare(
            "SELECT DISTINCT held_by FROM approvals WHERE held_by IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM runs
                   WHERE id = held_by AND status IN ('queued', 'running'))",
        )?;
        let runs = statement.query_map([], |row| get_id(row, "held_by"))?;
        Ok(runs.collect::<rusqlite::Result<_>>()?)
    }

    pub fn tool_answer(&self, id: &ApprovalId, run: &RunId) -> Result<ToolAnswer> {
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let answer = take(&tx, id, run, now_ms())?;
        tx.commit()?;
        Ok(answer)
    }

    /// The run waits no longer. An answer that came in the meantime still counts. Otherwise the
    /// question stays with the owner, its task is blocked, and his decision wakes the agent.
    pub fn let_tool_question_go(&self, id: &ApprovalId, run: &RunId) -> Result<ToolAnswer> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let answer = take(&tx, id, run, now)?;
        if answer == ToolAnswer::Waiting {
            let blocked = match read(&tx, id)?.and_then(|approval| approval.task_id) {
                Some(task) => {
                    tx.execute(
                        "UPDATE tasks SET status = 'blocked',
                             status_version = status_version + 1, updated_at = ?2
                         WHERE id = ?1 AND kind != 'personal'
                           AND status NOT IN ('done', 'cancelled', 'blocked')",
                        params![task.as_str(), now],
                    )? == 1
                }
                None => false,
            };
            tx.execute(
                "UPDATE approvals SET held_by = NULL, updated_at = ?3,
                     blocked_task = max(blocked_task, ?4)
                 WHERE id = ?1 AND held_by = ?2",
                params![id.as_str(), run.as_str(), now, i64::from(blocked)],
            )?;
        }
        tx.commit()?;
        Ok(answer)
    }

    /// The tool never heard of this yes, which the run had taken already. It counts again for exactly
    /// that action in its task, as if it had come after the run. Wakes nobody.
    pub fn give_tool_answer_back(&self, id: &ApprovalId, run: &RunId) -> Result<()> {
        self.conn().execute(
            "UPDATE approvals SET used_at = NULL, updated_at = ?3,
                 included_in_run_id = nullif(included_in_run_id, ?2)
             WHERE id = ?1 AND status = 'approved' AND external_connector_id = ?4",
            params![id.as_str(), run.as_str(), now_ms(), TOOL_ACTION],
        )?;
        Ok(())
    }

    /// The tool changed what it wants to do, and the owner was asked about the new version. So the
    /// one before is no no of his. `digest` is the one the question before was asked with.
    pub fn tool_question_changed(&self, run: &RunId, digest: &str) -> Result<()> {
        let conn = self.conn();
        let stored = super::approvals::stored_digest(&conn, run, TOOL_ACTION, digest)?;
        conn.execute(
            "UPDATE approvals SET reason = ?1
             WHERE run_id = ?2 AND external_connector_id = ?3 AND external_digest = ?4
               AND status = 'rejected' AND decided_by = ?5",
            params![
                CHANGED,
                run.as_str(),
                TOOL_ACTION,
                stored,
                Actor::System.to_string()
            ],
        )?;
        Ok(())
    }

    /// The run is over, or (`only`) its tool took one question back: what it held is answered with
    /// no. A yes the tool never heard is void when the run is over. When only its question is gone,
    /// it still counts for exactly that action. Wakes nobody. Returns the questions the owner had
    /// not answered, and the tasks they had blocked.
    pub fn take_tool_questions_back(
        &self,
        run: &RunId,
        only: Option<&ApprovalId>,
    ) -> Result<(Vec<Approval>, Vec<TaskId>)> {
        let now = now_ms();
        let mut conn = self.conn();
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let pending = tx
            .prepare(
                "SELECT * FROM approvals WHERE held_by = ?1 AND status = 'pending'
                   AND (?2 IS NULL OR id = ?2)",
            )?
            .query_map(
                params![run.as_str(), only.map(ApprovalId::as_str)],
                approval_from_row,
            )?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let because = match only {
            Some(_) => TAKEN_BACK,
            None => "The run ended before you answered.",
        };
        let retired = retire_in(&tx, &pending, because, now)?;
        tx.execute(
            "UPDATE approvals SET held_by = NULL,
                 used_at = CASE WHEN status = 'approved' AND ?2 IS NULL
                     THEN coalesce(used_at, ?3) ELSE used_at END,
                 included_in_run_id = CASE WHEN status = 'approved' AND ?2 IS NOT NULL
                     THEN included_in_run_id ELSE coalesce(included_in_run_id, ?1) END
             WHERE held_by = ?1 AND (?2 IS NULL OR id = ?2)",
            params![run.as_str(), only.map(ApprovalId::as_str), now],
        )?;
        tx.commit()?;
        Ok(retired)
    }
}

/// Whether a run waits for this decision right now. One that is over waits for nothing.
pub(super) fn is_held(tx: &Transaction<'_>, id: &ApprovalId) -> Result<bool> {
    Ok(tx.query_row(
        "SELECT EXISTS (SELECT 1 FROM approvals a JOIN runs r ON r.id = a.held_by
             WHERE a.id = ?1 AND r.status IN ('queued', 'running'))",
        [id.as_str()],
        |row| row.get(0),
    )?)
}

/// Whether the owner said no to something the run's tool wanted to do, or was asked and has not
/// answered. Then what the task is about may not have happened, and only he knows what is next. A
/// question the tool changed is none of these: what counts is the one that took its place.
pub(super) fn was_refused(tx: &Transaction<'_>, run: &RunId) -> Result<bool> {
    Ok(tx.query_row(
        "SELECT EXISTS (SELECT 1 FROM approvals WHERE external_connector_id = ?2
             AND status = 'rejected' AND ?1 IN (run_id, included_in_run_id)
             AND NOT (decided_by = ?3 AND reason IS ?4))",
        params![
            run.as_str(),
            TOOL_ACTION,
            Actor::System.to_string(),
            CHANGED
        ],
        |row| row.get(0),
    )?)
}

/// What the tool left out of its question, as it is kept beside the words (`arguments`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LeftOut {
    pub words: String,
    /// There is no yes to it.
    pub only_no: bool,
}

impl LeftOut {
    pub fn to_part(&self) -> serde_json::Value {
        serde_json::json!({"left_out": self.words, "only_no": self.only_no})
    }

    pub fn in_arguments(arguments: &serde_json::Value) -> Option<Self> {
        arguments.as_array()?.iter().find_map(|part| {
            Some(Self {
                words: part["left_out"].as_str()?.to_owned(),
                only_no: part["only_no"] == true,
            })
        })
    }
}

/// Why this question cannot be answered with yes, whatever an app offers.
pub(super) fn only_no(tx: &Transaction<'_>, id: &ApprovalId) -> Result<Option<String>> {
    let external: Option<String> = tx
        .query_row(
            "SELECT external FROM approvals WHERE id = ?1 AND external_connector_id = ?2",
            [id.as_str(), TOOL_ACTION],
            |row| row.get(0),
        )
        .optional()?
        .flatten();
    let external: serde_json::Value = external
        .and_then(|text| serde_json::from_str(&text).ok())
        .unwrap_or_default();
    Ok(LeftOut::in_arguments(&external["arguments"])
        .filter(|left_out| left_out.only_no)
        .map(|left_out| left_out.words))
}

#[cfg(test)]
mod tests {
    use zerohead_core::{Actor, ApprovalDecision, EXTERNAL_ACTION_KIND, TaskStatus, WakeReason};

    use super::*;
    use crate::company::RunFinish;
    use crate::company::tasks::tests::new_task;
    use crate::company::tests::{company_db, new_agent};

    struct Work {
        db: CompanyDb,
        agent: zerohead_core::AgentId,
        task: TaskId,
        run: RunId,
        _dir: tempfile::TempDir,
    }

    fn work() -> Work {
        let (_dir, db) = company_db();
        let agent = db.create_agent(new_agent("Ada", None)).unwrap().id;
        let task = db.create_task(new_task("Tidy", Some(&agent))).unwrap().id;
        db.add_wakeup(&agent, Some(&task), WakeReason::Assignment)
            .unwrap();
        let wakeup = db.pending_wakeups().unwrap().remove(0);
        let run = db.claim_wakeup(&wakeup).unwrap().unwrap().id;
        for waiting in db.pending_wakeups().unwrap() {
            db.drop_wakeup(&waiting.id).unwrap();
        }
        Work {
            db,
            agent,
            task,
            run,
            _dir,
        }
    }

    impl Work {
        fn ask(&self, words: &str) -> (Approval, bool) {
            self.ask_with(words, None)
        }

        fn ask_with(&self, words: &str, left_out: Option<&LeftOut>) -> (Approval, bool) {
            let mut arguments = vec![serde_json::json!({"label": "Command", "text": words})];
            arguments.extend(left_out.map(LeftOut::to_part));
            let external = ExternalRequest {
                source_note_path: None,
                agent_id: self.agent.to_string(),
                connector_id: TOOL_ACTION.into(),
                connector_name: "Gemini CLI".into(),
                tool: "execute".into(),
                exposed_name: "execute".into(),
                arguments: arguments.into(),
                arguments_digest: format!("d-{words}"),
                arguments_summary: words.into(),
            };
            self.db
                .hold_tool_question(
                    &ApprovalRequest {
                        kind: EXTERNAL_ACTION_KIND.into(),
                        title: format!("Run a command: {words}"),
                        details: words.into(),
                        agent_id: self.agent.clone(),
                        run_id: self.run.clone(),
                        task_id: Some(self.task.clone()),
                        actor: Actor::Agent(self.agent.clone()).to_string(),
                    },
                    &external,
                )
                .unwrap()
        }

        fn decide(&self, id: &ApprovalId, decision: ApprovalDecision) {
            self.db
                .decide_approval(id, decision, None, &Actor::User.to_string(), None)
                .unwrap();
        }

        fn status(&self) -> TaskStatus {
            self.db.get_task(&self.task).unwrap().status
        }

        fn wakeups(&self) -> usize {
            self.db.pending_wakeups().unwrap().len()
        }
    }

    #[test]
    fn an_answer_goes_to_the_run_that_waits_once_and_wakes_nobody() {
        let work = work();
        let before = work.status();
        let (asked, created) = work.ask("make");
        assert!(created && !asked.blocked_task);
        assert_eq!(work.status(), before, "the task goes on");
        assert_eq!(
            work.db.tool_answer(&asked.id, &work.run).unwrap(),
            ToolAnswer::Waiting
        );
        // Asked twice in one run it is one question.
        assert!(!work.ask("make").1);
        work.decide(&asked.id, ApprovalDecision::Approved);
        assert_eq!(work.wakeups(), 0);
        assert_eq!(
            work.db.tool_answer(&asked.id, &work.run).unwrap(),
            ToolAnswer::Yes
        );
        assert_eq!(
            work.db.tool_answer(&asked.id, &work.run).unwrap(),
            ToolAnswer::Gone
        );
        assert!(
            work.db
                .approval_notes(&work.agent, Some(&work.task))
                .unwrap()
                .is_empty()
        );
        // The same action again needs another yes.
        let (again, created) = work.ask("make");
        assert!(created);
        work.decide(&again.id, ApprovalDecision::Rejected);
        assert_eq!(
            work.db.tool_answer(&again.id, &work.run).unwrap(),
            ToolAnswer::No
        );
        assert_eq!(work.wakeups(), 0);
    }

    #[test]
    fn an_answer_after_the_run_let_go_wakes_the_agent_once() {
        let work = work();
        let (asked, _) = work.ask("make");
        assert_eq!(
            work.db.let_tool_question_go(&asked.id, &work.run).unwrap(),
            ToolAnswer::Waiting
        );
        assert_eq!(work.status(), TaskStatus::Blocked);
        // The end of the run leaves it where it is.
        assert!(
            work.db
                .take_tool_questions_back(&work.run, None)
                .unwrap()
                .0
                .is_empty()
        );
        work.decide(&asked.id, ApprovalDecision::Approved);
        assert_eq!(work.status(), TaskStatus::Todo);
        assert_eq!(work.wakeups(), 1);
        let usable = || {
            work.db
                .usable_external_approval(
                    &work.agent,
                    &work.run,
                    TOOL_ACTION,
                    "execute",
                    "d-make",
                    None,
                )
                .unwrap()
        };
        assert!(usable().is_some());
        let claim = || {
            work.db
                .claim_external_approval(&asked.id, &work.agent, &work.run)
                .unwrap()
        };
        assert!(claim());
        assert!(!claim(), "for exactly one action");
        assert!(usable().is_none());
    }

    #[test]
    fn an_answer_in_the_last_moment_still_counts() {
        let work = work();
        let (asked, _) = work.ask("make");
        work.decide(&asked.id, ApprovalDecision::Approved);
        assert_eq!(
            work.db.let_tool_question_go(&asked.id, &work.run).unwrap(),
            ToolAnswer::Yes
        );
        assert_ne!(work.status(), TaskStatus::Blocked);
    }

    #[test]
    fn a_run_that_ends_takes_its_questions_back_and_a_yes_nobody_heard_is_void() {
        let work = work();
        let (open, _) = work.ask("make");
        let (answered, _) = work.ask("test");
        work.decide(&answered.id, ApprovalDecision::Approved);
        let (retired, _) = work.db.take_tool_questions_back(&work.run, None).unwrap();
        assert_eq!(retired.len(), 1);
        assert_eq!(retired[0].id, open.id);
        assert_eq!(retired[0].status, ApprovalStatus::Rejected);
        assert_eq!(work.wakeups(), 0);
        assert!(
            !work
                .db
                .claim_external_approval(&answered.id, &work.agent, &work.run)
                .unwrap()
        );
        assert!(
            work.db
                .approval_notes(&work.agent, Some(&work.task))
                .unwrap()
                .is_empty()
        );
        work.db
            .finish_run(
                &work.run,
                RunFinish {
                    status: zerohead_core::RunStatus::Cancelled,
                    exit_code: None,
                    error: None,
                    result_text: None,
                },
            )
            .unwrap();
    }

    /// His yes came in the same moment in which the run let go of another question, or in which the
    /// tool took this one back. The next run hears of it, and it is good for one action.
    #[test]
    fn a_yes_the_tool_never_heard_counts_again() {
        let work = work();
        let (taken, _) = work.ask("make");
        work.decide(&taken.id, ApprovalDecision::Approved);
        assert_eq!(
            work.db.tool_answer(&taken.id, &work.run).unwrap(),
            ToolAnswer::Yes
        );
        work.db.give_tool_answer_back(&taken.id, &work.run).unwrap();
        let (held, _) = work.ask("test");
        work.decide(&held.id, ApprovalDecision::Approved);
        let (gone, _) = work
            .db
            .take_tool_questions_back(&work.run, Some(&held.id))
            .unwrap();
        assert!(gone.is_empty());
        // The end of the run takes neither.
        work.db.take_tool_questions_back(&work.run, None).unwrap();
        let notes = work
            .db
            .approval_notes(&work.agent, Some(&work.task))
            .unwrap();
        assert_eq!(notes.len(), 2);
        for asked in [taken, held] {
            let claim = || {
                work.db
                    .claim_external_approval(&asked.id, &work.agent, &work.run)
                    .unwrap()
            };
            assert!(claim());
            assert!(!claim(), "for exactly one action");
        }
        assert_eq!(work.wakeups(), 0);
    }

    #[test]
    fn a_question_that_was_replaced_is_no_no_and_one_that_was_taken_back_is() {
        let refused = |changed: bool| {
            let work = work();
            let (asked, _) = work.ask("make");
            work.db
                .take_tool_questions_back(&work.run, Some(&asked.id))
                .unwrap();
            assert_eq!(
                work.db.tool_answer(&asked.id, &work.run).unwrap(),
                ToolAnswer::Gone
            );
            if changed {
                work.db.tool_question_changed(&work.run, "d-make").unwrap();
            }
            let mut conn = work.db.conn();
            let tx = conn.transaction().unwrap();
            was_refused(&tx, &work.run).unwrap()
        };
        assert!(!refused(true));
        assert!(refused(false));
    }

    /// Nobody is asked again about work that was stopped.
    #[test]
    fn a_question_that_ended_with_its_work_is_a_no() {
        let work = work();
        let (asked, _) = work.ask("make");
        {
            let mut conn = work.db.conn();
            let tx = conn.transaction().unwrap();
            let pending = [asked.clone()];
            retire_in(&tx, &pending, "This request was stopped.", now_ms()).unwrap();
            tx.commit().unwrap();
        }
        assert_eq!(
            work.db.tool_answer(&asked.id, &work.run).unwrap(),
            ToolAnswer::No
        );
    }

    #[test]
    fn what_cannot_be_read_whole_can_only_be_rejected() {
        let work = work();
        let left_out = LeftOut {
            words: "Gemini CLI did not say all of it.".into(),
            only_no: true,
        };
        let (asked, _) = work.ask_with("send", Some(&left_out));
        let refused = work
            .db
            .decide_approval(&asked.id, ApprovalDecision::Approved, None, "user", None)
            .err()
            .unwrap();
        assert!(refused.to_string().contains(&left_out.words), "{refused}");
        assert_eq!(
            work.db.get_approval(&asked.id).unwrap().status,
            ApprovalStatus::Pending
        );
        work.decide(&asked.id, ApprovalDecision::Rejected);
        assert_eq!(
            work.db.tool_answer(&asked.id, &work.run).unwrap(),
            ToolAnswer::No
        );
    }

    /// A crash between the end of a run and the end of its questions.
    #[test]
    fn a_run_that_is_over_holds_nothing_and_what_it_left_is_found() {
        let work = work();
        let (asked, _) = work.ask("make");
        assert!(work.db.runs_that_left_questions().unwrap().is_empty());
        let finish = RunFinish {
            status: zerohead_core::RunStatus::Failed,
            exit_code: None,
            error: None,
            result_text: None,
        };
        work.db.finish_run(&work.run, finish).unwrap();
        assert_eq!(
            work.db.runs_that_left_questions().unwrap(),
            std::slice::from_ref(&work.run)
        );
        work.db.take_tool_questions_back(&work.run, None).unwrap();
        assert!(work.db.runs_that_left_questions().unwrap().is_empty());
        let asked = work.db.get_approval(&asked.id).unwrap();
        assert_eq!(asked.status, ApprovalStatus::Rejected);
        assert_eq!(work.wakeups(), 0);
    }

    #[test]
    fn five_may_wait_and_no_more() {
        let work = work();
        for n in 0..5 {
            work.ask(&format!("step {n}"));
        }
        let asked = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| work.ask("one more")));
        assert!(asked.is_err());
    }
}
