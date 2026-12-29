/**
 * One entry of the trust list as bytes (PROTOCOL.md §17.2). The rules are those of
 * `crates/trust`, and `protocol/vectors/trust-list.json` holds both to the same answers.
 */
import { hexEncode, sha256, toArrayBuffer } from "../crypto/encoding.js";

export type Refusal =
  | "malformed"
  | "newer_version"
  | "not_a_start"
  | "closed"
  | "not_next"
  | "branch"
  | "unknown_signer"
  | "not_allowed"
  | "bad_signature"
  | "unknown_target"
  | "used_before"
  | "wrong_epoch"
  | "no_change"
  | "too_many_trusted"
  | "none_trusted";

export class TrustError extends Error {
  constructor(readonly refusal: Refusal) {
    super(`trust list: ${refusal}`);
  }
}

/** Keys and hashes are lowercase hex here, so that they can be compared and used as map keys. */
export type Hex = string;

export interface DeviceRecord {
  id: Hex;
  signKey: Hex;
  agreeKey: Hex;
  name: string;
  platform: string;
}

export interface HostRecord {
  serverId: string;
  hostKey: Hex;
  computerId: string;
  epoch: number;
  name: string;
  platform: string;
  app: Hex | null;
}

export type Body =
  | { kind: "start"; accountId: string; service: string; device: DeviceRecord; recoveryKey: Hex }
  | { kind: "device"; device: DeviceRecord; mayApprove: boolean; replaces: Hex | null }
  | { kind: "host"; host: HostRecord }
  | { kind: "right"; device: Hex; mayApprove: boolean }
  | { kind: "remove_device"; device: Hex }
  | { kind: "remove_host"; computerId: string; stopAgents: boolean }
  | { kind: "recovery"; recoveryKey: Hex }
  | { kind: "recover"; device: DeviceRecord; removes: Hex[]; recoveryKey: Hex }
  | { kind: "close"; stopAgents: boolean };

export interface Entry {
  number: number;
  previous: Hex;
  at: number;
  signer: Hex;
  body: Body;
  /** Of what was signed, without the signature, which can be written in two ways. */
  hash: Hex;
  message: Uint8Array;
  signature: Uint8Array;
}

const LABEL = new TextEncoder().encode("zerohead-trust-v1\0");
const VERSION = 1;
const SIGNATURE = 64;
const MAX_ENTRY = 8192;
const MAX_TEXT = 128;
const MAX_OFFER = 2048;

export async function parseEntry(bytes: Uint8Array): Promise<Entry> {
  if (bytes.length > MAX_ENTRY || bytes.length <= SIGNATURE) throw new TrustError("malformed");
  const payload = bytes.subarray(0, bytes.length - SIGNATURE);
  if (payload[0] === 0) throw new TrustError("malformed");
  if (payload[0]! > VERSION) throw new TrustError("newer_version");
  const input = new Reader(payload.subarray(1));
  const kind = input.byte();
  const number = input.u32();
  const previous = input.hex(32);
  const at = input.u32() * 2 ** 32 + input.u32();
  if (at > Number.MAX_SAFE_INTEGER) throw new TrustError("malformed");
  const signer = input.hex(32);
  const body = await readBody(kind, input);
  input.end();
  const message = new Uint8Array(LABEL.length + payload.length);
  message.set(LABEL);
  message.set(payload, LABEL.length);
  return {
    number,
    previous,
    at,
    signer,
    body,
    hash: hexEncode(await sha256(message)),
    message,
    signature: bytes.subarray(bytes.length - SIGNATURE),
  };
}

async function readBody(kind: number, input: Reader): Promise<Body> {
  switch (kind) {
    case 1:
      return {
        kind: "start",
        accountId: input.ascii(),
        service: input.ascii(),
        device: await input.device(),
        recoveryKey: await input.point(),
      };
    case 2:
      return {
        kind: "device",
        device: await input.device(),
        mayApprove: input.flag(),
        replaces: input.optional(),
      };
    case 3:
      return { kind: "host", host: await input.host() };
    case 4:
      return { kind: "right", device: input.hex(32), mayApprove: input.flag() };
    case 5:
      switch (input.byte()) {
        case 1:
          return { kind: "remove_device", device: input.hex(32) };
        case 2:
          return { kind: "remove_host", computerId: input.ascii(), stopAgents: input.flag() };
        default:
          throw new TrustError("malformed");
      }
    case 6:
      return { kind: "recovery", recoveryKey: await input.point() };
    case 7: {
      const device = await input.device();
      const removes = Array.from({ length: input.byte() }, () => input.hex(32));
      return { kind: "recover", device, removes, recoveryKey: await input.point() };
    }
    case 8:
      return { kind: "close", stopAgents: input.flag() };
    default:
      throw new TrustError("malformed");
  }
}

export async function checkSignature(entry: Entry, signKey: Hex): Promise<void> {
  const raw = Uint8Array.from(signKey.match(/../g)!, (pair) => Number.parseInt(pair, 16));
  let good = false;
  try {
    const key = await crypto.subtle.importKey(
      "raw",
      raw,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"],
    );
    good = await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      toArrayBuffer(entry.signature),
      toArrayBuffer(entry.message),
    );
  } catch {
    // A runtime may throw for numbers that can be no signature. That is a wrong one, too.
  }
  if (!good) throw new TrustError("bad_signature");
}

/** What asks to be let in (§17.5): an app, a zerohead, or both. */
export interface Offer {
  device: DeviceRecord | null;
  host: HostRecord | null;
}

export async function parseOffer(bytes: Uint8Array): Promise<Offer> {
  if (bytes.length > MAX_OFFER) throw new TrustError("malformed");
  const input = new Reader(bytes);
  const version = input.byte();
  if (version === 0) throw new TrustError("malformed");
  if (version > VERSION) throw new TrustError("newer_version");
  const device = input.flag() ? await input.device() : null;
  const host = input.flag() ? await input.host() : null;
  input.end();
  if (!device && !host) throw new TrustError("malformed");
  return { device, host };
}

/** What a new device sends before anything else, so that it cannot choose its keys later. */
export async function commitment(offer: Uint8Array, random: Uint8Array): Promise<Hex> {
  if (random.length !== 32) throw new TrustError("malformed");
  const label = new TextEncoder().encode("zerohead-approve-v1-commit\0");
  const all = new Uint8Array(label.length + random.length + offer.length);
  all.set(label);
  all.set(random, label.length);
  all.set(offer, label.length + random.length);
  return hexEncode(await sha256(all));
}

class Reader {
  private at = 0;

  constructor(private readonly bytes: Uint8Array) {}

  private take(count: number): Uint8Array {
    const end = this.at + count;
    if (end > this.bytes.length) throw new TrustError("malformed");
    const taken = this.bytes.subarray(this.at, end);
    this.at = end;
    return taken;
  }

  end(): void {
    if (this.at !== this.bytes.length) throw new TrustError("malformed");
  }

  byte(): number {
    return this.take(1)[0]!;
  }

  u32(): number {
    const four = this.take(4);
    return new DataView(four.buffer, four.byteOffset, 4).getUint32(0);
  }

  hex(count: number): Hex {
    return hexEncode(this.take(count));
  }

  flag(): boolean {
    const value = this.byte();
    if (value > 1) throw new TrustError("malformed");
    return value === 1;
  }

  optional(): Hex | null {
    return this.flag() ? this.hex(32) : null;
  }

  /** 1 to 128 bytes of UTF-8 with no control characters. */
  text(): string {
    const length = this.byte() * 256 + this.byte();
    if (length === 0 || length > MAX_TEXT) throw new TrustError("malformed");
    let text: string;
    try {
      text = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(this.take(length));
    } catch {
      throw new TrustError("malformed");
    }
    if (/\p{Cc}/u.test(text)) throw new TrustError("malformed");
    return text;
  }

  ascii(): string {
    const text = this.text();
    if (!/^[!-~]+$/.test(text)) throw new TrustError("malformed");
    return text;
  }

  async point(): Promise<Hex> {
    const raw = this.take(65);
    if (raw[0] !== 4) throw new TrustError("malformed");
    try {
      await crypto.subtle.importKey(
        "raw",
        toArrayBuffer(raw),
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["verify"],
      );
    } catch {
      throw new TrustError("malformed");
    }
    return hexEncode(raw);
  }

  async device(): Promise<DeviceRecord> {
    const signKey = await this.point();
    const id = hexEncode(await sha256(this.bytes.subarray(this.at - 65, this.at)));
    return {
      id,
      signKey,
      agreeKey: await this.point(),
      name: this.text(),
      platform: this.ascii(),
    };
  }

  async host(): Promise<HostRecord> {
    return {
      serverId: this.ascii(),
      hostKey: await this.point(),
      computerId: this.ascii(),
      epoch: this.u32(),
      name: this.text(),
      platform: this.ascii(),
      app: this.optional(),
    };
  }
}
