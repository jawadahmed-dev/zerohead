import { env } from "cloudflare:workers";
import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { expect } from "vitest";
import { createApp } from "../src/app.js";
import { base64UrlDecode, base64UrlEncode as encode, generateRandomToken, hexDecode, sha256Hex, toArrayBuffer, utf8Encode } from "../src/crypto/encoding.js";
import { commitment, parseEntry } from "../src/trust/entry.js";
import type { Head } from "../src/trust/store.js";
import { BASE_URL, generateP256PublicKey, signUpUser } from "./helpers.js";

export const join = (...parts: (Uint8Array | number)[]) => Uint8Array.from(parts.flatMap(p => typeof p === "number" ? [p] : [...p]));
const u32 = (n: number) => join(n >>> 24, n >>> 16, n >>> 8, n);
export function text(value: string) {
  const raw = utf8Encode(value);
  return join(raw.length >> 8, raw.length, raw);
}

export async function identity(name = "Someone's device") {
  const keys = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]) as CryptoKeyPair;
  const point = new Uint8Array(await crypto.subtle.exportKey("raw", keys.publicKey));
  const id = await sha256Hex(point), token = generateRandomToken("zhd_");
  const device = join(point, (await generateP256PublicKey()).raw, text(name), text("test"));
  const sign = async (kind: number, body: Uint8Array, head?: Head, at = Date.now()) => {
    const data = join(1, kind, u32(head?.count ?? 0), head ? hexDecode(head.head) : new Uint8Array(32),
      u32(Math.floor(at / 2 ** 32)), u32(at % 2 ** 32), hexDecode(id), body);
    const signature = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, keys.privateKey,
      toArrayBuffer(join(utf8Encode("zerohead-trust-v1\0"), data)));
    const raw = join(data, new Uint8Array(signature));
    const hash = (await parseEntry(raw)).hash;
    return { entry: encode(raw), list: { id: head?.id ?? hash, head: hash, count: (head?.count ?? 0) + 1 } };
  };
  return { token, hash: await sha256Hex(token), id, point, device, name, sign };
}
export type Identity = Awaited<ReturnType<typeof identity>>;
export function unsigned(entry: string) {
  return encode(base64UrlDecode(entry).slice(0, -64));
}

export async function candidate(user: string, at = Date.now()) {
  const first = await identity(), recovery = await identity();
  const start = await first.sign(1, join(text(user), text(BASE_URL), first.device, recovery.point), undefined, at);
  return { first, recovery, input: { entry: start.entry, credential_hash: first.hash }, list: start.list };
}

interface Answer {
  request: string;
  cleared: { computers: number; devices: number };
  error: { code: string; details: Record<string, unknown> };
  list: Head;
  entries: string[];
  device: { id: string; key_id: string };
  devices: { id: string; name: string; key_id: string; from_before: boolean }[];
  computer: { id: string; state: string };
  credential: string;
  pairing: { code: string };
  ticket: string;
  approval: { id: string; state: string; device: { id: string }; random: string };
  restart: { at: number; asked_at: number };
  deletion: { at: number; asked_at: number };
  usage: { devices: number; trusted: number };
}

export async function fixture(confirmed = true) {
  const owner = await signUpUser(`${crypto.randomUUID()}@example.com`);
  const user = owner.user.id, session = owner.bearerToken;
  if (confirmed) await env.DB.prepare(`UPDATE user SET emailVerified = 1 WHERE id = ?`).bind(user).run();
  const mail: { subject: string; text: string }[] = [];
  const app = createApp({ resendFetch: async (_, init) => {
    mail.push(JSON.parse(String(init.body)));
    return Response.json({});
  }, pushFetch: async () => { throw new Error("No phone in this fixture"); } });
  async function call(token: string, path: string, data?: unknown, status = 200, method = data === undefined ? "GET" : "POST") {
    const ctx = createExecutionContext();
    const response = await app.fetch(new Request(`${BASE_URL}/v1/${path}`, { method,
      headers: { Authorization: `Bearer ${token}`, "content-type": "application/json", "cf-connecting-ip": user },
      body: JSON.stringify(data),
    }), { ...env, RESEND_API_KEY: crypto.randomUUID(), RESEND_FROM: "test@example.com" }, ctx);
    await waitOnExecutionContext(ctx);
    const answer = (response.status === 204 ? {} : await response.json()) as Answer;
    expect(response.status, `${method} ${path}: ${answer.error?.code}`).toBe(status);
    return answer;
  }
  async function code(purpose: string) {
    await call(session, "me/code", { purpose });
    return mail.at(-1)!.subject.slice(0, 9);
  }
  async function login(password = "Password1234!") {
    const response = await app.fetch(new Request(`${BASE_URL}/api/auth/sign-in/email`, {
      method: "POST", headers: { "content-type": "application/json", "cf-connecting-ip": user },
      body: JSON.stringify({ email: owner.user.email, password }),
    }), env);
    expect(response.status).toBe(200);
    return (await response.json() as { token: string }).token;
  }
  async function host(token: string, app?: Identity) {
    const pair = await generateP256PublicKey(), server = crypto.randomUUID();
    const { computer, credential } = await call(token, "computers", { server_id: server, name: "Host", public_key: pair.base64url }, 201);
    const record = join(text(server), pair.raw, text(computer.id), u32(1), text("Host"), text("test"),
      app ? join(1, hexDecode(app.id)) : 0);
    return { id: computer.id, record, credential, state: computer.state, pair, server };
  }
  const { first, recovery, input, list } = await candidate(user);
  async function begin(proof?: string) {
    return call(session, "trust/start", { ...input, computer_credential: proof }, 201);
  }
  async function request(head: Head, device?: Identity, computer?: Uint8Array, from = session, known = false) {
    const offer = join(1, device ? join(1, device.device) : 0, computer ? join(1, computer) : 0);
    const random = crypto.getRandomValues(new Uint8Array(32));
    const ask = { commitment: await commitment(offer, random), kind: device && !known ? "device" : "host",
      name: device && !known ? device.name : "Host", platform: "test" };
    const { approval, ticket } = await call(from, "approvals", ask, 201);
    const path = `approvals/${approval.id}`;
    const open = { random: generateRandomToken(""), list_id: head.id, head: head.head };
    const reveal = { offer: encode(offer), random: encode(random), credential_hash: known ? undefined : device?.hash };
    return { ask, ticket, path, open, reveal, async confirm() {
      await call(first.token, `${path}/open`, open);
      expect((await call(ticket, "approvals/mine")).approval.random).toBe(open.random);
      await call(ticket, "approvals/mine/reveal", reveal);
      expect((await call(first.token, "approvals")).approval).toMatchObject({ offer: reveal.offer, random: reveal.random });
      await call(ticket, "approvals/mine/confirm", {});
    } };
  }
  async function add(head: Head, device: Identity, replaces?: Identity, status = 200, trusted = false) {
    const req = await request(head, device);
    await req.confirm();
    const next = await first.sign(2, join(device.device, Number(trusted), replaces ? join(1, hexDecode(replaces.id)) : 0), head);
    const answer = await call(first.token, `${req.path}/approve`, { entries: [next.entry] }, status);
    if (status === 200) expect((await call(req.ticket, "approvals/mine")).approval).toMatchObject({ state: "approved", list: next.list });
    else await call(req.ticket, "approvals/mine", undefined, 200, "DELETE");
    return answer;
  }
  async function reset() {
    const email = owner.user.email;
    const { request } = await call(session, "password/code", { email });
    const password = `new-${crypto.randomUUID()}`;
    await call(session, "password/reset", { email, request, code: mail.at(-1)!.subject.slice(0, 9), password });
    return login(password);
  }
  return { user, email: owner.user.email, session, mail, first, recovery, input, list, begin, call, host, request, add, code, login, reset };
}
