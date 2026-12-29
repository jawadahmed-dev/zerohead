-- WhatsApp messages that came while something held the agents (`agent_holds`). The service was told
-- that they arrived, so here is the only place where they are. Each goes as soon as it was handled,
-- after the hold. They are for the computer they came to: a saved file and restored data have none.

CREATE TABLE chat_kept_hooks (
    id          INTEGER PRIMARY KEY,
    -- As WhatsApp sent it, after its signature was checked.
    body        BLOB NOT NULL,
    received_at INTEGER NOT NULL
);
