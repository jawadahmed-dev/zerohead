/**
 * The codes an account gets by email: to confirm its address, and to set a new password
 * (PROTOCOL.md §15). Better Auth's `emailOTP` plugin handles address confirmation. Its own routes are
 * never public: the plugin is only in the instance made here, which is called from inside.
 */
import { CODE_DIGITS, CODE_TRIES, createAuth, randomDigits, type AccountCode } from "../auth.js";
import { generateRandomToken, hmacSha256Hex, sha256Hex } from "../crypto/encoding.js";
import { knownNetwork, LOGIN_NETWORK_LIFE, networkOf, signInAddress } from "./attempts.js";
import { equal, limit, TEN_MINUTES } from "../trust/access.js";
import { Change } from "../trust/store.js";
import { disconnect } from "../trust/notify.js";
import { addressKey, allowSend } from "../email/limits.js";
import { callResend, mailSettings, ok, type ResendFetch } from "../email/send.js";
import type { Env } from "../env.js";
import { getIssuer } from "../env.js";
import { ConnectError } from "../errors.js";

const FIVE_MINUTES_MS = 5 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;
/** For one email address: a second one if the first went astray, and a few in a day. */
const PER_EMAIL_5M = 2;
const PER_EMAIL_DAY = 6;
/** For one network address, whichever accounts it speaks for. */
const PER_NETWORK_DAY = 20;

type Purpose = AccountCode["type"];

type AccountAction = "restart" | "delete";
const WORDS: Record<Purpose | AccountAction, { subject: string; why: string }> = {
  restart: { subject: "is your code to start again", why: "Type this code in zerohead to start a new list of devices. If a device on your list was seen in the last 30 days, the change takes seven days. To cancel a pending request, use a trusted device or reset your password by email." },
  delete: { subject: "is your code to delete your zerohead account", why: "Type this code in zerohead to ask to delete your account." },
  "email-verification": {
    subject: "is your zerohead code",
    why: "Type this code in zerohead to confirm that this email address is yours.",
  },
  "forget-password": {
    subject: "is your code for a new zerohead password",
    why: "Type this code in zerohead to set a new password.",
  },
};

/** Nothing a person typed goes into the email, so it can carry no one else's words. */
export function letter({ type, code }: { type: Purpose | AccountAction; code: string }) {
  const { subject, why } = WORDS[type];
  const shown = code.length === 8 ? `${code.slice(0, 4)} ${code.slice(4)}` : code;
  const care =
    "It works for 10 minutes. Never tell it to anyone, and we will never ask for it. If this was not you, do nothing.";
  return {
    subject: `${shown} ${subject}`,
    text: [why, "", shown, "", care, "", "zerohead"].join("\n"),
    html: [
      `<p>${why}</p>`,
      `<p style="font-size:28px;font-weight:bold;letter-spacing:4px">${shown}</p>`,
      `<p>${care}</p>`,
      "<p>zerohead</p>",
    ].join("\n"),
  };
}

/** Calls one of the plugin's routes from inside. A code it made comes back, not sent yet. */
async function ask(
  env: Env,
  path: string,
  body: Record<string, string>,
): Promise<{ answer: Response; made: AccountCode | null }> {
  let made: AccountCode | null = null;
  const auth = createAuth(env, { onCode: (code) => void (made = code) });
  const answer = await auth.handler(
    new Request(`${getIssuer(env)}/api/auth/email-otp/${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    }),
  );
  return { answer, made };
}

/** What the plugin refused, as this service's own error. A wrong and a missing code are one answer. */
async function refused(answer: Response): Promise<ConnectError> {
  const { code } = (await answer.json().catch(() => ({}))) as { code?: string };
  switch (code) {
    case "INVALID_EMAIL":
      return new ConnectError(400, "invalid_email", "That is not an email address");
    case "PASSWORD_TOO_SHORT":
      return new ConnectError(400, "password_too_short", "The password is too short");
    case "PASSWORD_TOO_LONG":
      return new ConnectError(400, "password_too_long", "The password is too long");
    case "INVALID_OTP":
    case "OTP_EXPIRED":
    case "TOO_MANY_ATTEMPTS":
    case "USER_NOT_FOUND":
      return new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
    default:
      return new ConnectError(500, "internal_error", "Internal server error");
  }
}

/**
 * Makes a code for `email` and says how to send it. The caller decides whether to wait for that:
 * a page that waited would show, by how long it took, whether an account has that address.
 * `send` answers `true` when the email service took it, or when there was nobody to write to.
 */
async function prepare(
  env: Env,
  fetcher: ResendFetch,
  type: Purpose,
  rawEmail: string,
  network: string,
  now: number,
): Promise<{ send: () => Promise<boolean> }> {
  const settings = mailSettings(env);
  if (!settings) throw new ConnectError(503, "email_unavailable", "This service cannot send email");
  const email = rawEmail.trim().toLowerCase();
  if (!email || email.length > 254) throw new ConnectError(400, "invalid_email", "That is not an email address");
  const allowance = await codeAllowance(env, type, email, network, now);
  const { answer, made } = await ask(env, "send-verification-otp", { email, type });
  if (!answer.ok) {
    await allowance.giveBack();
    throw await refused(answer);
  }
  return {
    send: async () => {
      if (!made) return true;
      const status = await callResend(settings, fetcher, "POST", "/emails", {
        from: settings.from,
        to: made.email,
        ...letter(made),
      });
      if (ok(status)) return true;
      await allowance.giveBack();
      console.log(JSON.stringify({ event: "account.code_not_sent", type, status }));
      return false;
    },
  };
}

export async function codeAllowance(env: Env, type: Purpose | AccountAction, email: string, network: string, now: number) {
  const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `account-email:${email.toLowerCase()}`);
  const allowance = await allowSend(env.DB, [
    [`account:${type}:5m:${who}`, FIVE_MINUTES_MS, PER_EMAIL_5M],
    [`account:${type}:1d:${who}`, DAY_MS, PER_EMAIL_DAY],
    [`account:network:1d:${await addressKey(env, "account-network", network)}`, DAY_MS, PER_NETWORK_DAY],
  ], now);
  if (!allowance.allowed) throw new ConnectError(429, "rate_limited", "Too many codes were sent. Try again later.", {
    retry_after_s: Math.ceil(allowance.retryAfterMs / 1000),
  });
  return allowance;
}

/** Sends the code that confirms the address of the account that is signed in. */
export async function sendConfirmCode(
  env: Env,
  fetcher: ResendFetch,
  email: string,
  network: string,
  now = Date.now(),
): Promise<void> {
  const { send } = await prepare(env, fetcher, "email-verification", email, network, now);
  if (!(await send())) {
    throw new ConnectError(502, "email_failed", "The email could not be sent. Try again.");
  }
}

/** A code for a new password. The answer is the same whether an account has the address or not. */
export async function prepareResetCode(
  env: Env,
  fetcher: ResendFetch,
  email: string,
  network: string,
  now = Date.now(),
  signedIn?: () => Promise<string | null>,
): Promise<{ request: string; send: () => Promise<void> }> {
  const settings = mailSettings(env);
  if (!settings) throw new ConnectError(503, "email_unavailable", "This service cannot send email");
  email = email.trim().toLowerCase();
  if (email.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    throw new ConnectError(400, "invalid_email", "That is not an email address");
  }
  const request = generateRandomToken("");
  // Do account-dependent work after returning the same opaque request for every
  // valid address, including when the mailbox or its live-code slots are full.
  return { request, send: async () => {
    const db = env.DB;
    const user = await db.prepare(`SELECT id, password_version FROM user WHERE email = ?`).bind(email)
      .first<{ id: string; password_version: number }>();
    if (!user) return;
    const authenticated = signedIn && await signedIn() === user.id;
    const known = authenticated || !!await knownNetwork(db, user.id, await networkOf(env, network), now);
    const group = authenticated ? "account" : known ? "known" : "new";
    const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `account-email:${email}`);
    const source = await addressKey(env, "reset-email", network);
    const allowance = await allowSend(db, [
      [`account:reset:${group}:${who}`, 4 * 3_600_000, 4],
      [`account:reset:network:${source}`, DAY_MS, known ? 60 : 20],
    ], now);
    if (!allowance.allowed) return;
    const hash = await sha256Hex(request), code = randomDigits(8);
    const saved = await db.prepare(`INSERT INTO password_requests (request_hash, user_id, code_hash, expires_at, known)
      SELECT ?1, ?2, ?3, ?4, ?8 WHERE EXISTS (SELECT 1 FROM user WHERE id = ?2 AND password_version = ?5)
      AND (SELECT count(*) FROM password_requests WHERE user_id = ?2 AND expires_at > ?6 AND tries < ?7 AND known = ?8) < 3`)
      .bind(hash, user.id, await resetHash(env, hash, code), now + TEN_MINUTES, user.password_version, now, CODE_TRIES, Number(known)).run();
    if (!saved.meta.changes) return allowance.giveBack();
    const status = await callResend(settings, fetcher, "POST", "/emails", {
      from: settings.from, to: email, ...letter({ type: "forget-password", code }),
    });
    if (!ok(status)) {
      await db.prepare(`DELETE FROM password_requests WHERE request_hash = ?`).bind(hash).run();
      await allowance.giveBack();
    }
  } };
}

function resetHash(env: Env, requestHash: string, code: string) {
  return hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-reset:${requestHash}:${code}`);
}

/** What a person typed, as the code: digits only. */
export function digits(raw: unknown, length: number): string {
  const code = typeof raw === "string" && raw.length <= 32 ? raw.replace(/[\s-]/g, "") : "";
  if (code.length !== length || !/^\d+$/.test(code)) {
    throw new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
  }
  return code;
}

export async function confirmEmail(env: Env, email: string, code: unknown): Promise<void> {
  const { answer } = await ask(env, "verify-email", { email, otp: digits(code, CODE_DIGITS["email-verification"]) });
  if (!answer.ok) throw await refused(answer);
}

/** Use Better Auth's configured password hasher. The password, confirmation, invalidation
 * of all outstanding reset codes and clearance of provisional data commit together. */
export async function resetPassword(env: Env, input: Record<string, unknown>, ip?: string) {
  const { email, request, code, password } = input;
  const invalid = new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
  const db = env.DB;
  const hash = typeof request === "string" && /^[A-Za-z0-9_-]{43}$/.test(request) ? await sha256Hex(request) : null;
  if (!hash || !await db.prepare(`SELECT 1 FROM password_requests WHERE request_hash = ? AND tries < ? AND expires_at > ?`)
    .bind(hash, CODE_TRIES, Date.now()).first()) {
    // The random request is the capability. A network can exhaust only its own
    // allowance for missing requests, never one of the owner's live codes.
    if (ip) {
      try {
        await limit(db, `reset:${await addressKey(env, "password-reset", ip)}`, 30, 60_000);
      } catch (error) {
        if (error instanceof ConnectError && error.status === 429) {
          throw new ConnectError(429, invalid.code, invalid.message, error.details);
        }
        throw error;
      }
    }
    throw invalid;
  }
  if (typeof email !== "string" || typeof password !== "string") throw invalid;
  if (password.length < 8) throw new ConnectError(400, "password_too_short", "The password is too short");
  if (password.length > 128) throw new ConnectError(400, "password_too_long", "The password is too long");
  const address = email.trim().toLowerCase();
  const given = await resetHash(env, hash, digits(code, 8));
  // Only the first five claims see the stored hash, even with concurrent submissions.
  const row = await db.prepare(`UPDATE password_requests SET tries = tries + 1 WHERE request_hash = ?
    AND user_id = (SELECT id FROM user WHERE email = ?) AND tries < ? AND expires_at > ? RETURNING user_id, code_hash`)
    .bind(hash, address, CODE_TRIES, Date.now()).first<{ user_id: string; code_hash: string }>();
  if (!row || !equal(given, row.code_hash)) throw invalid;
  await db.prepare(`UPDATE password_requests SET tries = tries - 1 WHERE request_hash = ? AND tries > 0`).bind(hash).run();
  const passwordHash = await (await createAuth(env).$context).password.hash(password);
  const user = row.user_id;
  const network = await networkOf(env, ip);
  const signIns = await signInAddress(env, address);
  for (let attempt = 0; attempt < 3; attempt++) {
    const change = new Change(db, user);
    change.require(`EXISTS (SELECT 1 FROM password_requests r JOIN user u ON u.id = r.user_id
      WHERE r.request_hash = ? AND r.user_id = ? AND u.email = ? AND r.expires_at > ?)`,
      hash, user, address, Date.now());
    const provisional = `user_id = ?1 AND NOT EXISTS (SELECT 1 FROM trust_before WHERE user_id = ?1)
      AND NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?1)
      AND EXISTS (SELECT 1 FROM user WHERE id = ?1 AND emailVerified = 0)`;
    // Count before deleting: cascade and trigger changes are included in D1's meta.changes.
    change.write(`SELECT count(*) AS n FROM computers WHERE ${provisional}`, user);
    change.write(`SELECT count(*) AS n FROM devices WHERE ${provisional}`, user);
    change.write(`INSERT INTO trust_disconnects (mutation, computer_id, kind)
      SELECT ?2, id, 'unlink' FROM computers WHERE ${provisional}`, user, change.id);
    for (const table of ["devices", "computers", "trust_legacy_accounts"]) {
      change.write(`DELETE FROM ${table} WHERE ${provisional}`, user);
    }
    change.write(`DELETE FROM sign_in_networks WHERE user_id = ?`, user);
    // Whoever forgot the password has often tried it too many times from here.
    change.write(`DELETE FROM password_attempts WHERE network = ? AND address = ?`, network ?? "unknown", signIns);
    if (network) change.write(`INSERT INTO sign_in_networks (user_id, network, seen_at) SELECT ?, ?, ? WHERE 1`, user, network, Date.now());
    const now = new Date().toISOString();
    change.write(`UPDATE account SET password = ?, updatedAt = ? WHERE userId = ? AND providerId = 'credential'`, passwordHash, now, user);
    change.write(`INSERT INTO account (id, accountId, providerId, userId, password, createdAt, updatedAt)
      SELECT ?, ?, 'credential', ?, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM account WHERE userId = ? AND providerId = 'credential')`,
      crypto.randomUUID(), user, user, passwordHash, now, now, user);
    change.write(`UPDATE reset_clock SET n = n + 1 WHERE id = 1`);
    change.write(`UPDATE user SET emailVerified = 1, updatedAt = ?, last_reset = (SELECT n FROM reset_clock WHERE id = 1) WHERE id = ?`, now, user);
    change.write(`DELETE FROM verification WHERE identifier = ?`, `email-verification-otp-${address}`);
    change.write(`DELETE FROM session WHERE userId = ?`, user);
    change.write(`DELETE FROM deviceCode WHERE userId = ?`, user);
    let results;
    try {
      results = await change.commitWithResults();
    } catch {
      continue;
    }
    // A previous commit may have succeeded even though D1 lost its answer.
    if (!results && attempt > 0) break;
    if (!results) throw invalid;
    const count = (index: number) => (results[index]!.results[0] as { n: number }).n;
    await disconnect(env, change.id).catch(() => undefined); // Durable queue; cron retries it.
    return { computers: count(0), devices: count(1) };
  }
  throw new ConnectError(500, "reset_incomplete", "Ask for a new code and set the password again.");
}

/**
 * What has ended goes: codes nobody used, sign-ins that ran out, and the day's counts. They hold an
 * email address, a browser's name or a hash of a network, and no window of a count is longer than a day.
 */
export async function dropOldCodes(db: D1Database, now = Date.now()): Promise<void> {
  await db.batch([
    db.prepare(`DELETE FROM password_requests WHERE expires_at <= ?`).bind(now),
    db.prepare(`DELETE FROM password_attempts WHERE pending = 1 AND at <= ?`).bind(now - 60_000),
    db.prepare(`DELETE FROM password_attempts WHERE at <= ?`).bind(now - DAY_MS),
    db.prepare(`DELETE FROM sign_in_networks WHERE seen_at <= ?`).bind(now - LOGIN_NETWORK_LIFE),
    db.prepare(`DELETE FROM verification WHERE expiresAt < ?`).bind(new Date(now).toISOString()),
    db.prepare(`DELETE FROM session WHERE expiresAt < ?`).bind(new Date(now).toISOString()),
    // A day longer, so that a command that still waits hears that its code ran out.
    db.prepare(`DELETE FROM deviceCode WHERE expiresAt < ?`).bind(new Date(now - DAY_MS).toISOString()),
    db.prepare(`DELETE FROM pairing_attempts WHERE window_start < ?`).bind(now - DAY_MS),
    // Drain the last obsolete codes in bounded batches. Device records live independently.
    db.prepare(`DELETE FROM pairing_codes WHERE id IN (SELECT id FROM pairing_codes LIMIT 500)`),
  ]);
}
