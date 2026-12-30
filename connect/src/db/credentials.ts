import {
  constantTimeEqual,
  sha256Hex,
  utf8Encode,
} from "../crypto/encoding.js";
import { DEVICE_COLUMNS, type DeviceRecord } from "./repository.js";

export const DEVICE_CREDENTIAL_PREFIX = "zhd_";

/** Removes a device paired to this computer. `false` for any other device. */
export async function deletePairedDevice(
  db: D1Database,
  computerId: string,
  deviceId: string,
): Promise<boolean> {
  const result = await db
    .prepare(`DELETE FROM devices WHERE id = ? AND computer_id = ?`)
    .bind(deviceId, computerId)
    .run();
  return (result.meta.changes ?? 0) > 0;
}

/**
 * The listed or legacy device a credential belongs to. Looked up by the hash,
 * then compared in constant time like the computer's credential.
 */
export async function authenticateDeviceCredential(
  db: D1Database,
  credential: string,
): Promise<DeviceRecord | null> {
  if (!credential.startsWith(DEVICE_CREDENTIAL_PREFIX) || credential.length < 16 || credential.length > 128) {
    return null;
  }
  const hash = await sha256Hex(credential);
  const row = await db
    .prepare(
      `SELECT ${DEVICE_COLUMNS}, credential_hash
       FROM devices WHERE credential_hash = ?`,
    )
    .bind(hash)
    .first<DeviceRecord & { credential_hash: string }>();
  if (!row) return null;
  if (!constantTimeEqual(utf8Encode(row.credential_hash), utf8Encode(hash))) return null;
  if (row.computer_id === null && (!row.key_id || !/^zhd_[A-Za-z0-9_-]{43}$/.test(credential))) return null;
  const now = Date.now();
  if (!row.last_seen_at || row.last_seen_at < now - 60_000) {
    await db.prepare(`UPDATE devices SET last_seen_at = ? WHERE id = ? AND credential_hash = ?`)
      .bind(now, row.id, hash).run();
    row.last_seen_at = now;
  }
  const { credential_hash: _hash, ...device } = row;
  return device;
}
