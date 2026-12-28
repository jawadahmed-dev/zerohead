import type { AdapterKind } from "../api/types";
import { ADAPTER_LABELS } from "./format";

/** Maximum compressed `.zerohead.tar.gz` size allowed over WebSocket / Connect upload. */
export const MAX_ARCHIVE_UPLOAD_BYTES = 1_400_000;

export function bytesToBase64(bytes: Uint8Array): string {
  const chunk = 0x8000;
  let binary = "";
  for (let i = 0; i < bytes.length; i += chunk) {
    const slice = bytes.subarray(i, i + chunk);
    binary += String.fromCharCode(...slice);
  }
  return btoa(binary);
}

export function base64ToBytes(b64: string): Uint8Array {
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

/** A tool a newer computer has keeps its own word. */
export function adapterDisplayName(adapter: string): string {
  return Object.hasOwn(ADAPTER_LABELS, adapter) ? ADAPTER_LABELS[adapter as AdapterKind] : adapter;
}
