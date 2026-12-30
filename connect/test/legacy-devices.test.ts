import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { oldDevice } from "./before.js";
import { bump, clientOfAddress, giveBack } from "../src/db/attempts.js";
import { dropOldCodes } from "../src/account/codes.js";
import { hmacSha256Hex } from "../src/crypto/encoding.js";
import { verifyAccessPassOffline } from "../src/crypto/access-pass.js";
import type { JwksDocument } from "../src/crypto/access-pass.js";
import { apiFetch, BASE_URL, connectTestWebSocket, generateP256PublicKey, signUpUser } from "./helpers.js";

interface Setup {
  owner: Awaited<ReturnType<typeof signUpUser>>;
  computer: { id: string; public_key: string };
  credential: string;
}

async function linkedComputer(): Promise<Setup> {
  const owner = await signUpUser(`pair-${crypto.randomUUID()}@example.com`);
  const key = await generateP256PublicKey();
  const res = await apiFetch("/v1/computers", {
    method: "POST",
    headers: { "Content-Type": "application/json", Cookie: owner.cookie },
    body: JSON.stringify({ name: "Desk", public_key: key.base64url }),
  });
  const body = (await res.json()) as { computer: Setup["computer"]; credential: string };
  return { owner, computer: body.computer, credential: body.credential };
}

function bearer(token: string, extra: Record<string, string> = {}): Record<string, string> {
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json", ...extra };
}

const pair = (setup: Setup) => oldDevice(setup.computer.id);

it("keeps shared address buckets, atomic reservations and refunds", async () => {
  expect(clientOfAddress("::ffff:198.51.100.1")).toBe("198.51.100.1");
  expect(clientOfAddress("::ffff:c633:6401")).toBe("198.51.100.1");
  expect(clientOfAddress("2001:db8::1")).toBe(clientOfAddress("2001:0DB8:0:0:1::2"));
  const bucket = crypto.randomUUID();
  const counts = await Promise.all(Array.from({ length: 5 }, () => bump(env.DB, bucket, 100, 60)));
  expect(counts.map(r => r.count).sort()).toEqual([1, 2, 3, 4, 5]);
  await giveBack(env.DB, [bucket]);
  expect((await bump(env.DB, bucket, 159, 60)).count).toBe(5);
  expect((await bump(env.DB, bucket, 160, 60)).count).toBe(1);
});

describe("what a paired device can reach", () => {
  it("refuses even an outstanding code, keeps the old cookie and bearer scoped, and drains only codes", async () => {
    const setup = await linkedComputer();
    const { device, credential } = await pair(setup);
    const id = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO pairing_codes(id,computer_id,code_hash,created_at,expires_at) VALUES (?,?,?,?,?)")
      .bind(id, setup.computer.id, await hmacSha256Hex(env.BETTER_AUTH_SECRET, "pairing-code:ABCDEFGHJK"), Date.now(), Date.now()+600000).run();
    const cookie = { Cookie: `__Host-zh_device=${credential}`, Origin: BASE_URL, "Content-Type": "application/json" };
    const codes = "/v1/computers/me/pairing-codes";
    for (const [method, path] of [["POST", codes], ["GET", `${codes}/${id}`], ["DELETE", `${codes}/${id}`], ["POST", "/v1/pairing/redeem"], ["GET", "/v1/pairing/session"]] as const) {
      const response = await apiFetch(path, { method, headers: path.startsWith(codes) ? bearer(setup.credential) : cookie,
        body: method === "POST" ? JSON.stringify({code: "ABCDE-FGHJK", name: "Phone", public_key: (await generateP256PublicKey()).base64url}) : undefined });
      expect(response.status, path).toBe(410);
      expect(response.headers.get("set-cookie")).toBeNull();
      expect(await response.json()).toMatchObject({ error: { code: "update_required", message: expect.stringContaining("Update zerohead") } });
    }
    await dropOldCodes(env.DB);
    expect(await env.DB.prepare("SELECT id FROM pairing_codes WHERE id = ?").bind(id).first()).toBeNull();
    expect((await apiFetch("/v1/me", { headers: cookie })).status).toBe(401);
    const jwks = await (await apiFetch("/.well-known/jwks.json")).json() as JwksDocument;
    const pass = (headers: Record<string,string>) => apiFetch(`/v1/computers/${setup.computer.id}/access-pass`, {
      method: "POST", headers, body: JSON.stringify({ device_id: device.id }),
    });
    expect((await pass({ ...cookie, Origin: "https://other.example" })).status).toBe(403);
    for (const headers of [cookie, bearer(credential)]) {
      const response = await pass(headers);
      expect(response.status).toBe(200);
      const { token } = await response.json() as {token: string};
      await verifyAccessPassOffline(token, jwks, { expectedIssuer: BASE_URL, expectedComputerId: setup.computer.id,
        expectedUserId: setup.owner.user.id, expectedDeviceId: device.id, expectedDevicePubHash: device.public_key_hash });
    }
    const account = await apiFetch("/v1/me", { headers: { Cookie: setup.owner.cookie } });
    expect(await account.json()).toMatchObject({ usage: { devices: 0 } });
  });
  it("is its own computer, and never the account or another computer", async () => {
    const setup = await linkedComputer();
    const paired = await pair(setup);
    const headers = bearer(paired.credential);

    // The account: every account route turns it away.
    for (const [method, path, body] of [
      ["GET", "/v1/me"],
      ["GET", "/v1/computers"],
      ["GET", "/v1/devices"],
      ["POST", "/v1/devices", { name: "x", public_key: (await generateP256PublicKey()).base64url }],
      ["POST", "/v1/computers", { name: "x", public_key: (await generateP256PublicKey()).base64url }],
      ["GET", `/v1/computers/${setup.computer.id}/status`],
      ["PATCH", `/v1/computers/${setup.computer.id}`, { name: "x" }],
      ["DELETE", `/v1/computers/${setup.computer.id}`],
      ["DELETE", `/v1/devices/${paired.device.id}`],
      ["GET", "/api/auth/get-session"],
    ] as Array<[string, string, unknown?]>) {
      const res = await apiFetch(path, {
        method,
        headers,
        ...(body ? { body: JSON.stringify(body) } : {}),
      });
      if (path === "/api/auth/get-session") {
        expect(await res.json()).toBeNull();
      } else {
        expect(res.status, `${method} ${path}`).toBe(401);
      }
    }
    // The computer's own routes too.
    for (const [method, path] of [
      ["GET", "/v1/computers/me"],
      ["GET", "/v1/computers/me/devices"],
      ["DELETE", "/v1/computers/me"],
      ["POST", "/v1/push/send"],
    ]) {
      const res = await apiFetch(path!, { method, headers, body: method === "POST" ? "{}" : undefined });
      expect(res.status, `${method} ${path}`).toBe(401);
    }

    // Another computer of the same account: its pass is refused.
    const second = crypto.randomUUID();
    const secondKey = await generateP256PublicKey();
    await env.DB.prepare(
      `INSERT INTO computers (id, user_id, name, public_key, credential_hash, created_at, updated_at)
       VALUES (?, ?, 'Second', ?, ?, 1, 1)`,
    )
      .bind(second, setup.owner.user.id, secondKey.base64url, crypto.randomUUID())
      .run();
    const toOther = await apiFetch(`/v1/computers/${second}/access-pass`, {
      method: "POST",
      headers,
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(toOther.status).toBe(404);
    const relayOther = await connectTestWebSocket(
      `/v1/relay/device/${second}?device_id=${paired.device.id}`,
      { Authorization: `Bearer ${paired.credential}` },
    );
    expect(relayOther.status).toBe(404);

    // The account owner cannot mint a pass for this device on another computer either.
    const byOwner = await apiFetch(`/v1/computers/${second}/access-pass`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Cookie: setup.owner.cookie },
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(byOwner.status).toBe(404);

    // Another account's computer, and another device's ID: not found, not allowed.
    const stranger = await linkedComputer();
    const toStranger = await apiFetch(`/v1/computers/${stranger.computer.id}/access-pass`, {
      method: "POST",
      headers,
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(toStranger.status).toBe(404);
    const otherDevice = await pair(stranger);
    const asOther = await apiFetch(`/v1/computers/${setup.computer.id}/access-pass`, {
      method: "POST",
      headers,
      body: JSON.stringify({ device_id: otherDevice.device.id }),
    });
    expect(asOther.status).toBe(404);
  });

  it("is not a computer credential, and a computer credential is not a device's", async () => {
    const setup = await linkedComputer();
    const paired = await pair(setup);
    const asDevice = await apiFetch(`/v1/computers/${setup.computer.id}/access-pass`, {
      method: "POST",
      headers: bearer(setup.credential),
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(asDevice.status).toBe(401);
    const forgedPass = await apiFetch(`/v1/computers/${setup.computer.id}/access-pass`, {
      method: "POST",
      headers: bearer("zhd_" + "A".repeat(43)),
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(forgedPass.status).toBe(401);
  });

  it("reaches its computer through the relay, and is turned away once removed", async () => {
    const setup = await linkedComputer();
    const paired = await pair(setup);
    const computerSide = await connectTestWebSocket("/v1/relay/computer", {
      Authorization: `Bearer ${setup.credential}`,
    });
    expect(computerSide.status).toBe(101);
    const deviceSide = await connectTestWebSocket(
      `/v1/relay/device/${setup.computer.id}?device_id=${paired.device.id}`,
      { Authorization: `Bearer ${paired.credential}` },
    );
    expect(deviceSide.status).toBe(101);
    const open = (await computerSide.socket!.nextMessage()) as Uint8Array;
    expect(new TextDecoder().decode(open.slice(5))).toBe(paired.device.id);

    // The computer removes it: the socket closes at once and the credential is dead.
    const removed = await apiFetch(`/v1/computers/me/devices/${paired.device.id}`, {
      method: "DELETE",
      headers: bearer(setup.credential),
    });
    expect(removed.status).toBe(200);
    expect((await deviceSide.socket!.waitForClose()).code).toBe(4004);
    const after = await apiFetch(`/v1/computers/${setup.computer.id}/access-pass`, {
      method: "POST",
      headers: bearer(paired.credential),
      body: JSON.stringify({ device_id: paired.device.id }),
    });
    expect(after.status).toBe(401);
    // A computer cannot remove another computer's device, or an account device.
    const other = await linkedComputer();
    const otherPaired = await pair(other);
    const notYours = await apiFetch(`/v1/computers/me/devices/${otherPaired.device.id}`, {
      method: "DELETE",
      headers: bearer(setup.credential),
    });
    expect(notYours.status).toBe(404);
    computerSide.socket!.close();
  });

  it("can forget itself, and goes with its computer when that is unlinked", async () => {
    const setup = await linkedComputer();
    const paired = await pair(setup);
    const forget = await apiFetch("/v1/devices/me", { method: "DELETE", headers: bearer(paired.credential) });
    expect(forget.status).toBe(200);
    expect((await apiFetch("/v1/devices/me", {method: "DELETE", headers: bearer(paired.credential)})).status).toBe(401);
    const again = await pair(setup);
    const unlink = await apiFetch("/v1/computers/me", { method: "DELETE", headers: bearer(setup.credential) });
    expect(unlink.status).toBe(200);
    const rows = await env.DB.prepare(`SELECT COUNT(*) AS n FROM devices WHERE computer_id = ?`)
      .bind(setup.computer.id)
      .first<{ n: number }>();
    expect(rows?.n).toBe(0);
  });

  it("shows the owner's account devices to the computer, and only its own paired ones", async () => {
    const setup = await linkedComputer();
    const mine = await pair(setup);
    const key = await generateP256PublicKey();
    await env.DB.prepare(
      `INSERT INTO computers (id, user_id, name, public_key, credential_hash, created_at, updated_at)
       VALUES ('second-computer', ?, 'Second', ?, ?, 1, 1)`,
    )
      .bind(setup.owner.user.id, key.base64url, crypto.randomUUID())
      .run();
    await env.DB.prepare(
      `INSERT INTO devices (id, user_id, name, public_key, public_key_hash, computer_id, credential_hash, created_at, updated_at)
       VALUES ('theirs', ?, 'Theirs', 'k', ?, 'second-computer', ?, 1, 1)`,
    )
      .bind(setup.owner.user.id, crypto.randomUUID(), crypto.randomUUID())
      .run();
    const names = await apiFetch("/v1/computers/me/devices", { headers: bearer(setup.credential) });
    const ids = ((await names.json()) as { devices: Array<{ id: string }> }).devices.map((d) => d.id);
    expect(ids).toContain(mine.device.id);
    expect(ids).not.toContain("theirs");
  });
});

describe("the computer's server signing in for its owner", () => {
  it("can sign up, sign in and link with no Origin, as the command-line client does; a browser is held to the origin", async () => {
    const email = `server-${crypto.randomUUID()}@example.com`;
    const password = `pw-${crypto.randomUUID()}`;
    const signUp = await apiFetch("/api/auth/sign-up/email", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email, password, name: "Owner" }),
    });
    expect(signUp.status).toBe(200);
    expect(((await signUp.json()) as { token: string }).token).toBeTruthy();
    const signIn = await apiFetch("/api/auth/sign-in/email", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email, password }),
    });
    expect(signIn.status).toBe(200);
    const token = ((await signIn.json()) as { token: string }).token;
    const key = await generateP256PublicKey();
    const link = await apiFetch("/v1/computers", {
      method: "POST",
      headers: bearer(token),
      body: JSON.stringify({ name: "Server", public_key: key.base64url }),
    });
    expect(link.status).toBe(201);
    const out = await apiFetch("/api/auth/sign-out", { method: "POST", headers: bearer(token), body: "{}" });
    expect(out.status).toBe(200);

    // A page on another site, with or without the cookie, is refused.
    const evil = await apiFetch("/api/auth/sign-in/email", {
      method: "POST",
      headers: { "Content-Type": "application/json", Origin: "https://evil.example" },
      body: JSON.stringify({ email, password }),
    });
    expect(evil.status).toBe(403);
    // A page of the service gets its cookie and no token it could read.
    const page = await apiFetch("/api/auth/sign-in/email", {
      method: "POST",
      headers: { "Content-Type": "application/json", Origin: BASE_URL },
      body: JSON.stringify({ email, password }),
    });
    expect(page.status).toBe(200);
    expect(page.headers.get("set-auth-token")).toBeNull();
    expect(JSON.stringify(await page.json())).not.toContain('"token"');
  });
});
