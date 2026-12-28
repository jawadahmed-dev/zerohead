import { describe, expect, it } from "vitest";
import { base64UrlDecode, base64UrlEncode, bytesEqual } from "../../device/bytes.js";

describe("base64url", () => {
  it.each([
    [[], ""],
    [[1], "AQ"],
    [[1, 2], "AQI"],
    [[1, 2, 3], "AQID"],
    [[0xfb, 0xff, 0xbf], "-_-_"],
  ])("encodes %j without padding", (bytes, encoded) => {
    expect(base64UrlEncode(new Uint8Array(bytes))).toBe(encoded);
    if (encoded) expect(Array.from(base64UrlDecode(encoded))).toEqual(bytes);
  });

  it("keeps every byte of a value that is encoded in more than one piece", () => {
    const bytes = Uint8Array.from({ length: 0x8000 * 2 + 5 }, (_, i) => i % 251);
    expect(base64UrlEncode(bytes)).toBe(Buffer.from(bytes).toString("base64url"));
    expect(base64UrlDecode(base64UrlEncode(bytes))).toEqual(bytes);
  });

  // `atob` skips white space and accepts padding and the other alphabet, so it refuses none of these.
  it.each([
    ["nothing", ""],
    ["padding", "AQ=="],
    ["a space inside", "AQ ID"],
    ["a space before", " AQID"],
    ["a line end after", "AQID\n"],
    ["the plain base64 alphabet", "+/+/"],
    ["a length no value has", "AQIDA"],
  ])("refuses %s", (_name, input) => {
    expect(() => base64UrlDecode(input)).toThrow("invalid base64url");
  });
});

describe("bytesEqual", () => {
  it("is false for a value that only starts like the other", () => {
    const short = new Uint8Array([1, 2]);
    const long = new Uint8Array([1, 2, 3]);
    expect(bytesEqual(short, long)).toBe(false);
    expect(bytesEqual(long, short)).toBe(false);
    expect(bytesEqual(new Uint8Array(), short)).toBe(false);
  });

  it("looks at every byte", () => {
    expect(bytesEqual(new Uint8Array([1, 2, 3]), new Uint8Array([1, 2, 3]))).toBe(true);
    for (const other of [[0, 2, 3], [1, 0, 3], [1, 2, 0]]) {
      expect(bytesEqual(new Uint8Array([1, 2, 3]), new Uint8Array(other))).toBe(false);
    }
  });
});
