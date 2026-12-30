import { hmacSha256Hex } from "../crypto/encoding.js";
import { bump, clientOfAddress, giveBack } from "../db/attempts.js";
import type { Env } from "../env.js";

export interface SendAllowance {
  allowed: boolean;
  /** When refused: how long until the limit that refused lets one through. */
  retryAfterMs: number;
  /** Gives the email back to the limits: it did not go. */
  giveBack: () => Promise<void>;
}

/** How many may go in a window, counted in `bucket`. */
export type SendLimit = [bucket: string, windowMs: number, most: number];

/** A network address as a limit's key: only a keyed hash of it is kept, as for pairing codes. */
export function addressKey(env: Env, purpose: string, address: string): Promise<string> {
  return hmacSha256Hex(env.BETTER_AUTH_SECRET, `${purpose}:${clientOfAddress(address)}`);
}

/** Counts one email against every limit. The count is the check. One refused counts for nothing. */
export async function allowSend(db: D1Database, limits: SendLimit[], now: number): Promise<SendAllowance> {
  const buckets = limits.map(([bucket]) => bucket);
  let retryAfterMs = 0;
  for (const [bucket, windowMs, most] of limits) {
    const counted = await bump(db, bucket, now, windowMs);
    if (counted.count > most) retryAfterMs = Math.max(retryAfterMs, counted.retryAfterMs, 1000);
  }
  const giveBackAll = () => giveBack(db, buckets);
  if (retryAfterMs > 0) {
    await giveBackAll();
    return { allowed: false, retryAfterMs, giveBack: async () => undefined };
  }
  return { allowed: true, retryAfterMs: 0, giveBack: giveBackAll };
}
