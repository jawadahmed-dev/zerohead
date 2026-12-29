import { describe, expect, it } from "vitest";
import vectors from "../protocol/vectors/trust-list.json";
import { hexDecode } from "../src/crypto/encoding.js";
import { commitment, parseOffer, TrustError } from "../src/trust/entry.js";
import { TrustList } from "../src/trust/list.js";

const bytes = (entries: string[]) =>
  entries.map((entry) => (entry === "" ? new Uint8Array() : hexDecode(entry)));

function summary(list: TrustList) {
  return {
    id: list.id,
    head: list.head,
    count: list.length,
    account_id: list.accountId,
    service: list.service,
    recovery_key: list.recoveryKey,
    trusted: list.trusted,
    closed: list.closed,
    devices: list.devices.map((device) => ({
      id: device.id,
      agree_key: device.agreeKey,
      name: device.name,
      platform: device.platform,
      may_approve: device.mayApprove,
      added_at: device.addedAt,
      added_by: device.addedBy,
    })),
    hosts: list.hosts.map((host) => ({
      server_id: host.serverId,
      host_key: host.hostKey,
      computer_id: host.computerId,
      epoch: host.epoch,
      name: host.name,
      platform: host.platform,
      app: host.app,
      added_at: host.addedAt,
    })),
    removed_hosts: [...list.removedHosts].map(([computer_id, stop_agents]) => ({
      computer_id,
      stop_agents,
    })),
  };
}

describe("the trust list says what crates/trust says", () => {
  it("checks unsigned proposals in order without accepting them into the verified list", async () => {
    const vector = vectors.cases.find(v => v.held.length >= 3)!;
    const [first, second, third] = bytes(vector.held);
    const list = await TrustList.start(first!);
    const before = summary(list);
    const preview = await list.checkUnsigned([second!.slice(0, -64), third!.slice(0, -64)]);
    expect(preview.entries.map(entry => entry.number)).toEqual([1, 2]);
    await expect(list.checkUnsigned([third!.slice(0, -64)])).rejects.toThrow("not_next");
    await expect(list.add(second!.slice().fill(0, -64))).rejects.toThrow("bad_signature");
    expect(summary(list)).toEqual(before);
    await list.add(second!);
    expect(list.head).toBe(preview.entries[0]!.hash);
  });

  it.each(vectors.cases)("$name", async ({ held, given, refused, after }) => {
    let list: TrustList | null = null;
    let got: string | null = null;
    try {
      if (held.length === 0) list = await TrustList.verify(bytes(given));
      else {
        list = await TrustList.verify(bytes(held));
        await list.follow(bytes(given));
      }
    } catch (error) {
      if (!(error instanceof TrustError)) throw error;
      got = error.refusal;
    }
    expect(got).toBe(refused);
    expect(list && summary(list)).toEqual(after);
  });

  it.each(vectors.approvals)("reads the offer behind $number", async (approval) => {
    const offer = hexDecode(approval.offer);
    expect(await commitment(offer, hexDecode(approval.random))).toBe(approval.commitment);
    const { device, host } = await parseOffer(offer);
    expect((device ?? host)!.platform).toMatch(/^(android|windows)$/);
    await expect(parseOffer(new Uint8Array([1, 0, 0]))).rejects.toThrow("malformed");
    await expect(parseOffer(new Uint8Array(2049).fill(2))).rejects.toThrow("malformed");
    await expect(commitment(offer, new Uint8Array(31))).rejects.toThrow("malformed");
    await expect(parseOffer(new Uint8Array([...offer, 0]))).rejects.toThrow("malformed");
    await expect(parseOffer(new Uint8Array([2, ...offer.slice(1)]))).rejects.toThrow("newer");
  });
});
