/**
 * The list that a chain of entries makes, and the rules for the next one (PROTOCOL.md §17.3).
 * The service checks them so that it never keeps an entry that devices would refuse. It cannot
 * sign one, and no device takes its word for a list.
 */
import {
  checkSignature,
  parseEntry,
  TrustError,
  type DeviceRecord,
  type Entry,
  type Hex,
  type HostRecord,
} from "./entry.js";
import { hexDecode, hexEncode, sha256 } from "../crypto/encoding.js";

/** How many devices may approve others. */
export const MAX_TRUSTED = 3;

export interface TrustDevice extends DeviceRecord {
  mayApprove: boolean;
  addedAt: number;
  /** The device that let it in. Null for the first one and for one with the recovery code. */
  addedBy: Hex | null;
}

export interface TrustHost extends HostRecord {
  addedAt: number;
}

export class TrustList {
  private hashes: Hex[] = [];
  /** Every key that was ever in the list. None comes back. */
  private used = new Set<Hex>();
  private computers = new Set<string>();
  private epochs = new Map<string, number>();
  devices: TrustDevice[] = [];
  hosts: TrustHost[] = [];
  /** For computers that were removed: whether their agents stop. */
  removedHosts = new Map<string, boolean>();
  /** Set when the account was deleted: whether agents stop. */
  closed: boolean | null = null;

  private constructor(
    readonly accountId: string,
    readonly service: string,
    public recoveryKey: Hex,
  ) {}

  static async start(bytes: Uint8Array): Promise<TrustList> {
    const entry = await parseEntry(bytes);
    const body = entry.body;
    if (body.kind !== "start" || entry.number !== 0 || !/^0+$/.test(entry.previous)) {
      throw new TrustError("not_a_start");
    }
    if (entry.signer !== body.device.id) throw new TrustError("unknown_signer");
    await checkSignature(entry, body.device.signKey);
    const list = new TrustList(body.accountId, body.service, body.recoveryKey);
    list.hashes.push(entry.hash);
    list.useKey(body.recoveryKey);
    list.addDevice(body.device, true, entry.at, null);
    return list;
  }

  /** A whole chain from its start. */
  static async verify(entries: Uint8Array[]): Promise<TrustList> {
    const [first, ...rest] = entries;
    if (!first) throw new TrustError("not_a_start");
    const list = await TrustList.start(first);
    for (const entry of rest) await list.add(entry);
    return list;
  }

  /** Adds the next entry. A refused one leaves the list as it was. */
  async add(bytes: Uint8Array): Promise<Entry> {
    return this.advance(bytes, true);
  }

  /** Preflight only. Project unsigned changes on a scratch copy. Never return a TrustList:
   * nothing here verifies a signature, and callers cannot follow or persist this as a chain. */
  async checkUnsigned(payloads: readonly Uint8Array[]) {
    const scratch = this.copy();
    const entries: Entry[] = [];
    for (const payload of payloads) {
      if (payload.length > 8192 - 64) throw new TrustError("malformed");
      const bytes = new Uint8Array(payload.length + 64);
      bytes.set(payload);
      entries.push(await scratch.advance(bytes, false));
    }
    return { entries, devices: scratch.devices, hosts: scratch.hosts };
  }

  private async advance(bytes: Uint8Array, verifySignature: boolean): Promise<Entry> {
    const entry = await parseEntry(bytes);
    if (this.closed !== null) throw new TrustError("closed");
    if (entry.number !== this.hashes.length || entry.previous !== this.head) {
      throw new TrustError("not_next");
    }
    await this.checkSigner(entry, verifySignature);
    const next = this.copy();
    next.apply(entry);
    if (next.trusted === 0) throw new TrustError("none_trusted");
    if (next.trusted > MAX_TRUSTED) throw new TrustError("too_many_trusted");
    next.hashes.push(entry.hash);
    Object.assign(this, next);
    return entry;
  }

  /** Goes on with entries from someone who may be ahead or behind. Returns how many were new. */
  async follow(entries: Uint8Array[]): Promise<number> {
    const before = this.hashes.length;
    for (const bytes of entries) {
      const entry = await parseEntry(bytes);
      const known = this.hashes[entry.number];
      if (known === undefined) await this.add(bytes);
      else if (known !== entry.hash) throw new TrustError("branch");
    }
    return this.hashes.length - before;
  }

  get id(): Hex {
    return this.hashes[0]!;
  }

  get head(): Hex {
    return this.hashes[this.hashes.length - 1]!;
  }

  get length(): number {
    return this.hashes.length;
  }

  get trusted(): number {
    return this.devices.filter((device) => device.mayApprove).length;
  }

  device(id: Hex): TrustDevice | undefined {
    return this.devices.find((device) => device.id === id);
  }

  host(computerId: string): TrustHost | undefined {
    return this.hosts.find((host) => host.computerId === computerId);
  }

  private copy(): TrustList {
    const next = new TrustList(this.accountId, this.service, this.recoveryKey);
    next.hashes = [...this.hashes];
    next.used = new Set(this.used);
    next.computers = new Set(this.computers);
    next.epochs = new Map(this.epochs);
    next.devices = this.devices.map((device) => ({ ...device }));
    next.hosts = this.hosts.map(host => ({ ...host }));
    next.removedHosts = new Map(this.removedHosts);
    next.closed = this.closed;
    return next;
  }

  private async checkSigner(entry: Entry, verifySignature: boolean): Promise<void> {
    if (entry.body.kind === "recover") {
      // The one thing the recovery key signs, and no device signs it.
      if (entry.signer !== hexEncode(await sha256(hexDecode(this.recoveryKey)))) {
        throw new TrustError("unknown_signer");
      }
      if (verifySignature) await checkSignature(entry, this.recoveryKey);
      return;
    }
    const device = this.device(entry.signer);
    if (!device) throw new TrustError("unknown_signer");
    // Signing out needs no right: a device takes away itself and what it set up.
    const { body } = entry;
    const leaves =
      (body.kind === "remove_device" && body.device === entry.signer) ||
      (body.kind === "remove_host" && this.host(body.computerId)?.app === entry.signer);
    if (!device.mayApprove && !leaves) throw new TrustError("not_allowed");
    if (verifySignature) await checkSignature(entry, device.signKey);
  }

  private apply(entry: Entry): void {
    const body = entry.body;
    switch (body.kind) {
      case "start":
        throw new TrustError("not_next");
      case "device":
        if (body.replaces !== null) this.removeDevice(body.replaces);
        this.addDevice(body.device, body.mayApprove, entry.at, entry.signer);
        return;
      case "host":
        this.addHost(body.host, entry.at);
        return;
      case "right": {
        const device = this.device(body.device);
        if (!device) throw new TrustError("unknown_target");
        if (device.mayApprove === body.mayApprove) throw new TrustError("no_change");
        device.mayApprove = body.mayApprove;
        return;
      }
      case "remove_device":
        this.removeDevice(body.device);
        return;
      case "remove_host":
        if (!this.host(body.computerId)) throw new TrustError("unknown_target");
        this.hosts = this.hosts.filter((host) => host.computerId !== body.computerId);
        this.removedHosts.set(body.computerId, body.stopAgents);
        return;
      case "recovery":
        this.setRecoveryKey(body.recoveryKey);
        return;
      case "recover":
        for (const device of body.removes) this.removeDevice(device);
        this.setRecoveryKey(body.recoveryKey);
        this.addDevice(body.device, true, entry.at, null);
        return;
      case "close":
        this.closed = body.stopAgents;
    }
  }

  private useKey(key: Hex): void {
    if (this.used.has(key)) throw new TrustError("used_before");
    this.used.add(key);
  }

  private setRecoveryKey(key: Hex): void {
    this.useKey(key);
    this.recoveryKey = key;
  }

  private addDevice(
    record: DeviceRecord,
    mayApprove: boolean,
    addedAt: number,
    addedBy: Hex | null,
  ): void {
    this.useKey(record.signKey);
    this.useKey(record.agreeKey);
    this.devices.push({ ...record, mayApprove, addedAt, addedBy });
  }

  private removeDevice(id: Hex): void {
    if (!this.device(id)) throw new TrustError("unknown_target");
    this.devices = this.devices.filter((device) => device.id !== id);
  }

  /** A server that is here already moves: its new entry takes the place of the old one. */
  private addHost(record: HostRecord, addedAt: number): void {
    if (record.app !== null && !this.device(record.app)) throw new TrustError("unknown_target");
    const known = this.hosts.find(
      (host) =>
        host.serverId === record.serverId &&
        host.computerId === record.computerId &&
        host.hostKey === record.hostKey &&
        host.epoch === record.epoch,
    );
    if (known) return this.changeHost(known, record);
    const last = this.epochs.get(record.serverId);
    // A list that begins again does not know the epochs of the one before, so the first may be
    // any but 0.
    const right = last === undefined ? record.epoch >= 1 : record.epoch === last + 1;
    if (!right) throw new TrustError("wrong_epoch");
    this.useKey(record.hostKey);
    if (this.computers.has(record.computerId)) throw new TrustError("used_before");
    this.computers.add(record.computerId);
    this.epochs.set(record.serverId, record.epoch);
    this.hosts = this.hosts.filter((host) => host.serverId !== record.serverId);
    this.hosts.push({ ...record, addedAt });
  }

  /**
   * The same computer, named again: an app joins a zerohead that was there before it, and both are
   * one installation from then on. An app that is still in the list keeps what it set up.
   */
  private changeHost(known: TrustHost, record: HostRecord): void {
    if (known.app === record.app && known.name === record.name && known.platform === record.platform) {
      throw new TrustError("no_change");
    }
    if (known.app !== record.app && known.app !== null && this.device(known.app)) {
      throw new TrustError("not_allowed");
    }
    this.hosts = this.hosts.map((host) => (host === known ? { ...record, addedAt: known.addedAt } : host));
  }
}
