/** Password limits live in D1, shared across isolates. All comparisons are made by the
 * statement reserving the attempt; a successful operation returns its own place. */
import { APIError } from "better-auth/api";
import { hmacSha256Hex } from "../crypto/encoding.js";
import { addressKey } from "../email/limits.js";
import type { Env } from "../env.js";

const DAY = 86_400_000;
export const LOGIN_NETWORK_LIFE = 90 * DAY;

export async function networkOf(env: Env, ip: string | undefined) {
  if (!ip || ip === "unknown") return null;
  return addressKey(env, "password-network", ip);
}

export async function rememberNetwork(db: D1Database, user: string, network: string | null, now = Date.now()) {
  if (!network) return;
  await db.batch([
    db.prepare(`INSERT OR REPLACE INTO sign_in_networks (user_id, network, seen_at) VALUES (?, ?, ?)`)
      .bind(user, network, now),
    db.prepare(`DELETE FROM sign_in_networks WHERE rowid IN (SELECT rowid FROM sign_in_networks
      WHERE user_id = ? ORDER BY seen_at DESC, rowid DESC LIMIT -1 OFFSET 10)`).bind(user),
  ]);
}

export function knownNetwork(db: D1Database, user: string, network: string | null, now: number) {
  return db.prepare(`SELECT 1 FROM sign_in_networks WHERE user_id = ? AND network = ? AND seen_at > ?`)
    .bind(user, network, now - LOGIN_NETWORK_LIFE).first();
}

function limited(seconds: number): never {
  throw new APIError("TOO_MANY_REQUESTS", { message: "Too many attempts. Try again later." },
    { "Retry-After": String(seconds) });
}

export async function reserveLogin(env: Env, ip: string | undefined, rawEmail: unknown) {
  const email = typeof rawEmail === "string" ? rawEmail.trim().toLowerCase() : "";
  const db = env.DB, now = Date.now(), id = crypto.randomUUID();
  const network = await networkOf(env, ip);
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${email}`);
  const user = await db.prepare(`SELECT id, password_version FROM user WHERE email = ?`).bind(email)
    .first<{ id: string; password_version: number }>();
  const known = user && await knownNetwork(db, user.id, network, now);
  const row = await db.prepare(`INSERT INTO password_attempts (id, network, address, unknown_network, at)
    SELECT ?1, ?2, ?3, ?4, ?5 WHERE
      (SELECT count(*) FROM password_attempts WHERE network = ?2 AND at > ?6) < 20
      AND (SELECT count(*) FROM password_attempts WHERE network = ?2 AND at > ?7) < 100
      AND (SELECT count(*) FROM password_attempts WHERE network = ?2 AND address = ?3 AND at > ?8) < 10
      AND (SELECT count(*) FROM password_attempts WHERE network = ?2 AND address = ?3 AND at > ?7) < 30
      AND (?4 = 0 OR (SELECT count(*) FROM password_attempts WHERE address = ?3 AND unknown_network = 1 AND at > ?7) < 100)`)
    .bind(id, network ?? "unknown", address, known ? 0 : 1, now, now - 600_000, now - DAY, now - 900_000).run();
  if (!row.meta.changes) limited(600);
  return { id, network, version: user?.password_version ?? 0, userId: user?.id };
}

export async function reserveChange(env: Env, user: string) {
  const id = crypto.randomUUID(), now = Date.now();
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-change:${user}`);
  const row = await env.DB.prepare(`INSERT INTO password_attempts (id, address, unknown_network, at)
    SELECT ?1, ?2, 0, ?3 WHERE (SELECT count(*) FROM password_attempts
      WHERE network IS NULL AND address = ?2 AND at > ?4) < 5`).bind(id, address, now, now - 900_000).run();
  if (!row.meta.changes) limited(900);
  return id;
}

export async function finishLogin(db: D1Database, login: Awaited<ReturnType<typeof reserveLogin>>,
  session: { id: string; userId: string }) {
  const [marked] = await db.batch([
    db.prepare(`UPDATE session SET direct_sign_in = 1 WHERE id = ? AND userId = ?
      AND EXISTS (SELECT 1 FROM user WHERE id = ? AND password_version = ?)`)
      .bind(session.id, login.userId ?? null, session.userId, login.version),
    db.prepare(`DELETE FROM session WHERE id = ? AND direct_sign_in = 0`).bind(session.id),
    db.prepare(`DELETE FROM password_attempts WHERE id = ?`).bind(login.id),
  ]);
  if (!marked!.meta.changes) throw new APIError("UNAUTHORIZED", { message: "Sign in again" });
  await rememberNetwork(db, session.userId, login.network);
}
