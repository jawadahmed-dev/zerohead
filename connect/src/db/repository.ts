import {
  constantTimeEqual,
  generateRandomToken,
  sha256Hex,
  utf8Encode,
} from "../crypto/encoding.js";
import { validateP256PublicKey } from "../crypto/p256.js";
import { ConnectError } from "../errors.js";
import { validatePushEndpoint } from "../push/endpoint.js";

export interface PlanRecord {
  id: string;
  max_computers: number;
  max_devices: number;
}

export interface ComputerRecord {
  state?: "active" | "waiting" | "rejoin";
  server_id?: string | null;
  attached_device_id?: string | null;
  id: string;
  user_id: string;
  name: string;
  public_key: string;
  created_at: number;
  updated_at: number;
  last_seen_at: number | null;
}

export interface DeviceRecord {
  key_id?: string | null;
  last_seen_at?: number | null;
  from_before?: number;
  may_approve?: number;
  id: string;
  user_id: string;
  name: string;
  public_key: string;
  public_key_hash: string;
  /** The one computer a paired device belongs to (PROTOCOL.md §10). `null` for an account device. */
  computer_id: string | null;
  created_at: number;
  updated_at: number;
}

export const DEVICE_COLUMNS =
  "id, user_id, name, public_key, public_key_hash, computer_id, created_at, updated_at, key_id, last_seen_at, from_before, may_approve";

export function approvalNeeded(status = 409): ConnectError {
  return new ConnectError(status, "approval_needed", "Approve this device first");
}

export async function hasList(db: D1Database, userId: string): Promise<boolean> {
  return !!(await db.prepare(`SELECT 1 FROM trust_heads WHERE user_id = ?`).bind(userId).first());
}

export interface PushSubscriptionRecord {
  device_id: string;
  user_id: string;
  endpoint: string;
  created_at: number;
  updated_at: number;
}

export function validateDisplayName(raw: unknown, field = "name"): string {
  if (typeof raw !== "string") {
    throw new ConnectError(400, "invalid_request", `${field} must be a non-empty string`);
  }
  const trimmed = raw.trim();
  if (trimmed.length === 0 || trimmed.length > 100) {
    throw new ConnectError(
      400,
      "invalid_request",
      `${field} must be between 1 and 100 characters`,
    );
  }
  return trimmed;
}

export async function getAccountPlan(db: D1Database, userId: string): Promise<PlanRecord> {
  const existing = await db
    .prepare(
      `SELECT p.id, p.max_computers, p.max_devices
       FROM account_plans ap
       JOIN plans p ON p.id = ap.plan_id
       WHERE ap.user_id = ?`,
    )
    .bind(userId)
    .first<PlanRecord>();

  if (existing) {
    return existing;
  }

  const now = Date.now();
  await db
    .prepare(
      `INSERT OR IGNORE INTO account_plans (user_id, plan_id, updated_at)
       VALUES (?, 'free', ?)`,
    )
    .bind(userId, now)
    .run();

  const fallback = await db
    .prepare(`SELECT id, max_computers, max_devices FROM plans WHERE id = 'free'`)
    .first<PlanRecord>();

  if (!fallback) {
    throw new ConnectError(500, "internal_error", "Default free plan is missing from database");
  }
  return fallback;
}

export async function getAccountUsage(
  db: D1Database,
  userId: string,
): Promise<{ computers: number; devices: number; trusted: number }> {
  const row = await db
    .prepare(
      `SELECT
        (SELECT COUNT(*) FROM computers WHERE user_id = ?1 AND state = 'active') AS computers,
        COALESCE((SELECT installations FROM trust_heads WHERE user_id = ?1),
          (SELECT COUNT(*) FROM devices WHERE user_id = ?1 AND computer_id IS NULL)) AS devices,
        COALESCE((SELECT trusted FROM trust_heads WHERE user_id = ?1), 0) AS trusted`,
    )
    .bind(userId)
    .first<{ computers: number; devices: number; trusted: number }>();

  return {
    computers: row?.computers ?? 0,
    devices: row?.devices ?? 0,
    trusted: row?.trusted ?? 0,
  };
}

export async function registerComputer(
  db: D1Database,
  input: { userId: string; name: unknown; publicKey: unknown; serverId?: unknown; requester: string; sessionId: string | null },
): Promise<{ computer: ComputerRecord; credential: string }> {
  const name = validateDisplayName(input.name);
  if (typeof input.publicKey !== "string") {
    throw new ConnectError(400, "invalid_public_key", "public_key must be a base64url string");
  }
  const validatedKey = await validateP256PublicKey(input.publicKey);
  const plan = await getAccountPlan(db, input.userId);
  const waiting = await hasList(db, input.userId);
  const server = input.serverId;
  if (waiting && (typeof server !== "string" || !/^[!-~]{1,128}$/.test(server))) {
    throw new ConnectError(400, "invalid_request", "server_id is required");
  }

  const id = crypto.randomUUID();
  const credential = generateRandomToken("zhc_", 32);
  const credentialHash = await sha256Hex(credential);
  const now = Date.now();

  const insertResult = await db
    .prepare(
      `INSERT INTO computers (id, user_id, name, public_key, credential_hash, created_at, updated_at,
                              state, server_id, reserved_by, reserved_session)
       SELECT ?1, ?2, ?3, ?4, ?5, ?6, ?6, ?7, ?8, ?9, CASE WHEN ?7 = 'waiting' THEN ?11 END
       WHERE (?7 = 'waiting') = EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?2)
         AND NOT EXISTS (SELECT 1 FROM devices WHERE credential_hash = ?5)
         AND NOT EXISTS (SELECT 1 FROM trust_revoked WHERE credential_hash = ?5)
         AND (SELECT count(*) FROM computers WHERE user_id = ?2 AND state = ?7
           AND (?7 != 'waiting' OR (reserved_by = ?9 AND created_at > ?6 - 86400000))) < ?10
         AND (?7 != 'waiting' OR ?11 IS NULL OR (SELECT count(*) FROM computers WHERE user_id = ?2
           AND state = 'waiting' AND reserved_session IS NOT NULL AND created_at > ?6 - 86400000) < 20)
         AND (EXISTS (SELECT 1 FROM session WHERE id = ?11 AND userId = ?2)
           OR EXISTS (SELECT 1 FROM devices WHERE user_id = ?2 AND 'device:' || id = ?9 AND credential_hash IS NOT NULL))`,
    )
    .bind(
      id,
      input.userId,
      name,
      validatedKey.normalized,
      credentialHash,
      now,
      waiting ? "waiting" : "active",
      waiting ? server : null,
      waiting ? input.requester : null,
      waiting ? 5 : plan.max_computers,
      input.sessionId,
    )
    .run();

  if ((insertResult.meta.changes ?? 0) === 0) {
    const stillHere = await db.prepare(`SELECT 1 FROM session WHERE id = ? AND userId = ?
      UNION ALL SELECT 1 FROM devices WHERE user_id = ? AND 'device:' || id = ? AND credential_hash IS NOT NULL`)
      .bind(input.sessionId, input.userId, input.userId, input.requester).first();
    if (!stillHere) throw new ConnectError(401, "unauthenticated", "Sign in again");
    if (waiting) throw new ConnectError(409, "too_many_waiting_computers", "Too many computers are waiting");
    if (await hasList(db, input.userId)) throw approvalNeeded();
    const usage = await getAccountUsage(db, input.userId);
    throw new ConnectError(
      403,
      "plan_limit_exceeded",
      `Your ${plan.id} plan allows at most ${plan.max_computers} computer(s)`,
      {
        resource: "computer",
        plan: plan.id,
        limit: plan.max_computers,
        current: usage.computers,
      },
    );
  }

  return {
    computer: {
      id,
      user_id: input.userId,
      name,
      public_key: validatedKey.normalized,
      created_at: now,
      updated_at: now,
      last_seen_at: null,
      ...(waiting ? { state: "waiting" as const, server_id: server as string, attached_device_id: null } : {}),
    },
    credential,
  };
}

export async function listComputers(
  db: D1Database,
  userId: string,
): Promise<ComputerRecord[]> {
  const { results } = await db
    .prepare(
      `SELECT id, user_id, name, public_key, created_at, updated_at, last_seen_at, state, server_id, attached_device_id
       FROM computers
       WHERE user_id = ? AND state = 'active'
       ORDER BY created_at ASC`,
    )
    .bind(userId)
    .all<ComputerRecord>();

  return results;
}

export async function getComputerForUser(
  db: D1Database,
  userId: string,
  computerId: string,
): Promise<ComputerRecord | null> {
  return db
    .prepare(
      `SELECT id, user_id, name, public_key, created_at, updated_at, last_seen_at, state, server_id, attached_device_id
       FROM computers
       WHERE id = ? AND user_id = ?`,
    )
    .bind(computerId, userId)
    .first<ComputerRecord>();
}

export async function authenticateComputer(
  db: D1Database,
  credential: string,
): Promise<ComputerRecord | null> {
  if (!/^zhc_[A-Za-z0-9_-]{43}$/.test(credential)) {
    return null;
  }
  const hash = await sha256Hex(credential);
  const row = await db
    .prepare(
      `SELECT id, user_id, name, public_key, credential_hash, created_at, updated_at, last_seen_at, state, server_id, attached_device_id
       FROM computers
       WHERE credential_hash = ? AND (state != 'waiting' OR created_at > ?)`,
    )
    .bind(hash, Date.now() - 86_400_000)
    .first<ComputerRecord & { credential_hash: string }>();

  if (!row) {
    return null;
  }
  if (!constantTimeEqual(utf8Encode(row.credential_hash), utf8Encode(hash))) {
    return null;
  }

  return {
    id: row.id,
    user_id: row.user_id,
    name: row.name,
    public_key: row.public_key,
    created_at: row.created_at,
    updated_at: row.updated_at,
    last_seen_at: row.last_seen_at,
    state: row.state,
    server_id: row.server_id,
    attached_device_id: row.attached_device_id,
  };
}

export async function touchComputerLastSeen(
  db: D1Database,
  computerId: string,
): Promise<void> {
  await db
    .prepare(`UPDATE computers SET last_seen_at = ? WHERE id = ?`)
    .bind(Date.now(), computerId)
    .run();
}

export async function renameComputer(
  db: D1Database,
  userId: string,
  computerId: string,
  rawName: unknown,
): Promise<ComputerRecord> {
  const name = validateDisplayName(rawName);
  const now = Date.now();
  const res = await db
    .prepare(
      `UPDATE computers
       SET name = ?, updated_at = ?
       WHERE id = ? AND user_id = ? AND server_id IS NULL AND state = 'active'`,
    )
    .bind(name, now, computerId, userId)
    .run();

  if ((res.meta.changes ?? 0) === 0) {
    if (await getComputerForUser(db, userId, computerId)) throw approvalNeeded();
    throw new ConnectError(404, "computer_not_found", "Computer not found");
  }

  const updated = await getComputerForUser(db, userId, computerId);
  if (!updated) {
    throw new ConnectError(404, "computer_not_found", "Computer not found");
  }
  return updated;
}

export async function deleteComputer(
  db: D1Database,
  userId: string,
  computerId: string,
  self = false,
): Promise<boolean> {
  const res = await db
    .prepare(`DELETE FROM computers WHERE id = ?1 AND user_id = ?2
      AND (server_id IS NULL OR state = 'waiting' OR (?3 = 1 AND state = 'rejoin'))
      AND (?3 = 1 OR NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?2))`)
    .bind(computerId, userId, Number(self))
    .run();

  return (res.meta.changes ?? 0) > 0;
}

export async function registerDevice(
  db: D1Database,
  input: { userId: string; name: unknown; publicKey: unknown; sessionId: string },
): Promise<DeviceRecord> {
  const name = validateDisplayName(input.name);
  if (typeof input.publicKey !== "string") {
    throw new ConnectError(400, "invalid_public_key", "public_key must be a base64url string");
  }
  const validatedKey = await validateP256PublicKey(input.publicKey);
  const plan = await getAccountPlan(db, input.userId);

  const id = crypto.randomUUID();
  const now = Date.now();

  const insertResult = await db
    .prepare(
      `INSERT INTO devices (id, user_id, name, public_key, public_key_hash, created_at, updated_at)
       SELECT ?, ?, ?, ?, ?, ?, ?
       WHERE (SELECT COUNT(*) FROM devices WHERE user_id = ? AND computer_id IS NULL) < ?
         AND NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?2)
         AND EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ?2)`,
    )
    .bind(
      id,
      input.userId,
      name,
      validatedKey.normalized,
      validatedKey.hash,
      now,
      now,
      input.userId,
      plan.max_devices,
      input.sessionId,
    )
    .run();

  if ((insertResult.meta.changes ?? 0) === 0) {
    if (!await db.prepare(`SELECT 1 FROM session WHERE id = ? AND userId = ?`).bind(input.sessionId, input.userId).first()) {
      throw new ConnectError(401, "unauthenticated", "Sign in again");
    }
    if (await hasList(db, input.userId)) throw approvalNeeded();
    const usage = await getAccountUsage(db, input.userId);
    throw new ConnectError(
      403,
      "plan_limit_exceeded",
      `Your ${plan.id} plan allows at most ${plan.max_devices} device(s)`,
      {
        resource: "device",
        plan: plan.id,
        limit: plan.max_devices,
        current: usage.devices,
      },
    );
  }

  return {
    id,
    user_id: input.userId,
    name,
    public_key: validatedKey.normalized,
    public_key_hash: validatedKey.hash,
    computer_id: null,
    created_at: now,
    updated_at: now,
  };
}

/**
 * The account's own devices: those registered from an account session. A device paired to one
 * computer is not among them (it is not the account's to use, and it does not count against the
 * plan).
 */
export async function listDevices(
  db: D1Database,
  userId: string,
  includePaired = false,
): Promise<DeviceRecord[]> {
  const { results } = await db
    .prepare(
      `SELECT ${DEVICE_COLUMNS}
       FROM devices
       WHERE user_id = ? AND (computer_id IS NULL OR ? = 1)
       ORDER BY created_at ASC`,
    )
    .bind(userId, Number(includePaired))
    .all<DeviceRecord>();

  return results;
}

/**
 * What a computer may see of its account's devices: the account's own, and the ones paired to
 * this computer. Never a device paired to another computer of the account.
 */
export async function listDevicesVisibleToComputer(
  db: D1Database,
  userId: string,
  computerId: string,
): Promise<DeviceRecord[]> {
  const { results } = await db
    .prepare(
      `SELECT ${DEVICE_COLUMNS}
       FROM devices
       WHERE user_id = ? AND (computer_id IS NULL OR computer_id = ?)
       ORDER BY created_at ASC`,
    )
    .bind(userId, computerId)
    .all<DeviceRecord>();

  return results;
}

export async function getDeviceForUser(
  db: D1Database,
  userId: string,
  deviceId: string,
): Promise<DeviceRecord | null> {
  return db
    .prepare(
      `SELECT ${DEVICE_COLUMNS}
       FROM devices
       WHERE id = ? AND user_id = ?`,
    )
    .bind(deviceId, userId)
    .first<DeviceRecord>();
}

export async function deleteDevice(
  db: D1Database,
  userId: string,
  deviceId: string,
): Promise<boolean> {
  const existing = await getDeviceForUser(db, userId, deviceId);
  if (!existing) {
    return false;
  }
  if (existing.key_id) throw new ConnectError(409, "entry_needed", "Remove this device with a signed entry");

  await db.batch([
    db
      .prepare(`DELETE FROM push_subscriptions WHERE device_id = ? AND user_id = ?`)
      .bind(deviceId, userId),
    db
      .prepare(`DELETE FROM devices WHERE id = ? AND user_id = ?`)
      .bind(deviceId, userId),
  ]);

  return true;
}

export { validatePushEndpoint };

export async function upsertPushSubscription(
  db: D1Database,
  input: {
    userId: string;
    deviceId: string;
    endpoint: unknown;
    /** The address of a phone app, already checked, in place of `endpoint`. */
    app?: string;
    extraAllowedHosts?: string;
    allowLoopback?: boolean;
  },
): Promise<PushSubscriptionRecord> {
  const endpoint = input.app ?? validatePushEndpoint(
    input.endpoint,
    input.extraAllowedHosts,
    input.allowLoopback === true,
  );
  const device = await getDeviceForUser(db, input.userId, input.deviceId);
  if (!device) {
    throw new ConnectError(404, "device_not_found", "Device not found");
  }

  const now = Date.now();
  const saved = await db
    .prepare(
      `INSERT INTO push_subscriptions (device_id, user_id, endpoint, created_at, updated_at)
       SELECT ?, ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM devices WHERE id = ?1 AND user_id = ?2
          AND (key_id IS NULL OR credential_hash IS NOT NULL))
       ON CONFLICT(device_id) DO UPDATE SET
         endpoint = excluded.endpoint,
         updated_at = excluded.updated_at`,
    )
    .bind(input.deviceId, input.userId, endpoint, now, now)
    .run();
  if (!saved.meta.changes) throw new ConnectError(404, "device_not_found", "Device not found");

  return {
    device_id: input.deviceId,
    user_id: input.userId,
    endpoint,
    created_at: now,
    updated_at: now,
  };
}

/**
 * `computerId` is the computer that sends: a device paired to another computer of the account is
 * not one it can reach.
 */
export async function getPushSubscriptionForUserDevice(
  db: D1Database,
  userId: string,
  deviceId: string,
  computerId?: string,
): Promise<PushSubscriptionRecord | null> {
  return db
    .prepare(
      `SELECT p.device_id, p.user_id, p.endpoint, p.created_at, p.updated_at
       FROM push_subscriptions p
       JOIN devices d ON d.id = p.device_id
       WHERE p.device_id = ? AND p.user_id = ?
         AND (? IS NULL OR d.computer_id IS NULL OR d.computer_id = ?)`,
    )
    .bind(deviceId, userId, computerId ?? null, computerId ?? null)
    .first<PushSubscriptionRecord>();
}

export async function deletePushSubscription(
  db: D1Database,
  userId: string,
  deviceId: string,
): Promise<boolean> {
  const res = await db
    .prepare(`DELETE FROM push_subscriptions WHERE device_id = ? AND user_id = ?`)
    .bind(deviceId, userId)
    .run();

  return (res.meta.changes ?? 0) > 0;
}

export interface DeviceCodeLookupRecord {
  id: string;
  userCode: string;
  userId: string | null;
  expiresAt: string;
  status: string;
  clientId: string | null;
  scope: string | null;
}

/**
 * Read-only lookup of a Better Auth deviceCode row by userCode.
 * Never mutates userId or status.
 */
export async function findDeviceCodeByUserCodeReadOnly(
  db: D1Database,
  rawUserCode: string,
): Promise<DeviceCodeLookupRecord | null> {
  const query = `SELECT id, userCode, userId, expiresAt, status, clientId, scope
                 FROM deviceCode
                 WHERE userCode = ?`;
  const exact = await db
    .prepare(query)
    .bind(rawUserCode)
    .first<DeviceCodeLookupRecord>();
  if (exact) {
    return exact;
  }
  const normalized = rawUserCode.replace(/[^a-zA-Z0-9]/g, "").toUpperCase();
  if (normalized === rawUserCode || normalized.length === 0) {
    return null;
  }
  return db
    .prepare(query)
    .bind(normalized)
    .first<DeviceCodeLookupRecord>();
}
