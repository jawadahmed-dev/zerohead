import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { base64UrlDecode, base64UrlEncode, generateRandomToken, hexDecode } from "../src/crypto/encoding.js";
import { DAY } from "../src/trust/access.js";
import { runTrustCron } from "../src/trust/lifecycle.js";
import { TrustList } from "../src/trust/list.js";
import { apiFetch, connectTestWebSocket, generateP256PublicKey } from "./helpers.js";
import { candidate, fixture, identity, join, text, unsigned } from "./trust-helpers.js";

describe("A signed list at Connect", () => {
  it("preflights without adding or reserving, and isolates waiting computers by requester", async () => {
    const { begin, first, session, call, host, list } = await fixture();
    await begin();
    const reserved = await Promise.all(Array.from({ length: 5 }, () => host(session)));
    await call(session, "computers", { name: "Host", server_id: "another", public_key: reserved[0]!.pair.base64url }, 409);
    await call(session, "computers?waiting=1", undefined, 401);
    const own = await host(first.token, first);
    expect(await call(first.token, "computers?waiting=1")).toMatchObject({ computers: expect.arrayContaining([
      expect.objectContaining({ id: own.id }), expect.objectContaining({ id: reserved[0]!.id }),
    ]) });
    const link = await first.sign(3, own.record, list);
    const check = { for: "entries", payloads: [unsigned(link.entry)] };
    await call(session, "trust/check", check, 401);
    expect(await call(first.token, "trust/check", check)).toEqual({ ok: true });
    expect((await call(session, "trust")).list).toEqual(list);
    await call(first.token, `computers/${own.id}`, undefined, 200, "DELETE");
    await call(first.token, "trust/check", check, 400);
    await call(first.token, "trust/entries", { entries: [link.entry] }, 400);
  });

  it("reserves the trusted requester's quota, fixes the random values and ends a refused session", async () => {
    const { begin, first, call, session, request, login, list } = await fixture();
    await begin();
    const untrusted = await login();
    const req = await request(list, await identity(), undefined, untrusted);
    await call(session, "approvals", req.ask, 409);
    await call(first.token, `${req.path}/open`, { ...req.open, random: generateRandomToken("", 31) }, 400);
    await call(first.token, `${req.path}/open`, req.open);
    await expect(env.DB.prepare(`UPDATE trust_approvals SET approver_random = ? WHERE id = ?`)
      .bind(generateRandomToken(""), req.path.split("/")[1]).run()).rejects.toThrow();
    await call(first.token, `${req.path}/refuse`, {});
    await call(untrusted, "me", undefined, 401);
    await call(session, "me");
    for (let n = 0; n < 5; ++n) await call(session, "approvals", req.ask, 201);
    await call(session, "approvals", req.ask, 429);
    const own = await call(first.token, "approvals", req.ask, 201);
    await call(session, "approvals", req.ask, 409);
    expect((await call(first.token, "account/changes"))).toMatchObject({ approval: own.approval.id });
  });

  it("caps all sessions at twenty without spending the quota of a computer or device", async () => {
    const { begin, session, first, call, host, login } = await fixture();
    await begin();
    const waiting = await host(session);
    const ask = { kind: "host", commitment: first.hash, name: "Host", platform: "test" };
    for (let i = 0; i < 4; i++) {
      const token = i === 0 ? session : await login();
      for (let j = 0; j < 5; j++) {
        const { ticket } = await call(token, "approvals", ask, 201);
        await call(ticket, "approvals/mine", undefined, 200, "DELETE");
      }
    }
    await call(await login(), "approvals", ask, 429);
    const own = await call(waiting.credential, "approvals", ask, 201);
    await call(own.ticket, "approvals/mine", undefined, 200, "DELETE");
    await call(first.token, "approvals", ask, 201);
  });

  it("checks a host against the actual registered key and permits only one last installation", async () => {
    const { begin, first, call, host, list } = await fixture();
    await begin();
    const [a, b, d] = await Promise.all([host(first.token), host(first.token), host(first.token)]);
    const wrong = join(text(a.server), d.pair.raw, text(a.id), 0, 0, 0, 1, text("Host"), text("test"), 0);
    const swapped = await first.sign(3, wrong, list);
    await call(first.token, "trust/check", { for: "entries", payloads: [unsigned(swapped.entry)] }, 400);
    const one = await first.sign(3, a.record, list);
    await call(first.token, "trust/entries", { entries: [one.entry] });
    const candidates = await Promise.all([b, d].map(h => first.sign(3, h.record, one.list)));
    const results = await Promise.all(candidates.map(({ entry }) => apiFetch("/v1/trust/entries", {
      method: "POST", headers: { Authorization: `Bearer ${first.token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ entries: [entry] }),
    })));
    expect(results.map(r => r.status).sort()).toEqual([200, 409]);
    const winner = results[0]!.status === 200 ? 0 : 1;
    const over = await first.sign(3, winner ? b.record : d.record, candidates[winner]!.list);
    expect((await call(first.token, "trust/check", { for: "entries", payloads: [unsigned(over.entry)] }, 403)).error.code)
      .toBe("plan_limit_exceeded");
    await call(first.token, "trust/entries", { entries: [over.entry] }, 403);
    expect((await call(first.token, "me")).usage.devices).toBe(3);
  });

  it("needs a confirmed account, the right service, and the linked computer for a legacy account", async () => {
    const f = await fixture(false);
    const { session, call, first, input, user } = f;
    expect((await call(session, "trust/start", input, 403)).error.code).toBe("email_not_confirmed");
    await env.DB.prepare(`UPDATE user SET emailVerified = 1 WHERE id = ?`).bind(user).run();
    const wrong = await first.sign(1, join(text(user), text("https://wrong.example"), first.device, f.recovery.point));
    expect((await call(session, "trust/start", { ...input, entry: wrong.entry }, 400)).error.code).toBe("entry_refused");
    const host = await f.host(session, first);
    const old = await call(session, "devices", { name: "Old phone", public_key: (await generateP256PublicKey()).base64url }, 201);
    await call(host.credential, "computers/me/pairing-codes", {}, 410);
    expect((await call(session, "trust/start", input, 403)).error.code).toBe("computer_credential_needed");
    const start = await f.begin(host.credential);
    expect(start.list).toEqual(f.list);
    expect((await f.begin()).device.id).toBe(start.device.id);
    expect((await call(session, "trust/start", { ...input, credential_hash: (await identity()).hash }, 409)).error.code).toBe("list_exists");
    const next = await first.sign(3, host.record, f.list);
    await call(first.token, "trust/entries", { entries: [next.entry] });
    expect((await call(first.token, "devices")).devices).toContainEqual(expect.objectContaining({ id: old.device.id, from_before: true }));
    expect((await call(first.token, "me")).usage.devices).toBe(1);
    expect((await call(host.credential, "computers/me/pairing-codes", {}, 410)).error.code).toBe("update_required");
    await call(session, `computers/${host.id}/access-pass`, { device_id: old.device.id });
    await call(session, `computers/${host.id}/access-pass`, { device_id: start.device.id }, 401);
    await call(first.token, `computers/${host.id}/access-pass`, { device_id: start.device.id });
    await call(first.token, "me/marketing");
    await call(first.token, "computers/me", undefined, 401);
    await call(first.token, "me/code", { purpose: "restart" }, 401);
    await call(host.credential, "me", undefined, 401);
    await call(session, "devices", {}, 409);
    await call(session, `devices/${start.device.id}`, undefined, 409, "DELETE");
    await call(host.credential, "computers/me", undefined, 409, "DELETE");
    expect(JSON.stringify(f.mail)).not.toContain(first.name);
    expect((await call(first.token, "devices/me", { name: "My phone" }, 200, "PATCH")).device).toMatchObject({ name: "My phone" });
    expect((await call(first.token, "trust")).entries[0]).toBe(input.entry);
  });

  it("accepts one winner even for identical concurrent entries, and refuses invalid signatures and damaged history", async () => {
    const { call, first, begin, list, user } = await fixture();
    await begin();
    const next = await first.sign(6, (await identity()).point, list);
    const damaged = base64UrlDecode(next.entry);
    damaged[damaged.length - 1] = damaged.at(-1)! ^ 1;
    expect((await call(first.token, "trust/entries", { entries: [base64UrlEncode(damaged)] }, 400)).error.details.reason).toBe("bad_signature");
    const send = async () => {
      const res = await apiFetch("/v1/trust/entries", { method: "POST", headers: {
        Authorization: `Bearer ${first.token}`, "Content-Type": "application/json",
      }, body: JSON.stringify({ entries: [next.entry] }) });
      return [res.status, await res.json()];
    };
    const answers = await Promise.all([send(), send()]);
    expect(answers).toContainEqual([200, { list: next.list }]);
    expect(answers).toContainEqual([409, { error: expect.objectContaining({ code: "list_moved", details: { list: next.list } }) }]);
    expect((await call(first.token, "trust?after=0")).entries).toEqual([next.entry]);
    await env.DB.prepare(`UPDATE trust_entries SET hash = 'bad' WHERE user_id = ? AND number = 0`).bind(user).run();
    const third = await first.sign(6, (await identity()).point, next.list);
    expect((await call(first.token, "trust/entries", { entries: [third.entry] }, 400)).error.details.reason).toBe("branch");
  });

  it("limits additions, permits swaps on full and over-limit accounts and ends the old credential", async () => {
    const { call, first, begin, add, list, user, session, login, request } = await fixture();
    await begin();
    const a = await identity(), b = await identity(), d = await identity();
    const second = await add(list, a);
    await call(a.token, "approvals", undefined, 403);
    const third = await add(second.list, b);
    expect((await add(third.list, d, undefined, 403)).error.details).toMatchObject({ resource: "device", limit: 3, current: 3 });
    const swap = await add(third.list, d, a);
    expect((await call(a.token, "me", undefined, 401)).error.code).toBe("device_removed");
    await env.DB.prepare(`INSERT INTO plans VALUES (?, 1, 1, 0)`).bind(user).run();
    await env.DB.prepare(`UPDATE account_plans SET plan_id = ? WHERE user_id = ?`).bind(user, user).run();
    await call(session, "me", undefined, 401);
    const replacement = await identity();
    const req = await request(swap.list, replacement, undefined, await login());
    await req.confirm();
    const entry = await first.sign(2, join(replacement.device, 0, 1, hexDecode(b.id)), swap.list);
    await call(first.token, `${req.path}/approve`, { entries: [entry.entry] });
    expect((await call(first.token, "me")).usage.devices).toBe(3);
    await call(first.token, "approvals", { kind: "host", name: "Host", platform: "test", commitment: first.hash }, 201);
  });

  it("binds the offer and both presses; a desktop with its host uses one slot, then a headless host uses another", async () => {
    const { call, first, begin, list, session, host, request } = await fixture();
    await begin();
    const app = await identity(), desktop = await host(session, app);
    expect(desktop.state).toBe("waiting");
    expect((await call(desktop.credential, "trust")).list).toEqual(list);
    expect((await connectTestWebSocket("/v1/relay/computer", { Authorization: `Bearer ${desktop.credential}` })).status).toBe(403);
    const req = await request(list, app, desktop.record);
    await call(first.token, `${req.path}/open`, req.open);
    await call(first.token, `${req.path}/open`, req.open, 409);
    await call(req.ticket, "approvals/mine/reveal", req.reveal);
    const next = await first.sign(2, join(app.device, 0, 0), list);
    const attached = await first.sign(3, desktop.record, next.list);
    const entries = [next.entry, attached.entry];
    const check = { for: "approve", approval_id: req.path.split("/")[1], payloads: entries.map(unsigned) };
    await call(first.token, "trust/check", check, 409);
    expect((await call(first.token, `${req.path}/approve`, { entries }, 409)).error.code).toBe("not_confirmed");
    await call(req.ticket, "approvals/mine/confirm", {});
    expect(await call(first.token, "trust/check", check)).toEqual({ ok: true });
    const other = await first.sign(2, join((await identity()).device, 0, 0), list);
    expect((await call(first.token, `${req.path}/approve`, { entries: [other.entry, attached.entry] }, 400)).error.details.reason).toBe("offer_mismatch");
    expect((await call(first.token, "trust")).list).toEqual(list);
    await call(first.token, `${req.path}/approve`, { entries });
    const result = (await call(req.ticket, "approvals/mine")).approval;
    expect(result).toMatchObject({ state: "approved", computer_id: desktop.id, device: { key_id: app.id } });
    expect((await call(app.token, "me")).usage.devices).toBe(2);
    const headless = await host(session);
    const approval = await request(attached.list, undefined, headless.record, headless.credential);
    await approval.confirm();
    const standalone = await first.sign(3, headless.record, attached.list);
    await call(first.token, `${approval.path}/approve`, { entries: [standalone.entry] });
    expect((await call(app.token, "me")).usage.devices).toBe(3);
    const chain = await call(headless.credential, "trust");
    expect((await TrustList.verify(chain.entries.map(base64UrlDecode))).head).toBe(standalone.list.head);
    await call(app.token, `computers/${headless.id}/access-pass`, { device_id: result.device.id });
    const more = await host(app.token, app);
    const existing = await request(standalone.list, app, more.record, app.token, true);
    await existing.confirm();
    const moreEntry = await first.sign(3, more.record, standalone.list);
    await call(first.token, `${existing.path}/approve`, { entries: [moreEntry.entry] }, 403);
    expect((await call(existing.ticket, "approvals/mine")).approval.state).toBe("confirmed");
    expect((await call(app.token, "me")).usage.devices).toBe(3);
  });

  it("counts two PCs with agents of their own and a phone that opens both as three", async () => {
    const { call, first, begin, list, session, host, request, add } = await fixture();
    await begin();
    const devices = async () => (await call(first.token, "me")).usage.devices;
    // PC A: the first app, and the zerohead it sets up.
    const a = await host(first.token, first);
    const withA = await first.sign(3, a.record, list);
    await call(first.token, "trust/entries", { entries: [withA.entry] });
    expect(await devices()).toBe(1);
    // PC B: its zerohead was signed in by command, before its app.
    const b = await host(session);
    const alone = await request(withA.list, undefined, b.record, b.credential);
    await alone.confirm();
    const withB = await first.sign(3, b.record, withA.list);
    await call(first.token, `${alone.path}/approve`, { entries: [withB.entry] });
    expect(await devices()).toBe(2);
    const app = await identity();
    const joined = join(b.record.slice(0, -1), 1, hexDecode(app.id));
    const both = await request(withB.list, app, joined);
    await both.confirm();
    const next = await first.sign(2, join(app.device, 0, 0), withB.list);
    const same = await first.sign(3, joined, next.list);
    const check = { for: "approve", approval_id: both.path.split("/")[1], payloads: [unsigned(next.entry), unsigned(same.entry)] };
    const notLocal = async () => {
      expect((await call(first.token, "trust/check", check, 400)).error.details.reason).toBe("computer_did_not_agree");
      expect((await call(first.token, `${both.path}/approve`, { entries: [next.entry, same.entry] }, 400)).error.details.reason)
        .toBe("computer_did_not_agree");
    };
    await notLocal();
    await call(session, "computers/me/app", { app: app.id }, 401);
    await call(b.credential, "computers/me/app", { app: app.id }, 204);
    await call(b.credential, "computers/me/app", { app: first.id }, 204);
    await notLocal();
    await call(b.credential, "computers/me/app", { app: app.id }, 204);
    await env.DB.prepare(`UPDATE computers SET local_app_until = ? WHERE id = ?`).bind(Date.now() - 1, b.id).run();
    await notLocal();
    await call(b.credential, "computers/me/app", { app: app.id }, 204);
    await call(first.token, "trust/check", check);
    await call(first.token, `${both.path}/approve`, { entries: [next.entry, same.entry] });
    expect(await env.DB.prepare(`SELECT local_app FROM computers WHERE id = ?`).bind(b.id).first("local_app")).toBeNull();
    await call(session, `computers/${b.id}`, { name: "Renamed" }, 409, "PATCH");
    expect(await devices()).toBe(2);
    expect((await call(both.ticket, "approvals/mine")).approval).toMatchObject({ computer_id: b.id });
    expect((await call(b.credential, "computers/me")).computer).toMatchObject({ id: b.id, state: "active" });
    // The phone opens both, and is still one.
    const phone = await identity();
    const withPhone = await add(same.list, phone);
    expect(await devices()).toBe(3);
    const { devices: known } = await call(phone.token, "devices");
    const id = (key: string) => known.find(device => device.key_id === key)!.id;
    for (const who of [first, app, phone]) {
      for (const computer of [a, b]) {
        await call(who.token, `computers/${computer.id}/access-pass`, { device_id: id(who.id) });
      }
    }
    expect(await devices()).toBe(3);
    // A second phone is the fourth. It may take the place of the first one.
    expect((await add(withPhone.list, await identity(), undefined, 403)).error.code).toBe("plan_limit_exceeded");
    await add(withPhone.list, await identity(), phone);
    expect(await devices()).toBe(3);
  });

  it("rejects a mismatched commitment, expired tickets and simultaneous requests by another principal", async () => {
    const { call, first, begin, list, request, host, user } = await fixture();
    await begin();
    const req = await request(list, await identity());
    await call(first.token, `${req.path}/open`, req.open);
    expect((await call(req.ticket, "approvals/mine/reveal", { ...req.reveal, random: generateRandomToken("") }, 400)).error.code)
      .toBe("commitment_mismatch");
    expect((await call(req.ticket, "approvals/mine")).approval.state).toBe("refused");
    const second = await request(list, await identity());
    await env.DB.prepare(`UPDATE trust_approvals SET expires_at = ? WHERE user_id = ?`).bind(Date.now() - 1, user).run();
    expect((await call(second.ticket, "approvals/mine")).approval.state).toBe("expired");
    expect((await call(second.ticket, "approvals/mine/confirm", {}, 409)).error.code).toBe("approval_expired");
    const computer = await host(first.token);
    await runTrustCron(env, Date.now() + DAY + 10);
    await call(computer.credential, "computers/me", undefined, 401);
  });

  it("ends sockets, passes and push addresses; a removed host can read the signed order for 400 days", async () => {
    const { first, begin, call, list, host, add } = await fixture();
    await begin();
    const h = await host(first.token, first);
    const linked = await first.sign(3, h.record, list);
    await call(first.token, "trust/entries", { entries: [linked.entry] });
    const phone = await identity();
    const added = await add(linked.list, phone);
    const device = (await call(phone.token, "devices")).devices.find(d => d.key_id === phone.id)!;
    await call(phone.token, `devices/${device.id}/push-subscription`, { fid: crypto.randomUUID() }, 503, "PUT");
    await env.DB.prepare(`INSERT INTO push_subscriptions(device_id,user_id,endpoint,created_at,updated_at)
      SELECT id,user_id,?,1,1 FROM devices WHERE id = ?`).bind(`fcm:${crypto.randomUUID()}`, device.id).run();
    const comp = await connectTestWebSocket("/v1/relay/computer", { Authorization: `Bearer ${h.credential}`, "X-Zerohead-Account": "1" });
    const sock = await connectTestWebSocket(`/v1/relay/device/${h.id}?device_id=${device.id}`, { Authorization: `Bearer ${phone.token}` });
    expect(comp.status).toBe(101);
    expect(sock.status).toBe(101);
    await comp.socket!.nextMessage();
    const removed = await first.sign(5, join(1, hexDecode(phone.id)), added.list);
    await call(first.token, "trust/entries", { entries: [removed.entry] });
    expect((await sock.socket!.waitForClose()).code).toBe(4004);
    await comp.socket!.nextMessage(); // CLOSE
    expect(await comp.socket!.nextMessage()).toEqual(join(6, 0, 0, 0, 1));
    expect(await env.DB.prepare(`SELECT 1 FROM push_subscriptions WHERE device_id = ?`).bind(device.id).first()).toBeNull();
    expect((await call(phone.token, `computers/${h.id}/access-pass`, { device_id: device.id }, 401)).error.code).toBe("device_removed");
    const gone = await first.sign(5, join(2, text(h.id), 1), removed.list);
    await call(first.token, "trust/entries", { entries: [gone.entry] });
    const later = await first.sign(6, (await identity()).point, gone.list);
    await call(first.token, "trust/entries", { entries: [later.entry] });
    expect((await comp.socket!.waitForClose()).code).toBe(4003);
    expect((await call(h.credential, "trust")).entries.at(-1)).toBe(gone.entry);
    await call(h.credential, "computers/me", undefined, 401);
    await runTrustCron(env, Date.now() + 401 * DAY);
    await call(h.credential, "trust", undefined, 401);
  });
});

describe("Recovery and deletion", () => {
  it("allows a first list after seven days only when the last eligible legacy computer is gone", async () => {
    const { input, call, session, host, code, list, first } = await fixture();
    expect((await call(session, "trust/restart", input, 409)).error.code).toBe("no_list");
    const old = await host(session);
    await call(session, "trust/restart", input, 409);
    await call(old.credential, "computers/me", undefined, 200, "DELETE");
    await call(session, "trust/start", input, 403);
    const wait = (await call(session, "trust/restart", { ...input, code: await code("restart") })).restart;
    expect(wait.at - wait.asked_at).toBe(7 * DAY);
    await runTrustCron(env, wait.at);
    expect((await call(first.token, "trust")).list).toEqual(list);
  });

  it("recovers and removes the lost host in one batch, with all later entries signed by the new app", async () => {
    const { begin, first, host, call, session, list, recovery } = await fixture();
    await begin();
    const old = await host(first.token, first);
    const link = await first.sign(3, old.record, list);
    await call(first.token, "trust/entries", { entries: [link.entry] });
    const replacement = await identity(), reserved = await host(session, replacement);
    const recover = await recovery.sign(7, join(replacement.device, 1, hexDecode(first.id), (await identity()).point), link.list);
    const remove = await replacement.sign(5, join(2, text(old.id), 1), recover.list);
    const add = await replacement.sign(3, reserved.record, remove.list);
    const entries = [recover.entry, remove.entry, add.entry];
    const wrong = await first.sign(5, join(2, text(old.id), 1), recover.list);
    await call(session, "trust/recover", { entries: [recover.entry, wrong.entry], credential_hash: replacement.hash }, 400);
    await call(session, "trust/check", { for: "recover", payloads: entries.map(unsigned) });
    await call(session, "trust/recover", { entries, credential_hash: replacement.hash });
    expect((await call(replacement.token, "me")).usage.devices).toBe(1);
    expect((await call(old.credential, "trust")).list).toEqual(remove.list);
    expect((await call(reserved.credential, "trust")).list).toEqual(add.list);
  });

  it("keeps enough history for each computer to verify a signed close until all have read it", async () => {
    const { begin, first, call, host, session, list, input } = await fixture();
    await begin();
    const a = await host(first.token), b = await host(first.token);
    const one = await first.sign(3, a.record, list), two = await first.sign(3, b.record, one.list);
    await call(first.token, "trust/entries", { entries: [one.entry, two.entry] });
    const close = await first.sign(8, join(0), two.list);
    const check = { for: "close", payloads: [unsigned(close.entry)] };
    await call(first.token, "trust/check", check, 403);
    await call(first.token, "trust/check", { ...check, session_token: session });
    await call(first.token, "me", { session_token: session, entry: close.entry }, 200, "DELETE");
    const all = [input.entry, one.entry, two.entry, close.entry];
    expect((await call(a.credential, "trust?after=0", undefined, 410)).error.details.entries).toEqual(all.slice(1));
    await call(a.credential, "trust?after=3", undefined, 410);
    expect((await call(b.credential, "trust", undefined, 410)).error.details.entries).toEqual(all);
    await call(b.credential, "trust?after=3", undefined, 410);
    expect((await call(a.credential, "trust", undefined, 410)).error.details.entries).toEqual([close.entry]);
  });

  it("recovers a trusted app, replaces the recovery key and rejects a signed-out credential", async () => {
    const { begin, first, call, list, login, recovery } = await fixture();
    await begin();
    const session = await login();
    const replacement = await identity(), newRecovery = await identity();
    const body = join(replacement.device, 1, hexDecode(first.id), newRecovery.point);
    const bad = await first.sign(7, body, list);
    const recover = (entry: string, status = 200) => call(session, "trust/recover", { entries: [entry], credential_hash: replacement.hash }, status);
    for (let i = 0; i < 11; ++i) await recover(bad.entry, 400);
    const entry = await recovery.sign(7, body, list);
    await call(first.token, "trust/entries", { entries: [entry.entry] }, 400);
    expect(await call(session, "trust/check", { for: "recover", payloads: [unsigned(entry.entry)] })).toEqual({ ok: true });
    const success = await recover(entry.entry);
    expect(success.device.key_id).toBe(replacement.id);
    const stale = await recovery.sign(7, body, success.list);
    expect((await recover(stale.entry, 400)).error.details.reason).toBe("unknown_signer");
    expect((await call(first.token, "trust", undefined, 401)).error.code).toBe("device_removed");
    await call(replacement.token, "devices/me", undefined, 200, "DELETE");
    expect((await call(replacement.token, "me", undefined, 401)).error.code).toBe("device_removed");
    await recover(stale.entry, 401); // Signing out also ended this device's sign-in session.
  });

  it("counts correctly signed recovery attempts per session; preflights reserve nothing", async () => {
    const { begin, list, first, call, recovery, login, session } = await fixture();
    await begin();
    const replacement = await identity();
    const next = await recovery.sign(7, join(replacement.device, 1, hexDecode(first.id), (await identity()).point), list);
    const input = { entries: [next.entry], credential_hash: first.hash }; // valid signature, credential in use
    const check = { for: "recover", payloads: [unsigned(next.entry)] };
    for (let i = 0; i < 10; i++) {
      await call(session, "trust/check", check);
      await call(session, "trust/recover", input, 400);
    }
    await call(session, "trust/check", check, 429);
    await call(session, "trust/recover", input, 429);
    await call(await login(), "trust/recover", { ...input, credential_hash: replacement.hash });
  });

  it("binds each email code to its purpose and enforces five tries and one use", async () => {
    const { begin, call, session, code, first } = await fixture();
    await begin();
    const original = await code("delete");
    const wrong = original.startsWith("0") ? "11111111" : "00000000";
    for (let i = 0; i < 5; i++) await call(session, "me/deletion", { code: wrong }, 400);
    await call(session, "me/deletion", { code: original }, 400);
    const next = await code("delete");
    await call(session, "me/code", { purpose: "delete" }, 429);
    await call(session, "me/deletion", { code: next });
    await call(session, "me/deletion", { code: next }, 400);
    expect(await call(first.token, "me/deletion", undefined, 200, "DELETE")).toEqual({ cancelled: true });
    await call(session, "me/deletion", { code: await code("restart") }, 400);
  });

  it.each([true, false])("starts again with recent device = %s, preserving only the computer's ability to rejoin", async recent => {
    const { begin, call, session, first, code, user, host, list, mail } = await fixture();
    await begin();
    const h = await host(first.token, first);
    const attached = await first.sign(3, h.record, list);
    await call(first.token, "trust/entries", { entries: [attached.entry] });
    const next = await candidate(user);
    if (!recent) await env.DB.prepare(`UPDATE devices SET last_seen_at = ? WHERE user_id = ?`).bind(Date.now() - 31 * DAY, user).run();
    const ask = async () => (await call(session, "trust/restart", { ...next.input, code: await code("restart") })).restart;
    await call(session, "trust/restart", { ...next.input, code: "00000000" }, 400);
    const wait = await ask();
    if (recent) {
      expect(wait.at - wait.asked_at).toBe(7 * DAY);
      expect(mail.at(-1)!.text).toContain("seven days");
      expect((await call(first.token, "trust")).restart).toEqual(wait);
      await call(first.token, "trust/restart", undefined, 200, "DELETE");
      expect((await call(first.token, "account/changes"))).toMatchObject({ restart: false });
      const again = await ask();
      await runTrustCron(env, again.at - 1);
      expect((await call(first.token, "trust")).list).toEqual(attached.list);
      await runTrustCron(env, again.at);
    } else expect(wait).toBeNull();
    expect((await call(h.credential, "trust")).list).toEqual(next.list);
    await call(h.credential, "computers/me", undefined, 403);
    expect((await call(next.first.token, "me")).usage.devices).toBe(1);
    expect((await call(first.token, "me", undefined, 401)).error.code).toBe("device_removed");
  });

  it("requires a fresh matching session and a trusted close, then returns only the signed close", async () => {
    const { begin, session, first, call, list, user, login } = await fixture();
    await begin();
    const close = await first.sign(8, join(1), list);
    await call(session, "me", { session_token: session, entry: close.entry }, 401, "DELETE");
    await call(first.token, "me", { session_token: generateRandomToken(""), entry: close.entry }, 403, "DELETE");
    await env.DB.prepare(`UPDATE session SET createdAt = ? WHERE userId = ?`)
      .bind(new Date(Date.now() - 660_000).toISOString(), user).run();
    await call(first.token, "me", { session_token: session, entry: close.entry }, 403, "DELETE");
    await call(first.token, "me", { session_token: await login(), entry: close.entry }, 200, "DELETE");
    expect((await call(first.token, "trust", undefined, 410)).error).toMatchObject({ code: "account_closed", details: { entries: [close.entry], more: false } });
    expect(await env.DB.prepare(`SELECT 1 FROM user WHERE id = ?`).bind(user).first()).toBeNull();
    await call(session, "me", undefined, 401);
    await runTrustCron(env, Date.now() + 401 * DAY);
    await call(first.token, "trust", undefined, 401);
  });

  it("waits seven days for an unsigned deletion and leaves no order, or deletes an unused account at once", async () => {
    const { begin, session, call, first, code } = await fixture();
    await begin();
    const wait = (await call(session, "me/deletion", { code: await code("delete") })).deletion;
    expect(wait.at - wait.asked_at).toBe(7 * DAY);
    await runTrustCron(env, wait.at - 1);
    await call(first.token, "me");
    await runTrustCron(env, wait.at);
    expect((await call(first.token, "trust", undefined, 410)).error.details).toEqual({ entries: [], more: false });
    const unused = await fixture();
    expect((await unused.call(unused.session, "me/deletion", { code: await unused.code("delete") })).deletion).toBeNull();
    await unused.call(unused.session, "me", undefined, 401);
  });
});
