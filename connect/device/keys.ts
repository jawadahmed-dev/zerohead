/** The device's long-lived key pair. `privateKey` is never extractable. */
export interface DeviceKeyPair {
  publicKey: CryptoKey;
  privateKey: CryptoKey;
}

/** Where the device key pair is kept. */
export interface KeyStore {
  load(): Promise<DeviceKeyPair | null>;
  save(pair: DeviceKeyPair): Promise<void>;
}

/** Where the device remembers each computer's public key (PROTOCOL.md §9). */
export interface ComputerPinStore {
  get(computerId: string): Promise<Uint8Array | null>;
  pin(computerId: string, publicKey: Uint8Array): Promise<void>;
}

/** P-256 ECDH key pair with a non-extractable private key (PROTOCOL.md §7.1). */
export async function createDeviceKeyPair(): Promise<DeviceKeyPair> {
  const pair = (await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, false, [
    "deriveBits",
  ])) as CryptoKeyPair;
  return { publicKey: pair.publicKey, privateKey: pair.privateKey };
}

/** The 65-byte uncompressed SEC1 form the service and the computer expect. */
export async function exportPublicKey(key: CryptoKey): Promise<Uint8Array<ArrayBuffer>> {
  const raw = new Uint8Array((await crypto.subtle.exportKey("raw", key)) as ArrayBuffer);
  if (raw.byteLength !== 65 || raw[0] !== 0x04) {
    throw new Error("expected an uncompressed P-256 public key");
  }
  return raw;
}

/** Nothing in the interoperability fixture survives the process. */
export class MemoryKeyStore implements KeyStore {
  private pair: DeviceKeyPair | null = null;

  async load(): Promise<DeviceKeyPair | null> {
    return this.pair;
  }

  async save(pair: DeviceKeyPair): Promise<void> {
    this.pair = pair;
  }
}

export class MemoryPinStore implements ComputerPinStore {
  private readonly pins = new Map<string, Uint8Array>();

  async get(computerId: string): Promise<Uint8Array | null> {
    return this.pins.get(computerId) ?? null;
  }

  async pin(computerId: string, publicKey: Uint8Array): Promise<void> {
    this.pins.set(computerId, publicKey.slice());
  }
}
