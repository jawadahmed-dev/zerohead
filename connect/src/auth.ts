import { betterAuth } from "better-auth";
import { APIError, createAuthMiddleware } from "better-auth/api";
import { bearer, deviceAuthorization, emailOTP } from "better-auth/plugins";
import { hmacSha256Hex } from "./crypto/encoding.js";
import type { Env } from "./env.js";
import { getIssuer, googleClient } from "./env.js";
import { addressKey } from "./email/limits.js";
import { bump } from "./db/pairing.js";
import { disconnect } from "./trust/notify.js";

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

/** Enforce both windows in D1, regardless of Better Auth's environment-dependent local limiter.
 * Check the network first so requests already blocked there do not spend an address's quota. */
async function signInLimit(env: Env, ip: string, email: unknown) {
  const network = await addressKey(env, "password-sign-in", ip);
  const address = typeof email === "string" ? email.trim().toLowerCase() : "";
  const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `password-sign-in:${address}`);
  for (const [key, max] of [[`network:${network}`, 30], [`address:${who}`, 8]] as const) {
    const result = await bump(env.DB, `account:login:${key}`, Date.now(), 60_000);
    if (result.count > max) throw new APIError("TOO_MANY_REQUESTS", { message: "Try signing in again in a minute." },
      { "Retry-After": String(Math.max(1, Math.ceil(result.retryAfterMs / 1000))) });
  }
}

/** The OTP plugin calls this after writing the new password and before confirming the email.
 * This final sweep also catches sign-ins between the library's session purge and password write. */
async function passwordReset(env: Env, user: { id: string; emailVerified: boolean }) {
  const db = env.DB, id = user.id, mutation = crypto.randomUUID();
  const jobs = [
    db.prepare(`DELETE FROM session WHERE userId = ?`).bind(id),
    db.prepare(`DELETE FROM deviceCode WHERE userId = ?`).bind(id),
    db.prepare(`DELETE FROM trust_waits WHERE user_id = ? AND kind = 'restart'`).bind(id),
    db.prepare(`DELETE FROM trust_codes WHERE user_id = ?`).bind(id),
    db.prepare(`UPDATE trust_approvals SET active = 0, state = 'cancelled', credential_hash = NULL
      WHERE user_id = ? AND active = 1`).bind(id),
  ];
  if (!user.emailVerified) {
    // A self-hosted service may already have accepted a signed list without email.
    // A reset must never remove a signed device or a computer named in a list.
    const provisional = `NOT EXISTS (SELECT 1 FROM trust_before WHERE user_id = ?1)
      AND NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ?1)
      AND EXISTS (SELECT 1 FROM user WHERE id = ?1 AND emailVerified = 0)`;
    jobs.push(db.prepare(`INSERT INTO trust_disconnects (mutation, computer_id, kind)
      SELECT ?2, id, 'unlink' FROM computers WHERE user_id = ?1 AND ${provisional}`).bind(id, mutation));
    for (const table of ["devices", "computers", "trust_legacy_accounts"]) {
      jobs.push(db.prepare(`DELETE FROM ${table} WHERE user_id = ?1 AND ${provisional}`).bind(id));
    }
  }
  await db.batch(jobs);
  if (!user.emailVerified) await disconnect(env, mutation);
}

export function createAuth(env: Env, hooks: AuthHooks = {}) {
  const baseURL = getIssuer(env);
  const { onCode } = hooks;
  const google = hooks.google ? googleClient(env) : null;
  const pollInterval = parseTimeString(env.DEVICE_AUTH_POLL_INTERVAL, "5s");

  return betterAuth({
    database: env.DB,
    secret: env.BETTER_AUTH_SECRET,
    baseURL,
    basePath: "/api/auth",
    emailAndPassword: {
      enabled: true,
      revokeSessionsOnPasswordReset: true,
      onPasswordReset: ({ user }) => passwordReset(env, user),
    },
    hooks: {
      before: createAuthMiddleware(async ctx => {
        if (ctx.path === "/sign-in/email") {
          await signInLimit(env, ctx.headers?.get("cf-connecting-ip") ?? "unknown", ctx.body?.email);
        }
      }),
    },
    // What calls these from inside has limits of its own, or needs none.
    ...(onCode || google ? { rateLimit: { enabled: false } } : {}),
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
          after: async (session, ctx) => {
            if (hooks.googleExchange || ctx?.path === "/sign-in/email" || ctx?.path === "/sign-up/email") {
              await env.DB.prepare(`UPDATE session SET direct_sign_in = 1 WHERE id = ?`).bind(session.id).run();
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
}

export type AuthInstance = ReturnType<typeof createAuth>;
