-- The account this server belongs to, the signed list of its devices and computers
-- (connect/PROTOCOL.md section 17), and what keeps agents from starting (plan/61).

-- Belongs to the data and goes with it to another computer. The row is made on first use, not
-- here, so that no two installs share one.
CREATE TABLE server_identity (
    one       INTEGER PRIMARY KEY CHECK (one = 1),
    server_id TEXT NOT NULL,
    epoch     INTEGER NOT NULL CHECK (epoch >= 1)
);

-- At most one row. The credential and the private key are not here (connect-link.json).
CREATE TABLE account (
    one            INTEGER PRIMARY KEY CHECK (one = 1),
    state          TEXT NOT NULL CHECK (state IN ('attached', 'removed', 'closed')),
    service        TEXT NOT NULL,
    account_id     TEXT NOT NULL,
    email          TEXT NOT NULL,
    computer_id    TEXT NOT NULL,
    list_id        TEXT NOT NULL,
    -- Another list the service has for the account. Nobody signed that, so it is only shown.
    other_list     TEXT,
    created_at     INTEGER NOT NULL,
    updated_at     INTEGER NOT NULL
);

-- This server had a list, and which one. Written when it takes one, and never deleted: not by
-- signing out, a removal or the end of the account, and it goes with the data to another computer.
-- With a row here a valid pass alone never opens anything again.
CREATE TABLE had_list (
    one        INTEGER PRIMARY KEY CHECK (one = 1),
    account_id TEXT NOT NULL,
    list_id    TEXT NOT NULL
);

-- The newest entry of that list seen here, the newest one of the version a person chose last
-- (whoever could not approve in that one begins no further version), and the other account and list
-- that a person at the computer accepted in place of this one (`accepted_*`).
CREATE TABLE account_last (
    one              INTEGER PRIMARY KEY CHECK (one = 1),
    head             TEXT,
    chosen_head      TEXT,
    accepted_account TEXT,
    accepted_list    TEXT
);

-- The entries of the list, as they were signed.
CREATE TABLE trust_entries (
    number     INTEGER PRIMARY KEY,
    entry      BLOB NOT NULL,
    created_at INTEGER NOT NULL
);

-- Another version of the list, from the place on where it differs. While it is here, a person at
-- the computer has to choose.
CREATE TABLE trust_branch (
    number     INTEGER PRIMARY KEY,
    entry      BLOB NOT NULL,
    created_at INTEGER NOT NULL
);

-- The first entry of each version that was not chosen, so that nobody asks about it again.
CREATE TABLE trust_rejected (
    hash TEXT PRIMARY KEY
);

-- While there is a row, no agent starts.
CREATE TABLE agent_holds (
    reason TEXT PRIMARY KEY,
    since  INTEGER NOT NULL,
    detail TEXT
);

-- The agreement key of a device that came in through a list. Such a device is never one "from
-- before", also not after its list is gone.
ALTER TABLE connect_devices ADD COLUMN listed_key BLOB;
-- The key of a device this computer knew when it took its first list. It goes on working. Set at
-- that moment only, and from then on only taken away.
ALTER TABLE connect_devices ADD COLUMN before_key BLOB;
