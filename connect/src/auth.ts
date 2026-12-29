import { betterAuth } from "better-auth";
import { APIError, createAuthMiddleware, isAPIError } from "better-auth/api";
import { bearer, deviceAuthorization, emailOTP } from "better-auth/plugins";
import { hmacSha256Hex } from "./crypto/encoding.js";
import type { Env } from "./env.js";
import { getIssuer, googleClient } from "./env.js";
import { finishLogin, networkOf, rememberNetwork, reserveChange, reserveLogin, settleAttempt } from "./account/attempts.js";

export const ALLOWED_DEVICE_CLIENT_IDS = new Set([
  "zerohead-cli",
  "zerohead-server",
]);

/**
 * Creates a per-request Better Auth instance bound to Cloudflare D1.
 *
 * Security notes:
 * - Session JWT issuance paths (`/token`) are explicitly disabled and the
 *   Better Auth JWT plugin is NOT mounted, so a browser session token can
 *   never be minted as or confused with a zerohead Connect access pass.
 * - `bearer()` enables `Authorization: Bearer <session_token>` for headless
 *   clients (computers after the RFC 8628 device-code flow and native clients).
 */
type TimeString = `${number}${"s" | "m" | "h" | "d"}`;

function parseTimeString(raw: string | undefined, fallback: TimeString): TimeString {
  if (raw && /^\d+(s|m|h|d)$/.test(raw)) {
    return raw as TimeString;
  }
  return fallback;
}

/** A code for an account, on its way to the email address (PROTOCOL.md §15). */
export interface AccountCode {
  type: "email-verification" | "forget-password";
  email: string;
  code: string;
}

/**
 * Confirming needs a session as well, so six digits do. A reset needs nothing else, so its code is
 * longer: guessing at one account for years has no chance worth the name.
 */
export const CODE_DIGITS: Record<AccountCode["type"], number> = { "email-verification": 6, "forget-password": 8 };
export const CODE_TRIES = 5;

/** `length` random digits. Bytes from 250 on are skipped, so every digit is equally likely. */
export function randomDigits(length: number): string {
  let code = "";
  while (code.length < length) {
    for (const byte of crypto.getRandomValues(new Uint8Array(length * 2))) {
      if (byte < 250 && code.length < length) code += byte % 10;
    }
  }
  return code;
}

/** Google's tokens are of no use after the sign-in, so none is ever stored. */
const NO_TOKENS = {
  accessToken: null,
  refreshToken: null,
  idToken: null,
  accessTokenExpiresAt: null,
  refreshTokenExpiresAt: null,
};

/** What a request may ask of the instance it makes. */
export interface AuthHooks {
  /**
   * Called once Better Auth has made a user, inside the request that made it. A failure here is
   * logged and does not fail the sign-up: the account then has no choice stored, which is "off".
   */
  onUserCreated?: (user: { id: string; email: string; name: string }) => Promise<void>;
  /**
   * Turns on the routes that make and check codes, and gets each code to send. Only for an
   * instance that is called from inside: those routes know no limits, and one of them signs in.
   */
  onCode?: (code: AccountCode) => void;
  /** Turns on Better Auth's routes for Google. Also only for instances called from inside. */
  google?: boolean;
  /** Only the one-time Google exchange, which creates a session without an HTTP endpoint. */
  googleExchange?: boolean;
}

export function createAuth(env: Env, hooks: AuthHooks = {}) {
  const baseURL = getIssuer(env);
  const { onCode } = hooks;
  const google = hooks.google ? googleClient(env) : null;
  const pollInterval = parseTimeString(env.DEVICE_AUTH_POLL_INTERVAL, "5s");
  // This instance is scoped to one request. The sign-in reads the version before
  // Better Auth checks the password, then compares it after storing the session.
  let login: Awaited<ReturnType<typeof reserveLogin>> | undefined;
  let changing: string | undefined;
  let deviceGrant: { id: string; version: number } | null = null;
  let wrong = false;

  const auth = betterAuth({
    database: env.DB,
    secret: env.BETTER_AUTH_SECRET,
    baseURL,
    basePath: "/api/auth",
    emailAndPassword: {
      enabled: true,
      revokeSessionsOnPasswordReset: true,
    },
    hooks: {
      before: createAuthMiddleware(async ctx => {
        if (ctx.path === "/device/token") {
          deviceGrant = await env.DB.prepare(`SELECT u.id, u.password_version AS version FROM deviceCode d
            JOIN user u ON u.id = d.userId WHERE d.deviceCode = ?`)
            .bind(typeof ctx.body?.device_code === "string" ? ctx.body.device_code : "").first<{ id: string; version: number }>();
        }
        if (ctx.path !== "/sign-in/email" && ctx.path !== "/change-password") return;
        const origin = ctx.headers?.get("origin");
        if ((origin != null && origin !== new URL(baseURL).origin) || ctx.headers?.get("sec-fetch-site") === "cross-site") {
          const navigation = ctx.headers?.get("sec-fetch-site") === "cross-site" && ctx.headers.get("sec-fetch-mode") === "navigate";
          throw new APIError("FORBIDDEN", { code: navigation ? "CROSS_SITE_NAVIGATION_LOGIN_BLOCKED" : "INVALID_ORIGIN",
            message: "Invalid origin" });
        }
        if (ctx.path === "/sign-in/email") {
          login = await reserveLogin(env, ctx.headers?.get("cf-connecting-ip") ?? undefined, ctx.body?.email);
        } else if (ctx.path === "/change-password" && ctx.headers) {
          const active = await createAuth(env).api.getSession({ headers: ctx.headers });
          if (active) changing = await reserveChange(env, active.user.id);
        }
      }),
      after: createAuthMiddleware(async ctx => {
        const result = ctx.context.returned;
        if (isAPIError(result)) wrong = result.body?.code === (changing ? "INVALID_PASSWORD" : "INVALID_EMAIL_OR_PASSWORD");
      }),
    },
    // Password attempts have their own persistent, failure-only limits. Don't also
    // charge successful requests to Better Auth's per-isolate production limiter.
    rateLimit: onCode || google ? { enabled: false } : {
      customRules: { "/sign-in/email": false, "/change-password": false },
    },
    ...(google
      ? {
          socialProviders: {
            google: {
              ...google,
              prompt: "select_account" as const,
              includeGrantedScopes: false,
              // The picture is not needed, so it is not kept.
              mapProfileToUser: () => ({ image: undefined }),
            },
          },
        }
      : {}),
    // Google opens an existing account only when that account's own address was confirmed.
    // Otherwise someone could make an account with your address first and wait for you.
    account: { accountLinking: { enabled: true, requireLocalEmailVerified: true } },
    disabledPaths: ["/token", "/list-sessions"],
    trustedOrigins: [baseURL],
    databaseHooks: {
      session: {
        create: {
          before: async session => ({ data: { ...session, ipAddress: null } }),
          after: async (session, ctx) => {
            if (ctx?.path === "/device/token") {
              const stale = await env.DB.prepare(`DELETE FROM session WHERE id = ? AND NOT EXISTS (
                SELECT 1 FROM user WHERE id = session.userId AND id = ? AND password_version = ?)`)
                .bind(session.id, deviceGrant?.id ?? null, deviceGrant?.version ?? -1).run();
              if (stale.meta.changes) {
                const failure = { error: "invalid_grant", error_description: "Sign in again", message: "Sign in again" };
                throw new APIError("BAD_REQUEST", failure);
              }
            } else if (ctx?.path === "/sign-in/email" && login) {
              await finishLogin(env.DB, login, session);
            } else if (hooks.googleExchange || ctx?.path === "/sign-up/email") {
              await env.DB.prepare(`UPDATE session SET direct_sign_in = 1 WHERE id = ?`).bind(session.id).run();
              if (!hooks.googleExchange) await rememberNetwork(env.DB, session.userId,
                await networkOf(env, ctx?.headers?.get("cf-connecting-ip") ?? undefined));
            }
          },
        },
      },
      account: {
        create: { before: async (account) => ({ data: { ...account, ...NO_TOKENS } }) },
        update: { before: async (account) => ({ data: { ...account, ...NO_TOKENS } }) },
      },
      user: {
        create: {
          after: async (user) => {
            try {
              await hooks.onUserCreated?.({ id: user.id, email: user.email, name: user.name });
            } catch {
              console.error(JSON.stringify({ event: "auth.user_created_hook_failed" }));
            }
          },
        },
      },
    },
    plugins: [
      bearer(),
      deviceAuthorization({
        verificationUri: `${baseURL}/device`,
        expiresIn: "15m",
        interval: pollInterval,
        validateClient: (clientId: string) => ALLOWED_DEVICE_CLIENT_IDS.has(clientId),
      }),
      ...(onCode
        ? [
            emailOTP({
              expiresIn: 10 * 60,
              allowedAttempts: CODE_TRIES,
              disableSignUp: true,
              // Only a keyed hash is kept: a copy of the database could try every code otherwise.
              storeOTP: { hash: (code) => hmacSha256Hex(env.BETTER_AUTH_SECRET, `account-code:${code}`) },
              generateOTP: ({ type }) => randomDigits(CODE_DIGITS[type as AccountCode["type"]] ?? 8),
              sendVerificationOTP: async ({ email, otp, type }) => {
                if (type === "email-verification" || type === "forget-password") onCode({ type, email, code: otp });
              },
            }),
          ]
        : []),
    ],
  });
  const handle = auth.handler;
  auth.handler = async request => {
    try {
      return await handle(request);
    } finally {
      const id = changing ?? login?.id;
      if (id) await settleAttempt(env.DB, id, wrong);
    }
  };
  return auth;
}

export type AuthInstance = ReturnType<typeof createAuth>;
