/** Two presses, in order. An approval ID is not a credential; the ticket is only N's. */
import { base64UrlEncode, generateRandomToken, sha256Hex, utf8Encode } from "../crypto/encoding.js";
import { getDeviceForUser } from "../db/repository.js";
import { ConnectError } from "../errors.js";
import { accountDevice, actor, bearer, bytes, digest, equal, invalid, TEN_MINUTES, unauthenticated,
  type AccountDevice, type Ctx } from "./access.js";
import { commitment, parseOffer, type Offer } from "./entry.js";
import { ACTIVE, Change, current, display, moved, refused } from "./store.js";

export interface Approval {
  id: string;
  user_id: string;
  requester: string;
  asking_session: string | null;
  ticket_hash: string;
  kind: "device" | "host";
  state: "waiting" | "opened" | "revealed" | "confirmed" | "approved" | "refused" | "cancelled" | "expired";
  active: number;
  name: string;
  platform: string;
  expires_at: number;
  commitment: string;
  list_id: string | null;
  head: string | null;
  approver: string | null;
  approver_name: string | null;
  approver_random: string | null;
  random: string | null;
  offer: string | null;
  credential_hash: string | null;
  device_id: string | null;
  computer_id: string | null;
  result_head: string | null;
  result_count: number | null;
}

const HOUR = 3_600_000;
export function wrongState(): never {
  throw new ConnectError(409, "approval_state", "This request changed. Read it again.");
}

function checkActive(row: Approval) {
  if (row.state === "expired" || row.expires_at <= Date.now()) throw new ConnectError(409, "approval_expired", "This request expired");
  if (!row.active) wrongState();
}

function approvalView(row: Approval) {
  const { id, kind, name, platform, expires_at, state, commitment, approver, approver_name,
    head, list_id, approver_random, offer, random } = row;
  return { id, kind, name, platform, expires_at, state, commitment,
    ...(approver && { head, list_id, approver, approver_name, approver_random }),
    ...(offer && { offer, random }) };
}

export async function pending(db: D1Database, user: string) {
  const row = await db.prepare(`SELECT * FROM trust_approvals WHERE user_id = ? AND ${ACTIVE}`)
    .bind(user, Date.now()).first<Approval>();
  return row ? approvalView(row) : null;
}

export async function requestApproval(c: Ctx, body: Record<string, unknown>) {
  const { userId, requester, sessionId } = await actor(c);
  const { kind, name, platform } = body;
  if ((kind !== "device" && kind !== "host") || (requester.startsWith("computer:") && kind !== "host") ||
      typeof name !== "string" || !name.trim() || /[\p{Cc}\p{Cf}]/u.test(name) || utf8Encode(name).length > 128 ||
      typeof platform !== "string" || !/^[!-~]{1,128}$/.test(platform)) invalid();
  const db = c.env.DB;
  const now = Date.now(), expires_at = now + TEN_MINUTES;
  const change = new Change(db, userId);
  const ticket = generateRandomToken("zhr_"), id = crypto.randomUUID();
  change.require(`EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?)`, userId);
  const blocked = `user_id = ? AND requester != ? AND (? = 1 OR requester NOT LIKE 'session:%') AND ${ACTIVE}`;
  const blockedArgs = [userId, requester, Number(!!sessionId), now];
  change.require(`NOT EXISTS (SELECT 1 FROM trust_approvals WHERE ${blocked})`, ...blockedArgs);
  change.require(`(SELECT count(*) FROM trust_approvals WHERE user_id = ? AND requester = ? AND expires_at > ?) < 5`,
    userId, requester, expires_at - HOUR);
  if (sessionId) change.require(`(SELECT count(*) < 60 AND count(*) FILTER (WHERE refused_by_owner = 0) < 20
    FROM trust_approvals WHERE user_id = ? AND requester LIKE 'session:%' AND expires_at > ?)
    AND EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ?)`, userId, expires_at - HOUR, sessionId, userId);
  if (requester.startsWith("device:")) change.deviceCaller(requester.slice(7));
  if (requester.startsWith("computer:")) change.require(`EXISTS (SELECT 1 FROM computers WHERE user_id = ? AND id = ?)`,
    userId, requester.slice(9));
  change.write(`UPDATE trust_approvals SET active = 0, state = CASE WHEN expires_at <= ? THEN 'expired' ELSE 'cancelled' END
    WHERE user_id = ? AND active = 1`, now, userId);
  change.write(`INSERT INTO trust_approvals (id, user_id, requester, asking_session, kind, name, platform, ticket_hash, commitment, expires_at, state)
    SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'waiting' WHERE 1`, id, userId, requester, sessionId ?? null, kind, name, platform,
    await sha256Hex(ticket), digest(body.commitment), expires_at);
  if (!await change.commit()) {
    if (!await current(db, userId)) moved(null);
    const other = await db.prepare(`SELECT expires_at FROM trust_approvals WHERE ${blocked}`)
      .bind(...blockedArgs).first<{ expires_at: number }>();
    if (other) throw new ConnectError(409, "approval_waiting", "Another request is waiting", { expires_at: other.expires_at });
    const earliest = await db.prepare(`SELECT min(expires_at) AS t FROM trust_approvals WHERE user_id = ? AND expires_at > ?`)
      .bind(userId, expires_at - HOUR).first<number>("t");
    throw new ConnectError(429, "rate_limited", "Too many requests", {
      retry_after_s: Math.max(1, Math.ceil(((earliest ?? expires_at) + HOUR - expires_at) / 1000)),
    });
  }
  return { userId, result: { approval: { id, expires_at }, ticket } };
}

async function ticketRow(c: Ctx) {
  const token = bearer(c.req.raw);
  if (!token || !/^zhr_[A-Za-z0-9_-]{43}$/.test(token)) unauthenticated();
  const hash = await sha256Hex(token);
  const row = await c.env.DB.prepare(`SELECT * FROM trust_approvals WHERE ticket_hash = ?`).bind(hash).first<Approval>();
  if (!row || !equal(hash, row.ticket_hash)) unauthenticated();
  return row;
}

export async function mine(c: Ctx) {
  const row = await ticketRow(c);
  const { id, kind, expires_at, approver, approver_name, head, list_id, computer_id } = row;
  const state = row.state !== "approved" && expires_at <= Date.now() ? "expired" : row.state;
  if (state === "expired") return { id, kind, expires_at, state };
  const record = state === "approved" && row.device_id ? await getDeviceForUser(c.env.DB, row.user_id, row.device_id) : null;
  return { id, kind, expires_at, state,
    ...(approver && { approver, approver_name, head, list_id, random: row.approver_random }),
    ...(state === "approved" && { device: record ? display(record) : null, computer_id,
      list: { id: list_id, head: row.result_head, count: row.result_count } }) };
}

export async function ticketAction(c: Ctx, action: "reveal" | "confirm" | "cancel", body?: Record<string, unknown>) {
  const row = await ticketRow(c);
  checkActive(row);
  const db = c.env.DB;
  let result;
  if (action === "reveal" && body) {
    if (row.state !== "opened") wrongState();
    const raw = bytes(body.offer), random = bytes(body.random, 32);
    if (raw.length > 2048) invalid();
    if (!equal(await commitment(raw, random), row.commitment)) {
      await db.prepare(`UPDATE trust_approvals SET active = 0, state = 'refused' WHERE id = ? AND state = 'opened'`)
        .bind(row.id).run();
      throw new ConnectError(400, "commitment_mismatch", "The offer does not match the request");
    }
    const offer = await parseOffer(raw);
    const subject = row.kind === "device" ? offer.device : offer.host;
    if (!subject || subject.name !== row.name || subject.platform !== row.platform) refused("offer_mismatch");
    if (row.kind === "host" && body.credential_hash !== undefined) invalid();
    if (row.kind === "host" && offer.device) {
      const known = await db.prepare(`SELECT id FROM devices WHERE user_id = ? AND key_id = ? AND credential_hash IS NOT NULL`)
        .bind(row.user_id, offer.device.id).first<string>("id");
      if (!known || row.requester !== `device:${known}`) refused("offer_mismatch");
    }
    if (row.requester.startsWith("computer:") && row.requester !== `computer:${offer.host?.computerId}`) refused("offer_mismatch");
    if (offer.host?.app && offer.host.app !== offer.device?.id) refused("offer_mismatch");
    result = await db.prepare(`UPDATE trust_approvals SET state = 'revealed', offer = ?, random = ?, credential_hash = ?
      WHERE id = ? AND state = 'opened' AND ${ACTIVE}
      AND NOT EXISTS (SELECT 1 FROM computers WHERE credential_hash = ?3)
      AND NOT EXISTS (SELECT 1 FROM devices WHERE credential_hash = ?3)
      AND NOT EXISTS (SELECT 1 FROM trust_revoked WHERE credential_hash = ?3)`).bind(base64UrlEncode(raw), base64UrlEncode(random),
      row.kind === "device" ? digest(body.credential_hash) : null, row.id, Date.now()).run();
    if (!result.meta.changes && (await ticketRow(c)).state === "opened") refused("used_before");
  } else if (action === "confirm") {
    result = await db.prepare(`UPDATE trust_approvals SET state = 'confirmed' WHERE id = ? AND state = 'revealed' AND ${ACTIVE}`)
      .bind(row.id, Date.now()).run();
  } else {
    result = await db.prepare(`UPDATE trust_approvals SET active = 0, state = 'cancelled' WHERE id = ? AND ${ACTIVE}`)
      .bind(row.id, Date.now()).run();
  }
  if (!result.meta.changes) wrongState();
  return mine(c);
}

export async function byId(db: D1Database, device: AccountDevice, id: string) {
  const row = await db.prepare(`SELECT * FROM trust_approvals WHERE id = ? AND user_id = ?`)
    .bind(id, device.user_id).first<Approval>();
  if (!row) throw new ConnectError(404, "approval_not_found", "Request not found");
  checkActive(row);
  return row;
}

export async function decide(c: Ctx, id: string, open?: Record<string, unknown>) {
  const device = await accountDevice(c, true);
  const db = c.env.DB, user = device.user_id;
  const row = await byId(db, device, id);
  const change = new Change(db, user);
  change.deviceCaller(device.id, true);
  change.require(`EXISTS (SELECT 1 FROM trust_approvals WHERE id = ? AND state = ? AND ${ACTIVE})`, id, row.state, Date.now());
  if (open) {
    const taken = new ConnectError(409, "approval_taken", "Another device opened this request");
    if (row.state !== "waiting") throw taken;
    const listId = digest(open.list_id), head = digest(open.head);
    change.require(`EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ? AND list_id = ? AND head = ?)`, user, listId, head);
    change.write(`UPDATE trust_approvals SET state = 'opened', list_id = ?, head = ?, approver = ?, approver_name = ?,
      approver_random = ? WHERE id = ?`, listId, head, device.key_id, device.name, base64UrlEncode(bytes(open.random, 32)), id);
    if (!await change.commit()) {
      const list = await current(db, user);
      if (list?.head !== head || list.id !== listId) moved(list);
      throw taken;
    }
    return pending(db, user);
  }
  change.write(`UPDATE trust_approvals SET state = 'refused', active = 0, refused_by_owner = 1 WHERE id = ?`, id);
  change.write(`DELETE FROM session WHERE id = ? AND userId = ?`, row.asking_session, user);
  // Whoever asked may have approved a device code with that session before.
  change.endSignIns();
  if (!await change.commit()) wrongState();
  return approvalView({ ...row, state: "refused" });
}

export async function approvedOffer(row: Approval, device: AccountDevice): Promise<Offer> {
  if (row.approver !== device.key_id) throw new ConnectError(409, "approval_taken", "Another device opened this request");
  if (row.state !== "confirmed") throw new ConnectError(409, "not_confirmed", "Wait for the other device to confirm");
  const raw = bytes(row.offer);
  if (!equal(await commitment(raw, bytes(row.random, 32)), row.commitment)) refused("offer_mismatch");
  return parseOffer(raw);
}
