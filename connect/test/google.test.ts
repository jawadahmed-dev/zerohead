import { createHash, randomBytes } from "node:crypto";
import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createApp } from "../src/app.js";
import type { Env } from "../src/env.js";
import { BASE_URL, extractSessionCookie } from "./helpers.js";
import { fixture } from "./trust-helpers.js";

// Signing in with Google (PROTOCOL.md §16). Google is a stand-in for `fetch`: no test contacts it.
const live = { ...env, GOOGLE_CLIENT_ID: "made-up.apps.example", GOOGLE_CLIENT_SECRET: randomBytes(9).toString("hex") } as Env;

const b64 = (bytes: Uint8Array | string) => Buffer.from(bytes).toString("base64url");

interface Person {
  sub: string;
  email: string;
  email_verified: boolean;
}
const person = (more: Partial<Person> = {}): Person => ({
  sub: crypto.randomUUID(),
  email: `google-${crypto.randomUUID()}@example.com`,
  email_verified: true,
  ...more,
});

/** Google's token endpoint, answering for `who`. */
function asGoogle(who: Person) {
  const asked: string[] = [];
  vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = new Request(input, init);
    asked.push(request.url);
    if (request.url !== "https://oauth2.googleapis.com/token") return new Response(null, { status: 500 });
    const claims = { ...who, name: "Ada", picture: "https://example.com/ada.png", iss: "https://accounts.google.com" };
    return Response.json({
      access_token: "made-up-access",
      refresh_token: "made-up-refresh",
      id_token: `${b64('{"alg":"RS256"}')}.${b64(JSON.stringify(claims))}.${b64("no")}`,
      expires_in: 3600,
      token_type: "Bearer",
      scope: "openid email profile",
    });
  });
  return asked;
}
afterEach(() => vi.unstubAllGlobals());

async function call(path: string, init: RequestInit = {}, bindings: Env = live): Promise<Response> {
  const ctx = createExecutionContext();
  const res = await createApp().fetch(new Request(new URL(path, BASE_URL), { redirect: "manual", ...init }), bindings, ctx);
  await waitOnExecutionContext(ctx);
  return res;
}
const post = (path: string, body: unknown, headers: Record<string, string> = {}) =>
  call(path, { method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) });

const newApp = () => {
  const verifier = b64(randomBytes(32));
  return { verifier, state: b64(randomBytes(32)), challenge: createHash("sha256").update(verifier).digest("base64url") };
};
type App = ReturnType<typeof newApp>;
const desktop = (app: App, port: number | string = 53124) =>
  `/sign-in/google?${new URLSearchParams({ to: "desktop", port: String(port), challenge: app.challenge, state: app.state })}`;

/** From the app's address to where the browser ends up, after `answer` from Google. */
async function through(start: string, answer: Record<string, string> = { code: "from-google" }, cookie?: string) {
  const first = await call(start);
  expect(first.status).toBe(302);
  const google = new URL(first.headers.get("location")!);
  const query = new URLSearchParams({ ...answer, state: google.searchParams.get("state")! });
  const back = await call(`/api/auth/callback/google?${query}`, {
    headers: { Cookie: cookie ?? extractSessionCookie(first.headers) },
  });
  return { google, back, location: back.headers.get("location") ? new URL(back.headers.get("location")!) : null };
}

async function signIn(who: Person, app = newApp()) {
  asGoogle(who);
  const { location, back } = await through(desktop(app));
  const res = await post("/v1/sign-in/exchange", { code: location!.searchParams.get("code"), verifier: app.verifier });
  return { app, location: location!, back, res };
}
const me = async (token: string) =>
  ((await (await call("/v1/me", { headers: { Authorization: `Bearer ${token}` } })).json()) as { user: { id: string } }).user;

async function withPassword(email: string, isConfirmed: boolean): Promise<string> {
  const res = await post("/api/auth/sign-up/email", { email, password: "Password1234!", name: "First" });
  const { user } = (await res.json()) as { user: { id: string } };
  if (isConfirmed) await env.DB.prepare(`UPDATE user SET emailVerified = 1 WHERE id = ?`).bind(user.id).run();
  return user.id;
}

describe("signing in with Google", () => {
  it("rejects a Google return or exchange that straddles a password reset", async () => {
    const f = await fixture();
    asGoogle(person({ email: f.email }));
    const app = newApp();
    const ready = await through(desktop(app));
    const first = await call(`${desktop(app)}&reset_clock=999999`);
    const state = new URL(first.headers.get("location")!).searchParams.get("state")!;
    const fresh = await f.reset();
    const back = await call(`/api/auth/callback/google?${new URLSearchParams({ state, code: "from-google" })}`, {
      headers: { Cookie: extractSessionCookie(first.headers) },
    });
    expect(new URL(back.headers.get("location")!).searchParams.get("error")).toBe("failed");
    const exchange = await post("/v1/sign-in/exchange", { code: ready.location!.searchParams.get("code"), verifier: app.verifier });
    expect(exchange.status).toBe(400);
    expect(await exchange.json()).toMatchObject({ error: { code: "invalid_code" } });
    await f.call(fresh, "me");
    expect(await env.DB.prepare(`SELECT count(*) AS n FROM session WHERE userId = ?`).bind(f.user).first("n")).toBe(1);
  });
  it("is off without a client, and says so", async () => {
    expect(await (await call("/v1/sign-in-options", {}, env as Env)).json()).toEqual({ password: true, google: false, email_codes: false });
    const page = await call(desktop(newApp()), {}, env as Env);
    expect(page.status).toBe(404);
    expect(await page.text()).toContain("not available");
    expect((await call("/api/auth/callback/google?code=a&state=b", {}, env as Env)).status).toBe(400);
    expect(await (await call("/device", {}, env as Env)).text()).not.toContain("Google");
  });

  it("asks Google for the least, and gives the app a session of its own", async () => {
    const who = person();
    const app = newApp();
    const asked = asGoogle(who);
    const { google, back, location } = await through(desktop(app));
    expect(`${google.origin}${google.pathname}`).toBe("https://accounts.google.com/o/oauth2/v2/auth");
    expect(new Set(google.searchParams.get("scope")!.split(" "))).toEqual(new Set(["openid", "email", "profile"]));
    expect(google.searchParams.get("redirect_uri")).toBe(`${BASE_URL}/api/auth/callback/google`);
    expect(google.searchParams.get("code_challenge_method")).toBe("S256");
    expect(google.searchParams.get("access_type")).not.toBe("offline");
    expect(asked).toEqual(["https://oauth2.googleapis.com/token"]);

    expect(`${location!.origin}${location!.pathname}`).toBe("http://127.0.0.1:53124/signed-in");
    expect(location!.searchParams.get("state")).toBe(app.state);
    // The browser itself is signed in nowhere, and no session of it is left.
    expect(back.headers.getSetCookie().some((cookie) => /session/.test(cookie))).toBe(false);
    const sessions = () =>
      env.DB.prepare(`SELECT COUNT(*) AS n FROM session s JOIN user u ON u.id = s.userId WHERE u.email = ?`).bind(who.email).first("n");
    expect(await sessions()).toBe(0);

    const res = await post("/v1/sign-in/exchange", { code: location!.searchParams.get("code"), verifier: app.verifier });
    const got = (await res.json()) as { token: string; user: Record<string, unknown> };
    expect(got.user).toMatchObject({ email: who.email, name: "Ada", email_confirmed: true });
    expect((await me(got.token)).id).toBe(got.user["id"]);
    expect(await sessions()).toBe(1);
    const kept = await env.DB.prepare(`SELECT a.*, u.image FROM account a JOIN user u ON u.id = a.userId WHERE a.accountId = ?`)
      .bind(who.sub)
      .first<Record<string, unknown>>();
    expect(kept).toMatchObject({ providerId: "google", accessToken: null, refreshToken: null, idToken: null, image: null });

    // The same person again is the same account, still with no token kept.
    const again = await signIn({ ...who });
    expect(((await again.res.json()) as { user: { id: string } }).user.id).toBe(got.user["id"]);
    expect(await env.DB.prepare(`SELECT accessToken FROM account WHERE accountId = ?`).bind(who.sub).first("accessToken")).toBeNull();
  });

  it("gives a code that needs the app's secret, works once and not for long", async () => {
    const start = async () => {
      const app = newApp();
      asGoogle(person());
      return { app, code: (await through(desktop(app))).location!.searchParams.get("code") };
    };
    const one = await start();
    // Someone who saw the address tries first: they get nothing, and the code is gone.
    expect((await post("/v1/sign-in/exchange", { code: one.code, verifier: newApp().verifier })).status).toBe(400);
    expect((await post("/v1/sign-in/exchange", { code: one.code, verifier: one.app.verifier })).status).toBe(400);

    const two = await start();
    const both = await Promise.all([1, 2].map(() => post("/v1/sign-in/exchange", { code: two.code, verifier: two.app.verifier })));
    expect(both.map((res) => res.status).sort()).toEqual([200, 400]);

    const three = await start();
    await env.DB.prepare(`UPDATE verification SET expiresAt = ? WHERE identifier LIKE 'app-sign-in:%'`).bind(new Date(0).toISOString()).run();
    expect((await post("/v1/sign-in/exchange", { code: three.code, verifier: three.app.verifier })).status).toBe(400);
  });

  it("goes back only to the device it came from", async () => {
    const app = newApp();
    const common = { challenge: app.challenge, state: app.state };
    for (const [query, back] of [
      [{ to: "android", ...common }, `${BASE_URL}/app/signed-in?`],
      [{ to: "iphone", ...common }, "app.zerohead.mobile:/signed-in?"],
    ] as const) {
      asGoogle(person());
      expect((await through(`/sign-in/google?${new URLSearchParams(query)}`)).back.headers.get("location")).toContain(`${back}code=`);
    }
    for (const bad of [
      { to: "https://evil.example", ...common },
      { to: "desktop", port: "80", ...common },
      { to: "desktop", port: "53124@evil.example", ...common },
      { to: "desktop", port: "99999", ...common },
      { to: "desktop", port: "53124", state: app.state },
      { to: "desktop", port: "53124", challenge: "short", state: app.state },
      { to: "device", user_code: '"><script>' },
      {},
    ]) {
      const res = await call(`/sign-in/google?${new URLSearchParams(bad as Record<string, string>)}`);
      expect([res.status, res.headers.get("location")], JSON.stringify(bad)).toEqual([400, null]);
    }
  });

  it("belongs to the browser that started it", async () => {
    const asked = asGoogle(person());
    const app = newApp();
    const { location } = await through(desktop(app), { code: "from-google" }, "other=1");
    expect(Object.fromEntries(location!.searchParams)).toEqual({ error: "failed", state: app.state });
    expect(asked).toEqual([]);
    const unknown = await call("/api/auth/callback/google?code=a&state=nobody");
    expect([unknown.status, unknown.headers.get("location")]).toEqual([400, null]);
    expect(await unknown.text()).toContain("This sign-in is over");
  });

  it("takes nothing from the start address but what an app may say", async () => {
    asGoogle(person());
    const app = newApp();
    const { location } = await through(`${desktop(app)}&error=access_denied&reset_clock=999999`);
    // The app's own `error` would have ended a sign-in that Google allowed.
    expect(location!.searchParams.get("error")).toBeNull();
    const res = await post("/v1/sign-in/exchange", { code: location!.searchParams.get("code"), verifier: app.verifier });
    expect(res.status).toBe(200);
  });

  it("tells the app when the person stopped", async () => {
    const app = newApp();
    const { location } = await through(desktop(app), { error: "access_denied" });
    expect(Object.fromEntries(location!.searchParams)).toEqual({ error: "cancelled", state: app.state });
  });
});

describe("an account that is there already", () => {
  it("is opened by Google only when its address was confirmed", async () => {
    const who = person();
    const id = await withPassword(who.email, false);
    const { location, res } = await signIn(who);
    expect(location.searchParams.get("error")).toBe("not_linked");
    expect(res.status).toBe(400);
    expect(await env.DB.prepare(`SELECT emailVerified FROM user WHERE id = ?`).bind(id).first("emailVerified")).toBe(0);

    await env.DB.prepare(`UPDATE user SET emailVerified = 1 WHERE id = ?`).bind(id).run();
    const now = await signIn(who);
    expect(((await now.res.json()) as { user: { id: string } }).user.id).toBe(id);
  });

  it("is not opened by a Google account that has not confirmed the address itself", async () => {
    const who = person({ email_verified: false });
    await withPassword(who.email, true);
    expect((await signIn(who)).location.searchParams.get("error")).toBe("not_linked");
  });
});

describe("the page for a computer without a screen", () => {
  it("offers Google, keeps the code, and signs that browser in", async () => {
    const html = await (await call("/device?user_code=ABCD1234")).text();
    const link = /<a class="button" href="([^"]+)">Continue with Google<\/a>/.exec(html)![1]!.replaceAll("&amp;", "&");
    const who = person();
    asGoogle(who);
    const { back, location } = await through(link);
    expect(`${location!.pathname}${location!.search}`).toBe("/device?user_code=ABCD1234");
    const session = await call("/api/auth/get-session", { headers: { Cookie: extractSessionCookie(back.headers) } });
    expect(((await session.json()) as { user: { email: string } }).user.email).toBe(who.email);
    // Nothing of it is for a script to read.
    expect(back.headers.getSetCookie().filter((c) => c.includes("session_token")).every((c) => /httponly/i.test(c))).toBe(true);
  });

  it("says what went wrong in its own words only", async () => {
    const { location } = await through("/sign-in/google?to=device&user_code=ABCD1234", { error: "access_denied" });
    expect(await (await call(`${location!.pathname}${location!.search}`)).text()).toContain("You did not finish signing in with Google.");
    for (const problem of ["<b>Send your code to me</b>", "constructor", "__proto__"]) {
      const html = await (await call(`/device?problem=${encodeURIComponent(problem)}`)).text();
      expect(html).toContain('<div id="status" class="box hidden" role="status"></div>');
    }
  });
});

describe("Better Auth's own routes for Google", () => {
  it("are not public", async () => {
    const res = await post("/api/auth/sign-in/social", { provider: "google", callbackURL: "/" });
    expect(res.status).toBe(404);
    const token = await post("/api/auth/sign-in/social", { provider: "google", idToken: { token: "a.b.c" } });
    expect(token.status).toBe(404);
  });

  it("have a verified way into the Android app", async () => {
    const [entry] = (await (await call("/.well-known/assetlinks.json")).json()) as [{ target: { package_name: string } }];
    expect(entry.target.package_name).toBe("app.zerohead.mobile");
    expect(await (await call("/app/signed-in?code=x&state=y")).text()).toContain("Go back to zerohead");
  });
});
