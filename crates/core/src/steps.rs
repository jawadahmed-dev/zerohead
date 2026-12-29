//! Steps that follow each other (`plan/59`, API level 89). A routine, or a trigger that makes a
//! task, can name up to [`MAX_NEXT_STEPS`] more agents, one after the other. When the task of one
//! step is done, zerohead makes the task of the next one. It is a straight line: a step never
//! branches, repeats, or starts a routine or a trigger.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

use crate::ids::{AgentId, CompanyId, OccasionId, RoutineId, TaskId, TriggerId};
use crate::model::{Task, TaskStatus};

/// Steps after the first one, at most.
pub const MAX_NEXT_STEPS: usize = 5;
/// What one step should do, at most (characters).
pub const STEP_CHARS: usize = 4_000;

/// One step after the first: who does what.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct NextStep {
    pub agent_id: AgentId,
    pub instructions: String,
}

/// Says in words why these steps cannot be saved, from their text and number alone.
pub fn check_steps_text(steps: &[NextStep]) -> Result<(), String> {
    if steps.len() > MAX_NEXT_STEPS {
        return Err(format!("At most {MAX_NEXT_STEPS} steps can follow."));
    }
    for (index, step) in steps.iter().enumerate() {
        let number = index + 2;
        if step.instructions.trim().is_empty() {
            return Err(format!("Say what step {number} should do."));
        }
        if step.instructions.chars().count() > STEP_CHARS {
            return Err(format!(
                "What step {number} should do is at most {STEP_CHARS} characters."
            ));
        }
    }
    Ok(())
}

/// Where one step of an occasion stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum OccasionStepState {
    /// Its task is not made yet.
    Waiting,
    /// Its task is there and open. `task_status` says how it stands.
    Open,
    Done,
    /// Its task was cancelled.
    Cancelled,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct OccasionStep {
    pub agent_id: AgentId,
    /// As it was when the occasion began.
    pub instructions: String,
    pub state: OccasionStepState,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub task_id: Option<TaskId>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub task_number: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub task_status: Option<TaskStatus>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, TS)]
#[serde(rename_all = "snake_case")]
#[ts(export)]
pub enum OccasionState {
    /// A step is open, or the next one is about to start.
    Open,
    Done,
    /// The steps after the current one do not start. `why` says it in words.
    Stopped,
}

/// One time a routine was due, or one event of a trigger, with the steps it goes through. Only
/// kept for work that has more than one step.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct Occasion {
    pub id: OccasionId,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub routine_id: Option<RoutineId>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub trigger_id: Option<TriggerId>,
    /// The title of its first task, such as "Evening post — 9 Dec 2026".
    pub title: String,
    pub state: OccasionState,
    /// All steps in order, the first one included.
    pub steps: Vec<OccasionStep>,
    /// The step it is at, counted from 0: the last one that has a task.
    pub position: u32,
    /// Why it stopped, in words.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub why: Option<String>,
    /// The owner can let a stopped one go on (`steps.go_on`).
    pub can_go_on: bool,
    /// The agent of the next step is gone, so going on needs another one.
    pub needs_agent: bool,
    pub started_at: i64,
    pub updated_at: i64,
}

/// `steps.of_task`: the occasion a task belongs to, if any.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export)]
pub struct StepsOfTaskParams {
    pub company_id: CompanyId,
    pub task_id: TaskId,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct StepsOfTaskResult {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub occasion: Option<Occasion>,
}

/// `steps.go_on`: the owner lets a stopped occasion go on where it stopped.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct StepsGoOnParams {
    pub company_id: CompanyId,
    pub occasion_id: OccasionId,
    /// Who does the next step this time, instead of the saved one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub agent_id: Option<AgentId>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, TS)]
#[ts(export, optional_fields)]
pub struct StepsGoOnResult {
    pub occasion: Occasion,
    /// The task it made, when the step before was over already.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub task: Option<Task>,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn step(instructions: &str) -> NextStep {
        NextStep {
            agent_id: AgentId::from("a"),
            instructions: instructions.into(),
        }
    }

    #[test]
    fn steps_need_words_and_there_are_five_at_most() {
        assert!(check_steps_text(&[]).is_ok());
        assert!(check_steps_text(&vec![step("Check it."); MAX_NEXT_STEPS]).is_ok());
        assert_eq!(
            check_steps_text(&vec![step("Check it."); MAX_NEXT_STEPS + 1]).unwrap_err(),
            "At most 5 steps can follow."
        );
        assert_eq!(
            check_steps_text(&[step("Check it."), step(" \n")]).unwrap_err(),
            "Say what step 3 should do."
        );
        assert!(check_steps_text(&[step(&"a".repeat(STEP_CHARS + 1))]).is_err());
    }
}
