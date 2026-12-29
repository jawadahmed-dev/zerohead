import { getDeviceForUser } from "../db/repository.js";
import { hexDecode, sha256Hex } from "../crypto/encoding.js";
import type { Env } from "../env.js";
import { bytes, DAY, digest, invalid, limit, type AccountDevice } from "./access.js";
import { ConnectError } from "../errors.js";
import { approvedOffer, wrongState, type Approval } from "./approvals.js";
import { parseEntry, TrustError, type DeviceRecord, type HostRecord } from "./entry.js";
import { disconnect } from "./notify.js";
import { ACTIVE, Change, checkLimit, checkNext, current, display, installations, MAX_ENTRIES, moved, notHere, refused, summary, updateHost, verified } from "./store.js";

type Source =
  | { kind: "entries"; device: AccountDevice }
  | { kind: "approve"; device: AccountDevice; approval: Approval }
  | { kind: "recover"; requester: string; hash: string; sessionId: string };

function sameDevice(a: DeviceRecord, b: DeviceRecord) {
  return a.signKey === b.signKey && a.agreeKey === b.agreeKey && a.name === b.name && a.platform === b.platform;
}

function sameHost(a: HostRecord, b: HostRecord) {
  return a.computerId === b.computerId && a.hostKey === b.hostKey && a.serverId === b.serverId &&
    a.app === b.app && a.name === b.name && a.platform === b.platform;
}

export async function append(env: Env, user: string, entries: unknown, source: Source, check = false) {
  const db = env.DB;
  if (!Array.isArray(entries) || !entries.length || entries.length > 8) invalid();
  const approval = source.kind === "approve" ? source.approval : null;
  const offer = source.kind === "approve" ? await approvedOffer(source.approval, source.device) : null;
  const rawEntries = entries.map(encoded => bytes(encoded));
  await checkNext(db, user, rawEntries[0]!, check, source.kind === "recover" ? null : source.device.key_id);
  const servers = new Set<string>();
  const list = await verified(env, user, servers);
  const before = summary(list), count = installations(list);
  const change = new Change(db, user);
  const now = Date.now();
  change.require(`EXISTS (SELECT 1 FROM trust_heads WHERE user_id = ? AND list_id = ? AND head = ? AND count = ?)`,
    user, before.id, before.head, before.count);
  if (source.kind === "recover") {
    change.require(`EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ?)`, source.sessionId, user);
    change.write(`UPDATE devices SET joined_session = NULL WHERE user_id = ? AND joined_session = ?`, user, source.sessionId);
    change.write(`DELETE FROM session WHERE userId = ? AND id != ?`, user, source.sessionId);
    change.write(`DELETE FROM deviceCode WHERE userId = ?`, user);
  } else change.deviceCaller(source.device.id, !!approval);
  let removeOther = false;
  const joining = new Map<string, string | null>();
  let deviceId: string | null = null, computerId: string | null = null, recoveredKey: string | null = null;
  const adding = approval?.kind === "device";
  if (offer && approval) {
    if (approval.list_id !== list.id) moved(before);
    if (entries.length < Number(adding) + Number(!!offer.host)) notHere();
    // A replacement can remove the device whose session reserved this very host.
    // Claim the reservation before cascading any removed device's session, in this
    // same guarded batch. All predicates are evaluated before any writes.
    if (offer.host && approval.asking_session) {
      change.write(`UPDATE computers SET reserved_session = NULL WHERE user_id = ? AND id = ?
        AND state = 'waiting' AND reserved_session = ?`, user, offer.host.computerId, approval.asking_session);
    }
    if (!adding && offer.device) {
      const known = list.device(offer.device.id);
      if (!known || !sameDevice(known, offer.device)) refused("offer_mismatch");
      deviceId = approval.requester.slice("device:".length);
      change.deviceCaller(deviceId);
    }
  }
  const preview = check ? await list.checkUnsigned(rawEntries).catch(error => {
    if (error instanceof TrustError && error.refusal === "not_next") moved(before);
    throw error;
  }) : null;
  const hosts = new Map(list.hosts.map(host => [host.serverId, host.computerId]));
  const apps = new Map(list.hosts.map(host => [host.computerId, host.app]));
  let replaces: string | null = null;
  const removing: string[] = [];
  let approvedApp = false, approvedHost = false;
  for (const [index, raw] of rawEntries.entries()) {
    const { body, signer, number, previous } = preview?.entries[index] ?? await parseEntry(raw);
    if (number >= MAX_ENTRIES && !["recover", "remove_device", "remove_host"].includes(body.kind)) refused("list_full");
    if (source.kind === "entries") {
      if (!["host", "right", "remove_device", "remove_host", "recovery"].includes(body.kind)) notHere();
    } else if (source.kind === "recover") {
      if (index === 0 ? body.kind !== "recover" : !["host", "remove_device", "remove_host"].includes(body.kind)) notHere();
      if (index && signer !== recoveredKey) refused("unknown_signer");
    } else if (body.kind === "remove_host" && adding) {
      removing.push(body.computerId);
    } else if (body.kind === "device" && adding && !approvedApp) {
      approvedApp = true;
      replaces = body.replaces;
    } else if (body.kind === "host" && offer?.host && !approvedHost && (!adding || approvedApp)) {
      approvedHost = true;
    } else notHere();
    if (!preview && (number !== list.length || previous !== list.head)) moved(before);
    if (source.kind !== "recover" && signer !== source.device.key_id) refused("unknown_signer");
    if (!preview) {
      await list.add(raw);
      change.append(list, raw);
    }
    switch (body.kind) {
      case "device": {
        if (!offer?.device || !sameDevice(body.device, offer.device)) refused("offer_mismatch");
        if (body.replaces) {
          change.removeDevice(body.replaces);
          removeOther = body.replaces !== signer;
        }
        deviceId = await change.addDevice({ ...body.device, mayApprove: body.mayApprove }, digest(approval?.credential_hash), now,
          approval!.asking_session);
        break;
      }
      case "recover": {
        if (source.kind !== "recover") notHere();
        // One set operation even when a long list loses many devices at once.
        const removed = JSON.stringify(body.removes);
        change.write(`INSERT INTO trust_disconnects (mutation, computer_id, device_id, kind)
          SELECT ?, c.id, d.id, 'device' FROM computers c JOIN devices d ON c.user_id = d.user_id
          WHERE d.user_id = ? AND c.state = 'active' AND d.key_id IN (SELECT value FROM json_each(?))`, change.id, user, removed);
        change.write(`DELETE FROM devices WHERE user_id = ? AND key_id IN (SELECT value FROM json_each(?))`, user, removed);
        recoveredKey = body.device.id;
        deviceId = await change.addDevice({ ...body.device, mayApprove: true }, source.hash, now, source.sessionId);
        break;
      }
      case "host": {
        const host = body.host;
        if (offer && (!offer.host || !sameHost(host, offer.host) ||
          (!servers.has(host.serverId) && host.epoch !== offer.host.epoch))) refused("offer_mismatch");
        if (source.kind === "recover" && (host.app !== recoveredKey || signer !== recoveredKey)) refused("not_allowed");
        const replaced = hosts.get(host.serverId);
        if (replaced === host.computerId) {
          const agree = host.app !== null && apps.get(host.computerId) !== host.app;
          if (agree) {
            if (joining.has(host.computerId)) refused("computer_did_not_agree");
            joining.set(host.computerId, host.app);
          }
          computerId = host.computerId;
          updateHost(change, host, now, agree);
          apps.set(host.computerId, host.app);
          break;
        }
        if (replaced) change.removeHost(replaced, number);
        hosts.set(host.serverId, host.computerId);
        apps.set(host.computerId, host.app);
        computerId = host.computerId;
        const requester = source.kind === "recover" ? source.requester : approval?.requester ?? `device:${source.device.id}`;
        change.attach(host, requester, source.kind === "entries", now);
        break;
      }
      case "right":
        change.write(`UPDATE devices SET may_approve = ? WHERE user_id = ? AND key_id = ?`, Number(body.mayApprove), user, body.device);
        break;
      case "remove_device":
        if (body.device === recoveredKey) refused("not_allowed");
        if (body.device !== signer) removeOther = true;
        change.removeDevice(body.device);
        break;
      case "remove_host":
        for (const [server, id] of hosts) if (id === body.computerId) hosts.delete(server);
        change.removeHost(body.computerId, number);
        break;
      case "recovery": break;
      default: notHere();
    }
  }
  if (approval && (approvedApp !== adding || approvedHost !== !!offer?.host ||
      removing.some(id => !replaces || apps.get(id) !== replaces))) notHere();
  if (source.kind === "recover") {
    const bucket = `recover:${source.requester}`;
    if (!check) await limit(db, bucket, 10);
    else {
      const row = await db.prepare(`SELECT window_start FROM pairing_attempts WHERE bucket = ? AND count >= 10 AND window_start > ?`)
        .bind(`account:trust:${bucket}`, now - DAY).first<{ window_start: number }>();
      if (row) throw new ConnectError(429, "rate_limited", "Try again later", { retry_after_s: Math.ceil((row.window_start + DAY - now) / 1000) });
    }
  }
  const after = installations(preview ?? list);
  const grows = after > count;
  if (grows) {
    await checkLimit(db, user, count, after);
    change.require(`EXISTS (SELECT 1 FROM plans WHERE id = COALESCE(
      (SELECT plan_id FROM account_plans WHERE user_id = ?), 'free') AND max_devices >= ?)`, user, after);
  }
  if (approval) {
    if (approval.requester.startsWith("session:")) {
      change.require(`EXISTS (SELECT 1 FROM session WHERE id = ? AND userId = ?)`, approval.asking_session, user);
    }
    if (approval.requester.startsWith("device:")) change.deviceCaller(approval.requester.slice(7));
    change.require(`EXISTS (SELECT 1 FROM trust_approvals WHERE id = ? AND user_id = ? AND state = 'confirmed'
      AND approver = ? AND ${ACTIVE})`, approval.id, user, approval.approver, Date.now());
    change.write(`UPDATE trust_approvals SET active = 0, state = 'approved', device_id = ?, computer_id = ?,
      result_head = ?, result_count = ?, credential_hash = NULL WHERE id = ?`, deviceId, computerId, list.head, list.length, approval.id);
  }
  if (removeOther && source.kind !== "recover") {
    change.write(`DELETE FROM session WHERE userId = ? AND NOT EXISTS (SELECT 1 FROM devices
      WHERE user_id = ? AND joined_session = session.id AND credential_hash IS NOT NULL)`, user, user);
    change.write(`DELETE FROM deviceCode WHERE userId = ?`, user);
    change.write(`DELETE FROM computers WHERE user_id = ? AND state = 'waiting' AND reserved_session IS NOT NULL`, user);
  }
  change.write(`UPDATE trust_heads SET head = ?, count = ?, installations = ?, trusted = ?, recovery_id = ? WHERE user_id = ?`,
    list.head, list.length, after, list.trusted, await sha256Hex(hexDecode(list.recoveryKey)), user);
  if (!(check ? await change.possible() : await change.commit())) {
    const latest = await current(db, user);
    if (latest?.head !== before.head) moved(latest);
    if (grows) await checkLimit(db, user, count, after);
    const hash = source.kind === "recover" ? source.hash : approval?.credential_hash;
    if (hash && await db.prepare(`SELECT 1 FROM computers WHERE credential_hash = ?1
      UNION ALL SELECT 1 FROM devices WHERE credential_hash = ?1
      UNION ALL SELECT 1 FROM trust_revoked WHERE credential_hash = ?1`).bind(hash).first()) refused("used_before");
    for (const [id, app] of joining) {
      if (!await db.prepare(`SELECT 1 FROM computers WHERE user_id = ? AND id = ? AND local_app = ? AND local_app_until > ?`)
        .bind(user, id, app, Date.now()).first()) refused("computer_did_not_agree");
    }
    if (approval && !await db.prepare(`SELECT 1 FROM trust_approvals WHERE id = ? AND ${ACTIVE}`).bind(approval.id, Date.now()).first()) wrongState();
    refused("unknown_target");
  }
  if (check) return { ok: true };
  await disconnect(env, change.id);
  return { list: summary(list), ...(source.kind === "recover" && deviceId
    ? { device: display((await getDeviceForUser(db, user, deviceId))!) } : {}) };
}
