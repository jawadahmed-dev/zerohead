import { betterAuth } from "better-auth";
import { bearer, deviceAuthorization, emailOTP } from "better-auth/plugins";
import { hmacSha256Hex } from "./crypto/encoding.js";
import type { Env } from "./env.js";
import { getIssuer } from "./env.js";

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
function randomDigits(length: number): string {
  let code = "";
  while (code.length < length) {
    for (const byte of crypto.getRandomValues(new Uint8Array(length * 2))) {
      if (byte < 250 && code.length < length) code += byte % 10;
    }
  }
  return code;
}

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
}

export function createAuth(env: Env, hooks: AuthHooks = {}) {
  const baseURL = getIssuer(env);
  const { onCode } = hooks;
  const pollInterval = parseTimeString(env.DEVICE_AUTH_POLL_INTERVAL, "5s");

  return betterAuth({
    database: env.DB,
    secret: env.BETTER_AUTH_SECRET,
    baseURL,
    basePath: "/api/auth",
    emailAndPassword: {
      enabled: true,
      revokeSessionsOnPasswordReset: true,
    },
    // The routes in front of the codes have limits of their own.
    ...(onCode ? { rateLimit: { enabled: false } } : {}),
    disabledPaths: ["/token"],
    trustedOrigins: [baseURL],
    databaseHooks: {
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
