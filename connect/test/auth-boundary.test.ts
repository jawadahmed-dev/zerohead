import { env } from "cloudflare:workers";
import { expect, it } from "vitest";
import { createAuth } from "../src/auth.js";
import { createApp } from "../src/app.js";
import { prepareResetCode, resetPassword } from "../src/account/codes.js";
import { hexDecode } from "../src/crypto/encoding.js";
import { apiFetch, BASE_URL } from "./helpers.js";
import { fixture, identity, join } from "./trust-helpers.js";

// Independent of the routing table. Include the internal OTP and Google instances
// so turning on an extra plugin in createAuth cannot open it to the Internet.
const allowed = new Set([
  "GET /get-session", "GET /callback/google", "POST /sign-in/email", "POST /sign-up/email",
  "POST /sign-out", "POST /change-password", "POST /device/code", "POST /device/token",
  "POST /device/verify", "POST /device/approve", "POST /device/deny",
]);

it("returns 404 for every other registered Better Auth method and path", async () => {
  const checks = new Set<string>();
  const service = { ...env, GOOGLE_CLIENT_ID: crypto.randomUUID(), GOOGLE_CLIENT_SECRET: crypto.randomUUID() };
  for (const auth of [createAuth(service), createAuth(service, { google: true, onCode: () => undefined })]) {
    for (const endpoint of Object.values(auth.api)) {
      if (!("path" in endpoint) || typeof endpoint.path !== "string") continue;
      const path = endpoint.path.replace(/:[^/]+/g, "other");
      const method = endpoint.options.method;
      for (const verb of Array.isArray(method) ? method : [method]) {
        if (typeof verb === "string") checks.add(`${verb} ${path}`);
      }
      checks.add(`GET ${path}`);
      checks.add(`POST ${path}`);
    }
  }
  expect(checks.has("POST /verify-password")).toBe(true);
  expect(checks.has("GET /list-sessions")).toBe(true);
  expect(checks.has("POST /email-otp/reset-password")).toBe(true);
  for (const endpoint of allowed) {
    const path = endpoint.split(" ")[1]!;
    for (const method of ["GET", "POST", "HEAD", "PATCH", "DELETE"]) checks.add(`${method} ${path}`);
    checks.add(`${endpoint}/`);
  }
  for (const check of checks) {
    if (allowed.has(check)) continue;
    const [method, path] = check.split(" ");
    const res = await apiFetch(`/api/auth${path}`, { method });
    expect(res.status, check).toBe(404);
    await res.body?.cancel();
  }
});

/** Run a real reset just before the indicated guarded batch, without timing sleeps. */
function beforeBatch(lastStatement: string, action: () => Promise<void>) {
  let last = "", done = false;
  const db = new Proxy(env.DB, { get(target, key) {
    if (key === "prepare") return (sql: string) => {
      last = sql;
      return target.prepare(sql);
    };
    if (key === "batch") return async (statements: D1PreparedStatement[]) => {
      if (!done && last.startsWith(lastStatement)) {
        done = true;
        await action();
      }
      return target.batch(statements);
    };
    const value = Reflect.get(target, key);
    return typeof value === "function" ? value.bind(target) : value;
  } });
  return { ...env, DB: db };
}

it("rejects an email sign-in if a reset commits before session admission", async () => {
  const f = await fixture();
  let fresh = "";
  const service = beforeBatch("DELETE FROM password_attempts", async () => { fresh = await f.reset(); });
  const response = await createApp().fetch(new Request(`${BASE_URL}/api/auth/sign-in/email`, {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: f.email, password: "Password1234!" }),
  }), service);
  expect(fresh).not.toBe("");
  expect(response.status).toBe(401);
  await f.call(fresh, "me");
  expect(await env.DB.prepare(`SELECT count(*) AS n FROM session WHERE userId = ?`).bind(f.user).first("n")).toBe(1);
});

it("rejects a claimed device code if a reset commits before session admission", async () => {
  const f = await fixture();
  const client_id = "zerohead-cli";
  const json = { "Content-Type": "application/json" };
  const code = await (await apiFetch("/api/auth/device/code", { method: "POST", headers: json,
    body: JSON.stringify({ client_id }) })).json() as { device_code: string; user_code: string };
  const approved = await apiFetch("/api/auth/device/approve", { method: "POST",
    headers: { ...json, Origin: BASE_URL, Authorization: `Bearer ${f.session}` }, body: JSON.stringify({ userCode: code.user_code }) });
  expect(approved.status).toBe(200);
  let fresh = "";
  const service = beforeBatch("DELETE FROM session WHERE id = ?1 AND NOT EXISTS", async () => { fresh = await f.reset(); });
  const response = await createApp().fetch(new Request(`${BASE_URL}/api/auth/device/token`, {
    method: "POST", headers: json,
    body: JSON.stringify({ client_id, device_code: code.device_code, grant_type: "urn:ietf:params:oauth:grant-type:device_code" }),
  }), service);
  expect(fresh).not.toBe("");
  expect(response.status).toBe(400);
  expect(await response.json()).toMatchObject({ error: "invalid_grant" });
  await f.call(fresh, "me");
});

it.each([false, true])("password changes lose to a reset before the guarded write, revoke=%s", async revoke => {
  const f = await fixture();
  let fresh = "";
  const service = beforeBatch("DELETE FROM trust_claims", async () => { fresh = await f.reset(); });
  const res = await createApp().fetch(new Request(`${BASE_URL}/api/auth/change-password`, {
    method: "POST", headers: { "Content-Type": "application/json", Authorization: `Bearer ${f.session}` },
    body: JSON.stringify({ currentPassword: "Password1234!", newPassword: crypto.randomUUID(), revokeOtherSessions: revoke }),
  }), service);
  expect(fresh).not.toBe("");
  expect(res.status).toBe(401);
  await f.call(fresh, "me");
  expect(await env.DB.prepare("SELECT count(*) AS n FROM session WHERE userId = ?").bind(f.user).first("n")).toBe(1);
});

it("rejects a replacement session when the reset wins after a password change", async () => {
  const f = await fixture();
  let fresh = "";
  const service = beforeBatch("DELETE FROM session WHERE id = ?1 AND NOT EXISTS", async () => { fresh = await f.reset(); });
  const res = await createApp().fetch(new Request(`${BASE_URL}/api/auth/change-password`, {
    method: "POST", headers: { "Content-Type": "application/json", Authorization: `Bearer ${f.session}` },
    body: JSON.stringify({ currentPassword: "Password1234!", newPassword: crypto.randomUUID(), revokeOtherSessions: true }),
  }), service);
  expect(fresh).not.toBe("");
  expect(res.status).toBe(401);
  await f.call(fresh, "me");
  expect(await env.DB.prepare("SELECT count(*) AS n FROM session WHERE userId = ?").bind(f.user).first("n")).toBe(1);
});

it("rotates a session only after a successful change", async () => {
  const f = await fixture(), other = await f.login();
  const password = crypto.randomUUID();
  const res = await apiFetch("/api/auth/change-password", { method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${f.session}` },
    body: JSON.stringify({ currentPassword: "Password1234!", newPassword: password, revokeOtherSessions: true }),
  });
  expect(res.status).toBe(200);
  const { token } = await res.json() as { token: string };
  await f.call(token, "me");
  await f.call(other, "me", undefined, 401);
  await f.call(f.session, "me", undefined, 401);
  await f.login(password);
});

it("sign-up cannot finish its session after the first reset", async () => {
  const email = `${crypto.randomUUID()}@example.com`;
  let reset = false;
  const service = beforeBatch("DELETE FROM session WHERE id = ?1 AND NOT EXISTS", async () => {
    let code = "";
    const { request, send } = await prepareResetCode({ ...env, RESEND_API_KEY: crypto.randomUUID(), RESEND_FROM: "test@example.com" },
      async (_, init) => {
        code = JSON.parse(String(init.body)).subject.slice(0, 9);
        return Response.json({});
      }, email, "192.0.2.1");
    await send();
    await resetPassword(env, { request, code, email, password: crypto.randomUUID() });
    reset = true;
  });
  const res = await createApp().fetch(new Request(`${BASE_URL}/api/auth/sign-up/email`, {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, name: "Test", password: crypto.randomUUID() }),
  }), service);
  expect(reset).toBe(true);
  expect(res.ok).toBe(false);
  expect(await env.DB.prepare(`SELECT 1 FROM session s JOIN user u ON u.id = s.userId WHERE u.email = ?`).bind(email).first()).toBeNull();
});

it("an address confirmation issued before reset cannot open a session afterwards", async () => {
  const f = await fixture(false);
  await f.call(f.session, "me/email/code", {});
  const code = f.mail.at(-1)!.subject.slice(0, 6);
  const fresh = await f.reset();
  await f.call(f.session, "me/email/confirm", { code }, 401);
  await f.call(fresh, "me");
  expect(await env.DB.prepare("SELECT count(*) AS n FROM session WHERE userId = ?").bind(f.user).first("n")).toBe(1);
});

it("a poll that first sees an unclaimed code leaves it available for the next poll", async () => {
  const f = await fixture();
  const client_id = "zerohead-cli";
  const json = { "Content-Type": "application/json" };
  const code = await (await apiFetch("/api/auth/device/code", { method: "POST", headers: json,
    body: JSON.stringify({ client_id }) })).json() as { device_code: string; user_code: string };
  let approved = false;
  const db = new Proxy(env.DB, { get(target, key) {
    if (key !== "prepare") return Reflect.get(target, key);
    return (sql: string) => {
      const statement = target.prepare(sql);
      if (!sql.includes("FROM deviceCode d LEFT JOIN")) return statement;
      return { bind: (...args: unknown[]) => ({ first: async () => {
        const row = await statement.bind(...args).first();
        const res = await apiFetch("/api/auth/device/approve", { method: "POST",
          headers: { ...json, Authorization: `Bearer ${f.session}`, Origin: BASE_URL }, body: JSON.stringify({ userCode: code.user_code }) });
        approved = res.ok;
        return row;
      } }) };
    };
  } });
  const request = () => new Request(`${BASE_URL}/api/auth/device/token`, { method: "POST", headers: json,
    body: JSON.stringify({ client_id, device_code: code.device_code, grant_type: "urn:ietf:params:oauth:grant-type:device_code" }) });
  const first = await createApp().fetch(request(), { ...env, DB: db });
  expect(approved).toBe(true);
  expect(await first.json()).toMatchObject({ error: "authorization_pending" });
  expect((await createApp().fetch(request(), env)).status).toBe(200);
});

const DEVICE = { client_id: "zerohead-cli", grant_type: "urn:ietf:params:oauth:grant-type:device_code" };
const send = (path: string, body: unknown, headers: Record<string, string> = {}, bindings = env) =>
  createApp().fetch(new Request(`${BASE_URL}${path}`, { method: "POST",
    headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) }), bindings);

/** A device code that `session` has approved and nobody has exchanged yet. */
async function approvedCode(session: string) {
  const code = await (await send("/api/auth/device/code", DEVICE)).json() as { device_code: string; user_code: string };
  expect((await send("/api/auth/device/approve", { userCode: code.user_code },
    { Origin: BASE_URL, Authorization: `Bearer ${session}` })).status).toBe(200);
  return (bindings = env) => send("/api/auth/device/token", { ...DEVICE, device_code: code.device_code }, {}, bindings);
}

it.each([true, false])("a code approved before a password change opens nothing afterwards, revoke=%s", async revoke => {
  const f = await fixture();
  const exchange = await approvedCode(await f.login());
  expect((await send("/api/auth/change-password", { currentPassword: "Password1234!", newPassword: crypto.randomUUID(),
    revokeOtherSessions: revoke }, { Authorization: `Bearer ${f.session}` })).status).toBe(200);
  const answer = await exchange();
  expect(answer.status).toBe(400);
  expect(await answer.json()).not.toHaveProperty("access_token");
});

/** Runs `action` once, right after the statement of Better Auth's that uses the code up and before
 * the new session is stored. A removal at that moment cannot end what is not there yet. */
function onceCodeIsUsed(action: () => Promise<unknown>) {
  let ran = false;
  type Statement = D1PreparedStatement;
  const inner = new WeakMap<Statement, Statement>();
  const wrap = (statement: Statement, sql: string): Statement => {
    const outer = new Proxy(statement, { get(target, key) {
      if (key === "bind") return (...args: unknown[]) => wrap(target.bind(...args), sql);
      const value = Reflect.get(target, key);
      if (typeof value !== "function") return value;
      if (!["run", "all", "first", "raw"].includes(String(key))) return value.bind(target);
      return async (...args: unknown[]) => {
        const result = await value.apply(target, args);
        if (!ran && /^delete from "deviceCode"/i.test(sql)) {
          ran = true;
          await action();
        }
        return result;
      };
    } });
    inner.set(outer, statement);
    return outer;
  };
  const DB = new Proxy(env.DB, { get(target, key) {
    if (key === "prepare") return (sql: string) => wrap(target.prepare(sql), sql);
    if (key === "batch") return (statements: Statement[]) => target.batch(statements.map(one => inner.get(one) ?? one));
    const value = Reflect.get(target, key);
    return typeof value === "function" ? value.bind(target) : value;
  } });
  return { bindings: { ...env, DB }, ran: () => ran };
}

it("a code that is exchanged while a device is removed opens nothing", async () => {
  const f = await fixture();
  await f.begin();
  const lost = await identity("Lost"), added = await f.add(f.list, lost);
  const other = await f.login(), exchange = await approvedCode(other);
  const removal = await f.first.sign(5, join(1, hexDecode(lost.id)), added.list);
  const between = onceCodeIsUsed(() => f.call(f.first.token, "trust/entries", { entries: [removal.entry] }));
  const answer = await exchange(between.bindings);
  expect(between.ran()).toBe(true);
  expect(await answer.json()).toMatchObject({ error: "invalid_grant" });
  await f.call(other, "me", undefined, 401);
  expect(await env.DB.prepare("SELECT count(*) AS n FROM session WHERE userId = ?").bind(f.user).first("n")).toBe(0);
});

it("a code from after a removal works", async () => {
  const f = await fixture();
  await f.begin();
  const lost = await identity("Lost"), added = await f.add(f.list, lost);
  const removal = await f.first.sign(5, join(1, hexDecode(lost.id)), added.list);
  await f.call(f.first.token, "trust/entries", { entries: [removal.entry] });
  expect((await (await approvedCode(await f.login()))()).status).toBe(200);
});

it("tells a computer that asks too soon to slow down, also before anybody claimed its code", async () => {
  const slow = { ...env, DEVICE_AUTH_POLL_INTERVAL: "5s" };
  const code = await (await send("/api/auth/device/code", DEVICE, {}, slow)).json() as { device_code: string; interval: number };
  expect(code.interval).toBe(5);
  const poll = async () => (await (await send("/api/auth/device/token", { ...DEVICE, device_code: code.device_code }, {}, slow)).json() as
    { error: string }).error;
  expect(await poll()).toBe("authorization_pending");
  expect(await poll()).toBe("slow_down");
  await env.DB.prepare(`UPDATE deviceCode SET lastPolledAt = ? WHERE deviceCode = ?`)
    .bind(new Date(Date.now() - 5_001).toISOString(), code.device_code).run();
  expect(await poll()).toBe("authorization_pending");
});

it("someone who tried a forgotten password too often signs in right after the reset", async () => {
  const f = await fixture();
  const from = { "cf-connecting-ip": f.user };
  const signIn = (password: string) => send("/api/auth/sign-in/email", { email: f.email, password }, from);
  const { request } = await f.call("", "password/code", { email: f.email });
  const code = f.mail.at(-1)!.subject.slice(0, 9), password = crypto.randomUUID();
  for (let i = 0; i < 10; i++) expect((await signIn(`wrong-${i}-wrong`)).status).toBe(401);
  expect((await signIn("Password1234!")).status).toBe(429);
  await f.call("", "password/reset", { email: f.email, request, code, password });
  expect((await signIn(password)).status).toBe(200);
});

it("limits sign-ups for each network, and says when the next one fits", async () => {
  const from = { "cf-connecting-ip": "192.0.2.77" };
  const signUp = (headers: Record<string, string>) => send("/api/auth/sign-up/email",
    { email: `${crypto.randomUUID()}@example.com`, password: "short", name: "Ada" }, headers);
  // A page somewhere else cannot use the places up.
  for (let i = 0; i < 25; i++) expect((await signUp({ ...from, Origin: "https://other.example" })).status).toBe(403);
  for (let i = 0; i < 20; i++) expect((await signUp(from)).status).toBe(400);
  const full = await signUp(from);
  expect(full.status).toBe(429);
  expect(Number(full.headers.get("retry-after"))).toBeGreaterThan(3500);
  expect((await signUp({ "cf-connecting-ip": "192.0.2.78" })).status).toBe(400);
});

it("\"This was not me\" also ends a device code that the refused session had approved", async () => {
  const f = await fixture();
  await f.begin();
  const stranger = await f.login(), exchange = await approvedCode(stranger);
  const asked = await f.request(f.list, await identity("Unknown"), undefined, stranger);
  await f.call(f.first.token, `${asked.path}/refuse`, {});
  await f.call(stranger, "me", undefined, 401);
  const answer = await exchange();
  expect(answer.status).toBe(400);
  expect(await answer.json()).not.toHaveProperty("access_token");
  // The owner's own sign-in stays.
  await f.call(f.session, "me");
});
