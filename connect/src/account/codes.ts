/**
 * The codes an account gets by email: to confirm its address, and to set a new password
 * (PROTOCOL.md §15). Better Auth's `emailOTP` plugin makes and checks them. Its own routes are
 * never public: the plugin is only in the instance made here, which is called from inside.
 */
import { CODE_DIGITS, createAuth, type AccountCode } from "../auth.js";
import { hmacSha256Hex } from "../crypto/encoding.js";
import { addressKey, allowSend } from "../email/limits.js";
import { callResend, mailSettings, ok, type ResendFetch } from "../email/send.js";
import type { Env } from "../env.js";
import { getIssuer } from "../env.js";
import { ConnectError } from "../errors.js";

const FIVE_MINUTES_MS = 5 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;
/** For one email address: a second one if the first went astray, and a few in a day. */
const PER_EMAIL_5M = 2;
const PER_EMAIL_DAY = 6;
/** For one network address, whichever accounts it speaks for. */
const PER_NETWORK_DAY = 20;

type Purpose = AccountCode["type"];

type AccountAction = "restart" | "delete";
const WORDS: Record<Purpose | AccountAction, { subject: string; why: string }> = {
  restart: { subject: "is your code to start again", why: "Type this code in zerohead to start a new list of devices. If a device on your list was seen in the last 30 days, the change takes seven days. To cancel a pending request, use a trusted device or reset your password by email." },
  delete: { subject: "is your code to delete your zerohead account", why: "Type this code in zerohead to ask to delete your account." },
  "email-verification": {
    subject: "is your zerohead code",
    why: "Type this code in zerohead to confirm that this email address is yours.",
  },
  "forget-password": {
    subject: "is your code for a new zerohead password",
    why: "Type this code in zerohead to set a new password.",
  },
};

/** Nothing a person typed goes into the email, so it can carry no one else's words. */
export function letter({ type, code }: { type: Purpose | AccountAction; code: string }) {
  const { subject, why } = WORDS[type];
  const shown = code.length === 8 ? `${code.slice(0, 4)} ${code.slice(4)}` : code;
  const care =
    "It works for 10 minutes. Never tell it to anyone, and we will never ask for it. If this was not you, do nothing.";
  return {
    subject: `${shown} ${subject}`,
    text: [why, "", shown, "", care, "", "zerohead"].join("\n"),
    html: [
      `<p>${why}</p>`,
      `<p style="font-size:28px;font-weight:bold;letter-spacing:4px">${shown}</p>`,
      `<p>${care}</p>`,
      "<p>zerohead</p>",
    ].join("\n"),
  };
}

/** Calls one of the plugin's routes from inside. A code it made comes back, not sent yet. */
async function ask(
  env: Env,
  path: string,
  body: Record<string, string>,
): Promise<{ answer: Response; made: AccountCode | null }> {
  let made: AccountCode | null = null;
  const auth = createAuth(env, { onCode: (code) => void (made = code) });
  const answer = await auth.handler(
    new Request(`${getIssuer(env)}/api/auth/email-otp/${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    }),
  );
  return { answer, made };
}

/** What the plugin refused, as this service's own error. A wrong and a missing code are one answer. */
async function refused(answer: Response): Promise<ConnectError> {
  const { code } = (await answer.json().catch(() => ({}))) as { code?: string };
  switch (code) {
    case "INVALID_EMAIL":
      return new ConnectError(400, "invalid_email", "That is not an email address");
    case "PASSWORD_TOO_SHORT":
      return new ConnectError(400, "password_too_short", "The password is too short");
    case "PASSWORD_TOO_LONG":
      return new ConnectError(400, "password_too_long", "The password is too long");
    case "INVALID_OTP":
    case "OTP_EXPIRED":
    case "TOO_MANY_ATTEMPTS":
    case "USER_NOT_FOUND":
      return new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
    default:
      return new ConnectError(500, "internal_error", "Internal server error");
  }
}

/**
 * Makes a code for `email` and says how to send it. The caller decides whether to wait for that:
 * a page that waited would show, by how long it took, whether an account has that address.
 * `send` answers `true` when the email service took it, or when there was nobody to write to.
 */
async function prepare(
  env: Env,
  fetcher: ResendFetch,
  type: Purpose,
  rawEmail: string,
  network: string,
  now: number,
): Promise<{ send: () => Promise<boolean> }> {
  const settings = mailSettings(env);
  if (!settings) throw new ConnectError(503, "email_unavailable", "This service cannot send email");
  const email = rawEmail.trim().toLowerCase();
  if (!email || email.length > 254) throw new ConnectError(400, "invalid_email", "That is not an email address");
  const allowance = await codeAllowance(env, type, email, network, now);
  const { answer, made } =
    type === "forget-password"
      ? await ask(env, "request-password-reset", { email })
      : await ask(env, "send-verification-otp", { email, type });
  if (!answer.ok) {
    await allowance.giveBack();
    throw await refused(answer);
  }
  return {
    send: async () => {
      if (!made) return true;
      const status = await callResend(settings, fetcher, "POST", "/emails", {
        from: settings.from,
        to: made.email,
        ...letter(made),
      });
      if (ok(status)) return true;
      await allowance.giveBack();
      console.log(JSON.stringify({ event: "account.code_not_sent", type, status }));
      return false;
    },
  };
}

export async function codeAllowance(env: Env, type: Purpose | AccountAction, email: string, network: string, now: number) {
  const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `account-email:${email.toLowerCase()}`);
  const allowance = await allowSend(env.DB, [
    [`account:${type}:5m:${who}`, FIVE_MINUTES_MS, PER_EMAIL_5M],
    [`account:${type}:1d:${who}`, DAY_MS, PER_EMAIL_DAY],
    [`account:network:1d:${await addressKey(env, "account-network", network)}`, DAY_MS, PER_NETWORK_DAY],
  ], now);
  if (!allowance.allowed) throw new ConnectError(429, "rate_limited", "Too many codes were sent. Try again later.", {
    retry_after_s: Math.ceil(allowance.retryAfterMs / 1000),
  });
  return allowance;
}

/** Sends the code that confirms the address of the account that is signed in. */
export async function sendConfirmCode(
  env: Env,
  fetcher: ResendFetch,
  email: string,
  network: string,
  now = Date.now(),
): Promise<void> {
  const { send } = await prepare(env, fetcher, "email-verification", email, network, now);
  if (!(await send())) {
    throw new ConnectError(502, "email_failed", "The email could not be sent. Try again.");
  }
}

/** A code for a new password. The answer is the same whether an account has the address or not. */
export function prepareResetCode(
  env: Env,
  fetcher: ResendFetch,
  email: string,
  network: string,
  now = Date.now(),
): Promise<{ send: () => Promise<boolean> }> {
  return prepare(env, fetcher, "forget-password", email, network, now);
}

/** What a person typed, as the code: digits only. */
export function digits(raw: unknown, length: number): string {
  const code = typeof raw === "string" && raw.length <= 32 ? raw.replace(/[\s-]/g, "") : "";
  if (code.length !== length || !/^\d+$/.test(code)) {
    throw new ConnectError(400, "invalid_code", "That code is not valid. Check it, or ask for a new one.");
  }
  return code;
}

export async function confirmEmail(env: Env, email: string, code: unknown): Promise<void> {
  const { answer } = await ask(env, "verify-email", { email, otp: digits(code, CODE_DIGITS["email-verification"]) });
  if (!answer.ok) throw await refused(answer);
}

/** Sets a new password. It ends every session of the account and confirms the address. */
export async function resetPassword(env: Env, email: unknown, code: unknown, password: unknown): Promise<void> {
  if (typeof email !== "string" || typeof password !== "string") {
    throw new ConnectError(400, "invalid_request", "email, code and password are required");
  }
  const { answer } = await ask(env, "reset-password", {
    email: email.trim(),
    otp: digits(code, CODE_DIGITS["forget-password"]),
    password,
  });
  if (!answer.ok) throw await refused(answer);
}

/** Codes nobody used, and the day's counts, go. Both hold an email address or a hash of one. */
export async function dropOldCodes(db: D1Database, now = Date.now()): Promise<void> {
  await db.batch([
    db.prepare(`DELETE FROM verification WHERE expiresAt < ?`).bind(new Date(now).toISOString()),
    db.prepare(`DELETE FROM pairing_attempts WHERE bucket LIKE 'account:%' AND window_start < ?`).bind(now - DAY_MS),
  ]);
}
