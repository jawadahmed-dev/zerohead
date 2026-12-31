import { env } from "cloudflare:workers";
import { generateRandomToken, sha256Hex } from "../src/crypto/encoding.js";
import { generateP256PublicKey } from "./helpers.js";

/** Restore a pre-upgrade row. No test-only registration path in the service. */
export async function oldDevice(computerId: string) {
  const key = await generateP256PublicKey();
  const credential = generateRandomToken("zhd_", 32);
  const device = { id: crypto.randomUUID(), name: "Old browser", public_key_hash: key.hash };
  const result = await env.DB.prepare(`INSERT INTO devices
    (id,user_id,name,public_key,public_key_hash,computer_id,credential_hash,created_at,updated_at)
    SELECT ?, user_id, ?, ?, ?, id, ?, 1, 1 FROM computers WHERE id = ?`)
    .bind(device.id, device.name, key.base64url, key.hash, await sha256Hex(credential), computerId).run();
  if (result.meta.changes !== 1) throw new Error("Missing legacy computer");
  return { device, credential };
}
