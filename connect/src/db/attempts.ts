import { ConnectError } from "../errors.js";

/**
 * The client an address stands for. IPv4-mapped IPv6 is the IPv4 address; any other IPv6 address
 * is its /64 (the first four groups of the expanded address), because one host owns a whole /64
 * and could otherwise use a new address for every try.
 */
export function clientOfAddress(raw: string): string {
  let address = raw.trim().toLowerCase().split("%")[0]!;
  if (!address.includes(":")) return address || "unknown";
  const mapped = /^(?:0{0,4}:){2,5}ffff:(\d+\.\d+\.\d+\.\d+)$/.exec(address);
  if (mapped) return mapped[1]!;
  // An embedded dotted IPv4 tail is two groups.
  const dotted = /^(.*:)(\d+)\.(\d+)\.(\d+)\.(\d+)$/.exec(address);
  if (dotted) {
    const [a, b, c, d] = dotted.slice(2).map(Number) as [number, number, number, number];
    address = `${dotted[1]}${((a << 8) | b).toString(16)}:${((c << 8) | d).toString(16)}`;
  }
  const halves = address.split("::");
  if (halves.length > 2) return address;
  const head = halves[0] ? halves[0].split(":") : [];
  const tail = halves.length === 2 && halves[1] ? halves[1].split(":") : [];
  const fill = halves.length === 2 ? 8 - head.length - tail.length : 0;
  const groups = [...head, ...Array(Math.max(fill, 0)).fill("0"), ...tail].map((g) => g.padStart(4, "0"));
  if (groups.length !== 8) return address;
  // ::ffff:a.b.c.d written in hex groups.
  if (groups.slice(0, 5).every((g) => g === "0000") && groups[5] === "ffff") {
    const hi = Number.parseInt(groups[6]!, 16);
    const lo = Number.parseInt(groups[7]!, 16);
    return `${hi >> 8}.${hi & 255}.${lo >> 8}.${lo & 255}`;
  }
  return `${groups.slice(0, 4).join(":")}::/64`;
}

/**
 * Counts one more attempt in a bucket and says how many there are in its window now. The
 * increment is the check: one statement, so requests that start together are counted one by one
 * and no more than the limit get past.
 */
export async function bump(
  db: D1Database,
  bucket: string,
  now: number,
  windowMs: number,
): Promise<{ count: number; retryAfterMs: number }> {
  const stale = now - windowMs;
  const row = await db
    .prepare(
      `INSERT INTO pairing_attempts (bucket, window_start, count) VALUES (?, ?, 1)
       ON CONFLICT(bucket) DO UPDATE SET
         count = CASE WHEN window_start <= ? THEN 1 ELSE count + 1 END,
         window_start = CASE WHEN window_start <= ? THEN ? ELSE window_start END
       RETURNING count, window_start`,
    )
    .bind(bucket, now, stale, stale, now)
    .first<{ count: number; window_start: number }>();
  if (!row) throw new ConnectError(500, "internal_error", "Internal server error");
  return { count: row.count, retryAfterMs: Math.max(0, row.window_start + windowMs - now) };
}

/** Gives back an attempt that should not count (a right code, a try that was refused). */
export async function giveBack(db: D1Database, buckets: string[]): Promise<void> {
  await db.batch(
    buckets.map((bucket) =>
      db.prepare(`UPDATE pairing_attempts SET count = MAX(count - 1, 0) WHERE bucket = ?`).bind(bucket),
    ),
  );
}
