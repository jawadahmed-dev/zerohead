import { afterEach, describe, expect, it, vi } from "vitest";
import { DeviceRequestError } from "./device";

const storage = vi.hoisted(() => ({ deleted: 0 }));
vi.mock("./device", async (original) => ({
  ...(await original<typeof import("./device")>()),
  deleteDeviceStorage: async () => {
    storage.deleted += 1;
  },
}));

import {
  confirmMarketing,
  forgetDevice,
  getAccount,
  getMarketing,
  listDevices,
  removePushSubscription,
  renameComputer,
  resendMarketingConfirmation,
  setMarketing,
  signIn,
  signOut,
  signUp,
  vapidPublicKey,
} from "./service";

function respond(status: number, body: unknown) {
  return vi.spyOn(globalThis, "fetch").mockResolvedValue(
    new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } }),
  );
}

afterEach(() => {
  vi.restoreAllMocks();
  storage.deleted = 0;
});

describe("the account calls", () => {
  it("send the credentials only to the service's own routes, with the cookie and nothing stored", async () => {
    const spy = respond(200, { token: "t" });
    await signIn("a@b.co", "pw-12345678");
    await signUp("Ann", "a@b.co", "pw-12345678");
    await signOut();
    expect(spy.mock.calls.map(([url]) => url)).toEqual([
      "/api/auth/sign-in/email",
      "/api/auth/sign-up/email",
      "/api/auth/sign-out",
    ]);
    for (const [, init] of spy.mock.calls) {
      expect(init?.credentials).toBe("same-origin");
      expect(init?.cache).toBe("no-store");
    }
    expect(JSON.parse(spy.mock.calls[1]![1]!.body as string)).toEqual({ name: "Ann", email: "a@b.co", password: "pw-12345678" });
    // The session lives in the service's cookie: this code never has it, so it cannot keep it.
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });

  it("a sign-up says it wants email only when the box was ticked", async () => {
    const spy = respond(200, { token: "t" });
    await signUp("Ann", "a@b.co", "pw-12345678", false);
    await signUp("Ann", "a@b.co", "pw-12345678", true);
    expect(JSON.parse(spy.mock.calls[0]![1]!.body as string)).not.toHaveProperty("marketing_opt_in");
    expect(JSON.parse(spy.mock.calls[1]![1]!.body as string)).toMatchObject({ marketing_opt_in: true });
  });

  it("the choice about email is read and changed on the account's own routes", async () => {
    const marketing = { status: "pending", changed_at: 5, can_send: true };
    // One answer for each call: a body can be read once.
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockImplementation(async () => Response.json({ marketing, confirmation: "sent", result: "confirmed" }));
    expect(await getMarketing()).toEqual(marketing);
    expect(await setMarketing(true)).toEqual({ marketing, confirmation: "sent" });
    expect(await resendMarketingConfirmation()).toEqual({ marketing, confirmation: "sent" });
    // The link's token is its own proof: the call needs no session, and says only the token.
    expect(await confirmMarketing("tok")).toBe("confirmed");
    expect(spy.mock.calls.map(([url, init]) => `${init?.method} ${String(url)}`)).toEqual([
      "GET /v1/me/marketing",
      "PUT /v1/me/marketing",
      "POST /v1/me/marketing/resend",
      "POST /v1/marketing/confirm",
    ]);
    expect(JSON.parse(spy.mock.calls[1]![1]!.body as string)).toEqual({ opt_in: true });
    expect(JSON.parse(spy.mock.calls[3]![1]!.body as string)).toEqual({ token: "tok" });
  });

  it("reads the service's two error shapes", async () => {
    respond(401, { message: "Invalid email or password", code: "INVALID_EMAIL_OR_PASSWORD" });
    await expect(signIn("a@b.co", "x")).rejects.toMatchObject({ status: 401, code: "INVALID_EMAIL_OR_PASSWORD" });
    respond(403, { error: { code: "plan_limit_exceeded", message: "Your free plan allows at most 1 device(s)" } });
    await expect(signIn("a@b.co", "x")).rejects.toMatchObject({ status: 403, code: "plan_limit_exceeded" });
    respond(502, "not json");
    await expect(signIn("a@b.co", "x")).rejects.toBeInstanceOf(DeviceRequestError);
  });

  it("sends what was typed as JSON, and no body where there is none", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async () => Response.json({ devices: [] }));
    await signIn("a@b.co", "pw-12345678");
    await listDevices();
    const [asked, read] = spy.mock.calls.map(([, init]) => init!);
    expect(JSON.parse(asked!.body as string)).toEqual({ email: "a@b.co", password: "pw-12345678" });
    expect(asked!.headers).toEqual({ "content-type": "application/json" });
    expect([read!.body, read!.headers]).toEqual([undefined, undefined]);
  });

  it("always has words for a failure", async () => {
    const says = async (status: number, body: unknown) => {
      respond(status, body);
      return signIn("a@b.co", "x").catch((error: DeviceRequestError) => [error.code, error.message]);
    };
    expect(await says(403, { error: { code: "limit", message: "One device only." } })).toEqual(["limit", "One device only."]);
    expect(await says(401, { code: "WRONG", message: "Wrong password." })).toEqual(["WRONG", "Wrong password."]);
    for (const body of [null, {}, { error: {} }, { error: { code: 4, message: ["x"] } }]) {
      expect(await says(502, body)).toEqual(["request_failed", "The service answered 502."]);
    }
  });

  it("takes a token of the wrong shape for a link that does not work, and no other failure", async () => {
    respond(400, { error: { code: "invalid", message: "x" } });
    expect(await confirmMarketing("tok")).toBe("not_valid");
    respond(500, { error: { code: "internal_error", message: "x" } });
    await expect(confirmMarketing("tok")).rejects.toMatchObject({ status: 500 });
  });

  it("is done when there was no push subscription to remove, but not when the service failed", async () => {
    const spy = respond(404, { error: { code: "not_found", message: "x" } });
    await expect(removePushSubscription("d/1")).resolves.toBeUndefined();
    expect([spy.mock.calls[0]![1]!.method, spy.mock.calls[0]![0]]).toEqual(["DELETE", "/v1/devices/d%2F1/push-subscription"]);
    respond(500, { error: { code: "internal_error", message: "x" } });
    await expect(removePushSubscription("d1")).rejects.toMatchObject({ status: 500 });
  });

  it("names a computer and reads the push key", async () => {
    const spy = respond(200, { computer: { id: "c/1", name: "Studio" } });
    expect((await renameComputer("c/1", "Studio")).name).toBe("Studio");
    const [url, init] = spy.mock.calls[0]!;
    expect([init!.method, url, JSON.parse(init!.body as string)]).toEqual(["PATCH", "/v1/computers/c%2F1", { name: "Studio" }]);
    respond(200, { vapid_public_key: "BK" });
    expect(await vapidPublicKey()).toBe("BK");
  });

  it("no session is `null`, not an error, and not a failed request; any other failure is", async () => {
    const none = respond(200, null);
    expect(await getAccount()).toBeNull();
    expect(none.mock.calls.map(([url]) => url)).toEqual(["/api/auth/get-session"]);
    // The session ended between the two calls.
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: "u" } })))
      .mockResolvedValueOnce(new Response(JSON.stringify({ error: { code: "unauthenticated", message: "x" } }), { status: 401 }));
    expect(await getAccount()).toBeNull();
    respond(500, { error: { code: "internal_error", message: "x" } });
    await expect(getAccount()).rejects.toMatchObject({ status: 500 });
    vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: "u" } })))
      .mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: "u", email: "e", name: "n" }, plan: {}, usage: {} })));
    expect((await getAccount())?.user.id).toBe("u");
  });
});

describe("forgetting a device", () => {
  it("removes the registration first, then the key", async () => {
    const spy = respond(200, { removed: true });
    await forgetDevice("dev-1");
    expect(spy.mock.calls[0]![0]).toBe("/v1/devices/dev-1");
    expect(spy.mock.calls[0]![1]?.method).toBe("DELETE");
    expect(storage.deleted).toBe(1);
  });

  it("keeps the key when the service could not remove the device, so it can be removed later", async () => {
    respond(500, { error: { code: "internal_error", message: "x" } });
    await expect(forgetDevice("dev-1")).rejects.toMatchObject({ status: 500 });
    expect(storage.deleted).toBe(0);
  });

  it("removes the key when the device is already gone at the service, or the session ended", async () => {
    respond(404, { error: { code: "device_not_found", message: "x" } });
    await forgetDevice("dev-1");
    respond(401, { error: { code: "unauthenticated", message: "x" } });
    await forgetDevice("dev-1");
    expect(storage.deleted).toBe(2);
  });

  it("with no registration, removes the key only", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    await forgetDevice(null);
    expect(spy).not.toHaveBeenCalled();
    expect(storage.deleted).toBe(1);
  });
});

describe("forgetting a device paired with a code", () => {
  it("removes it with its own credential, not an account's route, then deletes the key", async () => {
    const spy = respond(200, { removed: true });
    await forgetDevice("dev-p", true);
    expect(spy.mock.calls.map(([url, init]) => `${init?.method} ${url}`)).toEqual(["DELETE /v1/devices/me"]);
    expect(storage.deleted).toBe(1);
  });

  it("deletes the key even when the service no longer knows the device", async () => {
    respond(401, { error: { code: "unauthenticated", message: "no" } });
    await forgetDevice("dev-p", true);
    expect(storage.deleted).toBe(1);
  });
});
