/** The service's copy of a list. All comparisons and dependent writes run in one D1 batch. */
import { base64UrlEncode, hexDecode, sha256Base64Url, sha256Hex, toArrayBuffer } from "../crypto/encoding.js";
import { getDeviceForUser, type DeviceRecord } from "../db/repository.js";
import { getIssuer, type Env } from "../env.js";
import { ConnectError } from "../errors.js";
import { DAY, digest, equal } from "./access.js";
import { parseEntry, TrustError, type HostRecord } from "./entry.js";
import { TrustList, type TrustDevice } from "./list.js";
import { keepPrefix } from "./history.js";

export type Head = { id: string; head: string; count: number };
export const MAX_ENTRIES = 1000;
const HEAD = `SELECT list_id AS id, head, count FROM trust_heads WHERE user_id = ?`;
export const ACTIVE = `active = 1 AND expires_at > ?`;

export function current(db: D1Database, user: string) {
  return db.prepare(HEAD).bind(user).first<Head>();
}

/** A cheap rejection only. The caller must still verify the complete chain and compare
 * the head again in the final batch. The unsigned path parses the same bytes as §17. */
export async function checkNext(db: D1Database, user: string, raw: Uint8Array, unsigned: boolean,
  signer: string | null) {
  const first = await parseEntry(unsigned ? new Uint8Array([...raw, ...new Uint8Array(64)]) : raw);
  const head = await db.prepare(`SELECT list_id AS id, head, count, recovery_id FROM trust_heads WHERE user_id = ?`)
    .bind(user).first<Head & { recovery_id: string }>();
  if (!head) moved(null);
  if (first.number !== head.count || first.previous !== head.head) moved({ id: head.id, head: head.head, count: head.count });
  if (first.signer !== (signer ?? head.recovery_id)) refused("unknown_signer");
  if (head.count >= MAX_ENTRIES && !["recover", "remove_device", "remove_host", "close"].includes(first.body.kind)) {
    refused("list_full");
  }
}

export function summary(list: TrustList): Head {
  return { id: list.id, head: list.head, count: list.length };
}

export function moved(list: Head | null): never {
  throw new ConnectError(409, "list_moved", "Read the latest list and try again", { list });
}

export function refused(reason: string): never {
  throw new ConnectError(400, "entry_refused", "The entry was refused", { reason });
}

/** The date of a list is shown to a person who joins it, and whoever began it wrote it. So a new
 * list cannot claim to be old. A signed start may still wait out a week without the service. */
export function checkBegun(list: TrustList, now = Date.now()) {
  const at = list.devices[0]!.addedAt;
  if (at < now - 7 * 86_400_000 || at > now + 86_400_000) refused("clock");
}

export function notHere(): never {
  throw new ConnectError(400, "entry_not_here", "This entry needs a different request");
}

export function display(device: DeviceRecord) {
  return { ...device, from_before: !!device.from_before, may_approve: !!device.may_approve };
}

export async function readList(db: D1Database, user: string, after: number, requester: string) {
  // A removal can commit after authentication. Do not give a removed computer a suffix
  // beyond its removal, or an old device the new list following a restart.
  const [heads, entries, waits, active] = await db.batch<Record<string, unknown>>([
    db.prepare(HEAD).bind(user),
    db.prepare(`SELECT bytes FROM trust_entries WHERE user_id = ? AND number > ? ORDER BY number LIMIT 200`)
      .bind(user, after),
    db.prepare(`SELECT kind, at, asked_at, entry FROM trust_waits WHERE user_id = ?`).bind(user),
    db.prepare(`SELECT 1 WHERE ?1 LIKE 'session:%'
      OR EXISTS (SELECT 1 FROM computers WHERE user_id = ?2 AND 'computer:' || id = ?1)
      OR EXISTS (SELECT 1 FROM devices WHERE user_id = ?2 AND 'device:' || id = ?1 AND credential_hash IS NOT NULL)`)
      .bind(requester, user),
  ]);
  if (!active!.results.length) throw new ConnectError(401, requester.startsWith("device:") ? "device_removed" : "unauthenticated", "Read the list again");
  const list = (heads!.results[0] as Head | undefined) ?? null;
  const result = entries!.results.map(row => base64UrlEncode(new Uint8Array(row.bytes as number[])));
  let restart = null, deletion = null;
  for (const wait of waits!.results) {
    const when = { at: wait.at, asked_at: wait.asked_at };
    if (wait.kind === "restart") {
      const start = await TrustList.start(new Uint8Array(wait.entry as number[]));
      restart = { ...when, device_name: start.devices[0]!.name };
    } else deletion = { ...when, device_name: null };
  }
  return { account_id: user, list, entries: result, more: after + 1 + result.length < (list?.count ?? 0), restart, deletion };
}

export async function changes(db: D1Database, user: string) {
  const row = await db.prepare(`SELECT head,
    (SELECT id FROM trust_approvals WHERE user_id = ?1 AND active = 1 AND expires_at > ?2) AS approval,
    EXISTS (SELECT 1 FROM trust_waits WHERE user_id = ?1 AND kind = 'restart') AS restart,
    EXISTS (SELECT 1 FROM trust_waits WHERE user_id = ?1 AND kind = 'delete') AS deletion
    FROM trust_heads WHERE user_id = ?1`).bind(user, Date.now()).first();
  if (!row) moved(null);
  return { head: row.head, approval: row.approval, restart: !!row.restart, deletion: !!row.deletion };
}

export function checkOwner(env: Env, user: string, list: TrustList) {
  if (list.accountId !== user || list.service !== getIssuer(env)) refused("wrong_account_or_service");
}

/** Read the chain and its expected head together. Never authorize a write from a partial chain. */
export async function verified(env: Env, user: string, servers?: Set<string>) {
  const [heads, entries] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare(HEAD).bind(user),
    env.DB.prepare(`SELECT number, hash, bytes FROM trust_entries WHERE user_id = ? ORDER BY number`).bind(user),
  ]);
  const head = heads!.results[0] as Head | undefined;
  if (!head) moved(null);
  let list: TrustList | undefined;
  for (const row of entries!.results) {
    const raw = new Uint8Array(row.bytes as number[]);
    if (!list) list = await TrustList.start(raw);
    else {
      const { body } = await list.add(raw);
      if (body.kind === "host") servers?.add(body.host.serverId);
    }
    if (row.hash !== list.head || row.number !== list.length - 1) throw new TrustError("branch");
  }
  if (!list || head.id !== list.id || head.head !== list.head || head.count !== list.length) throw new TrustError("branch");
  checkOwner(env, user, list);
  return list;
}

/** A zero-row UPDATE is not a rollback. Every effect therefore checks the unique claim, never
 * merely the new head (which could also be the result of a concurrent, identical request). */
export class Change {
  readonly id = crypto.randomUUID();
  private conditions: string[] = [];
  private values: unknown[] = [];
  private writes: D1PreparedStatement[] = [];

  constructor(readonly db: D1Database, readonly user: string) {}

  require(sql: string, ...args: unknown[]) {
    this.conditions.push(`(${sql})`);
    this.values.push(...args);
  }

  /** `sql` always ends in a WHERE expression. */
  write(sql: string, ...args: unknown[]) {
    this.writes.push(this.db.prepare(`${sql} AND EXISTS (SELECT 1 FROM trust_claims WHERE mutation = ?)`)
      .bind(...args, this.id));
  }

  async commitWithResults() {
    const [claim, ...results] = await this.db.batch([
      this.db.prepare(`INSERT INTO trust_claims SELECT ? WHERE ${this.conditions.join(" AND ")}`)
        .bind(this.id, ...this.values),
      ...this.writes,
      this.db.prepare(`DELETE FROM trust_claims WHERE mutation = ?`).bind(this.id),
    ]);
    return claim!.meta.changes === 1 ? results : null;
  }

  async commit(): Promise<boolean> {
    return (await this.commitWithResults()) !== null;
  }

  async possible(): Promise<boolean> {
    return !!await this.db.prepare(`SELECT 1 WHERE ${this.conditions.join(" AND ")}`).bind(...this.values).first();
  }

  /** For device codes, beside the sessions that the caller ends: one that is approved goes, and
   * one that is being exchanged at this moment finds the counter moved. */
  endSignIns() {
    this.write(`DELETE FROM deviceCode WHERE userId = ?`, this.user);
    this.write(`UPDATE user SET sessions_ended = sessions_ended + 1 WHERE id = ?`, this.user);
  }

  append(list: TrustList, raw: Uint8Array) {
    this.write(`INSERT INTO trust_entries (user_id, list_id, number, hash, bytes) SELECT ?, ?, ?, ?, ? WHERE 1`,
      this.user, list.id, list.length - 1, list.head, toArrayBuffer(raw));
  }

  async addDevice(device: Omit<TrustDevice, "addedAt" | "addedBy">, hash: string, now: number, sessionId: string | null) {
    const id = crypto.randomUUID();
    const key = hexDecode(device.agreeKey);
    this.require(`NOT EXISTS (SELECT 1 FROM devices WHERE credential_hash = ?)
      AND NOT EXISTS (SELECT 1 FROM trust_revoked WHERE credential_hash = ?)
      AND NOT EXISTS (SELECT 1 FROM computers WHERE credential_hash = ?)`, hash, hash, hash);
    this.write(`INSERT INTO devices (id, user_id, key_id, name, public_key, public_key_hash, sign_public_key,
        credential_hash, from_before, may_approve, created_at, updated_at, last_seen_at, joined_session)
      SELECT ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, (SELECT id FROM session WHERE id = ? AND userId = ?) WHERE 1`,
      id, this.user, device.id, device.name, base64UrlEncode(key), await sha256Base64Url(key),
      base64UrlEncode(hexDecode(device.signKey)), hash, Number(device.mayApprove), now, now, now, sessionId, this.user);
    return id;
  }

  deviceCaller(id: string, trusted = false) {
    this.require(`EXISTS (SELECT 1 FROM devices WHERE id = ? AND user_id = ? AND credential_hash IS NOT NULL
      AND key_id IS NOT NULL AND (? = 0 OR may_approve = 1))`, id, this.user, Number(trusted));
  }

  removeDevice(key: string, signOut = false) {
    this.write(`INSERT INTO trust_disconnects (mutation, computer_id, device_id, kind)
      SELECT ?, c.id, d.id, 'device' FROM computers c JOIN devices d ON c.user_id = d.user_id
      WHERE d.user_id = ? AND d.key_id = ? AND c.state = 'active'`, this.id, this.user, key);
    if (signOut) {
      this.write(`DELETE FROM session WHERE id IN (SELECT joined_session FROM devices WHERE user_id = ? AND key_id = ?)`, this.user, key);
      this.write(`DELETE FROM push_subscriptions WHERE device_id IN (SELECT id FROM devices WHERE user_id = ? AND key_id = ?)`, this.user, key);
      this.write(`UPDATE devices SET credential_hash = NULL WHERE user_id = ? AND key_id = ?`, this.user, key);
    } else this.write(`DELETE FROM devices WHERE user_id = ? AND key_id = ?`, this.user, key);
  }

  removeHost(id: string, number: number) {
    keepPrefix(this, id, number);
    this.write(`INSERT INTO trust_disconnects (mutation, computer_id, kind) SELECT ?, ?, 'unlink' WHERE 1`, this.id, id);
    this.write(`DELETE FROM computers WHERE user_id = ? AND id = ?`, this.user, id);
  }

  attach(host: HostRecord, requester: string, direct: boolean, now: number) {
    // An account session cannot spend another session's reservation. A host can present
    // itself instead. After restart only that host can initiate its return.
    const itself = requester === `computer:${host.computerId}`;
    const allowed = itself ? `(state != 'waiting' OR created_at > ?)` : `(
      (state = 'waiting' AND created_at > ? AND reserved_by = ?) OR
      (state = 'active' AND server_id IS NULL AND ? = 1 AND id =
        (SELECT first_computer_id FROM trust_heads WHERE user_id = ?)))`;
    this.require(`EXISTS (SELECT 1 FROM computers WHERE user_id = ? AND id = ? AND public_key = ?
      AND (server_id IS NULL OR server_id = ?) AND ${allowed})`,
      this.user, host.computerId, base64UrlEncode(hexDecode(host.hostKey)), host.serverId, now - DAY,
      ...(itself ? [] : [requester, Number(direct), this.user]));
    this.write(`UPDATE computers SET server_id = ?, state = 'active', reserved_by = NULL, reserved_session = NULL,
      attached_device_id = (SELECT id FROM devices WHERE user_id = ? AND key_id = ?), updated_at = ?, name = ?
      WHERE user_id = ? AND id = ?`, host.serverId, this.user, host.app, now, host.name, this.user, host.computerId);
  }
}

/** Only the computer can vouch for the app beside it. Consume the grant in the same
 * transaction as the entry, so a preflight cannot spend it. */
export function updateHost(change: Change, host: HostRecord, now: number, joining: boolean) {
  const args = [change.user, host.computerId, base64UrlEncode(hexDecode(host.hostKey)), host.serverId];
  const same = `user_id = ? AND id = ? AND public_key = ? AND server_id = ? AND state = 'active'`;
  if (joining) {
    change.require(`EXISTS (SELECT 1 FROM computers WHERE ${same} AND local_app = ? AND local_app_until > ?)`,
      ...args, host.app, now);
    change.write(`UPDATE computers SET local_app = NULL, local_app_until = NULL WHERE ${same}`, ...args);
  } else change.require(`EXISTS (SELECT 1 FROM computers WHERE ${same})`, ...args);
  change.write(`UPDATE computers SET updated_at = ?, name = ?, attached_device_id =
    (SELECT id FROM devices WHERE user_id = ? AND key_id = ?) WHERE ${same}`, now, host.name, change.user, host.app, ...args);
}

export function installations(list: Pick<TrustList, "devices" | "hosts">): number {
  const apps = new Set(list.devices.map(device => device.id));
  for (const host of list.hosts) if (host.app) apps.delete(host.app);
  return list.hosts.length + apps.size;
}

export async function checkLimit(db: D1Database, user: string, before: number, after: number) {
  if (after <= before) return;
  const plan = await db.prepare(`SELECT id, max_devices FROM plans WHERE id = COALESCE(
    (SELECT plan_id FROM account_plans WHERE user_id = ?), 'free')`).bind(user).first<{ id: string; max_devices: number }>();
  if (!plan) throw new Error("Missing account plan");
  if (after > plan.max_devices) throw new ConnectError(403, "plan_limit_exceeded", "This account is full", {
    resource: "device", plan: plan.id, limit: plan.max_devices, current: before,
  });
}

export async function start(env: Env, user: string, raw: Uint8Array, hash: string, proof: unknown, sessionId: string) {
  const db = env.DB;
  const list = await TrustList.start(raw);
  checkOwner(env, user, list);
  // One that is there already is answered as before, whatever the date is by now.
  if ((await current(db, user))?.id !== list.id) checkBegun(list);
  const change = new Change(db, user);
  const computer = typeof proof === "string" && /^zhc_[A-Za-z0-9_-]{43}$/.test(proof)
    ? await sha256Hex(proof) : "";
  const legacy = await db.prepare(`SELECT id, credential_hash FROM computers
    WHERE user_id = ? AND first_trust_proof = 1 AND credential_hash = ?`).bind(user, computer)
    .first<{ id: string; credential_hash: string }>();
  if (legacy && !equal(legacy.credential_hash, computer)) unauthorisedComputer();
  change.require(`NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?) AND
    (NOT EXISTS (SELECT 1 FROM trust_legacy_accounts WHERE user_id = ?) OR
      EXISTS (SELECT 1 FROM computers WHERE user_id = ? AND id = ? AND first_trust_proof = 1))`,
    user, user, user, legacy?.id ?? null);
  change.write(`INSERT INTO trust_heads (user_id, list_id, head, count, installations, trusted, first_computer_id, recovery_id)
    SELECT ?, ?, ?, 1, 1, 1, ?, ? WHERE 1`, user, list.id, list.head, legacy?.id ?? null, await sha256Hex(hexDecode(list.recoveryKey)));
  change.write(`DELETE FROM pairing_codes WHERE computer_id IN (SELECT id FROM computers WHERE user_id = ?) AND redeemed_at IS NULL`, user);
  change.append(list, raw);
  change.require(`EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ?)`, sessionId, user);
  const id = await change.addDevice(list.devices[0]!, digest(hash), Date.now(), sessionId);
  if (await change.commit()) return { device: display((await getDeviceForUser(db, user, id))!), list: summary(list), added: true };
  const existing = await current(db, user);
  if (existing?.id === list.id) {
    const found = await db.prepare(`SELECT id, credential_hash FROM devices WHERE user_id = ? AND key_id = ?`)
      .bind(user, list.devices[0]!.id).first<{ id: string; credential_hash: string | null }>();
    if (found?.credential_hash && equal(found.credential_hash, hash)) {
      return { device: display((await getDeviceForUser(db, user, found.id))!), list: existing, added: false };
    }
  }
  if (existing) throw new ConnectError(409, "list_exists", "There is a list already");
  if (!legacy && await db.prepare(`SELECT 1 FROM trust_legacy_accounts WHERE user_id = ?`).bind(user).first()) unauthorisedComputer();
  refused("used_before");
}

function unauthorisedComputer(): never {
  throw new ConnectError(403, "computer_credential_needed", "Start on a linked computer");
}
