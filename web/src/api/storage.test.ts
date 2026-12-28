import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fetchHealth, pairDevice } from "./http";
import {
  clearStoredActiveComputer,
  clearStoredCredentials,
  clearStoredRemoteCompanyId,
  getDefaultDeviceName,
  getStoredActiveComputer,
  getStoredCompanyId,
  getStoredDeviceId,
  getStoredToken,
  setStoredActiveComputer,
  setStoredCompanyId,
  setStoredCredentials,
} from "./storage";

beforeEach(() => localStorage.clear());
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("what the browser keeps", () => {
  it("takes out the whole sign-in", () => {
    setStoredCredentials("token", "d1");
    expect([getStoredToken(), getStoredDeviceId()]).toEqual(["token", "d1"]);
    clearStoredCredentials();
    expect(localStorage.length).toBe(0);
  });

  it("keeps one company for each computer", () => {
    setStoredCompanyId("here");
    setStoredCompanyId("there", "r1");
    expect([getStoredCompanyId(), getStoredCompanyId(null), getStoredCompanyId("r1"), getStoredCompanyId("r2")]).toEqual(["here", "here", "there", null]);
    clearStoredRemoteCompanyId("r1");
    expect([getStoredCompanyId(), getStoredCompanyId("r1")]).toEqual(["here", null]);
    setStoredCompanyId(null);
    expect(getStoredCompanyId()).toBeNull();
  });

  it("means this computer when it names none", () => {
    expect(getStoredActiveComputer()).toBeNull();
    setStoredActiveComputer("r1");
    expect(getStoredActiveComputer()).toBe("r1");
    setStoredActiveComputer(null);
    expect(getStoredActiveComputer()).toBeNull();
    setStoredActiveComputer("r1");
    clearStoredActiveComputer();
    expect(getStoredActiveComputer()).toBeNull();
  });

  it("goes on without storage", () => {
    for (const method of ["getItem", "setItem", "removeItem"] as const) {
      vi.spyOn(Storage.prototype, method).mockImplementation(() => {
        throw new DOMException("off", "SecurityError");
      });
    }
    expect(() => setStoredCredentials("token", "d1")).not.toThrow();
    expect(() => clearStoredCredentials()).not.toThrow();
    expect(getStoredToken()).toBeNull();
  });
});

it.each([
  ["Edge on Windows", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36 Edg/140.0"],
  ["Chrome on Android", "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"],
  ["Chrome on Mac", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"],
  ["Firefox on Linux", "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0"],
  ["Safari on iPhone", "Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/19.0 Mobile Safari/604.1"],
  ["Safari on iPad", "Mozilla/5.0 (iPad; CPU OS 19_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/19.0 Safari/604.1"],
  ["Browser", "curl/8"],
])("names this device %s", (name, userAgent) => {
  vi.stubGlobal("navigator", { userAgent });
  expect(getDefaultDeviceName()).toBe(name);
});

describe("the two calls without a socket", () => {
  const answer = (body: unknown, status = 200) => {
    const fetch = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(typeof body === "string" ? body : JSON.stringify(body), { status }),
    );
    vi.stubGlobal("fetch", fetch);
    return fetch;
  };

  it("pairs with the code", async () => {
    const fetch = answer({ token: "t" });
    expect(await pairDevice({ code: "123", name: "Phone" } as never)).toEqual({ token: "t" });
    const [url, init] = fetch.mock.calls[0]!;
    expect([url, init!.method, JSON.parse(String(init!.body))]).toEqual(["/api/pair", "POST", { code: "123", name: "Phone" }]);
  });

  it("passes on what the computer says, and has words when it says nothing", async () => {
    answer({ error: { code: "invalid", message: "That code is used." } }, 400);
    await expect(pairDevice({} as never)).rejects.toMatchObject({ code: "invalid", message: "That code is used." });
    for (const body of ["<html>", {}, { error: { code: 7, message: "x" } }, { error: { code: "x" } }]) {
      answer(body, 502);
      await expect(fetchHealth()).rejects.toMatchObject({ code: "internal", message: "Request failed with status 502" });
    }
    answer("", 401);
    await expect(fetchHealth()).rejects.toMatchObject({ code: "unauthenticated" });
    answer({ version: "1" });
    expect(await fetchHealth()).toEqual({ version: "1" });
  });
});
