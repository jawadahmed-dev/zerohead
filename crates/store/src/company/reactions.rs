//! Emojis on the messages of a chat (`plan/51` §4.3). The owner puts one on a reply of the bot, and
//! the bot one on a message of the owner. Neither wakes anybody. The bot is told of the owner's
//! with its next reply.

use rusqlite::{Connection, OptionalExtension, params};
use zerohead_core::{BotEntryKind, BotReaction, ReactionBy, RunId, TaskId, enum_str, one_emoji};

use super::CompanyDb;
use super::bot_chats::{BotChat, chat_in};
use crate::db::{get_enum, get_id};
use crate::{Result, StoreError};

/// How many new reactions a run is told of.
const TOLD: usize = 10;

pub(super) fn of_entry(conn: &Connection, chat: &TaskId, seq: i64) -> Result<Vec<BotReaction>> {
    let mut statement = conn.prepare_cached(
        "SELECT who, emoji, created_at FROM bot_chat_reactions
         WHERE chat_task_id = ?1 AND seq = ?2 ORDER BY created_at, who",
    )?;
    let rows = statement.query_map(params![chat.as_str(), seq], |row| {
        Ok(BotReaction {
            by: get_enum(row, "who")?,
            emoji: row.get("emoji")?,
            at: row.get("created_at")?,
        })
    })?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

/// The places of the replies the owner reacted to since the bot last answered here, oldest first.
/// A run that failed told nobody of them, so they are told again.
pub(super) fn new_of_owner(conn: &Connection, chat: &BotChat, run: &RunId) -> Result<Vec<i64>> {
    let mut statement = conn.prepare_cached(
        "SELECT x.seq FROM bot_chat_reactions x
         JOIN bot_chat_entries e ON e.chat_task_id = x.chat_task_id AND e.seq = x.seq
         WHERE x.chat_task_id = ?1 AND x.who = 'owner' AND e.generation = ?2 AND e.seq > ?3
           AND x.created_at > coalesce((SELECT max(created_at) FROM runs WHERE task_id = ?1
               AND id != ?4 AND status = 'succeeded' AND purpose IS NOT 'summary'), 0)
         ORDER BY x.created_at DESC LIMIT ?5",
    )?;
    let rows = statement.query_map(
        params![
            chat.task_id.as_str(),
            chat.generation,
            chat.context_from_seq,
            run.as_str(),
            TOLD as i64
        ],
        |row| row.get(0),
    )?;
    let mut seqs = rows.collect::<rusqlite::Result<Vec<_>>>()?;
    seqs.reverse();
    Ok(seqs)
}

/// Puts the emoji there in place of the one before, or takes it away.
fn put(
    conn: &Connection,
    chat: &TaskId,
    seq: i64,
    by: ReactionBy,
    emoji: Option<&str>,
    now: i64,
) -> Result<()> {
    let emoji = emoji
        .map(|text| {
            one_emoji(text)
                .ok_or_else(|| StoreError::Invalid("A reaction is exactly one emoji.".into()))
        })
        .transpose()?;
    let kind: Option<BotEntryKind> = conn
        .query_row(
            "SELECT kind FROM bot_chat_entries WHERE chat_task_id = ?1 AND seq = ?2",
            params![chat.as_str(), seq],
            |row| get_enum(row, "kind"),
        )
        .optional()?;
    let (wanted, refusal) = match by {
        ReactionBy::Owner => (BotEntryKind::Reply, "You can react to a bot's replies."),
        ReactionBy::Bot => (
            BotEntryKind::Owner,
            "You can react to the owner's messages.",
        ),
    };
    match kind {
        None => return Err(StoreError::NotFound(format!("message {seq}"))),
        Some(kind) if kind != wanted => return Err(StoreError::Invalid(refusal.into())),
        Some(_) => {}
    }
    match emoji {
        Some(emoji) => conn.execute(
            "INSERT INTO bot_chat_reactions (chat_task_id, seq, who, emoji, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT DO UPDATE SET emoji = excluded.emoji, created_at = excluded.created_at
             WHERE emoji != excluded.emoji",
            params![chat.as_str(), seq, enum_str(&by), emoji, now],
        )?,
        None => conn.execute(
            "DELETE FROM bot_chat_reactions WHERE chat_task_id = ?1 AND seq = ?2 AND who = ?3",
            params![chat.as_str(), seq, enum_str(&by)],
        )?,
    };
    Ok(())
}

impl CompanyDb {
    /// The owner's emoji on a reply, or none any more. Returns every reaction the reply has.
    pub fn react_as_owner(
        &self,
        chat: &TaskId,
        seq: i64,
        emoji: Option<&str>,
    ) -> Result<Vec<BotReaction>> {
        self.chat_tx(|tx, now| {
            chat_in(tx, chat)?;
            put(tx, chat, seq, ReactionBy::Owner, emoji, now)?;
            of_entry(tx, chat, seq)
        })
    }

    /// The emoji of the bot whose run this is, on a message this run was given. Without a place:
    /// the newest message it answers. Returns the chat and the place.
    pub fn react_as_bot(
        &self,
        run: &RunId,
        seq: Option<i64>,
        emoji: Option<&str>,
    ) -> Result<(BotChat, i64)> {
        self.chat_tx(|tx, now| {
            let found = tx
                .query_row(
                    "SELECT c.task_id, coalesce(r.chat_through_seq, c.last_seq) AS through
                     FROM runs r JOIN bot_chats c ON c.task_id = r.task_id
                         AND c.agent_id = r.agent_id
                     WHERE r.id = ?1 AND r.status = 'running' AND c.deleted_at IS NULL
                       AND coalesce(r.origin_chat_epoch, c.epoch) = c.epoch
                       AND coalesce(r.origin_chat_generation, c.generation) = c.generation",
                    [run.as_str()],
                    |row| {
                        Ok((
                            get_id::<TaskId>(row, "task_id")?,
                            row.get::<_, i64>("through")?,
                        ))
                    },
                )
                .optional()?;
            let Some((id, through)) = found else {
                return Err(StoreError::Conflict(
                    "This conversation was started fresh or ended.".into(),
                ));
            };
            let chat = chat_in(tx, &id)?;
            let seq: Option<i64> = tx.query_row(
                "SELECT max(e.seq) FROM bot_chat_entries e
                 WHERE e.chat_task_id = ?1 AND e.kind = 'owner' AND e.generation = ?2
                   AND e.seq > ?3 AND e.seq <= ?4 AND (?5 IS NULL OR e.seq = ?5)",
                params![
                    id.as_str(),
                    chat.generation,
                    chat.context_from_seq,
                    through,
                    seq
                ],
                |row| row.get(0),
            )?;
            let seq = seq.ok_or_else(|| {
                StoreError::NotFound("message of the owner with this number".into())
            })?;
            put(tx, &id, seq, ReactionBy::Bot, emoji, now)?;
            Ok((chat, seq))
        })
    }
}
