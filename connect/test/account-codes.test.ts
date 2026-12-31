import { randomBytes } from "node:crypto";
import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { dropOldCodes } from "../src/account/codes.js";
import { createApp } from "../src/app.js";
import type { Env } from "../src/env.js";
import { BASE_URL, extractSessionCookie } from "./helpers.js";

// Codes by email (PROTOCOL.md §15). Resend is a stand-in behind an injected `fetch`. Only the key
// and the sender are set: an account's email does not depend on the settings for news.
const live = { ...env, RESEND_API_KEY: randomBytes(9).toString("hex"), RESEND_FROM: "zerohead <hi@zerohead.example>" } as Env;

interface Sent {
  to: string;
  subject: string;
  text: string;
  html: string;
}

function service(bindings: Env = live) {
  const sent: Sent[] = [];
  const state = { sent, failing: false };
  const app = createApp({
    resendFetch: async (_url, init) => {
      if (state.failing) return new Response("{}", { status: 500 });
      sent.push(JSON.parse(String(init.body)) as Sent);
      return Response.json({ id: crypto.randomUUID() });
    },
  });
  const call = async (path: string, body?: unknown, headers: Record<string, string> = {}): Promise<Response> => {
    const ctx = createExecutionContext();
    const request = new Request(`${BASE_URL}${path}`, {
      method: body === undefined ? "GET" : "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": ip(), ...headers },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    const res = await app.fetch(request, bindings, ctx);
    await waitOnExecutionContext(ctx);
    return res;
  };
  return { ...state, state, call };
}

let lastIp = 0;
const ip = () => `10.88.${Math.floor(++lastIp / 250)}.${(lastIp % 250) + 1}`;

const PASSWORD = "Password1234!";

async function signUp({ call }: ReturnType<typeof service>) {
  const email = `codes-${crypto.randomUUID()}@example.com`;
  const res = await call("/api/auth/sign-up/email", { email, password: PASSWORD, name: "<b>Typed</b>" });
  expect(res.status).toBe(200);
  return { email, headers: { Cookie: extractSessionCookie(res.headers) } };
}

const signIn = (s: ReturnType<typeof service>, email: string, password: string) =>
  s.call("/api/auth/sign-in/email", { email, password });

/** The code of the newest email to `email`. */
function codeFor(sent: Sent[], email: string): string {
  const mail = sent.filter((one) => one.to === email).at(-1);
  const found = /^\d[\d ]+\d$/m.exec(mail?.text ?? "");
  expect(found, `a code for ${email}`).toBeTruthy();
  return found![0];
}

/** Another code of the same length. */
const wrong = (code: string) => code.replace(/\d$/, (last) => String((Number(last) + 1) % 10));

const errorOf = async (res: Response) => ((await res.json()) as { error: { code: string } }).error.code;

async function confirmed(s: ReturnType<typeof service>, headers: Record<string, string>) {
  const me = (await (await s.call("/v1/me", undefined, headers)).json()) as { user: { email_confirmed: boolean } };
  return me.user.email_confirmed;
}

describe("confirming the email address", () => {
  it("sends six digits, takes them once, and nothing is confirmed before", async () => {
    const s = service();
    const who = await signUp(s);
    expect(s.sent).toHaveLength(0);
    expect(await confirmed(s, who.headers)).toBe(false);

    expect(await (await s.call("/v1/me/email/code", {}, who.headers)).json()).toEqual({ sent: true, email_confirmed: false });
    const code = codeFor(s.sent, who.email);
    expect(code).toMatch(/^\d{6}$/);
    expect(JSON.stringify(s.sent)).not.toContain("Typed");
    const kept = await env.DB.prepare(`SELECT value FROM verification WHERE instr(identifier, ?) > 0`).bind(who.email).first<{ value: string }>();
    expect(kept!.value).not.toContain(code);

    const bad = await s.call("/v1/me/email/confirm", { code: wrong(code) }, who.headers);
    expect([bad.status, await errorOf(bad)]).toEqual([400, "invalid_code"]);
    expect(await confirmed(s, who.headers)).toBe(false);
    expect((await s.call("/v1/me/email/confirm", { code: `${code.slice(0, 3)} ${code.slice(3)}` }, who.headers)).status).toBe(200);
    expect(await confirmed(s, who.headers)).toBe(true);
    expect(await (await s.call("/v1/me/email/code", {}, who.headers)).json()).toEqual({ sent: false, email_confirmed: true });
  });

  it("needs the account's own session, so a code told to someone else confirms nothing for them", async () => {
    const s = service();
    const [owner, other] = [await signUp(s), await signUp(s)];
    await s.call("/v1/me/email/code", {}, owner.headers);
    const code = codeFor(s.sent, owner.email);
    expect((await s.call("/v1/me/email/confirm", { code })).status).toBe(401);
    expect((await s.call("/v1/me/email/confirm", { code }, other.headers)).status).toBe(400);
    expect(await confirmed(s, other.headers)).toBe(false);
  });

  it("ends a code after five wrong tries, also when they come at once", async () => {
    const s = service();
    const who = await signUp(s);
    await s.call("/v1/me/email/code", {}, who.headers);
    const code = codeFor(s.sent, who.email);
    const tries = await Promise.all(
      Array.from({ length: 12 }, () => s.call("/v1/me/email/confirm", { code: wrong(code) }, who.headers)),
    );
    expect(tries.every((res) => res.status === 400)).toBe(true);
    // However many of those counted, the code is dead after five more.
    for (let i = 0; i < 5; i += 1) await s.call("/v1/me/email/confirm", { code: wrong(code) }, who.headers);
    expect((await s.call("/v1/me/email/confirm", { code }, who.headers)).status).toBe(400);
  });

  it("limits how many codes go, and does not count one that was not sent", async () => {
    const s = service();
    const who = await signUp(s);
    s.state.failing = true;
    for (let i = 0; i < 4; i += 1) {
      const res = await s.call("/v1/me/email/code", {}, who.headers);
      expect([res.status, await errorOf(res)]).toEqual([502, "email_failed"]);
    }
    s.state.failing = false;
    expect((await s.call("/v1/me/email/code", {}, who.headers)).status).toBe(200);
    expect((await s.call("/v1/me/email/code", {}, who.headers)).status).toBe(200);
    const third = await s.call("/v1/me/email/code", {}, who.headers);
    expect(third.status).toBe(429);
    expect(Number(third.headers.get("Retry-After"))).toBeGreaterThan(0);
    // The newest code is the one that works.
    expect((await s.call("/v1/me/email/confirm", { code: codeFor(s.sent, who.email) }, who.headers)).status).toBe(200);
  });
});

describe("a new password", () => {
  it("is set with eight digits, ends every session and confirms the address", async () => {
    const s = service();
    const who = await signUp(s);
    const { request } = await (await s.call("/v1/password/code", { email: ` ${who.email.toUpperCase()} ` })).json() as { request: string };
    expect(request).toMatch(/^[A-Za-z0-9_-]{43}$/);
    const code = codeFor(s.sent, who.email);
    expect(code).toMatch(/^\d{4} \d{4}$/);

    const short = await s.call("/v1/password/reset", { email: who.email, request, code, password: "short" });
    expect([short.status, await errorOf(short)]).toEqual([400, "password_too_short"]);
    const bad = await s.call("/v1/password/reset", { email: who.email, request, code: wrong(code), password: "NewPassword1!" });
    expect([bad.status, await errorOf(bad)]).toEqual([400, "invalid_code"]);
    expect((await s.call("/v1/me", undefined, who.headers)).status).toBe(200);

    const done = await s.call("/v1/password/reset", { email: who.email, request, code, password: "NewPassword1!" });
    expect(await done.json()).toEqual({ reset: true, cleared: { computers: 0, devices: 0 } });
    expect((await s.call("/v1/me", undefined, who.headers)).status).toBe(401);
    expect((await signIn(s, who.email, PASSWORD)).status).toBe(401);
    const again = await signIn(s, who.email, "NewPassword1!");
    expect(await confirmed(s, { Cookie: extractSessionCookie(again.headers) })).toBe(true);
    expect((await s.call("/v1/password/reset", { email: who.email, request, code, password: "Another1234!" })).status).toBe(400);
  });

  it("does not say whether an account has the address, and writes to nobody else", async () => {
    const s = service();
    const who = await signUp(s);
    const nobody = `nobody-${crypto.randomUUID()}@example.com`;
    const [known, unknown] = [await s.call("/v1/password/code", { email: who.email }), await s.call("/v1/password/code", { email: nobody })];
    const requests = await Promise.all([known, unknown].map(async response => {
      expect(response.status).toBe(200);
      const result = await response.json() as { request: string };
      expect(result).toEqual({ sent: true, request: expect.stringMatching(/^[A-Za-z0-9_-]{43}$/) });
      return result.request;
    }));
    expect(requests[0]).not.toBe(requests[1]);
    expect(s.sent.map((mail) => mail.to)).toEqual([who.email]);
    const answers = await Promise.all(
      [who.email, nobody].map(async (email, i) => {
        const res = await s.call("/v1/password/reset", { email, request: requests[i], code: wrong(codeFor(s.sent, who.email)), password: "NewPassword1!" });
        return [res.status, await res.text()];
      }),
    );
    expect(answers[0]).toEqual(answers[1]);
    // The limits are the same for both, too.
    for (const email of [who.email, nobody]) {
      expect((await s.call("/v1/password/code", { email })).status).toBe(200);
      expect((await s.call("/v1/password/code", { email })).status).toBe(200);
    }
  });

  it("cannot be set with the code that confirms the address", async () => {
    const s = service();
    const who = await signUp(s);
    await s.call("/v1/me/email/code", {}, who.headers);
    const code = codeFor(s.sent, who.email);
    expect((await s.call("/v1/password/reset", { email: who.email, code, password: "NewPassword1!" })).status).toBe(400);
  });
});

describe("the routes behind the codes", () => {
  it("are not public: no code signs anyone in", async () => {
    const s = service();
    const who = await signUp(s);
    for (const path of [
      "email-otp/send-verification-otp",
      "email-otp/check-verification-otp",
      "email-otp/verify-email",
      "email-otp/request-password-reset",
      "email-otp/reset-password",
      "sign-in/email-otp",
      "forget-password/email-otp",
    ]) {
      const res = await s.call(`/api/auth/${path}`, { email: who.email, type: "sign-in", otp: "000000", password: "NewPassword1!" });
      expect(res.status, path).toBe(404);
    }
    expect(s.sent).toHaveLength(0);
  });

  it("say so when the service has no email", async () => {
    const s = service(env as Env);
    const who = await signUp(s);
    for (const res of [await s.call("/v1/me/email/code", {}, who.headers), await s.call("/v1/password/code", { email: who.email })]) {
      expect([res.status, await errorOf(res)]).toEqual([503, "email_unavailable"]);
    }
  });

  it("refuse a page of another site", async () => {
    const s = service();
    const res = await s.call("/v1/password/code", { email: "a@example.com" }, { Origin: "https://evil.example" });
    expect([res.status, await errorOf(res)]).toEqual([403, "invalid_origin"]);
  });

  it("keep no old code", async () => {
    const s = service();
    const who = await signUp(s);
    await s.call("/v1/password/code", { email: who.email });
    const left = () => env.DB.prepare(`SELECT COUNT(*) AS n FROM password_requests WHERE user_id = (SELECT id FROM user WHERE email = ?)`)
      .bind(who.email).first("n");
    await dropOldCodes(env.DB);
    expect(await left()).toBe(1);
    await dropOldCodes(env.DB, Date.now() + 11 * 60 * 1000);
    expect(await left()).toBe(0);
  });

  it("keep no sign-in that ran out, and no old count", async () => {
    const s = service();
    const who = await signUp(s);
    const count = (sql: string, ...values: unknown[]) => env.DB.prepare(sql).bind(...values).first<number>("n");
    const sessions = () => count(`SELECT COUNT(*) AS n FROM session WHERE userId = (SELECT id FROM user WHERE email = ?)`, who.email);
    const counts = () => count(`SELECT COUNT(*) AS n FROM pairing_attempts WHERE bucket = 'old-test'`);
    await env.DB.prepare(`INSERT INTO pairing_attempts (bucket, window_start, count) VALUES ('old-test', ?, 1)`).bind(Date.now()).run();
    await dropOldCodes(env.DB);
    expect([await sessions(), await counts()]).toEqual([1, 1]);
    const ends = Date.parse((await env.DB.prepare(`SELECT expiresAt FROM session WHERE userId = (SELECT id FROM user WHERE email = ?)`)
      .bind(who.email).first<string>("expiresAt"))!);
    await dropOldCodes(env.DB, ends - 1000);
    expect([await sessions(), await counts()]).toEqual([1, 0]);
    await dropOldCodes(env.DB, ends + 1000);
    expect(await sessions()).toBe(0);
  });
});
