import { applyD1Migrations } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { expect, it } from "vitest";
import { base64UrlDecode, generateRandomToken, hexDecode, sha256Hex, toArrayBuffer } from "../src/crypto/encoding.js";
import { DAY } from "../src/trust/access.js";
import { addressKey } from "../src/email/limits.js";
import { runTrustCron } from "../src/trust/lifecycle.js";
import { apiFetch, BASE_URL, generateP256PublicKey } from "./helpers.js";
import { candidate, fixture, identity, join, unsigned } from "./trust-helpers.js";

const db = env.DB;

it("accepts legacy device-code approval but never treats the resulting session as fresh for close", async () => {
  const f = await fixture();
  await f.begin();
  await db.prepare(`UPDATE session SET createdAt = ? WHERE userId = ?`).bind(new Date(Date.now() - DAY).toISOString(), f.user).run();
  const post = async (route: string, data: unknown, headers: Record<string, string> = {}) => {
    const res = await apiFetch(`/api/auth/device/${route}`, { method: "POST", headers: { "Content-Type": "application/json", ...headers },
      body: JSON.stringify(data) });
    expect(res.status).toBe(200);
    return await res.json() as Record<string, string>;
  };
  const client_id = "zerohead-server";
  const code = await post("code", { client_id, scope: "computer:link" });
  await post("approve", { userCode: code.user_code }, { Origin: BASE_URL, Authorization: `Bearer ${f.session}` });
  const token = await post("token", { client_id, grant_type: "urn:ietf:params:oauth:grant-type:device_code", device_code: code.device_code });
  const close = await f.first.sign(8, join(1), f.list);
  await f.call(token.access_token!, "me");
  await f.call(f.first.token, "trust/check", { for: "close", payloads: [unsigned(close.entry)], session_token: token.access_token }, 403);
  expect((await f.call(f.first.token, "me", { session_token: token.access_token, entry: close.entry }, 403, "DELETE")).error.code)
    .toBe("fresh_session_needed");
});

it("limits password sign-in by network and normalized address in D1, and reset attempts by network", async () => {
  const address = `${crypto.randomUUID()}@example.com`;
  const login = (email: string, ip: string) => apiFetch("/api/auth/sign-in/email", { method: "POST",
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": ip },
    body: JSON.stringify({ email, password: crypto.randomUUID() }) });
  for (let i = 0; i < 10; i++) expect((await login(address, "192.0.2.200")).status).toBe(401);
  const limited = await login(address.toUpperCase(), "192.0.2.200");
  expect(limited.status).toBe(429);
  expect(Number(limited.headers.get("Retry-After"))).toBeGreaterThan(0);
  expect((await login(address, "192.0.2.201")).status).toBe(401);
  const f = await fixture();
  for (let n = 1; n <= 31; n++) {
    expect((await f.call(f.session, "password/reset", {}, n === 31 ? 429 : 400)).error.code).toBe("invalid_code");
  }
  await f.reset(); // A live reset request on this network has its own five tries.
});

it("credits an owner's refusal toward the session allowance but keeps the sixty-request ceiling", async () => {
  const f = await fixture();
  await f.begin();
  const req = await f.request(f.list, await identity(), undefined, await f.login());
  await f.call(f.first.token, `${req.path}/refuse`, {});
  const seed = (n: number, refused: number) => db.prepare(`WITH RECURSIVE seq(i) AS (VALUES (1) UNION ALL SELECT i+1 FROM seq WHERE i < ?)
    INSERT INTO trust_approvals (id,user_id,ticket_hash,requester,kind,name,platform,commitment,expires_at,state,active,refused_by_owner)
    SELECT lower(hex(randomblob(16))), ?, lower(hex(randomblob(32))), 'session:' || i, 'device','n','test','x',?, 'cancelled',0,? FROM seq`)
    .bind(n, f.user, Date.now() + 60_000, refused).run();
  await seed(19, 0);
  const allowed = await f.call(f.session, "approvals", req.ask, 201);
  await f.call(allowed.ticket, "approvals/mine", undefined, 200, "DELETE");
  await db.prepare(`UPDATE trust_approvals SET refused_by_owner = 1 WHERE user_id = ?`).bind(f.user).run();
  await seed(39, 1);
  await f.call(f.session, "approvals", req.ask, 429);
  await f.call(f.first.token, "approvals", req.ask, 201);
});

it("enforces the 1,000-entry boundary but keeps removal, recovery and closure available", async () => {
  const f = await fixture();
  await f.begin();
  const device = await identity();
  let head = (await f.add(f.list, device)).list;
  const statement = db.prepare(`INSERT INTO trust_entries (user_id, list_id, number, hash, bytes) VALUES (?, ?, ?, ?, ?)`);
  const rows = [];
  while (head.count < 999) {
    const next = await f.first.sign(4, join(hexDecode(device.id), Number(head.count % 2 === 0)), head);
    rows.push(statement.bind(f.user, head.id, head.count, next.list.head, toArrayBuffer(base64UrlDecode(next.entry))));
    head = next.list;
    if (rows.length >= 50) await db.batch(rows.splice(0));
  }
  await db.batch([...rows, db.prepare(`UPDATE trust_heads SET count = ?, head = ?, trusted = 2 WHERE user_id = ?`)
    .bind(head.count, head.head, f.user)]);
  const last = await f.first.sign(4, join(hexDecode(device.id), 0), head);
  await f.call(f.first.token, "trust/entries", { entries: [last.entry] });
  const extra = await f.first.sign(4, join(hexDecode(device.id), 1), last.list);
  expect((await f.call(f.first.token, "trust/check", { for: "entries", payloads: [unsigned(extra.entry)] }, 400)).error.details.reason)
    .toBe("list_full");
  await f.call(f.first.token, "trust/entries", { entries: [extra.entry] }, 400);
  const remove = await f.first.sign(5, join(1, hexDecode(device.id)), last.list);
  await f.call(f.first.token, "trust/entries", { entries: [remove.entry] });
  const app = await identity();
  const recover = await f.recovery.sign(7, join(app.device, 0, (await identity()).point), remove.list);
  const session = await f.login();
  await f.call(session, "trust/recover", { entries: [recover.entry], credential_hash: app.hash });
  const close = await app.sign(8, join(0), recover.list);
  await f.call(app.token, "me", { session_token: session, entry: close.entry }, 200, "DELETE");
}, 60_000);

it("retires a failed claim and moves a throwing wait aside without delaying another account", async () => {
  const [a, b, c] = await Promise.all([fixture(), fixture(), fixture()]);
  await Promise.all([a.begin(), b.begin(), c.begin()]);
  for (const f of [a, b, c]) {
    const next = await candidate(f.user);
    await f.call(f.session, "trust/restart", { ...next.input, code: await f.code("restart") });
  }
  const now = Date.now() + 8 * DAY;
  await db.batch([
    db.prepare(`UPDATE trust_waits SET credential_hash = ?, at = ? WHERE user_id = ?`).bind(b.first.hash, now - 3, a.user),
    db.prepare(`UPDATE trust_waits SET entry = x'00', at = ? WHERE user_id = ?`).bind(now - 2, b.user),
    db.prepare(`UPDATE trust_waits SET at = ? WHERE user_id = ?`).bind(now - 1, c.user),
  ]);
  await runTrustCron(env, now);
  const waits = await db.prepare(`SELECT user_id, at FROM trust_waits WHERE user_id IN (?,?,?)`).bind(a.user, b.user, c.user).all();
  expect(waits.results).toEqual([{ user_id: b.user, at: now + 3_600_000 }]);
  expect((await a.call(a.first.token, "trust")).list).toEqual(a.list);
  expect((await c.call(c.session, "trust")).list.id).not.toBe(c.list.id);
  await db.prepare(`DELETE FROM trust_waits WHERE user_id = ?`).bind(b.user).run();
});

it("rejects an already allocated computer hash on every device intake, including preflight", async () => {
  const f = await fixture();
  const old = await f.host(f.session);
  const credential_hash = await sha256Hex(old.credential);
  await f.call(f.session, "trust/start", { ...f.input, computer_credential: old.credential, credential_hash }, 400);
  await f.begin(old.credential);
  const next = await candidate(f.user);
  await f.call(f.session, "trust/restart", { ...next.input, credential_hash, code: await f.code("restart") }, 400);
  const req = await f.request(f.list, next.first);
  await f.call(f.first.token, `${req.path}/open`, req.open);
  await f.call(req.ticket, "approvals/mine/reveal", { ...req.reveal, credential_hash }, 400);
  const recovered = await f.recovery.sign(7, join(next.first.device, 0, next.recovery.point), f.list);
  const check = { for: "recover", payloads: [unsigned(recovered.entry)], credential_hash };
  const preview = await f.call(f.session, "trust/check", check, 400);
  const real = await f.call(f.session, "trust/recover", { entries: [recovered.entry], credential_hash }, 400);
  expect(real.error).toEqual(preview.error);
  expect((await f.call(f.session, "trust")).list).toEqual(f.list);
});

it("takes no new list that claims to be old, or to come from tomorrow", async () => {
  const f = await fixture();
  const start = (at: number, status: number) => candidate(f.user, at).then(next => f.call(f.session, "trust/start", next.input, status));
  for (const at of [Date.now() - 8 * DAY, Date.now() + 2 * DAY, 0]) {
    expect((await start(at, 400)).error).toMatchObject({ code: "entry_refused", details: { reason: "clock" } });
  }
  const next = await candidate(f.user, Date.now() - 6 * DAY);
  await f.call(f.session, "trust/start", next.input, 201);
  const old = await candidate(f.user, Date.now() - 8 * DAY);
  const code = await f.code("restart");
  expect((await f.call(f.session, "trust/restart", { ...old.input, code }, 400)).error.details.reason).toBe("clock");
  // The code was not used up by it.
  await f.call(f.session, "trust/restart", { ...(await candidate(f.user)).input, code });
}, 30_000);

it.each([true, false])("a password reset cancels a pending restart and approval, listed=%s", async listed => {
  const f = await fixture();
  if (listed) await f.begin();
  else {
    const old = await f.host(f.session);
    await f.call(old.credential, "computers/me", undefined, 200, "DELETE");
  }
  const next = await candidate(f.user);
  const ask = async () => f.call(f.session, "trust/restart", { ...next.input, code: await f.code("restart") });
  await ask();
  const another = await f.login();
  expect(await f.call(another, "trust/restart", undefined, 200, "DELETE")).toEqual({ cancelled: !listed });
  if (!listed) await ask();
  const request = listed ? await f.request(f.list, await identity()) : null;
  const fresh = await f.reset();
  expect((await f.call(fresh, "trust")).restart).toBeNull();
  await f.call(f.session, "me", undefined, 401);
  if (request) expect((await f.call(request.ticket, "approvals/mine")).approval.state).toBe("cancelled");
});

it("a password change cancels pending trust changes even when the account keeps its session", async () => {
  const f = await fixture();
  await f.begin();
  await f.call(f.session, "trust/restart", { ...(await candidate(f.user)).input, code: await f.code("restart") });
  const req = await f.request(f.list, await identity());
  const res = await apiFetch("/api/auth/change-password", {
    method: "POST", headers: { "Content-Type": "application/json", Authorization: `Bearer ${f.session}` },
    body: JSON.stringify({ currentPassword: "Password1234!", newPassword: crypto.randomUUID(), revokeOtherSessions: false }),
  });
  expect(res.status).toBe(200);
  expect((await f.call(f.first.token, "trust")).restart).toBeNull();
  expect((await f.call(req.ticket, "approvals/mine")).approval.state).toBe("cancelled");
});

it("keeps only the remaining devices' sessions on removal and only the asking session on recovery", async () => {
  const f = await fixture();
  await f.begin();
  const second = await identity();
  const other = await f.login(), spare = await f.login();
  const req = await f.request(f.list, second, undefined, other);
  await req.confirm();
  const linked = await f.first.sign(2, join(second.device, 0, 0), f.list);
  await f.call(f.first.token, `${req.path}/approve`, { entries: [linked.entry] });
  const removed = await f.first.sign(5, join(1, hexDecode(second.id)), linked.list);
  await f.call(f.first.token, "trust/entries", { entries: [removed.entry] });
  await f.call(f.session, "me");
  for (const token of [other, spare]) await f.call(token, "me", undefined, 401);
  const fresh = await f.login();
  const replacement = await identity();
  const recovered = await f.recovery.sign(7, join(replacement.device, 0, (await identity()).point), removed.list);
  await f.call(fresh, "trust/recover", { entries: [recovered.entry], credential_hash: replacement.hash });
  await f.call(f.session, "me", undefined, 401);
  await f.call(fresh, "me");
  expect((await apiFetch("/api/auth/list-sessions", { headers: { Authorization: `Bearer ${fresh}` } })).status).toBe(404);
});

it("signs out a phone from before when another device is removed, and keeps a browser with its own credential", async () => {
  const f = await fixture();
  const key = async () => (await generateP256PublicKey()).base64url;
  const pc = await f.host(f.session);
  const session = await f.login();
  const phone = (await f.call(session, "devices", { name: "Old phone", public_key: await key() }, 201)).device;
  const { pairing } = await f.call(pc.credential, "computers/me/pairing-codes", {}, 201);
  const { device: browser, credential } = await f.call("", "pairing/redeem", { code: pairing.code, name: "Old browser", public_key: await key() }, 201);
  const opens = (token: string, device_id: string, status = 200) => f.call(token, `computers/${pc.id}/access-pass`, { device_id }, status);
  await f.begin(pc.credential);
  const laptop = await identity();
  const added = await f.add(f.list, laptop);
  await opens(session, phone.id);
  await opens(credential, browser.id);

  const removed = await f.first.sign(5, join(1, hexDecode(laptop.id)), added.list);
  await f.call(f.first.token, "trust/entries", { entries: [removed.entry] });
  expect((await opens(session, phone.id, 401)).error.code).toBe("unauthenticated");
  await opens(credential, browser.id);
  // Both are still devices from before, and the phone only has to sign in again.
  expect((await f.call(f.first.token, "devices")).devices.filter(d => d.from_before).map(d => d.id).sort()).toEqual([phone.id, browser.id].sort());
  await opens(await f.login(), phone.id);
});

it.each([true, false])("only provisional registrations from after migration go on first reset, existing=%s", async existing => {
  const f = await fixture(false);
  if (existing) await db.prepare(`INSERT INTO trust_before VALUES (?)`).bind(f.user).run();
  const old = await f.host(f.session);
  await f.call(f.session, "devices", { name: "Tablet", public_key: (await generateP256PublicKey()).base64url }, 201);
  const fresh = await f.reset();
  expect((await f.call(fresh, "devices")).devices).toHaveLength(existing ? 1 : 0);
  await f.call(old.credential, "computers/me", undefined, existing ? 200 : 401);
  await f.call(fresh, "trust/start", f.input, existing ? 403 : 201);
});

it("sweeps even a session created during the password write", async () => {
  const f = await fixture();
  // A temporary fixture trigger models an in-flight login finishing after the first purge.
  await db.prepare(`CREATE TRIGGER finish_login AFTER UPDATE OF password ON account BEGIN
    INSERT INTO session (id, token, createdAt, updatedAt, expiresAt, userId)
    VALUES ('in-flight', lower(hex(randomblob(32))), datetime(), datetime(), datetime('now', '+1 day'), NEW.userId);
    END`).run();
  try {
    await f.reset();
    expect(await db.prepare(`SELECT id FROM session WHERE id = 'in-flight'`).first()).toBeNull();
  } finally {
    await db.prepare(`DROP TRIGGER finish_login`).run();
  }
});

it("migrates linked accounts and devices in place and accepts the first computer inserted by the old Worker", async () => {
  const upgrade = env.TEST_UPGRADE;
  await applyD1Migrations(upgrade, env.TEST_MIGRATIONS.slice(0, 8));
  await upgrade.batch([
    upgrade.prepare(`INSERT INTO user (id, name, email, createdAt, updatedAt) VALUES ('one','A','a@example.com','0','0')`),
    upgrade.prepare(`INSERT INTO computers (id, user_id, name, public_key, credential_hash, created_at, updated_at)
      VALUES ('old','one','PC','public','hash',0,0)`),
    upgrade.prepare(`INSERT INTO devices (id, user_id, name, public_key, public_key_hash, created_at, updated_at)
      VALUES ('phone','one','Phone','key','key-hash',0,0)`),
  ]);
  await applyD1Migrations(upgrade, env.TEST_MIGRATIONS);
  expect(await upgrade.prepare(`SELECT first_trust_proof FROM computers`).first("first_trust_proof")).toBe(1);
  expect(await upgrade.prepare(`SELECT from_before FROM devices`).first("from_before")).toBe(1);
  expect(await upgrade.prepare(`SELECT max_devices FROM plans WHERE id = 'free'`).first("max_devices")).toBe(3);
  expect(await upgrade.prepare(`SELECT user_id FROM trust_before`).first("user_id")).toBe("one");
  const f = await fixture();
  const credential = generateRandomToken("zhc_");
  await db.prepare(`INSERT INTO computers (id,user_id,name,public_key,credential_hash,created_at,updated_at)
    VALUES (?,?,?,?,?,?,?)`).bind(crypto.randomUUID(), f.user, "PC", (await generateP256PublicKey()).base64url,
    await sha256Hex(credential), Date.now(), Date.now()).run();
  expect((await f.begin(credential)).list).toEqual(f.list);
});

it("does not expose a later closure to removed devices or unused reservations", async () => {
  const f = await fixture();
  await f.begin();
  const phone = await identity();
  const added = await f.add(f.list, phone);
  const removed = await f.first.sign(5, join(1, hexDecode(phone.id)), added.list);
  await f.call(f.first.token, "trust/entries", { entries: [removed.entry] });
  const reservations = [];
  for (let i = 0; i < 8; i++) {
    const h = await f.host(f.first.token);
    await f.call(h.credential, "computers/me", undefined, 200, "DELETE");
    reservations.push(h.credential);
  }
  expect(await db.prepare(`SELECT count(*) AS n FROM trust_revoked WHERE user_id = ?`).bind(f.user).first("n")).toBe(1);
  const h = await f.host(f.first.token);
  const link = await f.first.sign(3, h.record, removed.list);
  await f.call(f.first.token, "trust/entries", { entries: [link.entry] });
  const close = await f.first.sign(8, join(0), link.list);
  await f.call(f.first.token, "me", { session_token: await f.login(), entry: close.entry }, 200, "DELETE");
  await f.call(h.credential, "trust", undefined, 410);
  expect((await f.call(phone.token, "trust", undefined, 401)).error.code).toBe("device_removed");
  for (const token of reservations) await f.call(token, "trust", undefined, 401);
});

it("isolates valid credentials behind one network and keeps the four session indexes", async () => {
  const f = await fixture();
  await f.begin();
  const network = await addressKey(env, "trust", f.user);
  await db.prepare(`INSERT OR REPLACE INTO pairing_attempts (bucket, count, window_start) VALUES (?, 240, unixepoch() * 1000)`)
    .bind(`account:trust:network:${network}`).run();
  expect((await f.call(generateRandomToken("zhc_"), "computers", { name: "PC", server_id: "PC", public_key: (await generateP256PublicKey()).base64url }, 429))
    .error.code).toBe("rate_limited");
  await f.host(f.session);
  await f.call(f.first.token, "trust");
  await db.prepare(`UPDATE pairing_attempts SET count = 240 WHERE bucket = ?`)
    .bind(`account:trust:credential:${await sha256Hex(`quota:${f.first.hash}`)}`).run();
  await f.call(f.first.token, "trust", undefined, 429);
  await f.call(f.session, "trust");
  for (const [table, column] of [["devices", "joined_session"], ["computers", "attached_device_id"],
    ["trust_approvals", "asking_session"], ["trust_waits", "asking_session"]]) {
    const plan = await db.prepare(`EXPLAIN QUERY PLAN SELECT 1 FROM ${table} WHERE ${column} = ?`).bind("id").all();
    expect(plan.results).toContainEqual(expect.objectContaining({ detail: expect.stringContaining("INDEX") }));
  }
});

it("rejects old starts, ends other sessions and lets only an approver discard a rejoin computer and its hooks", async () => {
  const f = await fixture();
  await f.begin();
  const h = await f.host(f.first.token);
  const link = await f.first.sign(3, h.record, f.list);
  await f.call(f.first.token, "trust/entries", { entries: [link.entry] });
  await f.call(h.credential, "computers/me/hook", {}, 201);
  const other = await f.login();
  const next = await candidate(f.user);
  const wait = await f.call(f.session, "trust/restart", { ...next.input, code: await f.code("restart") });
  await runTrustCron(env, wait.restart.at);
  await f.call(other, "me", undefined, 401);
  await f.call(f.session, "me");
  expect((await f.call(f.session, "trust/restart", { ...f.input, credential_hash: (await identity()).hash }, 400)).error.details.reason)
    .toBe("used_before");
  expect(await f.call(next.first.token, "computers?waiting=1")).toMatchObject({ computers: [{ id: h.id, state: "rejoin" }] });
  await f.call(f.session, `computers/${h.id}`, undefined, 409, "DELETE");
  await f.call(next.first.token, `computers/${h.id}`, undefined, 200, "DELETE");
  expect(await db.prepare(`SELECT 1 FROM hooks WHERE computer_id = ?`).bind(h.id).first()).toBeNull();
  await f.call(h.credential, "trust", undefined, 401);
});

it("lets a computer that a restart left behind give up its own place, and never a listed one", async () => {
  const f = await fixture();
  await f.begin();
  const h = await f.host(f.first.token);
  const link = await f.first.sign(3, h.record, f.list);
  await f.call(f.first.token, "trust/entries", { entries: [link.entry] });
  await f.call(h.credential, "computers/me/hook", {}, 201);
  expect((await f.call(h.credential, "computers/me", undefined, 409, "DELETE")).error.code).toBe("approval_needed");
  const next = await candidate(f.user);
  const wait = await f.call(f.session, "trust/restart", { ...next.input, code: await f.code("restart") });
  await runTrustCron(env, wait.restart.at);
  await f.call(h.credential, "computers/me", undefined, 200, "DELETE");
  expect(await f.call(next.first.token, "computers?waiting=1")).toMatchObject({ computers: [] });
  expect(await db.prepare(`SELECT 1 FROM hooks WHERE computer_id = ?`).bind(h.id).first()).toBeNull();
  await f.call(h.credential, "computers/me", undefined, 401);
});

it("returns a committed approval to a late poll before and after cleanup", async () => {
  const f = await fixture();
  await f.begin();
  const app = await identity(), req = await f.request(f.list, app);
  await req.confirm();
  const accepted = await f.first.sign(2, join(app.device, 0, 0), f.list);
  const expires = Date.now() + 1000;
  await db.prepare(`UPDATE trust_approvals SET expires_at = ? WHERE user_id = ?`).bind(expires, f.user).run();
  await f.call(f.first.token, `${req.path}/approve`, { entries: [accepted.entry] });
  await db.prepare(`UPDATE trust_approvals SET expires_at = ? WHERE user_id = ?`).bind(Date.now() - 1, f.user).run();
  expect((await f.call(req.ticket, "approvals/mine")).approval.state).toBe("approved");
  await runTrustCron(env, expires);
  expect((await f.call(req.ticket, "approvals/mine")).approval.state).toBe("approved");
});
