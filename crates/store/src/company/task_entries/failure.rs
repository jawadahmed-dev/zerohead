//! What can follow a failed turn. Count ends, not attempts: fallback and recovery are part of
//! the same turn. A retry belongs to the run asking for it, never to a fresh owner instruction.

use super::*;
use crate::company::{asks, guard, handoffs, tasks, teams, wakeups::Input};
use zerohead_core::{Actor, Task, WakeReason, WakeupId};

/// A time limit has its own Continue. A launch that was refused, or a checkout abandoned before
/// launch, is not a broken model. Never take an error across conversations.
pub(super) fn failed(conn: &Connection, run: &RunId, chat: &BotChat) -> Result<bool> {
    Ok(conn.prepare_cached(
        "SELECT 1 FROM runs r WHERE r.id=?1 AND r.status='failed' AND r.started_at IS NOT NULL
           AND r.refusal IS NULL AND r.root_id IS NOT NULL AND r.purpose='work'
           AND coalesce(r.origin_chat_epoch,1)!=0 AND (r.origin_chat_id IS NULL OR
             (r.origin_chat_id=?2 AND r.origin_chat_generation=?3 AND r.origin_chat_epoch=?4))
           AND NOT EXISTS (SELECT 1 FROM inbox_items i WHERE i.task_id=r.task_id
               AND i.done_at IS NULL AND i.kind IN ('time_limit','run_limit','question','decision','action_needed'))",
    )?.exists(params![run.as_str(),chat.task_id.as_str(),chat.generation,chat.epoch])?)
}

/// Identify a trigger by the durable start, not the short-lived event. An owner message or a
/// successful answer breaks the streak; stopping or closing a failed task by hand does not.
pub(super) fn answers(
    conn: &Connection,
    task: &TaskId,
    run: &RunId,
    chat: &BotChat,
) -> Result<bool> {
    if !failed(conn, run, chat)? {
        return Ok(false);
    }
    let source: Option<String> = conn.query_row(
        "SELECT CASE WHEN t.routine_id IS NOT NULL THEN 'routine:' || t.routine_id
            WHEN r.kind='trigger' THEN 'trigger:' || substr(r.source_key,1,instr(r.source_key,':')-1) END
         FROM tasks t LEFT JOIN task_causes c ON c.task_id=t.id LEFT JOIN roots r ON r.id=c.root_id
         WHERE t.id=?1", [task.as_str()], |r| r.get(0))?;
    let Some(source) = source else {
        return Ok(true);
    };
    let previous: Option<String> = conn.query_row(
        "SELECT a.status FROM task_ends q JOIN runs a ON a.id=q.run_id
         LEFT JOIN task_causes c ON c.task_id=q.task_id LEFT JOIN roots r ON r.id=c.root_id
         WHERE q.chat_id=?1 AND a.id<?2 AND a.status IN ('failed','succeeded')
           AND (q.seq>coalesce((SELECT max(seq) FROM bot_chat_entries WHERE chat_task_id=?1 AND kind='owner'),0)
                OR (q.seq IS NULL AND a.status='succeeded'))
           AND ('routine:' || q.routine_id=?3 OR (r.kind='trigger' AND
             'trigger:' || substr(r.source_key,1,instr(r.source_key,':')-1)=?3))
         ORDER BY a.id DESC LIMIT 1",params![chat.task_id.as_str(),run.as_str(),source],|r|r.get(0)).optional()?;
    Ok(previous.as_deref() != Some("failed"))
}

pub(super) fn three(conn: &Connection, task: &TaskId, chat: &TaskId) -> Result<bool> {
    Ok(conn.query_row(
        "WITH turns AS (SELECT run_id FROM task_ends WHERE task_id=?1 UNION
                        SELECT run_id FROM part_failures WHERE task_id=?1 UNION
                        SELECT result_run_id FROM handoffs WHERE task_id=?1 AND id=task_id
                            AND kind='self_work' AND ended='failed')
         SELECT count(*)>=3 FROM turns q JOIN runs r ON r.id=q.run_id
         WHERE r.status='failed' AND r.finished_at>=coalesce((
             SELECT max(created_at) FROM task_comments WHERE task_id IN (?1,?2) AND author='user'),0)
           AND NOT EXISTS (SELECT 1 FROM runs good WHERE good.task_id=?1
             AND good.status='succeeded' AND good.id>r.id)",
        [task.as_str(),chat.as_str()], |r| r.get(0))?)
}

impl CompanyDb {
    /// Check the snapshot whose model and effort the engine validated again under the write lock.
    /// The choices are for this attempt only. The task, its usual model and its routine stay put.
    pub fn try_failed_task(
        &self,
        run: &RunId,
        task: &Task,
        agent: &zerohead_core::Agent,
        note: &str,
        model: Option<&str>,
        effort: Option<&str>,
    ) -> Result<()> {
        if note.trim().is_empty() || note.chars().count() > 600 {
            return Err(StoreError::Invalid(
                "Say what to try differently in 1 to 600 characters.".into(),
            ));
        }
        self.chat_tx(|tx, now| {
            let missing = || StoreError::Conflict(
                "Only an open task of yours or an agent below you that failed and is at rest can be tried again.".into(),
            );
            let (caller, source): (AgentId, Option<TaskId>) = tx.query_row(
                "SELECT agent_id,task_id FROM runs WHERE id=?1 AND status IN ('queued','running')
                 AND purpose IN ('work','chat') AND final_answer=0 AND answer_only=0 AND root_id IS NOT NULL
                 AND (SELECT bot_chats_on FROM company_settings WHERE id=1)=1",
                [run.as_str()], |r| Ok((get_id(r,"agent_id")?, get_opt_id(r,"task_id")?)),
            ).optional()?.ok_or_else(missing)?;
            let id = &task.id;
            let reach = teams::reach(tx, &caller)?;
            if tasks::get_task(tx, id)? != *task || task.assignee_agent_id.as_ref() != Some(&agent.id)
                || teams::read_agent(tx, &agent.id)? != *agent || task.status.is_closed()
                || (caller != agent.id && (!reach.has_agent(&agent.id) || reach.caller.trust == AgentTrust::Low))
                || !tasks::conversations::hidden_tasks_in(tx, run, std::slice::from_ref(id))?.is_empty()
                || !guard::same_request(tx, run, id)? {
                return Err(missing());
            }
            let current = facts(tx, id)?;
            if current.going || current.waits || current.asks || current.held_up || current.status == TaskStatus::Blocked {
                return Err(missing());
            }
            let part = task.parent_task_id.as_ref().filter(|_| task.created_by.agent_id().is_some());
            let delegated = handoffs::delegation_chat(tx, id)?;
            let chat = if let Some(chat) = &delegated {
                if source.as_ref() != Some(&chat.task_id) || chat.agent_id != caller || part.is_some() {
                    return Err(missing());
                }
                chat.clone()
            } else if let Some(parent) = part {
                let above = facts(tx, parent)?;
                if source.as_ref() != Some(parent) || above.agent.as_ref() != Some(&caller)
                    || above.status.is_closed() || task.created_by.agent_id() != Some(&caller) {
                    return Err(missing());
                }
                failed_parts::owner_chat(tx, parent, &above, &caller, now)?
            } else {
                if !current.told { return Err(missing()); }
                home(tx, &current, &agent.id, now)?
            };
            let last: RunId = tx.query_row(
                "SELECT r.id FROM runs r JOIN runs s ON s.id=?3 LEFT JOIN bot_chats c ON c.task_id=s.origin_chat_id
                 WHERE r.id=(SELECT max(id) FROM runs WHERE task_id=?1) AND r.agent_id=?2
                   AND NOT EXISTS (SELECT 1 FROM task_tries WHERE run_id=r.id)
                   AND (EXISTS (SELECT 1 FROM task_cards k JOIN task_ends q USING(task_id,agent_id,turn)
                       WHERE q.run_id=r.id AND k.state='over' AND q.ended='failed')
                     OR EXISTS (SELECT 1 FROM part_failures WHERE run_id=r.id AND parent_id=s.task_id AND state IN ('sent','owner'))
                     OR EXISTS (SELECT 1 FROM handoffs h WHERE h.task_id=?1 AND h.id=h.task_id AND h.kind='self_work'
                         AND h.result_run_id=r.id AND h.state='released' AND h.ended='failed' AND h.source_chat_id=s.task_id))
                   AND (s.origin_chat_id IS NULL OR (s.origin_chat_generation=c.generation
                        AND (c.is_main OR c.task_id=?4)))",
                params![id.as_str(), agent.id.as_str(), run.as_str(), chat.task_id.as_str()], |r| get_id(r,"id"),
            ).optional()?.ok_or_else(missing)?;
            if !failed(tx, &last, &chat)? || chat.archived_at.is_some() || chat.deleted_at.is_some() {
                return Err(missing());
            }
            if three(tx, id, &chat.task_id)? {
                return Err(StoreError::Conflict(
                    "This task failed three times. Tell the owner what you need to go on.".into(),
                ));
            }
            asks::check_given(tx, run, &caller, &agent.id)?;
            asks::check_program(tx, run, &agent.id, Some(id))?;
            if !roots::can_go_on(tx, Start::Run(run))? {
                return Err(StoreError::Conflict("No more tries are left. Tell the owner what you need.".into()));
            }
            if delegated.is_some() {
                handoffs::retry_delegation(tx, id, &last, run, now)?;
            }
            tx.execute("INSERT INTO task_tries(run_id,note,model,effort) VALUES(?1,?2,?3,?4)",
                       params![last.as_str(),note,model,effort])?;
            tasks::insert_wakeup(tx,&agent.id,Some(id),WakeReason::Comment,now,
                Input::new(Start::Run(run),"task_try_again",last.as_str()))?;
            tasks::insert_activity(tx,&Actor::Agent(caller),"tool.task_try_again","task",id.as_str(),
                serde_json::json!({"run_id":run,"ok":true}),now)?;
            Ok(())
        })
    }

    pub fn try_note(&self, run: &RunId) -> Result<Option<String>> {
        Ok(self.conn().query_row(
            "SELECT q.note FROM run_causes rc JOIN wake_causes c ON c.id=rc.cause_id
             JOIN task_tries q ON q.run_id=c.source_id WHERE rc.run_id=?1 AND c.source_kind='task_try_again'",
            [run.as_str()],|r| r.get(0)).optional()?)
    }

    pub fn try_choices(&self, wake: &WakeupId, task: &mut Task) -> Result<()> {
        let choices: Option<(Option<String>,Option<String>)>=self.conn().query_row(
            "SELECT q.model,q.effort FROM wakeups w JOIN wake_causes c ON c.id=w.cause_id
             JOIN task_tries q ON q.run_id=c.source_id JOIN runs r ON r.id=q.run_id AND r.agent_id=w.agent_id AND r.task_id=w.task_id
             WHERE w.id=?1 AND c.source_kind='task_try_again'",[wake.as_str()],|r|Ok((r.get(0)?,r.get(1)?))).optional()?;
        if let Some((model, effort)) = choices {
            if model.is_some() {
                task.model_override = model;
            }
            if effort.is_some() {
                task.effort_override = effort;
            }
        }
        Ok(())
    }
}
