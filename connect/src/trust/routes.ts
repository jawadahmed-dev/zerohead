import { Hono } from "hono";
import { bodyLimit } from "hono/body-limit";
import type { AppOptions } from "../app.js";
import { authenticateComputer, getDeviceForUser, validateDisplayName } from "../db/repository.js";
import type { Env } from "../env.js";
import { ConnectError } from "../errors.js";
import { accountDevice, actor, bearer, bytes, digest, invalid, networkLimit, session, TEN_MINUTES, unauthenticated,
  type AccountDevice, type Ctx } from "./access.js";
import { readRevoked } from "./history.js";
import { append } from "./append.js";
import { byId, decide, mine, pending, requestApproval, ticketAction } from "./approvals.js";
import { TrustError } from "./entry.js";
import { askDeletion, askRestart, cancelWait, close, sendCode } from "./lifecycle.js";
import { disconnect, notify } from "./notify.js";
import { Change, changes, display, readList, start } from "./store.js";

async function body(c: Ctx): Promise<Record<string, unknown>> {
  const value: unknown = await c.req.json().catch(() => null);
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  return value as Record<string, unknown>;
}

export async function signOut(c: Ctx, options: AppOptions) {
  const device = await accountDevice(c);
  const change = new Change(c.env.DB, device.user_id);
  change.deviceCaller(device.id, true);
  change.require(`EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ? AND trusted = 1)`, device.user_id);
  change.removeDevice(device.key_id, true);
  if (!await change.commit()) throw new ConnectError(409, "entry_needed", "Remove this device with a signed entry");
  await disconnect(c.env, change.id);
  await notify(c.env, device.user_id, "changed", options);
  return c.json({ removed: true, device_id: device.id }, 200, { "Cache-Control": "no-store" });
}

export async function discardComputer(env: Env, device: AccountDevice, id: string) {
  const change = new Change(env.DB, device.user_id);
  change.deviceCaller(device.id, true);
  change.require(`EXISTS (SELECT 1 FROM computers WHERE id = ? AND user_id = ? AND state IN ('waiting', 'rejoin'))`, id, device.user_id);
  change.write(`INSERT INTO trust_disconnects (mutation, computer_id, kind) SELECT ?, id, 'unlink'
    FROM computers WHERE id = ? AND state = 'rejoin'`, change.id, id);
  change.write(`UPDATE trust_approvals SET active = 0, state = 'cancelled' WHERE requester = ? AND active = 1`, `computer:${id}`);
  // Both kinds of hook and pending app sign-ins cascade with the computer.
  change.write(`DELETE FROM computers WHERE id = ? AND user_id = ?`, id, device.user_id);
  if (!await change.commit()) throw new ConnectError(404, "computer_not_found", "Waiting computer not found");
  await disconnect(env, change.id);
}

export function trustRoutes(options: AppOptions) {
  const routes = new Hono<{ Bindings: Env }>({ strict: false });
  const send = options.resendFetch ?? fetch;
  const cap = bodyLimit({ maxSize: 96 * 1024, onError: () => { throw new ConnectError(413, "payload_too_large", "Request too large"); } });
  for (const path of ["/trust", "/trust/*", "/approvals", "/approvals/*", "/account/changes", "/me/code", "/me/deletion"]) {
    routes.use(path, async (c, next) => {
      c.header("Cache-Control", "no-store");
      await networkLimit(c);
      await next();
    }, cap);
  }
  routes.onError((err, c) => {
    if (err instanceof TrustError) return c.json({ error: { code: "entry_refused", message: "The entry was refused",
      details: { reason: err.refusal } } }, 400, { "Cache-Control": "no-store" });
    throw err;
  });
  routes.get("/trust", async c => {
    const n = c.req.query("after");
    if (n !== undefined && (!/^\d{1,10}$/.test(n) || Number(n) > 0xffffffff)) invalid();
    const { userId, requester, removed } = await actor(c, true);
    const after = n === undefined ? -1 : Number(n);
    return c.json(removed ? await readRevoked(c.env.DB, removed, after, "computer") : await readList(c.env.DB, userId, after, requester));
  });
  routes.get("/account/changes", async c => c.json(await changes(c.env.DB, (await accountDevice(c)).user_id)));
  routes.post("/computers/me/app", cap, async c => {
    await networkLimit(c);
    const computer = await authenticateComputer(c.env.DB, bearer(c.req.raw) ?? "");
    if (!computer) unauthenticated();
    const app = digest((await body(c)).app);
    const result = await c.env.DB.prepare(`UPDATE computers SET local_app = ?, local_app_until = ?
      WHERE id = ? AND state = 'active' AND server_id IS NOT NULL`)
      .bind(app, Date.now() + TEN_MINUTES, computer.id).run();
    if (!result.meta.changes) throw new ConnectError(403, "approval_needed", "Approve this computer first");
    c.header("Cache-Control", "no-store");
    return c.body(null, 204);
  });
  routes.patch("/devices/me", cap, async c => {
    const device = await accountDevice(c);
    const name = validateDisplayName((await body(c)).name);
    await c.env.DB.prepare(`UPDATE devices SET name = ?, updated_at = ? WHERE id = ? AND credential_hash IS NOT NULL`)
      .bind(name, Date.now(), device.id).run();
    const updated = await getDeviceForUser(c.env.DB, device.user_id, device.id);
    if (!updated) throw new ConnectError(401, "device_removed", "This device was removed");
    return c.json({ device: display(updated) }, 200, { "Cache-Control": "no-store" });
  });
  routes.post("/trust/start", async c => {
    const { user, sessionId } = await session(c, true, true);
    const input = await body(c);
    const { added, ...result } = await start(c.env, user.id, bytes(input.entry), digest(input.credential_hash), input.computer_credential, sessionId);
    if (added) await notify(c.env, user.id, "added", options);
    return c.json(result, 201);
  });
  routes.post("/trust/check", async c => {
    const input = await body(c);
    const { payloads } = input;
    if (!Array.isArray(payloads)) invalid();
    switch (input.for) {
      case "entries": {
        const device = await accountDevice(c);
        await append(c.env, device.user_id, payloads, { kind: "entries", device }, true);
        break;
      }
      case "approve": {
        const device = await accountDevice(c, true);
        if (typeof input.approval_id !== "string") invalid();
        const approval = await byId(c.env.DB, device, input.approval_id);
        await append(c.env, device.user_id, payloads, { kind: "approve", device, approval }, true);
        break;
      }
      case "recover": {
        const { user, requester, sessionId } = await session(c, true);
        const hash = input.credential_hash === undefined ? "" : digest(input.credential_hash);
        await append(c.env, user.id, payloads, { kind: "recover", requester, sessionId, hash }, true);
        break;
      }
      case "close":
        if (payloads.length !== 1) invalid();
        await close(c, { entry: payloads[0], session_token: input.session_token }, send, true);
        break;
      default: invalid();
    }
    return c.json({ ok: true });
  });
  routes.post("/trust/entries", async c => {
    const device = await accountDevice(c);
    const result = await append(c.env, device.user_id, (await body(c)).entries, { kind: "entries", device });
    await notify(c.env, device.user_id, "changed", options);
    return c.json(result);
  });
  routes.post("/approvals", async c => {
    const { userId, result } = await requestApproval(c, await body(c));
    await notify(c.env, userId, "request", options);
    return c.json(result, 201);
  });
  routes.get("/approvals/mine", async c => c.json({ approval: await mine(c) }));
  routes.post("/approvals/mine/reveal", async c => c.json({ approval: await ticketAction(c, "reveal", await body(c)) }));
  routes.post("/approvals/mine/confirm", async c => c.json({ approval: await ticketAction(c, "confirm") }));
  routes.delete("/approvals/mine", async c => c.json({ approval: await ticketAction(c, "cancel") }));
  routes.get("/approvals", async c => c.json({ approval: await pending(c.env.DB, (await accountDevice(c, true)).user_id) }));
  routes.post("/approvals/:id/open", async c => c.json({ approval: await decide(c, c.req.param("id"), await body(c)) }));
  routes.post("/approvals/:id/refuse", async c => c.json({ approval: await decide(c, c.req.param("id")) }));
  routes.post("/approvals/:id/approve", async c => {
    const device = await accountDevice(c, true);
    const approval = await byId(c.env.DB, device, c.req.param("id"));
    const result = await append(c.env, device.user_id, (await body(c)).entries, { kind: "approve", device, approval });
    await notify(c.env, device.user_id, approval.kind === "device" ? "added" : "changed", options);
    return c.json(result);
  });
  routes.post("/me/code", async c => {
    await sendCode(c, (await body(c)).purpose, send);
    return c.json({ sent: true });
  });
  routes.post("/trust/recover", async c => {
    const { user, requester, sessionId } = await session(c, true);
    const input = await body(c);
    const result = await append(c.env, user.id, input.entries, { kind: "recover", requester, sessionId, hash: digest(input.credential_hash) });
    await notify(c.env, user.id, "recovered", options);
    return c.json(result);
  });
  routes.post("/trust/restart", async c => {
    const { user, restart } = await askRestart(c, await body(c));
    await notify(c.env, user, "restart", options);
    return c.json({ restart });
  });
  routes.post("/me/deletion", async c => {
    const { user, deletion } = await askDeletion(c, (await body(c)).code, send);
    if (deletion) await notify(c.env, user, "delete", options);
    return c.json({ deletion });
  });
  for (const kind of ["restart", "delete"] as const) {
    routes.delete(kind === "restart" ? "/trust/restart" : "/me/deletion", async c => {
      const { user, cancelled } = await cancelWait(c, kind);
      if (cancelled) await notify(c.env, user, "changed", options);
      return c.json({ cancelled });
    });
  }
  routes.delete("/me", cap, async c => {
    await networkLimit(c);
    await close(c, await body(c), send);
    return c.json({ deleted: true }, 200, { "Cache-Control": "no-store" });
  });
  return routes;
}
