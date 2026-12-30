/** Password limits live in D1, shared across isolates. All comparisons are made by the
 * statement reserving the attempt; a successful operation returns its own place. */
import { APIError } from "better-auth/api";
import { hmacSha256Hex } from "../crypto/encoding.js";
import { bump } from "../db/attempts.js";
import { addressKey } from "../email/limits.js";
import type { Env } from "../env.js";

const DAY = 86_400_000;
export const LOGIN_NETWORK_LIFE = 90 * DAY;

export async function networkOf(env: Env, ip: string | undefined) {
  if (!ip || ip === "unknown") return null;
  return addressKey(env, "password-network", ip);
}

export async function rememberNetwork(db: D1Database, user: string, network: string | null, now = Date.now(), version?: number) {
  if (!network) return;
  await db.batch([
    db.prepare(`INSERT OR REPLACE INTO sign_in_networks (user_id, network, seen_at) SELECT ?1, ?2, ?3
      WHERE ?4 IS NULL OR EXISTS (SELECT 1 FROM user WHERE id = ?1 AND password_version = ?4)`)
      .bind(user, network, now, version ?? null),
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

// For each rolling window the Nth latest expiry is when a new attempt fits. A
// reservation that never finished counts for one minute, even for a daily limit.
type Window = [where: string, duration: number, max: number];
const PAIR: Window[] = [["network = ?2 AND address = ?3", 900_000, 10], ["network = ?2 AND address = ?3", DAY, 30]];
const UNKNOWN: Window[] = [["network = ?2", 600_000, 20], ["network = ?2", DAY, 100],
  ["address = ?3 AND unknown_network = 1", DAY, 100]];

async function reserve(db: D1Database, network: string | null, address: string, unknown: boolean, windows: Window[]) {
  const id = crypto.randomUUID(), now = Date.now();
  const cutoffs = windows.map(([where, duration, max]) => `coalesce((SELECT at + CASE WHEN pending = 1 THEN 60000 ELSE ${duration} END AS until
    FROM password_attempts WHERE ${where} AND at > ?1 - ${duration} AND (pending = 0 OR at > ?1 - 60000)
    ORDER BY until DESC LIMIT 1 OFFSET ${max - 1}), 0)`);
  const retry = `max(0, ${cutoffs.join(", ")})`;
  const saved = await db.prepare(`INSERT INTO password_attempts (id, network, address, unknown_network, at, pending)
    SELECT ?4, ?2, ?3, ?5, ?1, 1 WHERE ${retry} <= ?1`)
    .bind(now, network, address, id, Number(unknown)).run().catch(async error => {
      // The insert may have committed even if its answer was lost.
      await settleAttempt(db, id, false).catch(() => undefined);
      throw error;
    });
  if (!saved.meta.changes) {
    const until = await db.prepare(`SELECT ${retry} AS until`).bind(now, network, address).first<number>("until");
    limited(Math.max(1, Math.ceil(((until ?? now) - Date.now()) / 1000)));
  }
  return id;
}

export async function settleAttempt(db: D1Database, id: string, wrong: boolean) {
  const sql = wrong ? `UPDATE password_attempts SET pending = 0 WHERE id = ? AND pending = 1`
    : `DELETE FROM password_attempts WHERE id = ? AND pending = 1`;
  await db.prepare(sql).bind(id).run();
}

/** What the attempts at an email address are counted under. */
export function signInAddress(env: Env, email: string) {
  return hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${email}`);
}

/** Each sign-up costs a password hash, also one that is refused. A whole mobile network can stand
 * behind one address, so the numbers are generous. */
export async function limitSignUps(env: Env, ip: string | undefined) {
  const network = await networkOf(env, ip);
  if (!network) return;
  const now = Date.now();
  for (const [name, duration, max] of [["hour", 3_600_000, 20], ["day", DAY, 60]] as const) {
    const { count, retryAfterMs } = await bump(env.DB, `account:sign-up:${name}:${network}`, now, duration);
    if (count > max) limited(Math.max(1, Math.ceil(retryAfterMs / 1000)));
  }
}

export async function reserveLogin(env: Env, ip: string | undefined, rawEmail: unknown) {
  const email = typeof rawEmail === "string" ? rawEmail.trim().toLowerCase() : "";
  const db = env.DB, now = Date.now();
  const network = await networkOf(env, ip);
  const address = await signInAddress(env, email);
  const user = await db.prepare(`SELECT id, password_version FROM user WHERE email = ?`).bind(email)
    .first<{ id: string; password_version: number }>();
  const known = user && await knownNetwork(db, user.id, network, now);
  const id = await reserve(db, network ?? "unknown", address, !known, known ? PAIR : [...PAIR, ...UNKNOWN]);
  return { id, network, version: user?.password_version ?? 0, userId: user?.id };
}

export async function reserveChange(env: Env, user: string) {
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-change:${user}`);
  return reserve(env.DB, null, address, false, [["network IS ?2 AND address = ?3", 900_000, 5]]);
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
  await rememberNetwork(db, session.userId, login.network, Date.now(), login.version);
}
