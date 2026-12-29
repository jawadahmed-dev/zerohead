import { base64UrlEncode, constantTimeEqual, utf8Encode } from "../crypto/encoding.js";
import { ConnectError } from "../errors.js";
import type { Change } from "./store.js";
import { parseEntry } from "./entry.js";

/** No later entry goes to a removed host. Keep one copy per prefix, including across restart. */
export function keepPrefix(change: Change, computer: string, number: number) {
  change.write(`INSERT OR IGNORE INTO trust_history (list_id, number, hash, bytes)
    SELECT list_id, number, hash, bytes FROM trust_entries WHERE user_id = ? AND number <= ?`, change.user, number);
  change.write(`INSERT INTO trust_revoked (credential_hash, kind, user_id, list_id, through_number, expires_at)
    SELECT credential_hash, 'computer', user_id, (SELECT list_id FROM trust_heads WHERE user_id = ?), ?, ?
    FROM computers WHERE user_id = ? AND id = ?`, change.user, number, Date.now() + 400 * 86_400_000, change.user, computer);
}

export const PRUNE = `DELETE FROM trust_history WHERE NOT EXISTS (SELECT 1 FROM trust_revoked
  WHERE list_id = trust_history.list_id AND through_number >= trust_history.number)
  AND NOT EXISTS (SELECT 1 FROM trust_closed c JOIN trust_revoked r ON r.closure = c.id
    WHERE c.list_id = trust_history.list_id AND r.needs_close = 1)`;

export async function readRevoked(db: D1Database, hash: string, after: number, kind: "computer" | "device") {
  const row = await db.prepare(`SELECT r.credential_hash, r.through_number, r.list_id, r.closure, r.needs_close,
    c.list_id AS closed_list, c.number, c.entry FROM trust_revoked r LEFT JOIN trust_closed c ON c.id = r.closure
    WHERE r.credential_hash = ? AND r.kind = ? AND r.expires_at > ?`).bind(hash, kind, Date.now())
    .first<{ credential_hash: string; through_number: number | null; list_id: string | null; closure: string | null;
      needs_close: number; closed_list: string | null; number: number | null; entry: number[] | null }>();
  if (!row || !constantTimeEqual(utf8Encode(hash), utf8Encode(row.credential_hash))) {
    throw new ConnectError(401, "unauthenticated", "A valid credential is required");
  }
  // A prefix retained for a different computer is not part of an unsigned deletion.
  const id = row.list_id ?? (row.entry ? row.closed_list : null);
  const end = row.through_number ?? ((row.number ?? 0) - 1);
  const page = await db.prepare(`SELECT bytes FROM trust_history WHERE list_id = ? AND number > ? AND number <= ?
    ORDER BY number LIMIT 201`).bind(id, after, end).all<{ bytes: number[] }>();
  const encoded = page.results.map(r => base64UrlEncode(new Uint8Array(r.bytes)));
  if (row.through_number !== null) {
    const [start, last] = await db.batch<Record<string, unknown>>([
      db.prepare(`SELECT bytes FROM trust_history WHERE list_id = ? AND number = 0`).bind(id),
      db.prepare(`SELECT hash FROM trust_history WHERE list_id = ? AND number = ?`).bind(id, end),
    ]);
    const first = await parseEntry(new Uint8Array(start!.results[0]!.bytes as number[]));
    if (first.body.kind !== "start") throw new Error("Missing start");
    return { account_id: first.body.accountId, list: { id, head: last!.results[0]!.hash, count: end + 1 },
      entries: encoded.slice(0, 200), more: encoded.length > 200, restart: null, deletion: null };
  }
  if (row.closure) {
    if (row.entry && row.number !== null && after < row.number) encoded.push(base64UrlEncode(new Uint8Array(row.entry)));
    if (row.needs_close && after === row.number) {
      await db.batch([
        db.prepare(`UPDATE trust_revoked SET needs_close = 0 WHERE credential_hash = ?`).bind(hash),
        db.prepare(`${PRUNE} AND list_id = ?`).bind(id),
      ]);
    }
    throw new ConnectError(410, "account_closed", "This account was deleted", { entries: encoded.slice(0, 200), more: encoded.length > 200 });
  }
  throw new ConnectError(401, "unauthenticated", "A valid credential is required");
}
