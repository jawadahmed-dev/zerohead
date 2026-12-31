import type { AppOptions } from "../app.js";
import { hmacSha256Hex } from "../crypto/encoding.js";
import { listComputers } from "../db/repository.js";
import { allowSend } from "../email/limits.js";
import { callResend, mailSettings, ok, type ResendFetch } from "../email/send.js";
import type { Env } from "../env.js";
import { fidOf, sendFcm } from "../push/fcm.js";
import type { PushFetch } from "../push/relay.js";
import { DAY } from "./access.js";

const messages = {
  added: "A device was added to your zerohead account.",
  recovered: "Your zerohead recovery code was used to add a trusted device.",
  restart: "Someone asked to start a new list of devices for your zerohead account.",
  delete: "Someone asked to delete your zerohead account.",
};

export type Notice = keyof typeof messages | "request" | "changed";

export async function emailNotice(env: Env, email: string, kind: keyof typeof messages, send: ResendFetch) {
  const settings = mailSettings(env);
  if (!settings) return;
  const who = await hmacSha256Hex(env.BETTER_AUTH_SECRET, `notice:${email.toLowerCase()}`);
  const allowance = await allowSend(env.DB, [[`account:notice:${kind}:${who}`, DAY, 6]], Date.now());
  if (!allowance.allowed) return;
  const subject = messages[kind];
  const delay = kind === "restart"
    ? " If the request is pending, you have seven days to cancel. Use a trusted device, or reset your password by email."
    : "";
  const status = await callResend(settings, send, "POST", "/emails", {
    from: settings.from, to: email, subject,
    text: `${subject}${delay}\n\nIf this was not you, open Account and devices in zerohead and check your devices.\n\nzerohead`,
  });
  if (!ok(status)) await allowance.giveBack();
}

async function phones(env: Env, user: string, request: boolean, send: PushFetch) {
  const rows = await env.DB.prepare(`SELECT p.device_id, p.endpoint FROM push_subscriptions p
    JOIN devices d ON d.id = p.device_id WHERE d.user_id = ? AND p.endpoint LIKE 'fcm:%'
    AND d.key_id IS NOT NULL AND d.credential_hash IS NOT NULL AND (? = 0 OR d.may_approve = 1)`)
    .bind(user, Number(request)).all<{ device_id: string; endpoint: string }>();
  await Promise.allSettled(rows.results.map(async row => {
    const fid = fidOf(row.endpoint);
    if (!fid) return;
    const result = await sendFcm(env, { fid, account: true, ttl: 600, urgency: request ? "high" : "low", replaces: false }, send);
    if (result.gone) await env.DB.prepare(`DELETE FROM push_subscriptions WHERE device_id = ? AND endpoint = ?`)
      .bind(row.device_id, row.endpoint).run();
  }));
}

/** Notices are hints. Failure of a phone, relay or mail provider cannot undo a committed entry. */
export async function notify(env: Env, user: string, kind: Notice, options: AppOptions = {}) {
  const jobs: Promise<unknown>[] = [phones(env, user, kind === "request", options.pushFetch ?? fetch)];
  jobs.push(listComputers(env.DB, user).then(computers => Promise.allSettled(computers.map(c =>
    env.COMPUTER_RELAY.getByName(c.id).accountChanged()))));
  if (kind !== "changed" && kind !== "request") {
    jobs.push(env.DB.prepare(`SELECT email FROM user WHERE id = ? AND emailVerified = 1`).bind(user)
      .first<string>("email").then(email => email ? emailNotice(env, email, kind, options.resendFetch ?? fetch) : undefined));
  }
  await Promise.allSettled(jobs);
}

/** Disconnect now; cron retries a failed RPC. Only idempotent operations go in this queue. */
export async function disconnect(env: Env, mutation?: string) {
  const rows = await env.DB.prepare(`SELECT id, computer_id, device_id, kind FROM trust_disconnects
    WHERE (?1 IS NULL OR mutation = ?1) ORDER BY id LIMIT 100`).bind(mutation ?? null)
    .all<{ id: number; computer_id: string; device_id: string | null; kind: string }>();
  const done: D1PreparedStatement[] = [];
  await Promise.allSettled(rows.results.map(async row => {
    const relay = env.COMPUTER_RELAY.getByName(row.computer_id);
    if (row.device_id) await relay.disconnectDevice(row.device_id);
    else if (row.kind !== "rejoin" || await env.DB.prepare(`SELECT 1 FROM computers WHERE id = ? AND state = 'rejoin'`)
      .bind(row.computer_id).first()) {
      await relay.accountChanged().catch(() => undefined);
      await relay.unlink();
    }
    done.push(env.DB.prepare(`DELETE FROM trust_disconnects WHERE id = ?`).bind(row.id));
  }));
  if (done.length) await env.DB.batch(done);
}
