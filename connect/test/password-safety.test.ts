import { env } from "cloudflare:workers";
import { createApp } from "../src/app.js";
import { expect, it } from "vitest";
import { finishLogin, networkOf, rememberNetwork, reserveLogin } from "../src/account/attempts.js";
import { dropOldCodes, prepareResetCode, resetPassword } from "../src/account/codes.js";
import { generateRandomToken, hexDecode, hmacSha256Hex, sha256Hex } from "../src/crypto/encoding.js";
import { addressKey } from "../src/email/limits.js";
import { DAY } from "../src/trust/access.js";
import { runTrustCron } from "../src/trust/lifecycle.js";
import { apiFetch, BASE_URL, generateP256PublicKey } from "./helpers.js";
import { fixture, identity, join, text, unsigned } from "./trust-helpers.js";

const db = env.DB;
const wrong = (code: string) => code.replace(/\d$/, digit => String((Number(digit) + 1) % 10));

it("does not charge malformed or foreign requests and reclaims abandoned reservations after one minute", async () => {
  const f = await fixture();
  const network = await networkOf(env, f.user);
  const login = (email: string, headers: Record<string, string>) => apiFetch("/api/auth/sign-in/email", {
    method: "POST", headers: { "Content-Type": "application/json", "CF-Connecting-IP": f.user, ...headers },
    body: JSON.stringify({ email, password: crypto.randomUUID() }),
  });
  expect((await login(f.email, { Origin: "https://other.example" })).status).toBe(403);
  expect((await login(f.email, { Origin: "null" })).status).toBe(403);
  expect((await login(f.email, { Origin: "https://sibling.connect.test" })).status).toBe(403);
  expect((await login(f.email, { Referer: "https://other.example/page" })).status).toBe(403);
  expect((await login(f.email, { "Sec-Fetch-Site": "cross-site" })).status).toBe(403);
  expect((await login("invalid", {})).status).toBe(400);
  expect(await db.prepare("SELECT 1 FROM password_attempts WHERE network = ?").bind(network).first()).toBeNull();
  await Promise.all(Array.from({ length: 10 }, () => reserveLogin(env, f.user, f.email)));
  const full = await login(f.email, {});
  expect(full.status).toBe(429);
  expect(Number(full.headers.get("retry-after"))).toBeLessThanOrEqual(60);
  await db.prepare(`UPDATE password_attempts SET at = ? WHERE network = ?`).bind(Date.now() - 60_001, network).run();
  await f.login();
});

it("admits only ten simultaneous reservations for an email/network pair", async () => {
  const f = await fixture();
  const results = await Promise.allSettled(Array.from({ length: 40 }, () => reserveLogin(env, f.user, f.email)));
  expect(results.filter(result => result.status === "fulfilled")).toHaveLength(10);
  expect(results.filter(result => result.status === "rejected" && result.reason.status === "TOO_MANY_REQUESTS")).toHaveLength(30);
});

it("a settlement error leaves only a one-minute reservation, never a daily failure", async () => {
  const f = await fixture();
  await db.prepare(`CREATE TRIGGER settlement_fault BEFORE UPDATE OF pending ON password_attempts
    BEGIN SELECT RAISE(ABORT, 'fixture'); END`).run();
  try {
    const res = await apiFetch("/api/auth/sign-in/email", { method: "POST", headers: {
      "Content-Type": "application/json", "CF-Connecting-IP": f.user,
    }, body: JSON.stringify({ email: f.email, password: crypto.randomUUID() }) });
    expect(res.status).toBe(500);
  } finally {
    await db.prepare(`DROP TRIGGER settlement_fault`).run();
  }
  const left = () => db.prepare(`SELECT pending FROM password_attempts WHERE network = ?`);
  const network = await networkOf(env, f.user);
  expect(await left().bind(network).first("pending")).toBe(1);
  await dropOldCodes(db, Date.now() + 60_001);
  expect(await left().bind(network).first()).toBeNull();
});

it("releases a pending place when storing the session fails", async () => {
  const f = await fixture();
  const network = await networkOf(env, f.user);
  await db.prepare(`CREATE TRIGGER session_fault BEFORE INSERT ON session BEGIN SELECT RAISE(ABORT, 'fixture'); END`).run();
  try {
    const response = await apiFetch("/api/auth/sign-in/email", { method: "POST", headers: {
      "Content-Type": "application/json", "CF-Connecting-IP": f.user,
    }, body: JSON.stringify({ email: f.email, password: "Password1234!" }) });
    expect(response.ok).toBe(false);
    expect(await db.prepare(`SELECT 1 FROM password_attempts WHERE network = ?`).bind(network).first()).toBeNull();
  } finally {
    await db.prepare(`DROP TRIGGER session_fault`).run();
  }
});

it("resets a Google-only account by normalized address and remembers just the reset network", async () => {
  const f = await fixture();
  await f.login();
  await db.prepare(`UPDATE account SET providerId = 'google', password = NULL WHERE userId = ?`).bind(f.user).run();
  const email = f.email.toUpperCase();
  const { request } = await f.call(f.session, "password/code", { email });
  const password = crypto.randomUUID();
  await f.call("", "password/reset", { email, request, password, code: f.mail.at(-1)!.subject.slice(0, 9) });
  expect((await db.prepare(`SELECT network FROM sign_in_networks WHERE user_id = ?`).bind(f.user).all()).results)
    .toEqual([{ network: await networkOf(env, f.user) }]);
  await f.login(password);
});

it("signing out ends only the waiting computer's reservation", async () => {
  const f = await fixture();
  await f.begin();
  const active = await f.host(f.session), pending = await f.host(f.session);
  const req = await f.request(f.list, undefined, active.record, active.credential);
  await req.confirm();
  const host = await f.first.sign(3, active.record, f.list);
  await f.call(f.first.token, `${req.path}/approve`, { entries: [host.entry] });
  const result = await createApp().fetch(new Request(`${BASE_URL}/api/auth/sign-out`, {
    method: "POST", headers: { Authorization: `Bearer ${f.session}`, "Content-Type": "application/json" }, body: "{}",
  }), env);
  expect(result.status).toBe(200);
  await f.call(pending.credential, "trust", undefined, 401);
  expect((await f.call(active.credential, "trust")).list).toEqual(host.list);
});

it("protects a known network from shared totals but still enforces the pair limit and its real retry time", async () => {
  const f = await fixture();
  await f.login();
  const network = await networkOf(env, f.user);
  await db.prepare(`WITH RECURSIVE seq(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM seq WHERE i < 100)
    INSERT INTO password_attempts (id,network,address,unknown_network,at)
      SELECT lower(hex(randomblob(16))), ?, 'other-' || i, 1, ? FROM seq`).bind(network, Date.now() - 3_600_000).run();
  await f.login();
  const attempt = (email: string) => apiFetch("/api/auth/sign-in/email", { method: "POST",
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": f.user },
    body: JSON.stringify({ email, password: crypto.randomUUID() }) });
  const daily = await attempt(`other-${f.email}`);
  expect(daily.status).toBe(429);
  expect(Number(daily.headers.get("Retry-After"))).toBeGreaterThan(82_700);
  for (let i = 0; i < 10; i++) expect((await attempt(f.email)).status).toBe(401);
  const pair = await attempt(f.email);
  expect(pair.status).toBe(429);
  expect(Number(pair.headers.get("Retry-After"))).toBeGreaterThan(870);
  expect(Number(pair.headers.get("Retry-After"))).toBeLessThanOrEqual(900);
});

it("rejects a device grant if the password version moves while its session is being stored", async () => {
  const f = await fixture();
  const post = (route: string, data: unknown, headers: Record<string, string> = {}) => apiFetch(`/api/auth/device/${route}`, {
    method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(data),
  });
  const client_id = "zerohead-cli";
  const code = await (await post("code", { client_id })).json() as { user_code: string; device_code: string };
  expect((await post("approve", { userCode: code.user_code }, { Origin: BASE_URL, Authorization: `Bearer ${f.session}` })).status).toBe(200);
  await db.prepare(`CREATE TRIGGER version_moves BEFORE INSERT ON session BEGIN
    UPDATE user SET password_version = password_version + 1 WHERE id = NEW.userId; END`).run();
  try {
    const answer = await post("token", { client_id, grant_type: "urn:ietf:params:oauth:grant-type:device_code", device_code: code.device_code });
    expect(answer.status).toBe(400);
    expect(await answer.json()).toMatchObject({ error: "invalid_grant" });
    expect(await db.prepare(`SELECT count(*) AS n FROM session WHERE userId = ?`).bind(f.user).first("n")).toBe(1);
  } finally {
    await db.prepare("DROP TRIGGER version_moves").run();
  }
});

it("reserves a reset code try before comparison and never charges a correct code as wrong", async () => {
  const f = await fixture();
  const { request } = await f.call("", "password/code", { email: f.email });
  const code = f.mail.at(-1)!.subject.slice(0, 9);
  const data = { request, email: f.email, password: crypto.randomUUID(), code: wrong(code) };
  const results = await Promise.allSettled(Array.from({ length: 20 }, () => resetPassword(env, data)));
  expect(results.every(result => result.status === "rejected")).toBe(true);
  expect(await db.prepare("SELECT tries FROM password_requests WHERE request_hash = ?").bind(await sha256Hex(request)).first("tries")).toBe(5);
  await expect(resetPassword(env, { ...data, code })).rejects.toMatchObject({ code: "invalid_code" });
});

it("does not report invalid_code if the first reset committed but D1 lost the answer", async () => {
  const f = await fixture();
  await f.login();
  const { request } = await f.call("", "password/code", { email: f.email });
  const password = crypto.randomUUID(), code = f.mail.at(-1)!.subject.slice(0, 9);
  let lost = false;
  const service = { ...env, DB: new Proxy(db, { get(target, key) {
    if (key === "batch") return async (jobs: D1PreparedStatement[]) => {
      const result = await target.batch(jobs);
      if (!lost) { lost = true; throw new Error("response lost"); }
      return result;
    };
    if (key === "prepare") return target.prepare.bind(target);
    return Reflect.get(target, key);
  } }) };
  await expect(resetPassword(service, { email: f.email, request, password, code })).rejects.toMatchObject({ code: "reset_incomplete" });
  expect(await db.prepare(`SELECT 1 FROM sign_in_networks WHERE user_id = ?`).bind(f.user).first()).toBeNull();
  await f.login(password);
});

it("reserves live slots for known networks and an email allowance for the account's own session and device", async () => {
  const f = await fixture(), other = await fixture();
  await f.begin();
  await other.begin();
  const ask = (token: string) => f.call(token, "password/code", { email: f.email });
  for (let i = 0; i < 3; i++) await ask("");
  for (const token of [other.session, other.first.token, generateRandomToken("zhd_")]) {
    expect(await ask(token)).toMatchObject({ sent: true, request: expect.any(String) });
  }
  expect(f.mail.filter(m => m.subject.includes("new zerohead password"))).toHaveLength(3);
  for (const token of [f.session, f.first.token]) {
    expect(await ask(token)).toMatchObject({ sent: true, request: expect.any(String) });
  }
  await f.login();
  await ask("");
  expect(f.mail.filter(m => m.subject.includes("new zerohead password"))).toHaveLength(6);
  const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `account-email:${f.email}`);
  expect(await db.prepare(`SELECT count FROM pairing_attempts WHERE bucket = ?`).bind(`account:reset:account:${who}`).first("count")).toBe(2);
});

it("caps daily reset mail from a network at 20 or 60 without changing the answer", async () => {
  const f = await fixture();
  const key = `account:reset:network:${await addressKey(env, "reset-email", f.user)}`;
  const ask = () => f.call("", "password/code", { email: f.email });
  await db.prepare(`INSERT INTO pairing_attempts(bucket,window_start,count) VALUES (?,?,19)`).bind(key, Date.now()).run();
  await ask();
  expect(await ask()).toMatchObject({ sent: true, request: expect.any(String) });
  expect(f.mail).toHaveLength(1);
  await f.login();
  await db.prepare(`UPDATE pairing_attempts SET count = 59 WHERE bucket = ?`).bind(key).run();
  await ask();
  expect(await ask()).toMatchObject({ sent: true, request: expect.any(String) });
  expect(f.mail).toHaveLength(2);
});

it("shares a trust ceiling across sessions but lets listed devices act independently", async () => {
  const f = await fixture();
  await f.begin();
  const bucket = `account:trust:user:${await sha256Hex(f.user)}`;
  await db.prepare(`UPDATE pairing_attempts SET count = 599 WHERE bucket = ?`).bind(bucket).run();
  await f.call(f.session, "account/changes", undefined, 401);
  await f.call(f.first.token, "account/changes");
  await f.call(await f.login(), "account/changes", undefined, 429);
});

it("counts the trust and approval roots once and isolates reservations from removal and recovery", async () => {
  const f = await fixture();
  const { device } = await f.begin();
  const count = async (bucket: string) => await db.prepare(`SELECT count FROM pairing_attempts WHERE bucket = ?`)
    .bind(`account:trust:${bucket}`).first<number>("count") ?? 0;
  const root = `credential:${await sha256Hex(`quota:${f.first.hash}`)}`;
  const sessions = `user:${await sha256Hex(f.user)}`;
  const before = await count(sessions);
  await f.call(f.first.token, "trust");
  await f.call(f.first.token, "approvals");
  expect(await count(root)).toBe(2);
  const spare = await identity(), added = await f.add(f.list, spare);
  const newSessionCount = await count(sessions);
  expect(newSessionCount).toBeGreaterThan(before);
  const [a, b] = await Promise.all([f.host(spare.token), f.host(spare.token)]);
  const req = await f.request(added.list, undefined, a.record, a.credential);
  await f.call(req.ticket, "approvals/mine");
  await f.call(b.credential, "trust");
  expect(await count(sessions)).toBe(newSessionCount);
  const id = (await f.call(spare.token, "devices")).devices.find(d => d.key_id === spare.id)!.id;
  expect(id).not.toBe(device.id);
  const via = `via:${await sha256Hex(`device:${id}`)}`;
  expect(await count(via)).toBe(3);
  await db.prepare(`UPDATE pairing_attempts SET count = 240 WHERE bucket = ?`).bind(`account:trust:${via}`).run();
  await f.call(a.credential, "trust", undefined, 429);
  await f.call(b.credential, "trust", undefined, 429);
  await f.call(req.ticket, "approvals/mine", undefined, 429);
  await f.call(f.session, "trust");
  const removed = await f.first.sign(5, join(1, hexDecode(spare.id)), added.list);
  await f.call(f.first.token, "trust/entries", { entries: [removed.entry] });
  const recovery = await identity();
  const entry = await f.recovery.sign(7, join(recovery.device, 0, (await identity()).point), removed.list);
  await f.call(await f.login(), "trust/recover", { entries: [entry.entry], credential_hash: recovery.hash });
});

it("remembers only the reset network even when the shared sign-in limit is already full", async () => {
  const f = await fixture();
  const old = await networkOf(env, "192.0.2.45");
  await rememberNetwork(db, f.user, old);
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${f.email}`);
  await db.prepare(`WITH RECURSIVE seq(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM seq WHERE i < 100)
    INSERT INTO password_attempts (id,network,address,unknown_network,at)
    SELECT lower(hex(randomblob(16))), 'net-' || i, ?, 1, ? FROM seq`).bind(address, Date.now()).run();
  const fresh = await f.reset();
  await f.call(fresh, "me");
  expect((await db.prepare(`SELECT network FROM sign_in_networks WHERE user_id = ?`).bind(f.user).all()).results)
    .toEqual([{ network: await networkOf(env, f.user) }]);
});

it("keeps three independent requests; a fourth cannot invalidate an earlier code", async () => {
  const f = await fixture();
  const ask = async () => {
    const { request } = await f.call("", "password/code", { email: f.email });
    return { request, code: f.mail.at(-1)!.subject.slice(0, 9), email: f.email, password: crypto.randomUUID() };
  };
  const first = await ask(), second = await ask();
  await ask();
  const fourth = await ask();
  expect(f.mail).toHaveLength(3);
  expect(fourth.request).not.toEqual(first.request);
  await expect(resetPassword(env, { ...first, request: undefined })).rejects.toMatchObject({ code: "invalid_code" });
  for (let i = 0; i < 5; i++) {
    await expect(resetPassword(env, { ...second, code: wrong(second.code) })).rejects.toMatchObject({ code: "invalid_code" });
  }
  await expect(resetPassword(env, second)).rejects.toMatchObject({ code: "invalid_code" });
  const answers = await Promise.allSettled([resetPassword(env, first), resetPassword(env, first)]);
  expect(answers.filter(a => a.status === "fulfilled")).toHaveLength(1);
  await f.login(first.password);
});

it("an earlier reset cannot finish after another request has changed the password", async () => {
  const f = await fixture();
  const { request } = await f.call("", "password/code", { email: f.email });
  const input = { request, code: f.mail.at(-1)!.subject.slice(0, 9), email: f.email, password: crypto.randomUUID() };
  let fresh = "";
  const service = { ...env, DB: new Proxy(db, { get(target, key) {
    if (key === "batch") return async (jobs: D1PreparedStatement[]) => {
      fresh = await f.reset();
      return target.batch(jobs);
    };
    if (key === "prepare") return target.prepare.bind(target);
    return Reflect.get(target, key);
  } }) };
  await expect(resetPassword(service, input)).rejects.toMatchObject({ code: "invalid_code" });
  expect(fresh).not.toBe("");
  await f.call(fresh, "me");
});

it("allows four reset emails per four hours separately for known and new networks", async () => {
  const f = await fixture();
  await f.login();
  const service = { ...env, RESEND_FROM: "from@example.com", RESEND_API_KEY: crypto.randomUUID() };
  let sent = 0;
  const ask = async (network: string, now: number) => {
    const next = await prepareResetCode(service, async () => { sent++; return Response.json({}); }, f.email, network, now);
    expect(next.request).toHaveLength(43);
    await next.send();
  };
  const start = Date.now();
  for (let i = 0; i < 5; i++) await ask(`192.0.2.${i}`, start + i * 660_000);
  expect(sent).toBe(4);
  for (let i = 5; i < 10; i++) await ask(f.user, start + i * 660_000);
  expect(sent).toBe(8);
  await ask("192.0.2.99", start + 4 * 3_600_000);
  expect(sent).toBe(9);
});

it("counts failures only and exempts a recent known network from the cross-network limit", async () => {
  const f = await fixture();
  await f.login();
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${f.email}`);
  expect(await db.prepare(`SELECT 1 FROM session WHERE userId = ? AND ipAddress IS NOT NULL`).bind(f.user).first()).toBeNull();
  expect(await db.prepare(`SELECT 1 FROM password_attempts WHERE address = ?`).bind(address).first()).toBeNull();
  await db.prepare(`WITH RECURSIVE seq(i) AS (VALUES (1) UNION ALL SELECT i+1 FROM seq WHERE i < 100)
    INSERT INTO password_attempts (id, network, address, unknown_network, at) SELECT lower(hex(randomblob(16))), 'net-' || i, ?, 1, ? FROM seq`)
    .bind(address, Date.now()).run();
  await expect(reserveLogin(env, "192.0.2.1", f.email)).rejects.toMatchObject({ status: "TOO_MANY_REQUESTS" });
  await f.login();
  const seen = Date.now();
  for (let i = 0; i < 11; i++) await rememberNetwork(db, f.user, await networkOf(env, `192.0.2.${i}`), seen + i);
  const rows = await db.prepare(`SELECT network FROM sign_in_networks WHERE user_id = ?`).bind(f.user).all();
  expect(rows.results).toHaveLength(10);
  expect(JSON.stringify(rows.results)).not.toContain("192.0.2.");
  await expect(reserveLogin(env, f.user, f.email)).rejects.toMatchObject({ status: "TOO_MANY_REQUESTS" });
  await dropOldCodes(db, seen + 91 * DAY);
  expect(await db.prepare(`SELECT 1 FROM sign_in_networks WHERE user_id = ?`).bind(f.user).first()).toBeNull();
});

it("applies the short and daily network and pair windows independently", async () => {
  const f = await fixture(), ip = crypto.randomUUID();
  const network = await networkOf(env, ip);
  const address = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${f.email}`);
  const seed = (count: number, age: number, pair: boolean) => db.prepare(`WITH RECURSIVE seq(i) AS
    (VALUES (1) UNION ALL SELECT i+1 FROM seq WHERE i < ?)
    INSERT INTO password_attempts (id, network, address, unknown_network, at) SELECT lower(hex(randomblob(16))), ?, coalesce(?, 'addr-' || i), 1, ? FROM seq`)
    .bind(count, network, pair ? address : null, Date.now() - age).run();
  for (const [n, age, pair] of [[20, 0, false], [100, 3_600_000, false], [10, 0, true], [30, 3_600_000, true]] as const) {
    await seed(n, age, pair);
    await expect(reserveLogin(env, ip, f.email)).rejects.toMatchObject({ status: "TOO_MANY_REQUESTS" });
    await db.prepare(`DELETE FROM password_attempts WHERE network = ?`).bind(network).run();
  }
});

it("limits changes of a known password to five failures per account across sessions", async () => {
  const f = await fixture(), other = await f.login();
  const change = (token: string) => apiFetch("/api/auth/change-password", {
    method: "POST", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: JSON.stringify({ currentPassword: crypto.randomUUID(), newPassword: crypto.randomUUID() }),
  });
  for (let i = 0; i < 5; i++) expect((await change(f.session)).status).toBe(400);
  expect((await change(other)).status).toBe(429);
});

it("forgets the account's network history on deletion without disconnecting unused reservations", async () => {
  const f = await fixture();
  await f.begin();
  const s = await f.login();
  const pc = await f.host(s);
  expect(await db.prepare(`SELECT 1 FROM sign_in_networks WHERE user_id = ?`).bind(f.user).first()).toBeTruthy();
  await db.prepare(`CREATE TRIGGER no_waiting_disconnect BEFORE INSERT ON trust_disconnects
    WHEN EXISTS (SELECT 1 FROM computers WHERE id = NEW.computer_id AND state = 'waiting')
    BEGIN SELECT RAISE(ABORT, 'unused registration'); END`).run();
  try {
    const close = await f.first.sign(8, join(0), f.list);
    await f.call(f.first.token, "me", { entry: close.entry, session_token: s }, 200, "DELETE");
  } finally {
    await db.prepare(`DROP TRIGGER no_waiting_disconnect`).run();
  }
  await f.call(pc.credential, "trust", undefined, 401);
  expect(await db.prepare(`SELECT 1 FROM sign_in_networks WHERE user_id = ?`).bind(f.user).first()).toBeNull();
});

it("preserves the full cancellation period if an account gains a list before a deletion retry", async () => {
  const f = await fixture(), now = Date.now();
  await db.prepare(`INSERT INTO trust_waits (user_id,kind,id,requester,at,asked_at) VALUES (?,'delete',?,'session:old',?,?)`)
    .bind(f.user, crypto.randomUUID(), now + 3_600_000, now).run();
  await f.begin();
  await runTrustCron(env, now + 3_600_001);
  const pending = (await f.call(f.first.token, "trust")).deletion;
  expect(pending.at - pending.asked_at).toBeGreaterThanOrEqual(7 * DAY);
  await f.call(f.first.token, "me/deletion", undefined, 200, "DELETE");
});

it("rejects an in-flight sign-in whose password version changed before its session was written", async () => {
  const f = await fixture(false);
  const login = await reserveLogin(env, f.user, f.email);
  await f.reset();
  const id = crypto.randomUUID();
  await db.prepare(`INSERT INTO session (id, expiresAt, token, createdAt, updatedAt, userId)
    VALUES (?, datetime('now', '+1 day'), ?, datetime(), datetime(), ?)`)
    .bind(id, generateRandomToken(""), f.user).run();
  await expect(finishLogin(db, login, { id, userId: f.user })).rejects.toMatchObject({ status: "UNAUTHORIZED" });
  expect(await db.prepare(`SELECT 1 FROM session WHERE id = ?`).bind(id).first()).toBeNull();
});

it("retries an atomic reset twice, reports counts and tolerates failure of the immediate disconnect", async () => {
  const f = await fixture(false);
  const pc = await f.host(f.session);
  await f.call(f.session, "devices", { name: "Tablet", public_key: pc.pair.base64url }, 201);
  const { request } = await f.call("", "password/code", { email: f.email });
  const input = { request, email: f.email, code: f.mail.at(-1)!.subject.slice(0, 9), password: crypto.randomUUID() };
  let failures = 0;
  const service = { ...env, DB: new Proxy(db, {
    get(target, key) {
      if (key === "batch") return (jobs: D1PreparedStatement[]) => {
        if (failures++ < 2) throw new Error("temporary error");
        return target.batch(jobs);
      };
      if (key === "prepare") return (sql: string) => {
        if (sql.includes("FROM trust_disconnects")) throw new Error("retry disconnect later");
        return target.prepare(sql);
      };
      return Reflect.get(target, key);
    },
  }) };
  expect(await resetPassword(service, input)).toEqual({ computers: 1, devices: 1 });
  expect(failures).toBe(3);
  await f.call(pc.credential, "computers/me", undefined, 401);
  await f.login(input.password);
  await runTrustCron(env);
  expect(await db.prepare(`SELECT 1 FROM trust_disconnects WHERE computer_id = ?`).bind(pc.id).first()).toBeNull();
});

it("reports an incomplete reset after three failures and rolls the whole transaction back", async () => {
  const f = await fixture(false);
  const pc = await f.host(f.session);
  const { request } = await f.call("", "password/code", { email: f.email });
  const data = { request, email: f.email, code: f.mail.at(-1)!.subject.slice(0, 9), password: crypto.randomUUID() };
  await db.prepare(`CREATE TRIGGER fail_reset BEFORE UPDATE OF emailVerified ON user BEGIN SELECT RAISE(ABORT, 'fixture'); END`).run();
  try {
    expect((await f.call("", "password/reset", data, 500)).error.code).toBe("reset_incomplete");
  } finally {
    await db.prepare(`DROP TRIGGER fail_reset`).run();
  }
  expect(await db.prepare(`SELECT emailVerified FROM user WHERE id = ?`).bind(f.user).first("emailVerified")).toBe(0);
  await f.call(pc.credential, "computers/me");
  await f.login();
  expect((await f.call("", "password/reset", data)).cleared).toEqual({ computers: 1, devices: 0 });
});

it("a new password removes session reservations, cancels deletion and frees session approval quota", async () => {
  const f = await fixture();
  await f.begin();
  const pc = await f.host(f.session);
  const ask = { kind: "host", name: "Host", platform: "test", commitment: f.first.hash };
  for (let i = 0; i < 4; i++) {
    const token = await f.login();
    for (let j = 0; j < 5; j++) {
      const req = await f.call(token, "approvals", ask, 201);
      await f.call(req.ticket, "approvals/mine", undefined, 200, "DELETE");
    }
  }
  await f.call(f.session, "approvals", ask, 429);
  await f.call(f.session, "me/deletion", { code: await f.code("delete") });
  const fresh = await f.reset();
  expect((await f.call(fresh, "trust")).deletion).toBeNull();
  await f.call(pc.credential, "trust", undefined, 401);
  await f.call(pc.credential, "approvals", ask, 401);
  await f.call(fresh, "approvals", ask, 201);
});

it("caps twenty waiting computers across sessions and permits a separate device reservation", async () => {
  const f = await fixture();
  await f.begin();
  for (let i = 0; i < 4; i++) {
    const s = await f.login();
    for (let j = 0; j < 5; j++) await f.host(s);
  }
  const data = { server_id: "pc", name: "PC", public_key: (await generateP256PublicKey()).base64url };
  expect((await f.call(f.session, "computers", data, 409)).error.code).toBe("too_many_waiting_computers");
  await f.host(f.first.token);
});

it("ends requests and reservations when removal ends their sessions, even at confirmed", async () => {
  const f = await fixture();
  await f.begin();
  const old = await identity(), added = await f.add(f.list, old);
  const s = await f.login(), pc = await f.host(s);
  const req = await f.request(added.list, await identity(), undefined, s);
  await req.confirm();
  const remove = await f.first.sign(5, join(1, hexDecode(old.id)), added.list);
  await f.call(f.first.token, "trust/entries", { entries: [remove.entry] });
  expect((await f.call(req.ticket, "approvals/mine")).approval.state).toBe("cancelled");
  expect((await f.call(f.first.token, "approvals")).approval).toBeNull();
  await f.call(pc.credential, "trust", undefined, 401);
  await f.request(remove.list, await identity(), undefined, await f.login());
});

it("recovers with a host on a full account and ends another session's reserved computer and request", async () => {
  const f = await fixture();
  await f.begin();
  const old = await f.host(f.first.token, f.first);
  const linked = await f.first.sign(3, old.record, f.list);
  await f.call(f.first.token, "trust/entries", { entries: [linked.entry] });
  const a = await f.add(linked.list, await identity()), b = await f.add(a.list, await identity());
  const s = await f.login(), pc = await f.host(s), replacement = await identity();
  const req = await f.request(b.list, undefined, pc.record, pc.credential);
  const recovered = await f.recovery.sign(7, join(replacement.device, 1, hexDecode(f.first.id), (await identity()).point), b.list);
  const input = { credential_hash: replacement.hash, entries: [recovered.entry] };
  await f.call(f.session, "trust/recover", input, 403);
  const remove = await replacement.sign(5, join(2, text(old.id), 1), recovered.list);
  await f.call(f.session, "trust/recover", { ...input, entries: [...input.entries, remove.entry] });
  expect((await f.call(req.ticket, "approvals/mine")).approval.state).toBe("cancelled");
  await f.call(pc.credential, "trust", undefined, 401);
});

it("allows a signed rename without spending a grant, then replaces an app and removes its old host together", async () => {
  const f = await fixture();
  await f.begin();
  const pc = await f.host(f.first.token);
  const linked = await f.first.sign(3, pc.record, f.list);
  await f.call(f.first.token, "trust/entries", { entries: [linked.entry] });
  const laptop = await identity();
  await f.call(pc.credential, "computers/me/app", { app: laptop.id }, 204);
  const renamed = join(text(pc.server), pc.pair.raw, text(pc.id), 0, 0, 0, 1, text("Office"), text("test"), 0);
  const rename = await f.first.sign(3, renamed, linked.list);
  await f.call(f.first.token, "trust/check", { for: "entries", payloads: [unsigned(rename.entry)] });
  await f.call(f.first.token, "trust/entries", { entries: [rename.entry] });
  expect((await f.call(pc.credential, "computers/me")).computer).toMatchObject({ name: "Office" });
  const app = await f.add(rename.list, laptop);
  const attach = await f.first.sign(3, join(renamed.slice(0, -1), 1, hexDecode(laptop.id)), app.list);
  await f.call(f.first.token, "trust/entries", { entries: [attach.entry] });
  const full = await f.add(attach.list, await identity());
  const replacement = await identity(), req = await f.request(full.list, replacement, undefined, await f.login());
  await req.confirm();
  const swap = await f.first.sign(2, join(replacement.device, 0, 1, hexDecode(laptop.id)), full.list);
  await f.call(f.first.token, `${req.path}/approve`, { entries: [swap.entry] }, 403);
  const remove = await f.first.sign(5, join(2, text(pc.id), 1), swap.list);
  await f.call(f.first.token, `${req.path}/approve`, { entries: [swap.entry, remove.entry] });
  expect((await f.call(replacement.token, "me")).usage.devices).toBe(3);
});

it("requests of sessions that a new password ended do not use up the owner's own reading and recovery", async () => {
  const f = await fixture();
  await f.begin();
  const other = await f.login(), tickets: string[] = [];
  for (let i = 0; i < 4; i++) {
    tickets.push((await f.call(other, "approvals", { kind: "device", name: "x", platform: "x", commitment: "0".repeat(64) }, 201)).ticket);
  }
  const fresh = await f.reset();
  for (const ticket of tickets) {
    for (let i = 0; i < 4; i++) {
      await Promise.all(Array.from({ length: 50 }, () => apiFetch("/v1/approvals/mine", { headers: { Authorization: `Bearer ${ticket}` } })));
    }
  }
  await f.call(fresh, "trust");
}, 60_000);
