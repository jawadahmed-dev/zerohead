//! Work that reaches its time limit (`plan/57`). It goes on by itself once, and then the owner is
//! asked.
//!
//! The follow-up is an ordinary input of the same agent and task, written in the transaction that
//! ends the run. So a restart neither loses nor doubles it, it has the same start, and budgets,
//! holds, pauses and limits are checked when it is admitted like any other.
//!
//! "Once" is read from what woke the runs of the task, never from a counter: since the owner's last
//! word and the last run that ended well, no run was started by a time limit.

use rusqlite::{Connection, OptionalExtension, Transaction, params};
use zerohead_core::{
    Actor, InboxItem, InboxItemKind, Purpose, Run, RunId, RunStatus, TaskId, WakeReason,
};

use super::CompanyDb;
use super::inbox::{SystemInboxDraft, close_by_cause, upsert_system_item};
use super::roots::{self, Start};
use super::wakeups::{Eligibility, Input};
use crate::db::get_enum;
use crate::{Result, StoreError};

/// The input that lets work go on by itself. Its ID is the run that ran out of time.
pub(super) const BY_ITSELF: &str = "time_limit";
/// The owner's press on **Continue**.
const PRESSED: &str = "go_on";

/// Whether the input `c` (with its start `r`) is the owner's own word or press, as SQL. What another
/// task or another bot leads to is not, also when he started that.
pub(super) const OWNERS_WORD: &str = "((c.parent_run_id IS NULL
        AND c.source_kind NOT IN ('unblocked', 'children_done', 'entry')
        AND coalesce(r.kind, '') IN ('owner_message', 'owner_task', 'owner_instruction'))
    OR c.source_kind IN ('approval', 'retry', 'go_on')
    OR (c.source_kind = 'comment' AND EXISTS (SELECT 1 FROM task_comments m
        WHERE m.id = c.source_id AND m.author = 'user')))";

/// Whether the time limit ended the run in the row `runs` and its work goes on by itself, as SQL.
pub(super) const CONTINUES: &str =
    "(runs.status = 'timed_out' AND EXISTS (SELECT 1 FROM wake_causes
    WHERE source_kind = 'time_limit' AND source_id = runs.id AND state != 'cancelled'))";

fn cause_key(task: &TaskId) -> String {
    format!("time_limit:{task}")
}

/// What follows when the time limit ended a run. `true`: the owner need not be told of a failed
/// run, because its work goes on, or because he is asked here. Anything else, such as talk in a
/// chat or a task that was closed or waits for him, is told like every failed run.
pub(super) fn after_run(
    tx: &Transaction<'_>,
    run: &Run,
    by_itself: bool,
    now: i64,
) -> Result<bool> {
    let Some(task) = work_of(run) else {
        return Ok(false);
    };
    if !can_go_on(tx, run, task)? {
        return Ok(false);
    }
    // One start is enough.
    if starts_anyway(tx, task)? {
        return Ok(true);
    }
    let used = went_on_before(tx, run, task)?;
    if by_itself && !used {
        let mut started = false;
        // When a check cannot be made nothing starts, and the end of the run is still recorded.
        let _ = super::handoffs::apart(tx, || {
            started = go_on(tx, run, task, now)?;
            Ok(())
        })?;
        if started {
            return Ok(true);
        }
    }
    ask(tx, run, task, used, now)?;
    Ok(true)
}

fn work_of(run: &Run) -> Option<&TaskId> {
    let work = run.status == RunStatus::TimedOut && run.purpose == Some(Purpose::Work);
    run.task_id.as_ref().filter(|_| work)
}

/// Whether the task is still open, still this agent's, and waits for nobody.
fn can_go_on(tx: &Transaction<'_>, run: &Run, task: &TaskId) -> Result<bool> {
    let open: bool = tx.query_row(
        "SELECT EXISTS (SELECT 1 FROM tasks t JOIN agents a ON a.id = t.assignee_agent_id
             WHERE t.id = ?1 AND a.id = ?2 AND a.archived_at IS NULL AND a.deleted_at IS NULL
               AND t.kind NOT IN ('chat', 'personal')
               AND t.status IN ('backlog', 'todo', 'in_progress')
               AND NOT EXISTS (SELECT 1 FROM approvals
                   WHERE task_id = t.id AND status = 'pending')
               AND NOT EXISTS (SELECT 1 FROM inbox_items WHERE task_id = t.id AND done_at IS NULL
                   AND kind IN ('question', 'action_needed', 'decision'))
               AND NOT EXISTS (SELECT 1 FROM task_blockers b
                   JOIN tasks o ON o.id = b.blocked_by_task_id
                   WHERE b.task_id = t.id AND o.status NOT IN ('done', 'cancelled')))",
        [task.as_str(), run.agent_id.as_str()],
        |row| row.get(0),
    )?;
    Ok(open && !super::inbox::task_waiting_on_manager_report(tx, task)?)
}

/// Whether something else starts the next run of this task: an input that waits, a run that is
/// going, or the answer of a bot it asked.
fn starts_anyway(conn: &Connection, task: &TaskId) -> Result<bool> {
    Ok(conn.query_row(
        &format!(
            "SELECT EXISTS (SELECT 1 FROM wakeups WHERE task_id = t.id AND status = 'pending')
                 OR EXISTS (SELECT 1 FROM runs WHERE task_id = t.id
                     AND status IN ('queued', 'running'))
                 OR {}
             FROM tasks t WHERE t.id = ?1",
            super::asks::has_untold("t")
        ),
        [task.as_str()],
        |row| row.get(0),
    )?)
}

/// Whether this piece of work already went on by itself. Looks back from the run, until the owner's
/// word or a run that ended well.
fn went_on_before(conn: &Connection, run: &Run, task: &TaskId) -> Result<bool> {
    let newest = |which: &str| {
        format!(
            "(SELECT max(c.id) FROM run_causes rc JOIN wake_causes c ON c.id = rc.cause_id
              LEFT JOIN roots r ON r.id = c.root_id WHERE rc.run_id = past.id AND {which})"
        )
    };
    let mut statement = conn.prepare_cached(&format!(
        "SELECT past.id, past.status, {} AS word, {} AS by_itself FROM runs past
         WHERE past.task_id = ?1 AND past.id <= ?2 AND past.purpose IS NOT 'summary'
         ORDER BY past.id DESC",
        newest(OWNERS_WORD),
        newest("c.source_kind = 'time_limit'"),
    ))?;
    let mut rows = statement.query([task.as_str(), run.id.as_str()])?;
    while let Some(row) = rows.next()? {
        let status: RunStatus = get_enum(row, "status")?;
        if row.get_ref("id")?.as_str().ok() != Some(run.id.as_str())
            && status == RunStatus::Succeeded
        {
            return Ok(false);
        }
        // A retry has the inputs of the run before it too, so the newer of the two counts.
        let word: Option<i64> = row.get("word")?;
        let by_itself: Option<i64> = row.get("by_itself")?;
        if word.is_some() || by_itself.is_some() {
            return Ok(by_itself > word);
        }
    }
    Ok(false)
}

/// Queues the one run that goes on by itself.
fn go_on(tx: &Transaction<'_>, run: &Run, task: &TaskId, now: i64) -> Result<bool> {
    let start = Start::Run(&run.id);
    // A script or a web service cannot be told to go on from where it was.
    if super::guard::always_asks(&super::teams::read_agent(tx, &run.agent_id)?)
        || super::bot_chats::was_left_behind(tx, &run.id)?
        || !roots::can_go_on(tx, start)?
    {
        return Ok(false);
    }
    let reason: Option<WakeReason> = tx
        .query_row(
            "SELECT reason FROM wakeups WHERE run_id = ?1",
            [run.id.as_str()],
            |row| get_enum(row, "reason"),
        )
        .optional()?;
    let Some(reason) = reason else {
        return Ok(false);
    };
    wake(
        tx,
        run,
        task,
        reason,
        Input::new(start, BY_ITSELF, run.id.as_str()),
        now,
    )
}

/// `true` when the input waits now.
fn wake(
    tx: &Transaction<'_>,
    run: &Run,
    task: &TaskId,
    reason: WakeReason,
    input: Input<'_>,
    now: i64,
) -> Result<bool> {
    super::wakeups::insert(
        tx,
        &run.agent_id,
        Some(task),
        reason,
        now,
        Eligibility::Live,
        input,
    )?;
    Ok(tx.query_row(
        "SELECT EXISTS (SELECT 1 FROM wake_causes WHERE source_kind = ?1 AND source_id = ?2
             AND state = 'pending')",
        [input.kind, input.id],
        |row| row.get(0),
    )?)
}

fn ask(tx: &Transaction<'_>, run: &Run, task: &TaskId, again: bool, now: i64) -> Result<()> {
    let limit: Option<i64> = tx.query_row(
        "SELECT time_limit_ms FROM runs WHERE id = ?1",
        [run.id.as_str()],
        |row| row.get(0),
    )?;
    let limit = limit.map_or_else(
        || "its time limit".to_owned(),
        |ms| format!("the time limit of {}", span(ms)),
    );
    let what = if again {
        format!("It went on by itself once and reached {limit} again.")
    } else {
        format!("It reached {limit} before it was done.")
    };
    upsert_system_item(
        tx,
        SystemInboxDraft {
            cause_key: cause_key(task),
            kind: InboxItemKind::TimeLimit,
            title: super::tasks::get_task(tx, task)?.title,
            body: format!("{what} What it did so far is kept. Continue lets it go on from there."),
            agent_id: Some(run.agent_id.clone()),
            task_id: Some(task.clone()),
            run_id: Some(run.id.clone()),
            routine_id: None,
            approval_id: None,
            connector_id: None,
        },
        now,
    )?;
    Ok(())
}

fn span(ms: i64) -> String {
    let (many, unit) = match ms / 1000 {
        seconds if seconds < 60 => (seconds, "second"),
        seconds => (seconds / 60, "minute"),
    };
    format!("{many} {unit}{}", if many == 1 { "" } else { "s" })
}

/// The task has a new run, was closed, or is somebody else's now.
pub(super) fn close(tx: &Transaction<'_>, task: &TaskId, now: i64) -> Result<Option<InboxItem>> {
    close_by_cause(tx, &cause_key(task), now)
}

/// Its agent is archived or deleted.
pub(super) fn close_of_agent(
    tx: &Transaction<'_>,
    agent: &zerohead_core::AgentId,
    now: i64,
) -> Result<Vec<InboxItem>> {
    let tasks: Vec<TaskId> = tx
        .prepare(
            "SELECT task_id FROM inbox_items WHERE kind = 'time_limit' AND agent_id = ?1
                 AND done_at IS NULL",
        )?
        .query_map([agent.as_str()], |row| crate::db::get_id(row, "task_id"))?
        .collect::<rusqlite::Result<_>>()?;
    let mut closed = Vec::new();
    for task in tasks {
        closed.extend(close(tx, &task, now)?);
    }
    Ok(closed)
}

impl CompanyDb {
    /// The owner lets work that ran out of time go on. It is his press, so it has a start of its own
    /// and may again go on by itself once. `false`: this press was there already.
    pub fn continue_run(&self, run: &RunId, key: &str) -> Result<bool> {
        if key.trim().is_empty() || key.len() > 128 {
            return Err(StoreError::Invalid("Missing request ID.".into()));
        }
        self.chat_tx(|tx, now| {
            let pressed: bool = tx.query_row(
                "SELECT EXISTS (SELECT 1 FROM wake_causes WHERE parent_run_id = ?1
                     AND source_kind IN ('go_on', 'retry')
                     AND substr(source_id, -length(?2)) = ?2)",
                [run.as_str(), &format!(":{key}")],
                |row| row.get(0),
            )?;
            if pressed {
                return Ok(false);
            }
            let run = super::runs::get_run(tx, run)?;
            let refused = || {
                StoreError::Conflict(
                    "This work cannot go on from here now. Look at it again.".into(),
                )
            };
            let task = work_of(&run).ok_or_else(refused)?;
            let newest: bool = tx.query_row(
                "SELECT NOT EXISTS (SELECT 1 FROM runs WHERE task_id = ?1 AND id > ?2
                     AND purpose IS NOT 'summary')",
                [task.as_str(), run.id.as_str()],
                |row| row.get(0),
            )?;
            if !newest || !can_go_on(tx, &run, task)? || starts_anyway(tx, task)? {
                return Err(refused());
            }
            // Work a chat handed off is over by now. Its result has to come back once more.
            if !super::handoffs::retry_ended(tx, task, key, now)? {
                let id = format!("{}:{key}", run.id);
                let input = Input::new(Start::Again(&run.id, key), PRESSED, &id);
                if !wake(tx, &run, task, WakeReason::Manual, input, now)? {
                    return Err(refused());
                }
            }
            close(tx, task, now)?;
            super::tasks::insert_activity(
                tx,
                &Actor::User,
                "run.continued",
                "run",
                run.id.as_str(),
                serde_json::json!({"agent_id": run.agent_id, "task_id": task}),
                now,
            )?;
            Ok(true)
        })
    }

    /// The question about a task that ran out of time, open or closed.
    pub fn time_limit_item(&self, task: &TaskId) -> Result<Option<InboxItem>> {
        Ok(self
            .conn()
            .query_row(
                "SELECT * FROM inbox_items WHERE cause_key = ?1",
                params![cause_key(task)],
                super::inbox::inbox_item_from_row,
            )
            .optional()?)
    }

    /// Whether the Inbox tells the owner of this run as a failed one.
    pub fn is_told_as_failed(&self, run: &RunId) -> Result<bool> {
        Ok(self.conn().query_row(
            "SELECT EXISTS (SELECT 1 FROM inbox_items WHERE cause_key = 'failed_run:' || ?1)",
            [run.as_str()],
            |row| row.get(0),
        )?)
    }

    /// The time limit ended the newest run of this task before `than`.
    pub fn ran_out_of_time_before(&self, task: &TaskId, than: &RunId) -> Result<bool> {
        Ok(self
            .conn()
            .query_row(
                "SELECT status = 'timed_out' FROM runs WHERE task_id = ?1 AND id < ?2
                     AND purpose IS NOT 'summary' ORDER BY id DESC LIMIT 1",
                [task.as_str(), than.as_str()],
                |row| row.get(0),
            )
            .optional()?
            .unwrap_or(false))
    }
}

#[cfg(test)]
mod tests;
