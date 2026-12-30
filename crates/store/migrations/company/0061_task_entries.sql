-- Every task of a bot in its main chat (plan 63 §3): one card for the task, and one result for each
-- time it ends. `task_entries.rs` is the only writer besides the triggers below.
--
-- Only a failed turn or an explicit go_on_in_chat asks for a reply when the result is written.

-- One row for each task made from now on. A task from before has none, so it never gets a card.
-- `due`: something about it changed and nobody has looked yet. Whatever changes a task looks in its
-- own transaction, and the scheduler's pass looks at what is left.
-- `thread_id`: the owner made it in this thread, so it is told there and nowhere else. Otherwise it
-- is told in the main chat of the bot that has it.
CREATE TABLE task_marks (
    task_id   TEXT PRIMARY KEY REFERENCES tasks(id) ON DELETE CASCADE,
    due       INTEGER NOT NULL DEFAULT 1 CHECK (due IN (0, 1)),
    thread_id TEXT REFERENCES bot_chats(task_id)
) WITHOUT ROWID;

-- What the press that made a task stood for. A task the owner made in a chat has `seq` 0, because no
-- message of it was quoted.
ALTER TABLE chat_tasks ADD COLUMN payload TEXT;
CREATE INDEX task_marks_due ON task_marks (task_id) WHERE due = 1;

-- A task and a bot that has it, or had it.
-- `state`:
--   open    it is not over. Waiting for the owner, for money or for its turn is not an end.
--   over    it ended, and `task_ends` has how.
--   given   the task went to somebody else.
-- `turn` goes up each time it begins again, and each turn ends once. `after_run_id` is the newest
-- run of the turns before.
CREATE TABLE task_cards (
    task_id      TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    agent_id     TEXT NOT NULL REFERENCES agents(id),
    state        TEXT NOT NULL DEFAULT 'open' CHECK (state IN ('open', 'over', 'given')),
    turn         INTEGER NOT NULL DEFAULT 1,
    after_run_id TEXT,
    began_at     INTEGER NOT NULL,
    wish_run     TEXT,
    wish_why     TEXT,
    wish_epoch   INTEGER,
    wish_generation INTEGER,
    PRIMARY KEY (task_id, agent_id)
) WITHOUT ROWID;

-- One end of a task. `run_id` is the last run of that turn. `seq` is the place of the result in the
-- chat, and empty when the routine's "Tell me" says that nothing is told.
-- Results of one routine that follow each other without a message between them are one entry:
-- `earlier` is how many came before it, from the place `earlier_from` on.
-- `counts_in`: a part that needs the owner counts as unread there, in the chat of the agent he gave
-- the whole to, and not in the chat it stands in.
CREATE TABLE task_ends (
    task_id      TEXT NOT NULL,
    agent_id     TEXT NOT NULL,
    turn         INTEGER NOT NULL,
    chat_id      TEXT NOT NULL REFERENCES bot_chats(task_id) ON DELETE CASCADE,
    seq          INTEGER,
    ended        TEXT NOT NULL CHECK (ended IN ('done', 'review', 'failed', 'stopped')),
    run_id       TEXT,
    routine_id   TEXT,
    earlier      INTEGER NOT NULL DEFAULT 0,
    earlier_from INTEGER,
    counts_in    TEXT,
    read_at      INTEGER,
    ended_at     INTEGER NOT NULL,
    -- Frozen when the reply is queued: NULL for no reply, empty for a failure without a wish.
    go_on_why    TEXT,
    PRIMARY KEY (task_id, agent_id, turn),
    FOREIGN KEY (task_id, agent_id) REFERENCES task_cards (task_id, agent_id) ON DELETE CASCADE
) WITHOUT ROWID;
CREATE UNIQUE INDEX task_ends_place ON task_ends (chat_id, seq) WHERE seq IS NOT NULL;
CREATE INDEX task_ends_run ON task_ends (run_id) WHERE run_id IS NOT NULL;
CREATE INDEX task_ends_replies ON task_ends (ended_at) WHERE go_on_why IS NOT NULL AND read_at IS NULL;
CREATE INDEX task_ends_counts ON task_ends (counts_in) WHERE counts_in IS NOT NULL AND read_at IS NULL;
-- The parts of a task are looked for by it.
CREATE INDEX tasks_parent ON tasks (parent_task_id) WHERE parent_task_id IS NOT NULL;

-- A failed part waits for its siblings. A single input of the parent can take several such
-- failures. Keep the receipt independently of cards, including for work from before the migration.
CREATE TABLE part_failures (
    run_id TEXT PRIMARY KEY REFERENCES runs(id) ON DELETE CASCADE,
    task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    parent_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    low_trust INTEGER NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('waiting','sent','owner','closed')),
    delivery TEXT,
    asked_on TEXT
) WITHOUT ROWID;
CREATE INDEX part_failures_open ON part_failures(state,parent_id) WHERE state!='closed';
CREATE INDEX part_failures_sent ON part_failures(delivery);
CREATE INDEX part_failures_task ON part_failures(task_id);

-- One try of this failed run, also for a part inside a thread that has no card of its own.
CREATE TABLE task_tries (
    run_id TEXT PRIMARY KEY REFERENCES runs(id) ON DELETE CASCADE,
    note TEXT NOT NULL,
    model TEXT,
    effort TEXT
) WITHOUT ROWID;
CREATE INDEX task_ends_routine ON task_ends (chat_id, routine_id, seq)
    WHERE routine_id IS NOT NULL AND seq IS NOT NULL;

CREATE TRIGGER task_mark_made AFTER INSERT ON tasks WHEN NEW.kind != 'chat'
BEGIN
    INSERT INTO task_marks (task_id) VALUES (NEW.id);
END;

-- The end of a part can be the end of the whole, so its parent is marked too.
CREATE TRIGGER task_mark_changed AFTER UPDATE OF status, assignee_agent_id, kind, origin_chat_id ON tasks
WHEN NEW.status IS NOT OLD.status OR NEW.assignee_agent_id IS NOT OLD.assignee_agent_id
    OR NEW.kind IS NOT OLD.kind OR NEW.origin_chat_id IS NOT OLD.origin_chat_id
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id IN (NEW.id, NEW.parent_task_id) AND due = 0;
END;

CREATE TRIGGER task_mark_run AFTER UPDATE OF status ON runs
WHEN NEW.task_id IS NOT NULL AND NEW.status IS NOT OLD.status
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_woken AFTER INSERT ON wakeups WHEN NEW.task_id IS NOT NULL
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_wakeup AFTER UPDATE OF status ON wakeups
WHEN NEW.task_id IS NOT NULL AND NEW.status IS NOT OLD.status
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_asked AFTER INSERT ON approvals WHEN NEW.task_id IS NOT NULL
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_decided AFTER UPDATE OF status ON approvals
WHEN NEW.task_id IS NOT NULL AND NEW.status IS NOT OLD.status
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_item AFTER INSERT ON inbox_items WHEN NEW.task_id IS NOT NULL
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;

CREATE TRIGGER task_mark_item_closed AFTER UPDATE OF done_at ON inbox_items
WHEN NEW.task_id IS NOT NULL AND (NEW.done_at IS NULL) != (OLD.done_at IS NULL)
BEGIN
    UPDATE task_marks SET due = 1 WHERE task_id = NEW.task_id AND due = 0;
END;
