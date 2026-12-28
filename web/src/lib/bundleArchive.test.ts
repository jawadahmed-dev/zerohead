import { expect, it } from "vitest";
import { adapterDisplayName, base64ToBytes, bytesToBase64 } from "./bundleArchive";
import { ADAPTER_LABELS } from "./format";

it("carries every byte of an archive that is encoded in more than one piece", () => {
  const bytes = Uint8Array.from({ length: 0x8000 * 2 + 1 }, (_, i) => i % 256);
  const back = base64ToBytes(bytesToBase64(bytes));
  expect(back).toHaveLength(bytes.length);
  expect(back.every((byte, i) => byte === bytes[i])).toBe(true);
  expect(bytesToBase64(new Uint8Array([0, 255, 62]))).toBe("AP8+");
  expect(bytesToBase64(new Uint8Array())).toBe("");
});

it("names every tool as the rest of the app does", () => {
  for (const [adapter, label] of Object.entries(ADAPTER_LABELS)) expect(adapterDisplayName(adapter)).toBe(label);
  expect(adapterDisplayName("a_later_tool")).toBe("a_later_tool");
});
