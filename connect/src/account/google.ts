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
import { base64UrlEncode, generateRandomToken, sha256, sha256Hex, utf8Encode } from "../crypto/encoding.js";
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
  const done = `${issuer}${DONE_PATH}?${query}`;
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

/** The session the callback just made: who it is for. It is ended, because an app gets its own. */
async function takeSession(auth: AuthInstance, cookies: string[]): Promise<string | null> {
  const cookie = cookies.map((one) => one.split(";")[0]).join("; ");
  const session = await auth.api.getSession({ headers: new Headers({ cookie }) });
  if (!session) return null;
  await (await auth.$context).internalAdapter.deleteSession(session.session.token);
  return session.user.id;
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
  if (where.to === "device") {
    // The page is the browser's own, so its session stays.
    const page = new URLSearchParams({ user_code: where.userCode, ...(error ? { problem: problemOf(error) } : {}) });
    return redirect(`${getIssuer(env)}/device?${page}`, cookies);
  }
  // A browser that was signed in here already stays as it was.
  const kept = cookies.filter((cookie) => !isSession(cookie));
  const userId = error ? null : await takeSession(auth, cookies);
  if (!userId) {
    return redirect(backTo(env, where, { error: problemOf(error ?? ""), state: flow.state }), kept);
  }
  const code = generateRandomToken("", 32);
  const now = Date.now();
  await env.DB.prepare(
    `INSERT INTO verification (id, identifier, value, expiresAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?)`,
  )
    .bind(
      crypto.randomUUID(),
      `app-sign-in:${await sha256Hex(code)}`,
      JSON.stringify({ userId, challenge: flow.challenge }),
      new Date(now + CODE_TTL_MS).toISOString(),
      new Date(now).toISOString(),
      new Date(now).toISOString(),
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
  const { userId, challenge } = JSON.parse(row.value) as { userId: string; challenge: string };
  if (base64UrlEncode(await sha256(utf8Encode(verifier))) !== challenge) throw refused();
  const { internalAdapter } = await createAuth(env, { googleExchange: true }).$context;
  const user = await internalAdapter.findUserById(userId);
  const session = user && (await internalAdapter.createSession(userId));
  if (!user || !session) throw refused();
  await rememberNetwork(env.DB, userId, await networkOf(env, network));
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
