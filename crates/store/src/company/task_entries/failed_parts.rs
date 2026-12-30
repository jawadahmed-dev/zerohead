//! A failed part still belongs to the agent that handed it on. Wait for the other parts before
//! giving that agent one turn. The end of the last fallback, not the first failure, gets a row.

use super::*;
use crate::company::{guard, inbox, run_lanes, tasks, wakeups::Input};
use zerohead_core::{InboxItemKind, RunStatus, WakeReason};

fn ask(tx: &Transaction<'_>, parent: &TaskId, now: i64) -> Result<()> {
    let (task, facts, agent) = match top_of(tx, parent)? {
        Some(top) => top,
        None => {
            let facts = facts(tx, parent)?;
            let Some(agent) = facts.agent.clone() else {
                return Ok(());
            };
            (parent.clone(), facts, agent)
        }
    };
    if facts.status.is_closed() || facts.asks {
        return Ok(());
    }
    inbox::upsert_system_item(
        tx,
        inbox::SystemInboxDraft {
            cause_key: format!("failed_parts:{task}"),
            kind: InboxItemKind::ActionNeeded,
            title: format!("Task #{} needs your help", facts.number),
            body: "A part failed. How should the agent go on?".into(),
            agent_id: Some(agent),
            task_id: Some(task),
            run_id: None,
            routine_id: None,
            approval_id: None,
            connector_id: None,
        },
        now,
    )?;
    Ok(())
}

/// Called instead of an individual failed-run Inbox item. A manager that failed while dealing
/// with these parts cannot start another round of failure handling.
pub(in crate::company) fn give_back(tx: &Transaction<'_>, run: &Run, now: i64) -> Result<bool> {
    let Some(id) = &run.task_id else {
        return Ok(false);
    };
    if run.purpose != Some(zerohead_core::Purpose::Work) || !run_lanes::chats_on(tx)? {
        return Ok(false);
    }
    let answered=tx.execute(
        "UPDATE part_failures SET state='owner' WHERE state='sent' AND parent_id=?1 AND delivery IN (
             SELECT c.source_id FROM run_causes rc JOIN wake_causes c ON c.id=rc.cause_id
             WHERE rc.run_id=?2 AND c.source_kind='failed_parts')",
        [id.as_str(),run.id.as_str()])?;
    if answered > 0 {
        ask(tx, id, now)?;
        return Ok(true);
    }
    let parent: Option<TaskId> = tx
        .query_row(
            "SELECT p.id FROM tasks t JOIN tasks p ON p.id=t.parent_task_id
         JOIN agents a ON a.id=p.assignee_agent_id
         WHERE t.id=?1 AND t.assignee_agent_id=?2 AND t.created_by='agent:'||a.id AND a.id!=?2
           AND a.archived_at IS NULL AND a.deleted_at IS NULL
           AND t.origin_chat_id IS p.origin_chat_id AND p.kind IN ('work','routine_run')
           AND t.status NOT IN ('done','cancelled','in_review','blocked')
           AND p.status NOT IN ('done','cancelled','blocked')
           AND NOT EXISTS(SELECT 1 FROM handoffs h WHERE h.task_id IN (p.id,t.id))",
            [id.as_str(), run.agent_id.as_str()],
            |r| get_id(r, "id"),
        )
        .optional()?;
    let Some(parent) = parent else {
        return Ok(false);
    };
    let part = facts(tx, id)?;
    let above = facts(tx, &parent)?;
    let Some(agent) = bot_of(tx, &above)? else {
        return Ok(false);
    };
    if part.waits || part.asks || above.asks || !guard::same_request(tx, &run.id, &parent)? {
        return Ok(false);
    }
    let chat = home(tx, &above, &agent, now)?;
    if !failure::failed(tx, &run.id, &chat)? {
        return Ok(false);
    }
    tx.execute(
        "INSERT OR IGNORE INTO part_failures(run_id,task_id,parent_id,state,low_trust)
        SELECT ?1,?2,?3,'waiting',trust='low' FROM agents WHERE id=?4",
        [
            run.id.as_str(),
            id.as_str(),
            parent.as_str(),
            run.agent_id.as_str(),
        ],
    )?;
    Ok(true)
}

pub(super) fn waiting(conn: &Connection) -> Result<bool> {
    Ok(conn
        .prepare_cached("SELECT 1 FROM part_failures WHERE state='waiting' LIMIT 1")?
        .exists([])?)
}

pub(super) fn with_agent(conn: &Connection, last: &LastRun) -> Result<bool> {
    let Some((run, RunStatus::Failed)) = last else {
        return Ok(false);
    };
    held(conn, run)
}

fn held(conn: &Connection, run: &RunId) -> Result<bool> {
    Ok(conn
        .prepare_cached(
            "SELECT 1 FROM part_failures WHERE run_id=? AND state IN ('waiting','sent')",
        )?
        .exists([run.as_str()])?)
}

pub(super) fn send(tx: &Transaction<'_>, now: i64) -> Result<()> {
    // Ignore superseded work, including a part the owner already restarted or took back.
    tx.execute("UPDATE part_failures AS f SET state='closed' WHERE state='waiting' AND NOT EXISTS (
        SELECT 1 FROM tasks t JOIN tasks p ON p.id=t.parent_task_id JOIN runs r ON r.id=f.run_id
        WHERE t.id=f.task_id AND p.id=f.parent_id AND p.status NOT IN ('done','cancelled')
          AND t.status NOT IN ('done','cancelled') AND t.created_by='agent:'||p.assignee_agent_id
          AND t.assignee_agent_id=r.agent_id AND t.origin_chat_id IS p.origin_chat_id
          AND (r.origin_chat_id IS NULL OR EXISTS (SELECT 1 FROM bot_chats b WHERE b.task_id=r.origin_chat_id
              AND b.epoch=r.origin_chat_epoch AND b.generation=r.origin_chat_generation
              AND b.archived_at IS NULL AND b.deleted_at IS NULL))
          AND NOT EXISTS(SELECT 1 FROM runs WHERE task_id=t.id AND id>r.id))",[])?;
    let mut ready=tx.prepare_cached(
        "SELECT DISTINCT f.parent_id FROM part_failures f WHERE f.state='waiting'
         AND NOT EXISTS (WITH RECURSIVE family(id) AS (SELECT f.parent_id UNION
             SELECT t.id FROM tasks t JOIN family s ON t.parent_task_id=s.id
             WHERE t.status NOT IN ('done','cancelled'))
             SELECT 1 FROM family s WHERE EXISTS(SELECT 1 FROM runs WHERE task_id=s.id AND status IN ('queued','running'))
                 OR EXISTS(SELECT 1 FROM wakeups WHERE task_id=s.id AND status='pending'))")?;
    let parents = ready
        .query_map([], |row| get_id::<TaskId>(row, "parent_id"))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    for parent in parents {
        let above = facts(tx, &parent)?;
        let Some(agent) = bot_of(tx, &above)? else {
            continue;
        };
        if above.asks || above.status == TaskStatus::Blocked {
            continue;
        }
        let chat = home(tx, &above, &agent, now)?;
        let owner_chat = match top_of(tx, &parent)? {
            Some((_, top, bot)) => home(tx, &top, &bot, now)?.task_id,
            None => chat.task_id.clone(),
        };
        let mut query=tx.prepare_cached("SELECT task_id,run_id FROM part_failures WHERE parent_id=? AND state='waiting' ORDER BY run_id")?;
        let parts = query
            .query_map([parent.as_str()], |row| {
                Ok((
                    get_id::<TaskId>(row, "task_id")?,
                    get_id::<RunId>(row, "run_id")?,
                ))
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let mut delivery = None;
        let mut needs_owner = false;
        for (task, run) in &parts {
            if failure::three(tx, task, &owner_chat)? {
                needs_owner = true;
                break;
            }
            let root = roots::chat_part(tx, run, &agent, &owner_chat, now)?;
            let left: i64 = tx.query_row(
                "SELECT iif(held,0,allowed-used) FROM roots WHERE id=?",
                [&root],
                |r| r.get(0),
            )?;
            if left <= 1 {
                needs_owner = true;
                break;
            }
            if delivery
                .as_ref()
                .is_none_or(|(before, _, _)| left < *before)
            {
                delivery = Some((left, root, run));
            }
        }
        if needs_owner {
            tx.execute(
                "UPDATE part_failures SET state='owner' WHERE parent_id=? AND state='waiting'",
                [parent.as_str()],
            )?;
            if let Some((_, run)) = parts.last() {
                tx.execute(
                    "UPDATE task_ends SET read_at=NULL, counts_in=?2 WHERE run_id=?1",
                    [run.as_str(), owner_chat.as_str()],
                )?;
            }
            ask(tx, &parent, now)?;
        } else if let Some((_, root, run)) = delivery {
            tx.execute("UPDATE part_failures SET state='sent',delivery=?2 WHERE parent_id=?1 AND state='waiting'",[parent.as_str(),run.as_str()])?;
            tasks::insert_wakeup(
                tx,
                &agent,
                Some(&parent),
                WakeReason::ChildrenDone,
                now,
                Input::new(Start::Back(&root, run), "failed_parts", run.as_str()),
            )?;
        }
        changed(tx, &chat.task_id)?;
    }
    Ok(())
}

impl CompanyDb {
    pub fn part_with_agent(&self, run: &RunId) -> Result<bool> {
        Ok(self
            .conn()
            .prepare_cached(
                "SELECT 1 FROM part_failures WHERE run_id=?1 UNION ALL
             SELECT 1 FROM run_causes rc JOIN wake_causes c ON c.id=rc.cause_id
             WHERE rc.run_id=?1 AND c.source_kind='failed_parts'",
            )?
            .exists([run.as_str()])?)
    }

    pub fn asks_about_parts(&self, task: &TaskId) -> Result<bool> {
        Ok(self
            .conn()
            .prepare_cached(
                "SELECT 1 FROM inbox_items WHERE cause_key='failed_parts:'||?1 AND done_at IS NULL",
            )?
            .exists([task.as_str()])?)
    }

    /// Only failures this run actually took and that still belong to this parent. A low-trust
    /// part contributes its number and state, never its words.
    pub fn failed_parts_of(&self, run: &RunId) -> Result<Vec<(TaskId, i64, Option<RunId>)>> {
        let conn = self.conn();
        let mut stmt=conn.prepare_cached(
            "SELECT t.id,t.number,iif(f.low_trust OR a.trust='low',NULL,f.run_id) AS failed FROM run_causes rc
             JOIN wake_causes c ON c.id=rc.cause_id AND c.source_kind='failed_parts'
             JOIN part_failures f ON f.delivery=c.source_id JOIN tasks t ON t.id=f.task_id
             JOIN runs r ON r.id=rc.run_id AND r.task_id=f.parent_id
             JOIN runs bad ON bad.id=f.run_id JOIN agents a ON a.id=bad.agent_id
             WHERE rc.run_id=? AND t.parent_task_id=r.task_id AND t.origin_chat_id IS r.origin_chat_id
               AND bad.origin_chat_id IS r.origin_chat_id AND bad.origin_chat_generation IS r.origin_chat_generation
               AND t.assignee_agent_id=bad.agent_id
               AND t.status NOT IN ('done','cancelled') ORDER BY t.number LIMIT 40")?;
        let parts = stmt.query_map([run.as_str()], |r| {
            Ok((get_id(r, "id")?, r.get(1)?, get_opt_id(r, "failed")?))
        })?;
        Ok(parts.collect::<rusqlite::Result<_>>()?)
    }
}
