//! Handing work on (`plan/63` §3b and §5): a task the owner makes in the chat of an agent runs just
//! as one made in Tasks, with every part, every agent and every wake-up in the same order. Each
//! story is played in three ways: made in the chat, made in Tasks, and with no cards at all, which
//! is how it was before. The runs are real, and the test plays the agents.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use async_trait::async_trait;
use serde_json::json;
use tokio::sync::mpsc;
use zerohead_core::{
    Actor, AdapterKind, Agent, AgentFlagKind, AgentTrust, Company, Run, RunEvent, RunOutcome,
    RunStatus, Task, TaskKind, TaskPriority, TaskStatus, TeamPlace, ThreadState, now_ms,
};
use zerohead_engine::{Engine, EngineConfig};
use zerohead_runner::{AgentAdapter, CancelHandle, RunHandle, RunSpec, RunnerError};
use zerohead_store::{
    AgentNoticeParams, BotEntryKind, ChatCursor, CompanyDb, MadeIn, NewAgent, NewTask, RunFilter,
    Store, TaskCardView, TaskFilter, TaskPatch,
};

const HOUR: i64 = 60 * 60 * 1000;

/// Runs that go on until the test ends them.
#[derive(Default)]
struct Stage(Mutex<HashMap<String, mpsc::Sender<RunEvent>>>);

#[async_trait]
impl AgentAdapter for Stage {
    fn kind(&self) -> AdapterKind {
        AdapterKind::ClaudeCode
    }

    async fn start(&self, spec: RunSpec) -> Result<RunHandle, RunnerError> {
        let (sender, events) = mpsc::channel(8);
        let cancel = CancelHandle::new();
        self.0.lock().unwrap().insert(spec.run_id, sender.clone());
        let stopped = cancel.clone();
        tokio::spawn(async move {
            tokio::select! {
                () = stopped.cancelled() => {
                    let _ = sender.send(finished(RunOutcome::Cancelled, "")).await;
                }
                () = sender.closed() => {}
            }
        });
        Ok(RunHandle { events, cancel })
    }
}

fn finished(outcome: RunOutcome, text: &str) -> RunEvent {
    let good = outcome == RunOutcome::Succeeded;
    RunEvent::Finished {
        outcome,
        exit_code: good.then_some(0),
        result_text: (!text.is_empty()).then(|| text.to_owned()),
        error: (!good).then(|| "it ended".into()),
    }
}

/// How the owner's task is made.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Way {
    InChat,
    InTasks,
    WithoutCards,
}

const WAYS: [Way; 3] = [Way::InChat, Way::InTasks, Way::WithoutCards];

/// Ada leads Milo and Nia, and Nia leads Tom.
struct World {
    way: Way,
    engine: Engine,
    company: Company,
    db: Arc<CompanyDb>,
    stage: Arc<Stage>,
    ada: Agent,
    milo: Agent,
    nia: Agent,
    tom: Agent,
    clock: Mutex<i64>,
    _dir: tempfile::TempDir,
}

impl Drop for World {
    /// Lets every run end, so the test does.
    fn drop(&mut self) {
        let going = self.stage.0.lock();
        going.unwrap_or_else(|error| error.into_inner()).clear();
    }
}

async fn eventually(what: &str, mut check: impl FnMut() -> bool) {
    let deadline = Instant::now() + Duration::from_secs(30);
    while !check() {
        assert!(Instant::now() < deadline, "never happened: {what}");
        tokio::time::sleep(Duration::from_millis(5)).await;
    }
}

fn work(title: &str, agent: Option<&Agent>, by: Actor) -> NewTask {
    NewTask {
        title: title.into(),
        description: "Do it.".into(),
        status: TaskStatus::Todo,
        kind: TaskKind::Work,
        priority: TaskPriority::Medium,
        project_id: None,
        inherit_default_project: true,
        assignee_agent_id: agent.map(|agent| agent.id.clone()),
        assignee_team_id: None,
        parent_task_id: None,
        created_by: by,
        blocked_by: Vec::new(),
        workspace_mode: None,
        model_override: None,
        effort_override: None,
        model_override_set_by: None,
        invoked_skill_path: None,
        invocation: None,
    }
}

impl World {
    async fn talk(&self) -> Run {
        let chat = self.db.main_chat(&self.ada.id).unwrap().unwrap();
        self.engine
            .send_to_chat(
                &self.company.id,
                &zerohead_store::ChatSend {
                    chat: &chat.task_id,
                    generation: chat.generation,
                    key: "talk",
                    body: "Ask the team.",
                    reply_to_seq: None,
                    invocation: None,
                    upload_ids: &[],
                    uploads: &[],
                },
            )
            .unwrap();
        self.tick().await.remove(0)
    }

    fn delegate(&self, run: &Run, title: &str, to: &Agent) -> zerohead_engine::Result<Task> {
        self.engine.create_task_for_tool(
            &self.company.id,
            work(title, Some(to), Actor::Agent(run.agent_id.clone())),
            &run.id,
        )
    }

    fn new(way: Way) -> Self {
        let dir = tempfile::tempdir().unwrap();
        let store = Arc::new(Store::open(dir.path()).unwrap());
        let company = store.create_company("Acme").unwrap();
        let db = store.company(&company.id).unwrap();
        let stage = Arc::new(Stage::default());
        let adapter = stage.clone();
        let engine = Engine::new(
            store,
            EngineConfig {
                require_connected_harness: false,
                max_runs: 30,
                runs_per_hour: 200,
                mcp_url: Some("http://127.0.0.1:9/mcp".into()),
                adapters: Arc::new(move |_| Ok(adapter.clone() as Arc<dyn AgentAdapter>)),
                ..EngineConfig::default()
            },
        );
        db.reconcile_bot_chats(true).unwrap();
        if way == Way::WithoutCards {
            let file = dir.path().join("companies").join(company.id.as_str());
            rusqlite::Connection::open(file.join("company.sqlite"))
                .unwrap()
                .execute_batch("DROP TRIGGER task_mark_made")
                .unwrap();
        }
        let agent = |name: &str, above: Option<&Agent>| {
            db.create_agent(NewAgent {
                name: name.into(),
                title: "Helper".into(),
                reports_to: above.map(|agent| agent.id.clone()),
                adapter: AdapterKind::ClaudeCode,
                adapter_config: json!({}),
                trust: AgentTrust::Trusted,
                heartbeat_interval_s: None,
                instructions: "Be brief.".into(),
                paused: false,
                independent: false,
                project_ids: vec![],
                default_project_id: None,
                fallback_chain: Vec::new(),
                fallback_mode: None,
                workspace_mode: None,
                full_subagent_control: None,
            })
            .unwrap()
        };
        let ada = agent("Ada", None);
        let (milo, nia) = (agent("Milo", Some(&ada)), agent("Nia", Some(&ada)));
        let tom = agent("Tom", Some(&nia));
        for agent in [&ada, &milo, &nia, &tom] {
            db.open_main_chat(&agent.id).unwrap();
        }
        Self {
            way,
            engine,
            company,
            db,
            stage,
            ada,
            milo,
            nia,
            tom,
            clock: Mutex::new(now_ms()),
            _dir: dir,
        }
    }

    /// The owner gives Ada a task.
    fn give(&self, title: &str) -> Task {
        let new = work(title, Some(&self.ada), Actor::User);
        if self.way != Way::InChat {
            return self.engine.create_task(&self.company.id, new).unwrap();
        }
        let chat = self.db.main_chat(&self.ada.id).unwrap().unwrap().task_id;
        let made = MadeIn {
            chat: &chat,
            key: "press",
            payload: title,
        };
        self.engine
            .create_task_in_chat(&self.company.id, new, &[], &made)
            .unwrap()
    }

    /// In a run its agent hands a part to somebody below it.
    fn hand(&self, run: &Run, title: &str, to: &Agent) -> Task {
        let mut part = work(title, Some(to), Actor::Agent(run.agent_id.clone()));
        part.parent_task_id = run.task_id.clone();
        self.engine
            .create_task_for_tool(&self.company.id, part, &run.id)
            .unwrap()
    }

    fn name(&self, run: &Run) -> String {
        self.db.get_agent(&run.agent_id).unwrap().name
    }

    fn title(&self, run: &Run) -> String {
        let task = run.task_id.as_ref().unwrap();
        self.db.get_task(task).unwrap().title
    }

    fn runs(&self) -> Vec<Run> {
        let mut runs = self.db.list_runs(&RunFilter::default(), 2_000).unwrap();
        runs.sort_by(|a, b| a.id.cmp(&b.id));
        runs
    }

    /// Every run in the order it began: who, on what, and how it ended.
    fn history(&self) -> Vec<String> {
        let line = |run: &Run| {
            let end = zerohead_core::enum_str(&run.status);
            format!("{}: {}, {end}", self.name(run), self.title(run))
        };
        self.runs().iter().map(line).collect()
    }

    async fn tick(&self) -> Vec<Run> {
        let now = *self.clock.lock().unwrap();
        self.engine.tick_at(now).await.unwrap();
        self.db.unfinished_runs().unwrap()
    }

    async fn ended(&self, run: &Run) {
        eventually("the run is recorded as ended", || {
            self.db.get_run(&run.id).unwrap().finished_at.is_some()
                && self.engine.run_cancel_token(&run.id).is_none()
        })
        .await;
    }

    async fn end(&self, run: &Run, outcome: RunOutcome) {
        let sender = self.stage.0.lock().unwrap()[run.id.as_str()].clone();
        let text = match outcome {
            RunOutcome::Succeeded => format!("{} by {}", self.title(run), self.name(run)),
            _ => String::new(),
        };
        sender.send(finished(outcome, &text)).await.unwrap();
        self.ended(run).await;
    }

    /// Lets everything run until nothing starts any more, over many hours. `play` is what an agent
    /// does in a run, and how the run ends.
    async fn until_quiet(&self, mut play: impl FnMut(&Self, &Run) -> RunOutcome) {
        let mut quiet = 0;
        for _ in 0..200 {
            let going = self.tick().await;
            if going.is_empty() {
                quiet += 1;
                if quiet > 3 {
                    return;
                }
                *self.clock.lock().unwrap() += HOUR;
                continue;
            }
            quiet = 0;
            for run in going {
                let outcome = play(self, &run);
                self.end(&run, outcome).await;
            }
        }
        panic!("it never stopped: {:?}", self.history());
    }

    /// The first run on a task, and not one that goes on after its parts.
    fn first(&self, run: &Run) -> bool {
        let runs = self.runs();
        runs.iter()
            .filter(|other| other.task_id == run.task_id)
            .count()
            == 1
    }

    /// What everybody does in the story of §5: Ada hands on two parts, and Nia one of hers.
    fn play(&self, run: &Run) -> RunOutcome {
        match (self.name(run).as_str(), self.first(run)) {
            ("Ada", true) => {
                self.hand(run, "Text", &self.milo);
                self.hand(run, "Pictures", &self.nia);
            }
            ("Nia", true) if self.title(run) == "Pictures" => {
                self.hand(run, "Photo", &self.tom);
            }
            _ => {}
        }
        RunOutcome::Succeeded
    }

    fn count(&self, agent: &Agent, kind: BotEntryKind) -> usize {
        let chat = self.db.main_chat(&agent.id).unwrap().unwrap().task_id;
        let page = self.db.chat_entries(&chat, ChatCursor::Newest, 1_000);
        let entries = page.unwrap().entries;
        entries.iter().filter(|entry| entry.kind == kind).count()
    }

    fn results(&self, agent: &Agent) -> usize {
        self.count(agent, BotEntryKind::Result)
    }

    fn unread(&self) -> [i64; 4] {
        [&self.ada, &self.milo, &self.nia, &self.tom].map(|agent| {
            let chat = self.db.main_chat(&agent.id).unwrap().unwrap().task_id;
            self.db.chat_view(&chat).unwrap().unread
        })
    }

    /// Whose line in the list says that something is asked.
    fn asking(&self) -> Vec<String> {
        let bots = self.db.bot_views(None).unwrap();
        let mut asking: Vec<String> = bots
            .iter()
            .flat_map(|bot| bot.asks.iter().map(|_| bot.agent.name.clone()))
            .collect();
        asking.sort();
        asking
    }

    /// What the newest entry about a task in the chat of an agent shows.
    fn card(&self, agent: &Agent) -> TaskCardView {
        let chat = self.db.main_chat(&agent.id).unwrap().unwrap().task_id;
        let page = self.db.chat_page(&chat, ChatCursor::Newest, 200).unwrap();
        let mut cards = page.entries.into_iter().filter_map(|view| view.task_card);
        cards.rfind(|card| card.newest).expect("a card is there")
    }

    fn part(&self, title: &str) -> Task {
        let tasks = self.db.list_tasks(&TaskFilter::default()).unwrap();
        let part = tasks.iter().find(|task| task.title == title);
        part.unwrap_or_else(|| panic!("no task {title}")).clone()
    }

    fn change(&self, task: &Task, patch: TaskPatch) {
        self.engine
            .update_task(&self.company.id, &Actor::User, &task.id, patch)
            .unwrap();
    }

    fn hand_over(&self, task: &Task, to: &Agent) {
        let assignee_agent_id = Some(Some(to.id.clone()));
        self.change(
            task,
            TaskPatch {
                assignee_agent_id,
                ..TaskPatch::default()
            },
        );
    }

    fn write(&self, task: &Task, words: &str) {
        self.engine
            .add_comment(&self.company.id, &Actor::User, &task.id, words)
            .unwrap();
    }

    fn cards(&self) -> bool {
        self.way != Way::WithoutCards
    }
}

/// Plays a story in all three ways, and checks that the runs are the same ones in the same order.
async fn in_every_way<F>(story: impl Fn(Way) -> F) -> Vec<String>
where
    F: Future<Output = Vec<String>>,
{
    let mut told: Vec<(Way, Vec<String>)> = Vec::new();
    for way in WAYS {
        told.push((way, story(way).await));
    }
    for (way, runs) in &told {
        assert_eq!(runs, &told[2].1, "{way:?}");
    }
    told.swap_remove(0).1
}

#[tokio::test]
async fn work_handed_on_in_every_reply_stops_at_twelve_runs() {
    let w = World::new(Way::InChat);
    let first = w.talk().await;
    let root = w.db.run_cause(&first.id).unwrap().root_id;
    // 1 + 4 + 1 + 3 + 1 + 1 leaves just the reserved answer.
    let mut batches = [5, 3, 1].into_iter();
    w.until_quiet(|w, run| {
        let cause = w.db.run_cause(&run.id).unwrap();
        assert_eq!(cause.root_id, root);
        if run.agent_id == w.ada.id && !cause.final_answer {
            for i in 0..batches.next().expect("no fourth batch") {
                let made = w.delegate(run, &format!("{} part {i}", run.id), &w.milo);
                if i == 4 {
                    assert!(made.unwrap_err().to_string().contains("at most 4"));
                } else {
                    made.unwrap();
                }
            }
        }
        RunOutcome::Succeeded
    })
    .await;
    assert_eq!(batches.next(), None);
    let runs = w.runs();
    assert_eq!(runs.len(), 12);
    assert!(w.db.run_cause(&runs[11].id).unwrap().final_answer);
    assert!(w.db.run_root(&root).unwrap().held);
}

#[tokio::test]
async fn a_restart_and_a_second_recovery_give_one_reply_for_the_whole_group() {
    let w = World::new(Way::InChat);
    let talk = w.talk().await;
    w.delegate(&talk, "Text", &w.milo).unwrap();
    w.delegate(&talk, "Art", &w.nia).unwrap();
    w.end(&talk, RunOutcome::Succeeded).await;
    let going = w.tick().await;
    assert_eq!(going.len(), 2);
    w.end(&going[0], RunOutcome::Succeeded).await;
    let adapter = w.stage.clone();
    let again = Engine::new(
        w.engine.store().clone(),
        EngineConfig {
            require_connected_harness: false,
            adapters: Arc::new(move |_| Ok(adapter.clone() as Arc<dyn AgentAdapter>)),
            ..EngineConfig::default()
        },
    );
    again.recover().unwrap();
    again.recover().unwrap();
    again.tick().await.unwrap();
    let going = w.db.unfinished_runs().unwrap();
    assert_eq!(going.len(), 1);
    assert_eq!(going[0].task_id, talk.task_id);
    assert_eq!(w.results(&w.ada), 2);
    again.recover().unwrap();
    again.tick().await.unwrap();
    assert_eq!(w.runs().len(), 4);
    assert!(w.db.pending_wakeups().unwrap().is_empty());
}

#[tokio::test]
async fn work_from_a_chat_follows_a_new_agent_and_the_owners_comment() {
    let w = World::new(Way::InChat);
    let talk = w.talk().await;
    let task = w.delegate(&talk, "Text", &w.milo).unwrap();
    w.hand_over(&task, &w.nia);
    w.end(&talk, RunOutcome::Succeeded).await;
    let nia = w.tick().await.remove(0);
    assert_eq!(w.name(&nia), "Nia");
    w.write(&task, "Include the date.");
    w.end(&nia, RunOutcome::Succeeded).await;
    assert_eq!(w.results(&w.ada), 0);
    w.until_quiet(|_, _| RunOutcome::Succeeded).await;
    assert_eq!(w.results(&w.ada), 1);
    let names: Vec<_> = w.runs().iter().map(|run| w.name(run)).collect();
    assert_eq!(names, ["Ada", "Nia", "Nia", "Ada"]);
    assert_eq!(w.unread()[1..], [0, 0, 0]);
}

#[tokio::test]
async fn archiving_the_worker_tells_the_chat_once() {
    let w = World::new(Way::InChat);
    let talk = w.talk().await;
    w.delegate(&talk, "Text", &w.milo).unwrap();
    w.engine.archive_agent(&w.company.id, &w.milo.id).unwrap();
    w.end(&talk, RunOutcome::Succeeded).await;
    w.until_quiet(|_, _| RunOutcome::Succeeded).await;
    assert_eq!(w.runs().len(), 2);
    assert_eq!(w.results(&w.ada), 1);
}

#[tokio::test]
async fn only_the_whole_gets_a_reply_when_the_parts_are_done() {
    let w = World::new(Way::InChat);
    let task = w.give("Launch");
    let mut refused = 0;
    w.until_quiet(|w, run| {
        if run.purpose == Some(zerohead_core::Purpose::Chat) {
            return RunOutcome::Succeeded;
        }
        if run.task_id.as_ref() == Some(&task.id) && w.first(run) {
            w.db.go_on_in_chat(&run.id, "Compare").unwrap();
        } else if run.purpose == Some(zerohead_core::Purpose::Work)
            && run.task_id.as_ref() != Some(&task.id)
        {
            assert!(
                w.db.go_on_in_chat(&run.id, "Again")
                    .unwrap_err()
                    .to_string()
                    .contains("part")
            );
            refused += 1;
        }
        w.play(run)
    })
    .await;
    assert_eq!(refused, 4);
    assert_eq!(w.results(&w.ada), 1);
    assert_eq!(w.count(&w.ada, BotEntryKind::Reply), 1);
    assert_eq!(w.runs().len(), 7);
}

#[tokio::test]
async fn everybody_runs_once_and_goes_on_once_after_their_parts() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let task = w.give("Launch");
        w.until_quiet(World::play).await;
        assert_eq!(w.db.get_task(&task.id).unwrap().status, TaskStatus::Done);
        if w.cards() {
            let results = [&w.ada, &w.milo, &w.nia, &w.tom].map(|agent| w.results(agent));
            assert_eq!(results, [1, 1, 1, 1]);
            // He gave it to Ada, so he hears it from her, once.
            assert_eq!(w.unread(), [1, 0, 0, 0]);
            let card = w.card(&w.ada);
            assert_eq!(
                (card.parts.count, card.parts.done, card.parts.need),
                (2, 2, 0)
            );
            let names: Vec<&str> = card
                .parts
                .lines
                .iter()
                .map(|part| part.task.title.as_str())
                .collect();
            assert_eq!(names, ["Text", "Pictures"]);
            assert_eq!(card.parts.lines[1].parts[0].task.title, "Photo");
            assert_eq!(
                card.parts.lines[1].parts[0].agent_id,
                Some(w.tom.id.clone())
            );
            let part = w.card(&w.tom);
            assert_eq!(part.from, Some(w.nia.id.clone()));
            assert_eq!(part.part_of.unwrap().title, "Pictures");
        }
        w.history()
    })
    .await;
    assert_eq!(
        runs,
        [
            "Ada: Launch, succeeded",
            "Milo: Text, succeeded",
            "Nia: Pictures, succeeded",
            "Tom: Photo, succeeded",
            "Nia: Pictures, succeeded",
            "Ada: Launch, succeeded",
        ]
    );
}

#[tokio::test]
async fn only_a_part_left_for_oneself_needs_the_owner_and_wakes_nobody() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let whole = w.give("Launch");
        let ada = w.tick().await.remove(0);
        let own = w.hand(&ada, "Check links", &w.ada);
        w.hand(&ada, "Text", &w.milo);
        assert!(w.asking().is_empty());
        w.end(&ada, RunOutcome::Succeeded).await;
        let milo = w.tick().await.remove(0);
        assert_eq!(w.name(&milo), "Milo");
        assert!(w.asking().is_empty(), "Milo is still working");
        w.end(&milo, RunOutcome::Succeeded).await;
        w.until_quiet(|_, _| panic!("a part for oneself starts nothing"))
            .await;
        assert!(!w.part("Launch").status.is_closed());
        if w.cards() {
            assert_eq!(w.asking(), ["Ada"]);
            assert_eq!(w.unread(), [0; 4]);
            assert_eq!(w.results(&w.ada), 0);
            let card = w.card(&w.ada);
            assert!(!card.held_up);
            assert_eq!(card.parts.need, 1);
            assert_eq!(card.parts.lines[0].state, ThreadState::Needs);
            let items = w.db.list_inbox_items(false, now_ms()).unwrap().items;
            assert_eq!(items.len(), 1);
            assert_eq!(items[0].title, "Ada left this open: Check links");
            assert_eq!(items[0].task_id.as_ref(), Some(&whole.id));
            assert_eq!(card.asks[0].id, items[0].id);
        }
        w.hand_over(&own, &w.nia);
        assert!(w.asking().is_empty());
        w.until_quiet(|_, _| RunOutcome::Succeeded).await;
        if w.cards() {
            assert_eq!(w.unread(), [1, 0, 0, 0]);
            assert_eq!(w.card(&w.ada).parts.need, 0);
        }
        w.history()
    })
    .await;
    assert_eq!(
        runs,
        [
            "Ada: Launch, succeeded",
            "Milo: Text, succeeded",
            "Nia: Check links, succeeded",
            "Ada: Launch, succeeded"
        ]
    );
}

#[tokio::test]
async fn a_part_that_ends_after_the_whole_does_not_start_it_again() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let whole = w.give("Launch");
        let ada = w.tick().await.remove(0);
        w.hand(&ada, "Text", &w.milo);
        w.end(&ada, RunOutcome::Succeeded).await;
        let milo = w.tick().await.remove(0);
        w.change(
            &whole,
            TaskPatch {
                status: Some(TaskStatus::Done),
                ..TaskPatch::default()
            },
        );
        w.end(&milo, RunOutcome::Succeeded).await;
        w.until_quiet(|_, _| panic!("the whole is closed")).await;
        w.history()
    })
    .await;
    assert_eq!(runs, ["Ada: Launch, succeeded", "Milo: Text, succeeded"]);
}

#[tokio::test]
async fn a_failed_part_goes_back_once_when_all_the_others_have_ended() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        w.give("Launch");
        let mut failed = false;
        w.until_quiet(|w, run| {
            let outcome = w.play(run);
            if w.title(run) == "Text" && !std::mem::replace(&mut failed, true) {
                return RunOutcome::Failed;
            }
            outcome
        })
        .await;
        assert_eq!(w.runs().len(), 6, "{:?}", w.history());
        let last = w.runs().pop().unwrap();
        assert_eq!(w.name(&last), "Ada");
        assert_eq!(w.db.failed_parts_of(&last.id).unwrap().len(), 1);
        assert_eq!(w.asking(), ["Ada"]);
        if w.cards() {
            assert_eq!(w.results(&w.ada), 0);
            assert_eq!(w.unread(), [1, 0, 0, 0]);
            let card = w.card(&w.ada);
            assert_eq!((card.parts.done, card.parts.need), (1, 1));
            assert_eq!(card.parts.lines[0].state, ThreadState::Failed);
            let place = w.db.place_of_task(&w.part("Text").id).unwrap().unwrap();
            assert_eq!(
                place.0.agent_id, w.ada.id,
                "and its notification opens her chat"
            );
        }
        w.write(&w.part("Text"), "Try again.");
        assert!(w.asking().is_empty());
        w.until_quiet(World::play).await;
        if w.cards() {
            assert_eq!((w.results(&w.ada), w.results(&w.milo)), (1, 2));
            assert_eq!(w.unread(), [1, 0, 0, 0], "only the whole");
        }
        w.history()
    })
    .await;
    assert_eq!(
        runs[6..],
        ["Milo: Text, succeeded", "Ada: Launch, succeeded"]
    );
}

#[tokio::test]
async fn a_failed_part_still_reaches_the_owner_when_the_whole_changes_hands() {
    for archive in [false, true] {
        let w = World::new(Way::InChat);
        let whole = w.give("Launch");
        let ada = w.tick().await.remove(0);
        let text = w.hand(&ada, "Text", &w.milo);
        w.hand(&ada, "Pictures", &w.nia);
        w.end(&ada, RunOutcome::Succeeded).await;
        let mut parts = w.tick().await;
        let milo = parts.remove(parts.iter().position(|r| r.agent_id == w.milo.id).unwrap());
        w.end(&milo, RunOutcome::Failed).await;
        assert!(
            w.db.list_inbox_items(false, now_ms())
                .unwrap()
                .items
                .is_empty()
        );
        if archive {
            w.engine.archive_agent(&w.company.id, &w.ada.id).unwrap();
        } else {
            w.hand_over(&whole, &w.tom);
        }
        w.end(&parts[0], RunOutcome::Succeeded).await;
        w.until_quiet(|_, _| RunOutcome::Succeeded).await;
        w.db.sweep_task_entries(now_ms()).unwrap();
        let items = w.db.list_inbox_items(false, now_ms()).unwrap().items;
        assert_eq!(items.len(), 1, "{items:?}");
        assert_eq!(items[0].task_id.as_ref(), Some(&text.id));
        assert_eq!(items[0].run_id.as_ref(), Some(&milo.id));
        assert_eq!(w.runs().len(), if archive { 3 } else { 4 });
    }
}

#[tokio::test]
async fn two_failed_parts_make_one_run_and_one_question_if_it_fails() {
    in_every_way(|way| async move {
        let w = World::new(way);
        let task = w.give("Launch");
        w.until_quiet(|w, run| {
            if w.name(run) == "Ada" && w.first(run) {
                return w.play(run);
            }
            if w.name(run) == "Ada" {
                assert_eq!(w.db.failed_parts_of(&run.id).unwrap().len(), 2);
            }
            RunOutcome::Failed
        })
        .await;
        assert_eq!(w.runs().len(), 4, "{:?}", w.history());
        let items = w.db.list_inbox_items(false, now_ms()).unwrap().items;
        assert_eq!(items.len(), 1, "{items:?}");
        assert_eq!(items[0].task_id.as_ref(), Some(&task.id));
        assert!(items[0].kind.needs_answer());
        w.history()
    })
    .await;
}

#[tokio::test]
async fn the_third_failure_of_one_part_asks_the_owner_once() {
    for by_tool in [false, true] {
        let w = World::new(Way::InChat);
        let whole = w.give("Launch");
        w.until_quiet(|w, run| {
            if w.name(run) == "Milo" {
                return RunOutcome::Failed;
            }
            if w.first(run) {
                w.hand(run, "Text", &w.milo);
            } else {
                let task = w.part("Text");
                if by_tool {
                    let agent = w.db.get_working_agent(&w.milo.id).unwrap();
                    w.db.try_failed_task(&run.id, &task, &agent, "Try a new source", None, None)
                        .unwrap();
                } else {
                    w.db.add_comment_with_tool_activity(
                        &task.id,
                        &Actor::Agent(w.ada.id.clone()),
                        "Try another source",
                        &run.id,
                    )
                    .unwrap();
                }
            }
            RunOutcome::Succeeded
        })
        .await;
        assert_eq!(w.runs().len(), 6, "{:?}", w.history());
        let items = w.db.list_inbox_items(false, now_ms()).unwrap().items;
        assert_eq!(items.len(), 1, "{items:?}");
        assert!(items[0].kind.needs_answer());
        assert_eq!(items[0].task_id.as_ref(), Some(&whole.id));
        assert_eq!(w.asking(), ["Ada"]);
        assert_eq!(w.card(&w.ada).parts.need, 1);
        assert_eq!(w.unread(), [1, 0, 0, 0]);
    }
}

#[tokio::test]
async fn a_part_that_asks_is_asked_once_in_the_chat_with_ada() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        w.give("Launch");
        let mut asked = false;
        w.until_quiet(|w, run| {
            if w.title(run) == "Text" && !std::mem::replace(&mut asked, true) {
                let question = AgentNoticeParams {
                    agent_id: run.agent_id.clone(),
                    run_id: Some(run.id.clone()),
                    task_id: run.task_id.clone(),
                    kind: AgentFlagKind::Question,
                    title: "How long?".into(),
                    body: "One page or two?".into(),
                    options: vec![],
                    wait: true,
                };
                w.db.flag_for_owner(question, now_ms()).unwrap();
            }
            w.play(run)
        })
        .await;
        assert_eq!(w.runs().len(), 5, "{:?}", w.history());
        let items = w.db.list_inbox_items(false, now_ms()).unwrap().items;
        let questions: Vec<_> = items
            .iter()
            .filter(|item| item.kind == zerohead_core::InboxItemKind::Question)
            .collect();
        assert_eq!(questions.len(), 1, "once in the Inbox");
        if w.cards() {
            assert_eq!(w.asking(), ["Ada"], "and once in the list");
            assert_eq!(w.results(&w.milo), 0, "it waits, so it is not over");
            let card = w.card(&w.ada);
            let part = &card.parts.lines[0];
            assert_eq!(part.state, ThreadState::Needs);
            assert_eq!(part.ask.as_ref().unwrap().title, "How long?");
            assert_eq!(card.parts.need, 1);
        }
        w.db.answer_inbox_item(&questions[0].id, None, Some("One."), now_ms())
            .unwrap();
        w.until_quiet(World::play).await;
        if w.cards() {
            assert!(w.asking().is_empty());
            assert_eq!(w.unread(), [1, 0, 0, 0]);
            assert_eq!(w.results(&w.ada), 1);
        }
        w.history()
    })
    .await;
    assert_eq!(
        runs[5..],
        ["Milo: Text, succeeded", "Ada: Launch, succeeded"]
    );
}

#[tokio::test]
async fn a_part_given_to_somebody_else_is_done_there() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        w.give("Launch");
        // Before Milo begins.
        let ada = w.tick().await.remove(0);
        w.play(&ada);
        w.hand_over(&w.part("Text"), &w.tom);
        w.end(&ada, RunOutcome::Succeeded).await;
        w.until_quiet(World::play).await;
        if w.cards() {
            let given = w.db.chats_showing(&w.part("Text").id).unwrap();
            assert_eq!(given.len(), 3, "Milo's, Tom's and Ada's");
            assert_eq!(w.results(&w.milo), 0);
            assert_eq!(w.results(&w.tom), 2);
            assert_eq!(w.unread(), [1, 0, 0, 0]);
        }
        w.history()
    })
    .await;
    assert!(!runs.iter().any(|run| run.starts_with("Milo")), "{runs:?}");
    assert_eq!(runs.len(), 6);
    assert_eq!(runs[5], "Ada: Launch, succeeded");
}

#[tokio::test]
async fn a_part_whose_agent_was_archived_waits_for_somebody_else() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        w.give("Launch");
        let ada = w.tick().await.remove(0);
        w.play(&ada);
        w.engine.archive_agent(&w.company.id, &w.milo.id).unwrap();
        w.end(&ada, RunOutcome::Succeeded).await;
        w.until_quiet(World::play).await;
        assert_eq!(w.runs().len(), 4, "{:?}", w.history());
        if w.cards() {
            let card = w.card(&w.ada);
            assert_eq!(card.parts.lines[0].agent_id, None);
            assert_eq!(card.parts.lines[0].state, ThreadState::Needs);
            assert_eq!(card.parts.need, 1);
        }
        w.hand_over(&w.part("Text"), &w.tom);
        w.until_quiet(World::play).await;
        if w.cards() {
            assert_eq!(w.results(&w.ada), 1);
        }
        w.history()
    })
    .await;
    assert_eq!(
        runs[4..],
        ["Tom: Text, succeeded", "Ada: Launch, succeeded"]
    );
}

#[tokio::test]
async fn a_task_from_a_chat_has_no_limit_of_twelve_runs() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        w.give("Launch");
        w.until_quiet(|w, run| {
            if w.title(run) == "Launch" && w.first(run) {
                for at in 0..15 {
                    w.hand(run, &format!("Part {at}"), &w.milo);
                }
            }
            RunOutcome::Succeeded
        })
        .await;
        if w.cards() {
            assert_eq!(w.card(&w.ada).parts.done, 15);
            assert_eq!(w.unread(), [1, 0, 0, 0]);
        }
        w.history()
    })
    .await;
    assert_eq!(runs.len(), 17);
    assert_eq!(runs[16], "Ada: Launch, succeeded");
}

#[tokio::test]
async fn a_team_s_task_goes_to_whom_its_leader_picks() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let place = TeamPlace {
            agent_id: Some(w.ada.id.clone()),
            team_id: None,
        };
        let team = w.db.create_team("Words", &place).unwrap();
        let milo = w.db.get_agent(&w.milo.id).unwrap();
        w.db.save_agent_and_team(&milo, Some(Some(&team.id)))
            .unwrap();
        // The dialog of a chat has no teams, so this one is always made in Tasks.
        let mut new = work("Launch", None, Actor::User);
        new.assignee_team_id = Some(team.id);
        let task = w.engine.create_task(&w.company.id, new).unwrap();
        w.until_quiet(|w, run| {
            if w.name(run) == "Ada" {
                let patch = TaskPatch {
                    assignee_agent_id: Some(Some(w.milo.id.clone())),
                    ..TaskPatch::default()
                };
                let by = Actor::Agent(run.agent_id.clone());
                w.engine
                    .update_task_for_tool(&w.company.id, &by, &task.id, patch, &run.id)
                    .unwrap();
            }
            RunOutcome::Succeeded
        })
        .await;
        if w.cards() {
            // He gave it to the team, and nobody goes on after Milo, so he hears it from him.
            assert_eq!((w.results(&w.ada), w.results(&w.milo)), (0, 1));
            assert_eq!(w.unread(), [0, 1, 0, 0]);
        }
        w.history()
    })
    .await;
    assert_eq!(runs, ["Ada: Launch, succeeded", "Milo: Launch, succeeded"]);
}

/// Ada's first run is going, and so are those of the two she gave parts.
async fn all_at_work(w: &World) -> (Task, Vec<Run>) {
    let task = w.give("Launch");
    let ada = w.tick().await.remove(0);
    w.play(&ada);
    let going = w.tick().await;
    assert_eq!(going.len(), 3, "{:?}", w.history());
    (task, going)
}

#[tokio::test]
async fn stop_without_the_parts_lets_them_finish_and_ada_goes_on_once() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let (_, going) = all_at_work(&w).await;
        w.engine.cancel_run(&w.company.id, &going[0].id).unwrap();
        w.ended(&going[0]).await;
        assert_eq!(
            w.db.get_run(&going[0].id).unwrap().status,
            RunStatus::Cancelled
        );
        for run in &going[1..] {
            let outcome = w.play(run);
            w.end(run, outcome).await;
        }
        w.until_quiet(World::play).await;
        w.history()
    })
    .await;
    assert_eq!(
        runs,
        [
            "Ada: Launch, cancelled",
            "Milo: Text, succeeded",
            "Nia: Pictures, succeeded",
            "Tom: Photo, succeeded",
            "Nia: Pictures, succeeded",
            "Ada: Launch, succeeded",
        ]
    );
}

#[tokio::test]
async fn stop_with_the_parts_ends_all_of_it_and_starts_nothing() {
    let runs = in_every_way(|way| async move {
        let w = World::new(way);
        let (task, going) = all_at_work(&w).await;
        // One that has not begun yet.
        w.hand(&going[2], "Photo", &w.tom);
        let stop = TaskPatch {
            status: Some(TaskStatus::Cancelled),
            include_subtasks: true,
            ..TaskPatch::default()
        };
        w.change(&task, stop);
        for run in &going {
            w.ended(run).await;
        }
        w.until_quiet(World::play).await;
        for title in ["Launch", "Text", "Pictures", "Photo"] {
            assert_eq!(w.part(title).status, TaskStatus::Cancelled, "{title}");
        }
        assert!(w.db.pending_wakeups().unwrap().is_empty());
        if w.cards() {
            let ended = w.card(&w.ada).ended;
            assert_eq!(ended, Some(zerohead_core::TaskEnd::Stopped));
            assert_eq!(w.unread(), [0, 0, 0, 0], "he did it himself");
            assert_eq!(w.results(&w.tom), 1);
        }
        // It can be opened again, and then Ada runs once.
        let again = TaskPatch {
            status: Some(TaskStatus::Todo),
            ..TaskPatch::default()
        };
        w.change(&task, again);
        w.until_quiet(|_, _| RunOutcome::Succeeded).await;
        w.history()
    })
    .await;
    assert_eq!(
        runs,
        [
            "Ada: Launch, cancelled",
            "Milo: Text, cancelled",
            "Nia: Pictures, cancelled",
            "Ada: Launch, succeeded",
        ]
    );
}

#[tokio::test]
async fn an_agent_cannot_stop_a_whole_tree() {
    let w = World::new(Way::InChat);
    let (task, going) = all_at_work(&w).await;
    let stop = TaskPatch {
        status: Some(TaskStatus::Cancelled),
        include_subtasks: true,
        ..TaskPatch::default()
    };
    let by = Actor::Agent(w.ada.id.clone());
    let refused =
        w.engine
            .update_task_for_tool(&w.company.id, &by, &task.id, stop.clone(), &going[0].id);
    assert!(refused.is_err());
    assert!(
        w.engine
            .update_task(&w.company.id, &by, &task.id, stop)
            .is_err()
    );
    assert_eq!(w.part("Text").status, w.part("Pictures").status);
    assert!(!w.part("Text").status.is_closed());
}
