import type { Context } from "hono";
import { createAuth } from "../auth.js";
import { base64UrlDecode, base64UrlEncode, constantTimeEqual, sha256Hex, utf8Encode } from "../crypto/encoding.js";
import { bump } from "../db/attempts.js";
import { authenticateDeviceCredential } from "../db/credentials.js";
import { authenticateComputer, type DeviceRecord } from "../db/repository.js";
import { addressKey } from "../email/limits.js";
import { getIssuer, type Env } from "../env.js";
import { ConnectError } from "../errors.js";
import { TrustError } from "./entry.js";
import { readRevoked } from "./history.js";

export type Ctx = Context<{ Bindings: Env }>;
export const DAY = 86_400_000;
export const TEN_MINUTES = 600_000;
export type AccountDevice = DeviceRecord & { key_id: string; computer_id: null };

export function bearer(request: Request): string | null {
  const header = request.headers.get("authorization");
  return header?.slice(0, 7).toLowerCase() === "bearer " ? header.slice(7).trim() || null : null;
}

export function unauthenticated(): never {
  throw new ConnectError(401, "unauthenticated", "A valid credential is required");
}

export function invalid(): never {
  throw new ConnectError(400, "invalid_request", "Check the request and try again");
}

export function equal(a: string, b: string): boolean {
  return constantTimeEqual(utf8Encode(a), utf8Encode(b));
}

export function digest(raw: unknown): string {
  if (typeof raw !== "string" || !/^[0-9a-f]{64}$/.test(raw)) invalid();
  return raw;
}

export function bytes(raw: unknown, length?: number): Uint8Array {
  if (typeof raw !== "string" || raw.length > 10923) throw new TrustError("malformed");
  try {
    const binary = base64UrlDecode(raw);
    if (base64UrlEncode(binary) === raw && (length === undefined || binary.length === length)) return binary;
  } catch { /* One refusal for bad encodings. */ }
  throw new TrustError("malformed");
}

export async function limit(db: D1Database, bucket: string, most: number, window = DAY) {
  const count = await bump(db, `account:trust:${bucket}`, Date.now(), window);
  if (count.count > most) throw new ConnectError(429, "rate_limited", "Try again later", {
    retry_after_s: Math.ceil(count.retryAfterMs / 1000),
  });
}

/** Do not let one caller spend the quota of every signed-in device on its network.
 * A made-up bearer must not buy a fresh bucket. No credential is stored here. */
export async function trustLimit(c: Ctx) {
  const token = bearer(c.req.raw);
  if (token && /^zh[cdr]_[A-Za-z0-9_-]{43}$/.test(token)) {
    type Origin = { user_id: string | null; via: string | null };
    const hash = await sha256Hex(token);
    const now = Date.now();
    const valid = token.startsWith("zhr_")
      ? await c.env.DB.prepare(`SELECT a.user_id, coalesce(c.reserved_by, a.requester) AS via FROM trust_approvals a
        LEFT JOIN computers c ON c.id = substr(a.requester, 10) AND a.requester LIKE 'computer:%' AND c.state = 'waiting'
        WHERE a.ticket_hash = ? AND (a.expires_at > ? OR a.state = 'approved')`)
        .bind(hash, now).first<Origin>()
      : await c.env.DB.prepare(`SELECT user_id, NULL AS via FROM devices WHERE credential_hash = ?1
        UNION ALL SELECT user_id, CASE WHEN state = 'waiting' THEN reserved_by END FROM computers
          WHERE credential_hash = ?1 AND (state != 'waiting' OR created_at > ?2)
        UNION ALL SELECT NULL, NULL FROM trust_revoked WHERE credential_hash = ?1 AND expires_at > ?3
          AND (through_number IS NOT NULL OR closure IS NOT NULL)`)
        .bind(hash, now - DAY, now).first<Origin>();
    if (valid) {
      await limit(c.env.DB, `credential:${await sha256Hex(`quota:${hash}`)}`, 240, 60_000);
      // Never let a listed device, even through a host it reserves, spend the
      // session quota needed for recovery or another device's removal quota.
      if (valid.via && /^(device|computer):/.test(valid.via)) {
        await limit(c.env.DB, `via:${await sha256Hex(valid.via)}`, 240, 60_000);
      } else if (valid.via?.startsWith("session:") && valid.user_id) {
        await limit(c.env.DB, `user:${await sha256Hex(valid.user_id)}`, 600, 60_000);
      }
      return;
    }
  } else if (token || c.req.header("cookie")) {
    const auth = await session(c).catch(() => null);
    if (auth) {
      await limit(c.env.DB, auth.requester, 240, 60_000);
      return limit(c.env.DB, `user:${await sha256Hex(auth.user.id)}`, 600, 60_000);
    }
  }
  const address = await addressKey(c.env, "trust", c.req.header("cf-connecting-ip") ?? "unknown");
  await limit(c.env.DB, `network:${address}`, 240, 60_000);
}

export async function session(c: Ctx, confirmed = false, first = false) {
  if (/^zh[cdr]_/.test(bearer(c.req.raw) ?? "")) unauthenticated();
  const result = await createAuth(c.env).api.getSession({ headers: c.req.raw.headers });
  if (!result?.user) unauthenticated();
  const { user, session } = result;
  const host = new URL(getIssuer(c.env)).hostname.toLowerCase().replace(/\.$/, "");
  const waived = first && c.env.ALLOW_UNCONFIRMED_EMAIL === "1" && !/(^|\.)zerohead\.app$/.test(host);
  if (confirmed && !user.emailVerified && !waived) {
    throw new ConnectError(403, "email_not_confirmed", "Confirm your email address first");
  }
  return { user: { id: user.id, name: user.name, email: user.email, email_confirmed: user.emailVerified },
    requester: `session:${await sha256Hex(session.id)}`, sessionId: session.id };
}

/** Only the list reader recognizes a removed computer or returns the signed close. */
async function revoked(c: Ctx, token: string, reading: boolean): Promise<never> {
  const hash = await sha256Hex(token);
  const row = await c.env.DB.prepare(`SELECT credential_hash, kind, closure FROM trust_revoked
    WHERE credential_hash = ? AND expires_at > ?`).bind(hash, Date.now())
    .first<{ credential_hash: string; kind: string; closure: string | null }>();
  if (!row || row.kind !== "device" || !equal(row.credential_hash, hash)) unauthenticated();
  if (reading && row.closure) await readRevoked(c.env.DB, hash, Number(c.req.query("after") ?? -1), "device");
  throw new ConnectError(401, "device_removed", "This device was removed");
}

export async function credentialDevice(c: Ctx, reading = false): Promise<DeviceRecord> {
  const token = bearer(c.req.raw);
  if (!token?.startsWith("zhd_")) unauthenticated();
  const device = await authenticateDeviceCredential(c.env.DB, token);
  if (device) return device;
  await revoked(c, token, reading);
  return unauthenticated();
}

export async function accountDevice(c: Ctx, approve = false, reading = false): Promise<AccountDevice> {
  const device = await credentialDevice(c, reading);
  if (device.computer_id !== null || !device.key_id) unauthenticated();
  if (approve && !device.may_approve) throw new ConnectError(403, "not_allowed", "A trusted device is required");
  return device as AccountDevice;
}

/** Explicit opt-in. An ordinary account route always requires a session. */
export async function account(c: Ctx) {
  if (!bearer(c.req.raw)?.startsWith("zhd_")) return session(c);
  const device = await accountDevice(c);
  const user = await c.env.DB.prepare(`SELECT id, email, name, emailVerified FROM user WHERE id = ?`)
    .bind(device.user_id).first<{ id: string; email: string; name: string; emailVerified: number }>();
  if (!user) unauthenticated();
  return { user: { id: user.id, email: user.email, name: user.name, email_confirmed: !!user.emailVerified },
    requester: `device:${device.id}`, sessionId: null };
}

export async function actor(c: Ctx, reading = false) {
  const token = bearer(c.req.raw);
  if (token?.startsWith("zhc_")) {
    const computer = await authenticateComputer(c.env.DB, token);
    if (computer) return { userId: computer.user_id, requester: `computer:${computer.id}` };
    if (reading) return { userId: "", requester: "removed", removed: await sha256Hex(token) };
    unauthenticated();
  }
  if (token?.startsWith("zhd_")) {
    const device = await accountDevice(c, false, reading);
    return { userId: device.user_id, requester: `device:${device.id}` };
  }
  const auth = await session(c);
  return { userId: auth.user.id, requester: auth.requester, sessionId: auth.sessionId };
}
