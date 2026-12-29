-- Steps that follow each other (plan 59). A routine or a trigger names who does what after its
-- task, as a JSON list of {agent_id, instructions}. The list is part of what the owner agreed to,
-- so a change of it counts as a new revision like every other line.
ALTER TABLE routines ADD COLUMN steps TEXT NOT NULL DEFAULT '[]';
ALTER TABLE triggers ADD COLUMN steps TEXT NOT NULL DEFAULT '[]';

DROP TRIGGER routine_revision;
CREATE TRIGGER routine_revision AFTER UPDATE OF title,instructions,agent_id,kind,at_minute,days,every_hours,time_zone,anchor_at,paused,notify,steps ON routines
BEGIN
    UPDATE routines SET authority_revision=authority_revision+1 WHERE id=NEW.id;
END;
DROP TRIGGER trigger_revision;
CREATE TRIGGER trigger_revision AFTER UPDATE OF connector_id,slug,config,rule,agent_id,template,per_hour,per_day,resume,paused,steps ON triggers
BEGIN
    UPDATE triggers SET authority_revision=authority_revision+1 WHERE id=NEW.id;
END;

-- One due time, one press of Run now, or one event, that goes through several steps. The steps are
-- kept as they were when it began.
CREATE TABLE occasions (
    id           TEXT PRIMARY KEY,
    routine_id   TEXT REFERENCES routines (id) ON DELETE SET NULL,
    trigger_id   TEXT REFERENCES triggers (id) ON DELETE SET NULL,
    title        TEXT NOT NULL,
    state        TEXT NOT NULL CHECK (state IN ('open', 'done', 'stopped')),
    -- The step it is at: the last one that has a task. It only goes up, by one, and only here.
    position     INTEGER NOT NULL DEFAULT 0 CHECK (position BETWEEN 0 AND 5),
    -- Why it stopped: a fixed word for the rules, and words for the owner.
    cause        TEXT,
    why          TEXT,
    created_at   INTEGER NOT NULL,
    updated_at   INTEGER NOT NULL
);
-- At most one is open for each routine and each trigger.
CREATE UNIQUE INDEX one_open_routine_occasion ON occasions (routine_id)
    WHERE state = 'open' AND routine_id IS NOT NULL;
CREATE UNIQUE INDEX one_open_trigger_occasion ON occasions (trigger_id)
    WHERE state = 'open' AND trigger_id IS NOT NULL;
CREATE INDEX occasions_of_routine ON occasions (routine_id, created_at);
CREATE INDEX occasions_of_trigger ON occasions (trigger_id, created_at);
CREATE INDEX open_occasions ON occasions (id) WHERE state = 'open';

CREATE TABLE occasion_steps (
    occasion_id  TEXT NOT NULL REFERENCES occasions (id) ON DELETE CASCADE,
    -- 0 is the routine's or the trigger's own task.
    position     INTEGER NOT NULL CHECK (position BETWEEN 0 AND 5),
    agent_id     TEXT NOT NULL,
    instructions TEXT NOT NULL,
    task_id      TEXT UNIQUE REFERENCES tasks (id) ON DELETE SET NULL,
    PRIMARY KEY (occasion_id, position)
) WITHOUT ROWID;

-- What the apps are told next: an occasion that changed, and the task that was made for it. A step
-- can start inside any change that closes a task, so whoever made that change does not know it.
CREATE TABLE changed_occasions (
    occasion_id  TEXT NOT NULL,
    task_id      TEXT NOT NULL DEFAULT '',
    PRIMARY KEY (occasion_id, task_id)
) WITHOUT ROWID;
