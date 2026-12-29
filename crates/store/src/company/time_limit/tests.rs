use super::*;
use crate::company::tasks::tests::new_task;
use crate::company::tests::{company_db, new_agent};
use crate::{Admission, ApprovalRequest, RunFinish, RunTargetInfo, TaskPatch};
use zerohead_core::{Agent, ApprovalDecision, Task, TaskStatus, now_ms};

struct Work {
    dir: tempfile::TempDir,
    db: CompanyDb,
    ada: Agent,
    task: Task,
}

fn work() -> Work {
    let (dir, db) = company_db();
    let ada = db.create_agent(new_agent("Ada", None)).unwrap();
    let task = db
        .create_task_with_side_effects(new_task("Plan", Some(&ada.id)))
        .unwrap();
    Work { dir, db, ada, task }
}

impl Work {
    fn claim(&self) -> Run {
        let waiting = self.db.ready_wakeups().unwrap();
        assert_eq!(waiting.len(), 1, "one start waits");
        self.db.claim_wakeup(&waiting[0]).unwrap().unwrap()
    }

    fn end(&self, run: &Run, status: RunStatus, goes_on: bool) -> Run {
        let finish = RunFinish {
            status,
            exit_code: None,
            error: Some("ended".into()),
            result_text: None,
        };
        let ended = self.db.finish_and_go_on(&run.id, finish, false, goes_on);
        ended.unwrap().0
    }

    /// The next run reaches its time limit.
    fn times_out(&self) -> Run {
        self.end(&self.claim(), RunStatus::TimedOut, true)
    }

    fn waiting(&self) -> usize {
        self.db.pending_wakeups().unwrap().len()
    }

    fn open(&self) -> Vec<InboxItemKind> {
        let items = self.db.list_inbox_items(false, now_ms()).unwrap().items;
        let open = items.iter().filter(|item| item.done_at.is_none());
        open.map(|item| item.kind).collect()
    }

    fn set(&self, patch: TaskPatch) {
        self.db
            .update_task_with_side_effects(&self.task.id, patch, &Actor::User)
            .unwrap();
    }

    fn ask_approval(&self, run: &Run) -> zerohead_core::Approval {
        self.db
            .request_approval(&ApprovalRequest {
                kind: "plan".into(),
                title: "Ship?".into(),
                details: String::new(),
                task_id: Some(self.task.id.clone()),
                agent_id: self.ada.id.clone(),
                run_id: run.id.clone(),
                actor: Actor::Agent(self.ada.id.clone()).to_string(),
            })
            .unwrap()
    }
}

#[test]
fn work_that_always_runs_out_of_time_goes_on_once_and_then_asks() {
    let w = work();
    let first = w.times_out();
    assert!(first.continues);
    assert_eq!((w.waiting(), w.open()), (1, vec![]));
    let second = w.claim();
    assert_eq!(second.root_id, first.root_id, "the same start");
    let cause = w.db.run_cause(&second.id).unwrap();
    assert_eq!(cause.parent_run_id, Some(first.id.clone()));
    assert_eq!(cause.rate_class, "automatic");
    assert!(w.db.ran_out_of_time_before(&w.task.id, &second.id).unwrap());
    assert!(!w.db.ran_out_of_time_before(&w.task.id, &first.id).unwrap());
    let second = w.end(&second, RunStatus::TimedOut, true);
    assert!(!second.continues);
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    assert!(w.db.get_run(&first.id).unwrap().continues, "history stays");
    let item = w.db.time_limit_item(&w.task.id).unwrap().unwrap();
    assert_eq!(
        (item.title.as_str(), item.run_id),
        ("Plan", Some(second.id))
    );
    assert!(item.body.contains("once"), "{}", item.body);
}

#[test]
fn a_restart_neither_loses_nor_doubles_what_goes_on() {
    let w = work();
    w.times_out();
    let Work { dir, db, .. } = w;
    drop(db);
    let db = CompanyDb::open(dir.path()).unwrap();
    assert!(db.fail_orphaned_runs().unwrap().is_empty());
    let waiting = db.ready_wakeups().unwrap();
    assert_eq!(waiting.len(), 1);
    let run = db.claim_wakeup(&waiting[0]).unwrap().unwrap();
    drop(db);
    // A run that was cut short by a restart is no timeout.
    let db = CompanyDb::open(dir.path()).unwrap();
    assert_eq!(db.fail_orphaned_runs().unwrap()[0].id, run.id);
    assert!(db.pending_wakeups().unwrap().is_empty());
}

#[test]
fn nothing_else_goes_on_by_itself() {
    for status in [RunStatus::Failed, RunStatus::Cancelled] {
        let w = work();
        assert!(!w.end(&w.claim(), status, true).continues);
        assert_eq!(w.waiting(), 0, "{status:?}");
        assert!(!w.open().contains(&InboxItemKind::TimeLimit));
    }
    // The setting is off.
    let w = work();
    w.end(&w.claim(), RunStatus::TimedOut, false);
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    // A run without a task.
    let w = work();
    w.end(&w.claim(), RunStatus::Succeeded, true);
    w.db.request_owner_run(&w.ada.id, None).unwrap();
    w.times_out();
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::FailedRun]));
}

#[test]
fn a_script_is_not_started_again_by_itself() {
    let (dir, db) = company_db();
    let mut script = new_agent("Script", None);
    script.adapter = zerohead_core::AdapterKind::Process;
    let ada = db.create_agent(script).unwrap();
    let task = db
        .create_task_with_side_effects(new_task("Sync", Some(&ada.id)))
        .unwrap();
    let w = Work { dir, db, ada, task };
    let run = w.times_out();
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    assert!(w.db.continue_run(&run.id, "a").unwrap());
    assert_eq!(w.waiting(), 1);
}

#[test]
fn a_task_that_is_closed_given_away_or_waits_is_left_alone() {
    let status = |status| TaskPatch {
        status: Some(status),
        ..Default::default()
    };
    for closed in [
        TaskStatus::Done,
        TaskStatus::Cancelled,
        TaskStatus::Blocked,
        TaskStatus::InReview,
    ] {
        let w = work();
        let run = w.claim();
        w.set(status(closed));
        assert!(!w.end(&run, RunStatus::TimedOut, true).continues);
        assert_eq!(w.waiting(), 0, "{closed:?}");
        assert!(!w.open().contains(&InboxItemKind::TimeLimit), "{closed:?}");
        assert!(w.db.continue_run(&run.id, "a").is_err());
    }
    let w = work();
    let run = w.claim();
    w.set(TaskPatch {
        assignee_agent_id: Some(None),
        ..Default::default()
    });
    w.end(&run, RunStatus::TimedOut, true);
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::FailedRun]));

    let w = work();
    let run = w.claim();
    let approval = w.ask_approval(&run);
    w.end(&run, RunStatus::TimedOut, true);
    assert_eq!(w.waiting(), 0, "it waits for an approval");
    // The decision is the owner's word, so the work may go on by itself again.
    w.db.decide_approval(&approval.id, ApprovalDecision::Approved, None, "user", None)
        .unwrap();
    assert!(w.times_out().continues);
}

#[test]
fn a_start_that_waits_is_enough() {
    let w = work();
    let run = w.claim();
    w.db.add_comment_with_side_effects(&w.task.id, &Actor::User, "Also the prices")
        .unwrap();
    assert!(!w.end(&run, RunStatus::TimedOut, true).continues);
    assert_eq!((w.waiting(), w.open()), (1, vec![]));
    // His words were newer than the timeout, so this run has its own automatic start.
    assert!(w.times_out().continues);
}

#[test]
fn only_the_owner_or_a_good_end_allows_it_once_more() {
    let w = work();
    w.times_out();
    w.times_out();
    // Another agent's words start a run, which does not go on by itself.
    let bo = w.db.create_agent(new_agent("Bo", None)).unwrap();
    w.db.request_owner_run(&bo.id, None).unwrap();
    let by = w.claim();
    w.db.add_comment_with_tool_activity(&w.task.id, &Actor::Agent(bo.id), "Hurry", &by.id)
        .unwrap();
    w.end(&by, RunStatus::Succeeded, true);
    assert!(!w.times_out().continues);
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    // The owner's do.
    w.db.add_comment_with_side_effects(&w.task.id, &Actor::User, "continue")
        .unwrap();
    assert_eq!(w.open(), vec![], "his words answer the question");
    assert!(w.times_out().continues);
    // It ends well this time, and the task stays open.
    w.end(&w.claim(), RunStatus::Succeeded, true);
    w.set(TaskPatch {
        status: Some(TaskStatus::InProgress),
        ..Default::default()
    });
    let by = {
        w.db.request_owner_run(&by.agent_id, None).unwrap();
        let waits = w.db.ready_wakeups().unwrap();
        let own = waits.iter().find(|wake| wake.agent_id == by.agent_id);
        w.db.claim_wakeup(own.unwrap()).unwrap().unwrap()
    };
    let bo = Actor::Agent(by.agent_id.clone());
    w.db.add_comment_with_tool_activity(&w.task.id, &bo, "More", &by.id)
        .unwrap();
    w.end(&by, RunStatus::Succeeded, true);
    assert!(w.times_out().continues);
}

#[test]
fn continue_starts_one_run_for_each_press() {
    let w = work();
    w.times_out();
    let run = w.times_out();
    assert!(w.db.continue_run(&run.id, " ").is_err());
    assert!(w.db.continue_run(&run.id, "a").unwrap());
    assert_eq!((w.waiting(), w.open()), (1, vec![]));
    assert!(!w.db.continue_run(&run.id, "a").unwrap(), "sent again");
    assert!(w.db.continue_run(&run.id, "b").is_err(), "another device");
    assert_eq!(w.waiting(), 1);
    let next = w.claim();
    assert!(!w.db.continue_run(&run.id, "a").unwrap());
    assert_ne!(
        next.root_id, run.root_id,
        "the press has a start of its own"
    );
    // His press counts as his word.
    assert!(w.end(&next, RunStatus::TimedOut, true).continues);
    let last = w.times_out();
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    assert!(w.db.continue_run(&run.id, "c").is_err(), "not the last run");
    assert!(w.db.continue_run(&last.id, "c").unwrap());
}

#[test]
fn a_start_without_runs_left_asks_the_owner() {
    let w = work();
    let run = w.claim();
    let root = run.root_id.clone().unwrap();
    w.db.conn()
        .execute("UPDATE roots SET used = 11, bounded = 1", [])
        .unwrap();
    w.end(&run, RunStatus::TimedOut, true);
    assert_eq!((w.waiting(), w.open()), (0, vec![InboxItemKind::TimeLimit]));
    assert_eq!(w.db.run_root(root.as_str()).unwrap().used, 11);
}

#[test]
fn the_question_goes_when_the_task_cannot_go_on() {
    for patch in [
        TaskPatch {
            status: Some(TaskStatus::Done),
            ..Default::default()
        },
        TaskPatch {
            assignee_agent_id: Some(None),
            ..Default::default()
        },
    ] {
        let w = work();
        w.end(&w.claim(), RunStatus::TimedOut, false);
        w.set(patch);
        assert_eq!(w.open(), vec![]);
    }
    let w = work();
    w.end(&w.claim(), RunStatus::TimedOut, false);
    let archived = w.db.archive_agent(&w.ada.id).unwrap();
    assert_eq!(w.open(), vec![]);
    assert_eq!(archived.inbox_items.len(), 1);
}

#[test]
fn what_goes_on_passes_the_same_checks_as_any_run() {
    let w = work();
    w.times_out();
    let target = RunTargetInfo {
        target_key: "primary".into(),
        effective_adapter: None,
        effective_model: None,
        effective_effort: None,
        fallback_index: None,
        fallback_reason: None,
        model_source: None,
    };
    let now = now_ms();
    let mut admission = Admission {
        now,
        month: (now - 1_000_000, now + 1_000_000),
        runs_per_hour: 1,
        run_timeout_ms: 600_000,
        owner_slot: false,
        shared_folder: None,
    };
    let wake = w.db.ready_wakeups().unwrap().remove(0);
    let admit = |admission: &Admission<'_>| w.db.admit_run(&wake, &target, admission).unwrap();
    assert!(admit(&admission).is_none(), "the hour is full");
    admission.runs_per_hour = 2;
    w.db.set_agent_status(&w.ada.id, zerohead_core::AgentStatus::Paused)
        .unwrap();
    assert!(admit(&admission).is_none(), "paused");
    w.db.set_agent_status(&w.ada.id, zerohead_core::AgentStatus::Active)
        .unwrap();
    assert_eq!(admit(&admission).unwrap().time_limit_ms, 600_000);
    // The limit the run was admitted with is the one the owner is told.
    let run = w.db.unfinished_runs().unwrap().remove(0);
    w.end(&run, RunStatus::TimedOut, true);
    let item = w.db.time_limit_item(&w.task.id).unwrap().unwrap();
    assert!(item.body.contains("10 minutes"), "{}", item.body);
}

#[test]
fn a_time_span_reads_well() {
    assert_eq!(span(1_800_000), "30 minutes");
    assert_eq!(span(60_000), "1 minute");
    assert_eq!(span(3_000), "3 seconds");
}
