/** A link left by a release from before trust lists. Only for temporary test homes. */
import { createECDH } from "node:crypto";
import { writeFile } from "node:fs/promises";
import path from "node:path";
import { assert, bearerFromCookie } from "./interop-support.js";

export async function linkedBefore(origin: string, home: string, name: string, email: string, password: string) {
  assert(/^http:\/\/127\.0\.0\.1:\d+$/.test(origin), "expected local test service");
  const signup = await fetch(`${origin}/api/auth/sign-up/email`, {
    method: "POST", headers: { "content-type": "application/json", origin },
    body: JSON.stringify({ email, password, name: "Owner" }),
  });
  assert(signup.ok, `legacy sign-up: ${signup.status}`);
  const token = bearerFromCookie(signup);
  const { user } = await signup.json() as { user: { id: string; name: string; email: string } };
  const keys = createECDH("prime256v1");
  const publicKey = keys.generateKeys();
  const registered = await fetch(`${origin}/v1/computers`, {
    method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` },
    body: JSON.stringify({ name, public_key: publicKey.toString("base64url") }),
  });
  assert(registered.ok, `legacy link: ${registered.status}`);
  const { credential, computer } = await registered.json() as { credential: string; computer: { id: string } };
  const signedOut = await fetch(`${origin}/api/auth/sign-out`, {
    method: "POST", headers: { "content-type": "application/json", origin, authorization: `Bearer ${token}` }, body: "{}",
  });
  assert(signedOut.ok, "legacy sign-out failed");
  const privateKey = Buffer.from(keys.getPrivateKey("hex").padStart(64, "0"), "hex");
  await writeFile(path.join(home, "connect-link.json"), JSON.stringify({
    service_url: origin, account: { id: user.id, name: user.name, email: user.email }, linked_at: Date.now(),
    computer: { computer_id: computer.id, user_id: user.id, credential },
    keys: { public_key: [...publicKey], private_key: [...privateKey] },
  }), { mode: 0o600, flag: "wx" });
}
