/**
 * Resend, the service that sends every email of zerohead: the ones an account needs
 * (PROTOCOL.md §15) and the news someone asked for (§13). Its API as read on 2026-12-08 is in
 * plan/18 §2.
 */
import type { Env } from "../env.js";

export interface MailSettings {
  apiKey: string;
  from: string;
  /** `https://api.resend.com`, or a loopback stand-in for a local run. */
  baseUrl: string;
}

const RESEND_API = "https://api.resend.com";
const LOOPBACK = /^http:\/\/(127\.0\.0\.1|localhost|\[::1\]):\d{1,5}$/;

/** What sending needs, or `null`: this service sends no email. */
export function mailSettings(env: Env): MailSettings | null {
  const apiKey = env.RESEND_API_KEY?.trim();
  const from = env.RESEND_FROM?.trim();
  if (!apiKey || !from) return null;
  const local = env.RESEND_API_URL?.trim().replace(/\/+$/, "");
  return { apiKey, from, baseUrl: local && LOOPBACK.test(local) ? local : RESEND_API };
}

/** `fetch`, as far as Resend is called with it. Tests give a stand-in. */
export type ResendFetch = (url: string, init: RequestInit) => Promise<Response>;

const CALL_TIMEOUT_MS = 10_000;

/** One call. Resend refuses a request with no `User-Agent`. A call that does not get through is a 599. */
export async function callResend(
  settings: MailSettings,
  fetcher: ResendFetch,
  method: string,
  path: string,
  body?: unknown,
  headers: Record<string, string> = {},
): Promise<number> {
  try {
    const response = await fetcher(`${settings.baseUrl}${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${settings.apiKey}`,
        "User-Agent": "zerohead-connect/1",
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
        ...headers,
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      // Never followed: a redirect answer is a failed call (the status is not 2xx).
      redirect: "manual",
      signal: AbortSignal.timeout(CALL_TIMEOUT_MS),
    });
    await response.body?.cancel();
    return response.status;
  } catch {
    return 599;
  }
}

export const ok = (status: number) => status >= 200 && status < 300;
