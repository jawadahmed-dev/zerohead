/**
 * Signing in with Google (PROTOCOL.md §16). An app opens the browser here, Google asks the person,
 * and the browser goes back to the app with a code. The code is worth nothing without a secret that
 * the app kept, so whoever sees the address gets nothing. Better Auth talks to Google; its own
 * routes for it are only in the instances made here, never public.
 *
 * Every way back leads to the same device (a port of its own, or its app). A sign-in finished in
 * someone else's browser therefore never brings that person's account to the one who sent a link.
 */
import { createAuth, type AuthInstance } from "../auth.js";
import { networkOf, rememberNetwork } from "./attempts.js";
import { base64UrlEncode, constantTimeEqual, generateRandomToken, sha256, sha256Hex, utf8Encode } from "../crypto/encoding.js";
import type { Env } from "../env.js";
import { getIssuer, googleClient } from "../env.js";
import { ConnectError } from "../errors.js";

export const START_PATH = "/sign-in/google";
export const CALLBACK_PATH = "/api/auth/callback/google";
/** The address the Android app has verified as its own. */
export const ANDROID_PATH = "/app/signed-in";
/** Only ever in the sign-in's own record: where Better Auth is told to go. Nothing is served there. */
const DONE_PATH = "/sign-in/google/done";

const CODE_TTL_MS = 2 * 60 * 1000;
const TOKEN = /^[A-Za-z0-9_-]{43}$/;

type Where = { to: "desktop"; port: number } | { to: "android" } | { to: "iphone" } | { to: "device"; userCode: string };

export type Problem = "cancelled" | "not_linked" | "failed";

/** All that an app may say about a sign-in. Nothing else it sends comes back to us with Google's answer. */
const FLOW_FIELDS = ["to", "port", "challenge", "state", "user_code"];

/** Who asked for the sign-in, and where it goes back to. `null` for anything not understood. */
function readFlow(query: URLSearchParams): { where: Where; challenge: string; state: string } | null {
  const to = query.get("to");
  if (to === "device") {
    const userCode = query.get("user_code") ?? "";
    return /^[A-Za-z0-9-]{0,20}$/.test(userCode) ? { where: { to, userCode }, challenge: "", state: "" } : null;
  }
  const challenge = query.get("challenge") ?? "";
  const state = query.get("state") ?? "";
  if (!TOKEN.test(challenge) || !TOKEN.test(state)) return null;
  if (to === "android" || to === "iphone") return { where: { to }, challenge, state };
  const port = Number(query.get("port"));
  if (to !== "desktop" || !/^\d{4,5}$/.test(query.get("port") ?? "") || port < 1024 || port > 65535) return null;
  return { where: { to, port }, challenge, state };
}

function backTo(env: Env, where: Exclude<Where, { to: "device" }>, answer: Record<string, string>): string {
  const base = {
    desktop: () => `http://127.0.0.1:${(where as { port: number }).port}/signed-in`,
    android: () => `${getIssuer(env)}${ANDROID_PATH}`,
    iphone: () => "app.zerohead.mobile:/signed-in",
  }[where.to]();
  return `${base}?${new URLSearchParams(answer)}`;
}

/** A redirect that nothing keeps, with the cookies given. */
function redirect(location: string, cookies: string[] = []): Response {
  const headers = new Headers({ Location: location, "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" });
  for (const cookie of cookies) headers.append("Set-Cookie", cookie);
  return new Response(null, { status: 302, headers });
}

/** Sends the browser to Google. `null` when the address was not understood. */
export async function startGoogle(env: Env, query: URLSearchParams): Promise<Response | null> {
  if (!googleClient(env) || !readFlow(query)) return null;
  const issuer = getIssuer(env);
  // We don't know the account yet. Carry the reset sequence in Better Auth's
  // own stored callback URL, beside the fields we know and nothing else of the caller's.
  const saved = new URLSearchParams();
  for (const field of FLOW_FIELDS) {
    const value = query.get(field);
    if (value !== null) saved.set(field, value);
  }
  const clock = await env.DB.prepare(`SELECT n FROM reset_clock WHERE id = 1`).first<number>("n");
  if (clock === null) throw new Error("Missing reset clock");
  saved.set("reset_clock", String(clock));
  const done = `${issuer}${DONE_PATH}?${saved}`;
  const answer = await createAuth(env, { google: true }).handler(
    new Request(`${issuer}/api/auth/sign-in/social`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ provider: "google", callbackURL: done, errorCallbackURL: done }),
    }),
  );
  const { url } = (await answer.json().catch(() => ({}))) as { url?: string };
  if (!answer.ok || !url) throw new ConnectError(500, "internal_error", "Internal server error");
  return redirect(url, answer.headers.getSetCookie());
}

const isSession = (cookie: string) => /session_token|session_data|dont_remember/.test(cookie.split("=")[0]!);

/** An app gets its own session, while the device page keeps the browser session.
 * Neither may use a callback started before this account's latest reset. */
async function takeSession(env: Env, auth: AuthInstance, cookies: string[], clock: string | null, keep: boolean) {
  const cookie = cookies.map((one) => one.split(";")[0]).join("; ");
  const session = await auth.api.getSession({ headers: new Headers({ cookie }) });
  if (!session) return null;
  const allowed = clock && /^\d+$/.test(clock) ? await env.DB.prepare(`SELECT u.id, u.password_version AS version FROM user u
    JOIN session s ON s.userId = u.id WHERE u.id = ? AND s.id = ? AND u.last_reset <= ?`)
    .bind(session.user.id, session.session.id, Number(clock)).first<{ id: string; version: number }>() : null;
  if (!keep || !allowed) await (await auth.$context).internalAdapter.deleteSession(session.session.token);
  return allowed;
}

function problemOf(error: string): Problem {
  if (error === "access_denied") return "cancelled";
  return error === "account_not_linked" ? "not_linked" : "failed";
}

/** Google's answer. `null` when it belongs to no sign-in of this browser. */
export async function finishGoogle(env: Env, request: Request): Promise<Response | null> {
  if (!googleClient(env)) return null;
  const auth = createAuth(env, { google: true });
  const answer = await auth.handler(request);
  const location = answer.headers.get("location") ?? "";
  const cookies = answer.headers.getSetCookie();
  if (!location.startsWith(`${getIssuer(env)}${DONE_PATH}?`)) return null;
  const query = new URL(location).searchParams;
  const flow = readFlow(query);
  if (!flow) return null;
  const error = query.get("error");
  const { where } = flow;
  const issued = error ? null : await takeSession(env, auth, cookies, query.get("reset_clock"), where.to === "device");
  const kept = cookies.filter((cookie) => !isSession(cookie));
  if (where.to === "device") {
    // The page is the browser's own, so its session stays.
    const page = new URLSearchParams({ user_code: where.userCode, ...(issued ? {} : { problem: problemOf(error ?? "") }) });
    return redirect(`${getIssuer(env)}/device?${page}`, issued ? cookies : kept);
  }
  // A browser that was signed in here already stays as it was.
  if (!issued) {
    return redirect(backTo(env, where, { error: problemOf(error ?? ""), state: flow.state }), kept);
  }
  const code = generateRandomToken("", 32);
  const now = Date.now();
  await env.DB.prepare(
    `INSERT INTO verification (id, identifier, value, expiresAt, createdAt, updatedAt) SELECT ?, ?, ?, ?, ?, ?
     WHERE EXISTS (SELECT 1 FROM user WHERE id = ? AND password_version = ?)`,
  )
    .bind(
      crypto.randomUUID(),
      `app-sign-in:${await sha256Hex(code)}`,
      JSON.stringify({ userId: issued.id, version: issued.version, challenge: flow.challenge }),
      new Date(now + CODE_TTL_MS).toISOString(),
      new Date(now).toISOString(),
      new Date(now).toISOString(),
      issued.id, issued.version,
    )
    .run();
  return redirect(backTo(env, where, { code, state: flow.state }), kept);
}

/** The app's half: the code from the address and the secret it kept, for a session of its own. */
export async function exchangeCode(env: Env, code: unknown, verifier: unknown, now = Date.now(), network?: string) {
  const refused = () => new ConnectError(400, "invalid_code", "This sign-in is over. Start it again.");
  if (typeof code !== "string" || typeof verifier !== "string" || !TOKEN.test(code) || !TOKEN.test(verifier)) {
    throw refused();
  }
  // Used up by the first try, right or wrong.
  const row = await env.DB.prepare(`DELETE FROM verification WHERE identifier = ? RETURNING value, expiresAt`)
    .bind(`app-sign-in:${await sha256Hex(code)}`)
    .first<{ value: string; expiresAt: string }>();
  if (!row || Date.parse(row.expiresAt) <= now) throw refused();
  const { userId, challenge, version } = JSON.parse(row.value) as { userId: string; challenge: string; version: number };
  if (!Number.isSafeInteger(version) || !constantTimeEqual(utf8Encode(base64UrlEncode(await sha256(utf8Encode(verifier)))), utf8Encode(challenge))) throw refused();
  const { internalAdapter } = await createAuth(env, { googleExchange: { id: userId, version } }).$context;
  const user = await internalAdapter.findUserById(userId);
  const session = user && (await internalAdapter.createSession(userId).catch(() => null));
  if (!user || !session) throw refused();
  await rememberNetwork(env.DB, userId, await networkOf(env, network), now, version);
  return {
    token: session.token,
    user: { id: user.id, email: user.email, name: user.name, email_confirmed: user.emailVerified },
  };
}

/** What Android asks for before the app may open links of this address. */
export const ASSET_LINKS = [
  {
    relation: ["delegate_permission/common.handle_all_urls"],
    target: {
      namespace: "android_app",
      package_name: "app.zerohead.mobile",
      // The same certificate as in .github/workflows/release-android.yml.
      sha256_cert_fingerprints: [
        "FF:23:E3:62:0E:58:DE:3D:DA:98:11:E9:19:BD:30:B1:1C:9B:C8:D5:30:CC:B8:5E:F5:FE:2E:FD:BA:17:A4:8C",
      ],
    },
  },
];
