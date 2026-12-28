-- One emoji of the owner on a bot's reply, and one of the bot on an owner's message (plan 51 §4.3).
-- It is no entry: it counts as nothing unread and starts no run.
CREATE TABLE bot_chat_reactions (
    chat_task_id TEXT NOT NULL,
    seq          INTEGER NOT NULL,
    who          TEXT NOT NULL CHECK (who IN ('owner', 'bot')),
    emoji        TEXT NOT NULL,
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (chat_task_id, seq, who),
    FOREIGN KEY (chat_task_id, seq) REFERENCES bot_chat_entries(chat_task_id, seq) ON DELETE CASCADE
) WITHOUT ROWID;
