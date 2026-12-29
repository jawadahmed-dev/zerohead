/** Start again and delete account (PROTOCOL.md §18.6–7). A wait's random ID guards
 * execution: a cancellation or a newer request wins over an old cron read. */
import { codeAllowance, digits, letter } from "../account/codes.js";
import { CODE_TRIES, createAuth, randomDigits } from "../auth.js";
import { hexDecode, hmacSha256Hex, sha256Hex, toArrayBuffer } from "../crypto/encoding.js";
import { callResend, mailSettings, ok, type ResendFetch } from "../email/send.js";
import type { Env } from "../env.js";
import { ConnectError } from "../errors.js";
import { accountDevice, bearer, bytes, DAY, digest, equal, invalid, session, TEN_MINUTES, type Ctx } from "./access.js";
import { parseEntry, TrustError } from "./entry.js";
import { TrustList } from "./list.js";
import { PRUNE } from "./history.js";
import { disconnect, emailNotice } from "./notify.js";
import { Change, checkNext, checkOwner, current, moved, notHere, refused, summary, verified } from "./store.js";

type Kind = "restart" | "delete";
type Wait = { user_id: string; id: string; kind: Kind; at: number; asked_at: number;
  asking_session: string | null; first_start: number; entry: number[] | null; credential_hash: string | null };
const RESTART_DELAY = 7 * DAY;
type User = { id: string; email: string };

function codeHash(env: Env, user: User, purpose: Kind, code: string) {
  return hmacSha256Hex(env.BETTER_AUTH_SECRET, `trust-code:${purpose}:${user.id}:${user.email}:${code}`);
}

export async function sendCode(c: Ctx, purpose: unknown, send: ResendFetch) {
  if (purpose !== "restart" && purpose !== "delete") invalid();
  const { user } = await session(c, true);
  const settings = mailSettings(c.env);
  if (!settings) throw new ConnectError(503, "email_unavailable", "This service cannot send email");
  const now = Date.now(), db = c.env.DB;
  const allowance = await codeAllowance(c.env, purpose, user.email, c.req.header("cf-connecting-ip") ?? "unknown", now);
  const code = randomDigits(8), hash = await codeHash(c.env, user, purpose, code);
  await db.prepare(`INSERT OR REPLACE INTO trust_codes (user_id, purpose, code_hash, expires_at) VALUES (?, ?, ?, ?)`)
    .bind(user.id, purpose, hash, now + TEN_MINUTES).run();
  const status = await callResend(settings, send, "POST", "/emails", {
    from: settings.from, to: user.email, ...letter({ type: purpose, code }),
  });
  if (!ok(status)) {
    await db.prepare(`DELETE FROM trust_codes WHERE user_id = ? AND purpose = ? AND code_hash = ?`)
      .bind(user.id, purpose, hash).run();
    await allowance.giveBack();
    throw new ConnectError(502, "email_failed", "The email could not be sent. Try again.");
  }
}

async function consumeCode(env: Env, user: User, kind: Kind, raw: unknown) {
  const hash = await codeHash(env, user, kind, digits(raw, 8));
  const row = await env.DB.prepare(`SELECT code_hash FROM trust_codes WHERE user_id = ? AND purpose = ?`)
    .bind(user.id, kind).first<{ code_hash: string }>();
  if (row) {
    const good = equal(hash, row.code_hash);
    const action = good ? "DELETE FROM trust_codes" : "UPDATE trust_codes SET tries = tries + 1";
    const result = await env.DB.prepare(`${action} WHERE user_id = ? AND purpose = ? AND code_hash = ? AND tries < ? AND expires_at > ?`)
      .bind(user.id, kind, row.code_hash, CODE_TRIES, Date.now()).run();
    if (good && result.meta.changes === 1) return;
  }
  throw new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
}

export async function cancelWait(c: Ctx, kind: Kind) {
  const db = c.env.DB;
  const device = bearer(c.req.raw)?.startsWith("zhd_") ? await accountDevice(c, kind === "restart") : null;
  const auth = device ? null : await session(c);
  const user = device?.user_id ?? auth!.user.id;
  const change = new Change(db, user);
  if (device) change.deviceCaller(device.id, kind === "restart");
  change.require(`EXISTS (SELECT 1 FROM trust_waits WHERE user_id = ? AND kind = ? AND
    (? = 1 OR requester = ? OR (first_start = 1 AND ? = 1)))`,
    user, kind, Number(!!device || kind === "delete"), auth?.requester ?? null, Number(!!auth?.user.email_confirmed));
  change.write(`DELETE FROM trust_waits WHERE user_id = ? AND kind = ?`, user, kind);
  return { user, cancelled: await change.commit() };
}

export async function askRestart(c: Ctx, body: Record<string, unknown>) {
  const { user, requester, sessionId } = await session(c, true);
  const db = c.env.DB, id = crypto.randomUUID(), raw = bytes(body.entry), hash = digest(body.credential_hash);
  const list = await TrustList.start(raw);
  checkOwner(c.env, user.id, list);
  const old = await current(db, user.id);
  const lost = `EXISTS (SELECT 1 FROM trust_legacy_accounts WHERE user_id = ?1)
    AND NOT EXISTS (SELECT 1 FROM computers WHERE user_id = ?1 AND first_trust_proof = 1)
    AND NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?1)`;
  if (!old && !await db.prepare(`SELECT 1 WHERE ${lost}`).bind(user.id).first()) {
    throw new ConnectError(409, "no_list", "There is no list to restart");
  }
  if (await db.prepare(`SELECT 1 FROM trust_list_ids WHERE user_id = ? AND list_id = ?`).bind(user.id, list.id).first()) refused("used_before");
  await consumeCode(c.env, user, "restart", body.code);
  const now = Date.now();
  const wait = await db.prepare(`INSERT INTO trust_waits (user_id, id, kind, requester, at, asked_at, entry, credential_hash, asking_session, first_start)
    SELECT ?1, ?2, 'restart', ?3, CASE WHEN ?9 IS NULL THEN ?12 WHEN EXISTS (SELECT 1 FROM devices WHERE user_id = ?1 AND key_id IS NOT NULL
      AND last_seen_at > ?4) THEN ?5 ELSE ?6 END, ?6, ?7, ?8, ?11, ?9 IS NULL
    WHERE (EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?1 AND list_id = ?9) OR (?9 IS NULL AND ${lost}))
      AND NOT EXISTS (SELECT 1 FROM devices WHERE credential_hash = ?8 OR (user_id = ?1 AND key_id = ?10))
      AND NOT EXISTS (SELECT 1 FROM trust_revoked WHERE credential_hash = ?8)
      AND NOT EXISTS (SELECT 1 FROM computers WHERE credential_hash = ?8)
      AND EXISTS (SELECT 1 FROM session WHERE id = ?11 AND userId = ?1)
      AND NOT EXISTS (SELECT 1 FROM trust_list_ids WHERE user_id = ?1 AND list_id = ?13)
    ON CONFLICT(user_id,kind) DO NOTHING RETURNING *`)
    .bind(user.id, id, requester, now - 30 * DAY, now + RESTART_DELAY, now, toArrayBuffer(raw), hash, old?.id ?? null,
      list.devices[0]!.id, sessionId, now + RESTART_DELAY, list.id)
    .first<Wait>();
  if (!wait) {
    if (await db.prepare(`SELECT 1 FROM trust_waits WHERE user_id = ? AND kind = 'restart'`).bind(user.id).first()) {
      throw new ConnectError(409, "restart_waiting", "A restart is already waiting");
    }
    refused("used_before");
  }
  if (wait.at === now && !await restart(c.env, wait, now)) refused("used_before");
  return { user: user.id, restart: wait.at === now ? null : { at: wait.at, asked_at: now, device_name: list.devices[0]!.name } };
}

async function restart(env: Env, wait: Wait, now: number) {
  const user = wait.user_id, change = new Change(env.DB, user);
  const raw = new Uint8Array(wait.entry!), list = await TrustList.start(raw);
  checkOwner(env, user, list);
  const recoveryId = await sha256Hex(hexDecode(list.recoveryKey));
  change.require(`NOT EXISTS (SELECT 1 FROM trust_list_ids WHERE user_id = ? AND list_id = ?)`, user, list.id);
  change.require(`EXISTS (SELECT 1 FROM trust_waits WHERE id = ? AND kind = 'restart' AND at <= ?)`, wait.id, now);
  if (wait.first_start) {
    change.require(`NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?)
      AND NOT EXISTS (SELECT 1 FROM computers WHERE user_id = ? AND first_trust_proof = 1)`, user, user);
    change.write(`INSERT INTO trust_heads (user_id, list_id, head, count, installations, trusted, recovery_id)
      SELECT ?, ?, ?, 1, 1, 1, ? WHERE 1`, user, list.id, list.head, recoveryId);
    change.write(`DELETE FROM pairing_codes WHERE computer_id IN (SELECT id FROM computers WHERE user_id = ?)`, user);
  }
  change.write(`INSERT INTO trust_disconnects (mutation, computer_id, kind) SELECT ?, id, 'rejoin'
    FROM computers WHERE user_id = ? AND state = 'active'`, change.id, user);
  change.write(`DELETE FROM computers WHERE user_id = ? AND state = 'waiting'`, user);
  change.write(`UPDATE computers SET state = 'rejoin', attached_device_id = NULL, local_app = NULL, local_app_until = NULL WHERE user_id = ?`, user);
  change.write(`UPDATE devices SET joined_session = NULL WHERE user_id = ?`, user);
  change.write(`DELETE FROM session WHERE userId = ? AND id IS NOT ?`, user, wait.asking_session);
  change.write(`DELETE FROM deviceCode WHERE userId = ?`, user);
  change.write(`DELETE FROM devices WHERE user_id = ?`, user);
  change.write(`DELETE FROM trust_approvals WHERE user_id = ?`, user);
  change.write(`DELETE FROM trust_entries WHERE user_id = ?`, user);
  change.write(`UPDATE trust_heads SET list_id = ?, head = ?, count = 1, installations = 1, trusted = 1,
    first_computer_id = NULL, recovery_id = ? WHERE user_id = ?`, list.id, list.head, recoveryId, user);
  change.append(list, raw);
  await change.addDevice(list.devices[0]!, digest(wait.credential_hash), now, wait.asking_session);
  change.write(`DELETE FROM trust_waits WHERE id = ?`, wait.id);
  if (!await change.commit()) {
    await env.DB.prepare(`DELETE FROM trust_waits WHERE id = ? AND at <= ?`).bind(wait.id, now).run();
    return false;
  }
  await disconnect(env, change.id);
  return true;
}

export async function askDeletion(c: Ctx, code: unknown, send: ResendFetch) {
  const { user, requester } = await session(c, true);
  await consumeCode(c.env, user, "delete", code);
  const now = Date.now(), id = crypto.randomUUID();
  const wait = await c.env.DB.prepare(`INSERT INTO trust_waits (user_id, id, kind, requester, at, asked_at)
    SELECT ?1, ?2, 'delete', ?3, CASE WHEN EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?1)
      OR EXISTS (SELECT 1 FROM trust_legacy_accounts WHERE user_id = ?1) THEN ?4 ELSE ?5 END, ?5 WHERE 1
    ON CONFLICT(user_id,kind) DO NOTHING RETURNING *`).bind(user.id, id, requester, now + 7 * DAY, now).first<Wait>();
  if (!wait) throw new ConnectError(409, "deletion_waiting", "Deletion is already pending");
  if (wait.at === now) {
    await dueDeletion(c.env, wait, now);
    await emailNotice(c.env, user.email, "delete", send);
  }
  return { user: user.id, deletion: wait.at === now ? null : { at: wait.at, asked_at: now, device_name: null } };
}

export async function close(c: Ctx, body: Record<string, unknown>, send: ResendFetch, check = false) {
  const device = await accountDevice(c, true), user = device.user_id;
  const token = body.session_token;
  const auth = typeof token === "string" && token.length <= 512 && !/^zh[cdr]_/.test(token)
    ? await createAuth(c.env).api.getSession({ headers: new Headers({ Authorization: `Bearer ${token}` }) }) : null;
  const now = Date.now();
  if (!auth || auth.user.id !== user || now - auth.session.createdAt.getTime() > TEN_MINUTES ||
      !await c.env.DB.prepare(`SELECT 1 FROM session WHERE id = ? AND userId = ? AND direct_sign_in = 1`)
        .bind(auth.session.id, user).first()) {
    throw new ConnectError(403, "fresh_session_needed", "Sign in again first");
  }
  const raw = bytes(body.entry);
  await checkNext(c.env.DB, user, raw, check, device.key_id);
  const list = await verified(c.env, user);
  const entry = check ? (await list.checkUnsigned([raw]).catch(error => {
    if (error instanceof TrustError && error.refusal === "not_next") moved(summary(list));
    throw error;
  })).entries[0]! : await parseEntry(raw);
  if (entry.body.kind !== "close") notHere();
  if (entry.signer !== device.key_id) refused("unknown_signer");
  if (list.head !== entry.previous || entry.number !== list.length) moved(summary(list));
  if (!check) await list.add(raw);
  const change = new Change(c.env.DB, user);
  change.deviceCaller(device.id, true);
  change.require(`EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ? AND head = ?)
    AND EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ? AND direct_sign_in = 1)`, user, entry.previous, auth.session.id, user);
  if (check) {
    if (!await change.possible()) moved(await current(c.env.DB, user));
    return;
  }
  if (!await erase(c.env, change, now, raw)) moved(await current(c.env.DB, user));
  if (auth.user.emailVerified) await emailNotice(c.env, auth.user.email, "delete", send);
}

async function dueDeletion(env: Env, wait: Wait, now: number) {
  const change = new Change(env.DB, wait.user_id);
  change.require(`EXISTS (SELECT 1 FROM trust_waits WHERE id = ? AND kind = 'delete' AND at <= ?)`, wait.id, now);
  // A retry can move `at` forward by an hour. It must not skip the seven-day guard.
  const early = now < wait.asked_at + 7 * DAY;
  if (early) {
    change.require(`NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?)
      AND NOT EXISTS (SELECT 1 FROM trust_legacy_accounts WHERE user_id = ?)`, wait.user_id, wait.user_id);
  }
  if (!await erase(env, change, now) && early) {
    // A computer or a first list arrived after the request. It gets the full cancellation period.
    await env.DB.prepare(`UPDATE trust_waits SET at = ? WHERE id = ?`).bind(now + 7 * DAY, wait.id).run();
  }
}

async function erase(env: Env, change: Change, now: number, close?: Uint8Array) {
  const user = change.user, expires = now + 400 * DAY;
  change.write(`INSERT INTO trust_closed (id, entry, expires_at, list_id, number)
    SELECT ?, ?, ?, (SELECT list_id FROM trust_heads WHERE user_id = ?), (SELECT count FROM trust_heads WHERE user_id = ?) WHERE 1`,
    change.id, close ? toArrayBuffer(close) : null, expires, close ? user : null, user);
  change.write(`INSERT INTO trust_disconnects (mutation, computer_id, kind)
    SELECT ?, id, 'unlink' FROM computers WHERE user_id = ? AND state != 'waiting'`, change.id, user);
  for (const kind of ["device", "computer"]) {
    change.write(`INSERT INTO trust_revoked (credential_hash, kind, closure, expires_at)
      SELECT credential_hash, ?, ?, ? FROM ${kind}s WHERE user_id = ? AND credential_hash IS NOT NULL
      ${kind === "computer" ? "AND state != 'waiting'" : ""}`, kind, change.id, expires, user);
  }
  if (close) {
    change.write(`UPDATE trust_revoked SET needs_close = 1 WHERE closure = ? AND credential_hash IN
      (SELECT credential_hash FROM computers WHERE user_id = ? AND state = 'active' AND server_id IS NOT NULL)`, change.id, user);
    change.write(`INSERT OR IGNORE INTO trust_history (list_id, number, hash, bytes)
      SELECT list_id, number, hash, bytes FROM trust_entries WHERE user_id = ?
      AND EXISTS (SELECT 1 FROM trust_revoked WHERE closure = ? AND needs_close = 1)`, user, change.id);
  }
  change.write(`DELETE FROM devices WHERE user_id = ?`, user);
  change.write(`DELETE FROM computers WHERE user_id = ?`, user);
  change.write(`DELETE FROM deviceCode WHERE userId = ?`, user);
  change.write(`DELETE FROM verification WHERE (identifier IN
    (SELECT 'email-verification-otp-' || email FROM user WHERE id = ? UNION SELECT 'forget-password-otp-' || email FROM user WHERE id = ?)
    OR CASE WHEN json_valid(value) THEN json_extract(value, '$.userId') = ? ELSE 0 END)`, user, user, user);
  change.write(`DELETE FROM user WHERE id = ?`, user);
  if (!await change.commit()) return false;
  await disconnect(env, change.id);
  return true;
}

export async function runTrustCron(env: Env, now = Date.now()) {
  const db = env.DB;
  const due = await db.prepare(`SELECT * FROM trust_waits WHERE at <= ? ORDER BY at LIMIT 20`).bind(now).all<Wait>();
  for (const row of due.results) {
    try {
      if (row.kind === "restart") await restart(env, row, now);
      else await dueDeletion(env, row, now);
    } catch {
      console.error(JSON.stringify({ event: "trust.wait_failed" }));
      await db.prepare(`UPDATE trust_waits SET at = ? WHERE id = ? AND at = ?`)
        .bind(now + 3_600_000, row.id, row.at).run().catch(() => undefined);
    }
  }
  const jobs = [
    () => disconnect(env),
    () => db.prepare(`DELETE FROM trust_codes WHERE rowid IN (SELECT rowid FROM trust_codes WHERE expires_at <= ? LIMIT 500)`).bind(now).run(),
    () => db.prepare(`UPDATE trust_approvals SET state = 'expired', active = 0, credential_hash = NULL
      WHERE id IN (SELECT id FROM trust_approvals WHERE expires_at <= ? AND active = 1 LIMIT 500)`).bind(now).run(),
    () => db.prepare(`DELETE FROM trust_approvals WHERE id IN (SELECT id FROM trust_approvals WHERE expires_at <= ? LIMIT 500)`)
      .bind(now - 3_000_000).run(),
    () => db.prepare(`DELETE FROM computers WHERE id IN (SELECT id FROM computers WHERE state = 'waiting' AND created_at <= ? LIMIT 500)`)
      .bind(now - DAY).run(),
    () => db.prepare(`UPDATE computers SET local_app = NULL, local_app_until = NULL WHERE id IN
      (SELECT id FROM computers WHERE local_app_until <= ? LIMIT 500)`).bind(now).run(),
    () => db.prepare(`DELETE FROM trust_revoked WHERE rowid IN (SELECT rowid FROM trust_revoked WHERE expires_at <= ? LIMIT 500)`)
      .bind(now).run(),
    () => db.prepare(`DELETE FROM trust_closed WHERE id IN (SELECT id FROM trust_closed WHERE expires_at <= ? LIMIT 100)`)
      .bind(now).run(),
    () => db.batch([
      db.prepare(`${PRUNE} AND list_id IN (SELECT list_id FROM trust_prune ORDER BY rowid LIMIT 10)`),
      db.prepare(`DELETE FROM trust_prune WHERE rowid IN (SELECT rowid FROM trust_prune ORDER BY rowid LIMIT 10)`),
    ]),
  ];
  for (const job of jobs) {
    try { await job(); } catch { console.error(JSON.stringify({ event: "trust.cleanup_failed" })); }
  }
}
