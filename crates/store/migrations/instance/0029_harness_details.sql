-- What is kept about an agent tool besides its connection (plan 61 §16): what it said it can do at
-- the check it was connected with, and for a program the owner named by its path the name it gives
-- itself and what he wrote behind the path. Kept after Disconnect, like the path.

CREATE TABLE harness_details (
    harness   TEXT PRIMARY KEY,
    -- A JSON list of words. Never anything secret: a value for the program goes into the agent's env.
    args      TEXT NOT NULL DEFAULT '[]',
    name      TEXT,
    abilities TEXT
);
