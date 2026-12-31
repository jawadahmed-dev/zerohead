/**
 * Notifications for the Android app, through Firebase Cloud Messaging (PROTOCOL.md §8.3).
 *
 * The app has no Web Push address. It gives the service its Firebase installation ID, and the
 * service hands Google the same ciphertext a browser would get, as data that only the app opens.
 */
import { base64UrlEncode, toArrayBuffer, utf8Encode } from "../crypto/encoding.js";
import type { Env } from "../env.js";
import { ConnectError } from "../errors.js";
import type { PushFetch, PushUrgency } from "./relay.js";

/** How a phone's address is kept beside the browsers' URLs. A browser's always starts with https. */
const PREFIX = "fcm:";
const FID = /^[A-Za-z0-9_-]{16,64}$/;

const TOKEN_URL = "https://oauth2.googleapis.com/token";
const SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

/** Google takes 4096 bytes of data. More than this many characters goes without its words. */
const MAX_DATA_CHARS = 3_900;

interface ServiceAccount {
  projectId: string;
  email: string;
  privateKey: string;
}

/** The Google service account, or null when this service has none and so cannot reach the app. */
export function fcmAccount(env: Env): ServiceAccount | null {
  if (!env.FCM_SERVICE_ACCOUNT) return null;
  try {
    const raw = JSON.parse(env.FCM_SERVICE_ACCOUNT) as Record<string, unknown>;
    const { project_id: projectId, client_email: email, private_key: privateKey } = raw;
    if (typeof projectId !== "string" || !/^[a-z0-9-]{4,40}$/.test(projectId)) return null;
    if (typeof email !== "string" || typeof privateKey !== "string") return null;
    return { projectId, email, privateKey };
  } catch {
    return null;
  }
}

/** What is kept for a phone that sent `fid`. */
export function fcmAddress(env: Env, fid: unknown): string {
  if (typeof fid !== "string" || !FID.test(fid)) {
    throw new ConnectError(400, "invalid_push_endpoint", "fid must be a Firebase installation ID");
  }
  if (!fcmAccount(env)) {
    throw new ConnectError(503, "app_push_unavailable", "This service cannot send notifications to the app");
  }
  return `${PREFIX}${fid}`;
}

/** The installation ID of a kept address, or null for a browser's. */
export function fidOf(address: string): string | null {
  if (!address.startsWith(PREFIX)) return null;
  const fid = address.slice(PREFIX.length);
  return FID.test(fid) ? fid : null;
}

/** Google's token is good for an hour and is used for every phone. Kept in memory only. */
let kept: { email: string; token: string; until: number } | null = null;

async function accessToken(account: ServiceAccount, send: PushFetch, fresh: boolean): Promise<string> {
  const now = Date.now();
  if (!fresh && kept && kept.email === account.email && kept.until > now) return kept.token;
  kept = null;

  const issued = Math.floor(now / 1000);
  const part = (value: unknown) => base64UrlEncode(utf8Encode(JSON.stringify(value)));
  const signed = `${part({ alg: "RS256", typ: "JWT" })}.${part({
    iss: account.email,
    scope: SCOPE,
    aud: TOKEN_URL,
    iat: issued,
    exp: issued + 3600,
  })}`;
  const pem = account.privateKey.replace(/-----[A-Z ]+-----/g, "").replace(/\s+/g, "");
  const key = await crypto.subtle.importKey(
    "pkcs8",
    toArrayBuffer(Uint8Array.from(atob(pem), (char) => char.charCodeAt(0))),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, toArrayBuffer(utf8Encode(signed)));

  const response = await send(TOKEN_URL, {
    method: "POST",
    redirect: "manual",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${signed}.${base64UrlEncode(new Uint8Array(signature))}`,
    }).toString(),
  });
  const answer = (await response.json().catch(() => null)) as { access_token?: unknown; expires_in?: unknown } | null;
  if (!response.ok || typeof answer?.access_token !== "string") {
    throw new ConnectError(502, "push_delivery_failed", "Google did not accept the service account", {
      upstream_status: response.status,
    });
  }
  const seconds = typeof answer.expires_in === "number" ? answer.expires_in : 3600;
  kept = { email: account.email, token: answer.access_token, until: now + (seconds - 300) * 1000 };
  return answer.access_token;
}

export interface FcmMessage {
  fid: string;
  /** base64url, as the computer sent it. */
  ciphertext: string;
  ttl: number;
  urgency: PushUrgency;
  /** Only the newest of these waits for a phone that is away. */
  replaces: boolean;
}

/** `gone`: Google knows no such app any more. */
export async function sendFcm(
  env: Env,
  message: FcmMessage | (Omit<FcmMessage, "ciphertext"> & { account: true }),
  send: PushFetch,
): Promise<{ status: number; gone: boolean }> {
  const account = fcmAccount(env);
  if (!account) {
    throw new ConnectError(503, "app_push_unavailable", "This service cannot send notifications to the app");
  }
  const body = JSON.stringify({
    message: {
      fid: message.fid,
      // Too long to carry: the app then says that something needs attention.
      data: "account" in message ? { account: "1" }
        : message.ciphertext.length <= MAX_DATA_CHARS ? { m: message.ciphertext } : { long: "1" },
      android: {
        // A sleeping phone gets a normal message only when it wakes, soon enough for a status.
        priority: message.replaces || message.urgency === "low" || message.urgency === "very-low" ? "NORMAL" : "HIGH",
        ttl: `${message.ttl}s`,
        ...(message.replaces ? { collapse_key: "live" } : {}),
      },
    },
  });
  for (const fresh of [false, true]) {
    const token = await accessToken(account, send, fresh);
    const response = await send(`https://fcm.googleapis.com/v1/projects/${account.projectId}/messages:send`, {
      method: "POST",
      redirect: "manual",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body,
    });
    if (response.ok) return { status: response.status, gone: false };
    if (response.status === 401 && !fresh) continue;
    const answer = (await response.json().catch(() => null)) as {
      error?: { details?: Array<{ errorCode?: unknown }> };
    } | null;
    const codes = (answer?.error?.details ?? []).map((detail) => detail.errorCode);
    // Only Google's own word for it: a wrong project also answers 404.
    return { status: response.status, gone: codes.includes("UNREGISTERED") || codes.includes("SENDER_ID_MISMATCH") };
  }
  throw new ConnectError(502, "push_delivery_failed", "Google did not accept the service account");
}
