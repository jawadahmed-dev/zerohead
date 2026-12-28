import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { FakeWebSocket, SAMPLE_DEVICE } from "../test/fakeSocket";
import type { RemoteId } from "./types";
import { defaultWebSocketUrl, ZeroheadClient } from "./ws";

// What happens around a connection: signing out, taking a request back, a computer that stops
// answering, and an old socket that speaks after it was replaced. A request that was not sent must
// say so, and one that may have been applied must never be sent again.

const LOST_UNSENT = "Connection lost before request was sent. Your request was not sent.";
const STATUS = { server: { version: "9.9.9", api_level: 999, min_client: 0 } };

let sockets: FakeWebSocket[];
beforeEach(() => {
  vi.useFakeTimers();
  sockets = [];
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

type Options = NonNullable<ConstructorParameters<typeof ZeroheadClient>[0]>;
function create(overrides: Options = {}) {
  return new ZeroheadClient({
    url: "ws://localhost:4747/ws",
    baseReconnectMs: 100,
    maxReconnectMs: 800,
    requestTimeoutMs: 1_000,
    livenessTimeoutMs: 300,
    stableConnectionMs: 5_000,
    jitterRatio: 0,
    createSocket: () => {
      const ws = new FakeWebSocket();
      sockets.push(ws);
      return ws;
    },
    ...overrides,
  });
}
const relay: Options = { url: "https://connect.test", relay: { deviceId: "own", maxInFlight: 2 } };
const settle = () => vi.advanceTimersByTimeAsync(0);
const newest = () => sockets[sockets.length - 1]!;
const methods = (ws: FakeWebSocket) => ws.sent.map((frame) => frame.method);

async function login(ws = newest()) {
  ws.triggerOpen();
  ws.replyOk(ws.sent[0]!.id, { device: SAMPLE_DEVICE });
  await settle();
}
async function verify(ws = newest()) {
  ws.triggerOpen();
  ws.replyOk(ws.sent[0]!.id, STATUS);
  ws.replyOk(ws.sent[1]!.id, { devices: [] });
  await settle();
}
async function connected(overrides: Options = {}) {
  const client = create(overrides);
  client.connect("tok");
  await login();
  return client;
}
async function relayed(overrides: Options = {}) {
  const client = create({ ...relay, ...overrides });
  client.connectRelay();
  await verify();
  return client;
}
/** What a request ended with, without leaving a rejection unhandled. */
function outcome(promise: Promise<unknown>) {
  const seen: { value?: unknown; error?: { code: string; message: string } } = {};
  promise.then(
    (value) => (seen.value = value),
    (error) => (seen.error = { code: error.code, message: error.message }),
  );
  return seen;
}

describe("where it connects", () => {
  it("is the page's own address, secure when the page is, and the local server without a page", () => {
    vi.stubGlobal("window", undefined);
    expect(defaultWebSocketUrl()).toBe("ws://127.0.0.1:4747/ws");
    vi.stubGlobal("window", { location: { protocol: "http:", host: "box:4747" } });
    expect(defaultWebSocketUrl()).toBe("ws://box:4747/ws");
    expect(new ZeroheadClient().getUrl()).toBe("ws://box:4747/ws");
    vi.stubGlobal("window", { location: { protocol: "https:", host: "box.test" } });
    expect(defaultWebSocketUrl()).toBe("wss://box.test/ws");
    expect(create().getUrl()).toBe("ws://localhost:4747/ws");
  });

  it("starts unpaired and empty, and opens a real socket when it is given no other", () => {
    const made = vi.fn();
    vi.stubGlobal("WebSocket", made);
    const client = new ZeroheadClient({ url: "ws://a/ws" });
    expect(client.getSnapshot()).toEqual({
      state: "unpaired",
      device: null,
      lastError: null,
      reconnectAttempt: 0,
      lastConnectedAt: null,
      problem: null,
      retryAt: null,
      server: null,
      remote: null,
    });
    client.connect("tok");
    expect(made).toHaveBeenCalledWith("ws://a/ws");
  });

  it("refuses to connect through the relay when it was not made for it", () => {
    expect(() => create().connectRelay()).toThrow("This client was not made for the relay.");
    expect(sockets).toHaveLength(0);
  });

  it("makes a client for a remembered computer with the same address and timing", async () => {
    const parent = create();
    expect(parent.getRemoteId()).toBeNull();
    const client = parent.createRemote("remote-1" as RemoteId);
    expect(client.getRemoteId()).toBe("remote-1");
    expect(client.getUrl()).toBe(parent.getUrl());
    client.connect("tok");
    newest().triggerOpen();
    expect(newest().sent[0]!.params).toEqual({ token: "tok", remote_id: "remote-1" });
    newest().triggerClose();
    await vi.advanceTimersByTimeAsync(99);
    expect(sockets).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(sockets).toHaveLength(2);
  });

  it("tries again when the socket cannot even be made", async () => {
    let tries = 0;
    const client = create({
      createSocket: () => {
        tries += 1;
        if (tries === 1) throw new Error("blocked by the browser");
        const ws = new FakeWebSocket();
        sockets.push(ws);
        return ws;
      },
      now: () => 5_000,
    });
    client.connect("tok");
    expect(client.getSnapshot()).toMatchObject({
      state: "reconnecting",
      lastError: "blocked by the browser",
      reconnectAttempt: 1,
      retryAt: 5_100,
    });
    await vi.advanceTimersByTimeAsync(100);
    expect(client.getSnapshot()).toMatchObject({ state: "connecting", retryAt: null });
    await login();
    expect(client.getSnapshot()).toMatchObject({ state: "connected", lastConnectedAt: 5_000 });
  });
});

describe("who hears about it", () => {
  it("tells each listener until it leaves", async () => {
    const client = create();
    const heard = { state: vi.fn(), event: vi.fn(), install: vi.fn(), reconnect: vi.fn(), unknown: vi.fn() };
    const leave = [
      client.onStateChange(heard.state),
      client.onEvent(heard.event),
      client.onInstallEvent(heard.install),
      client.onReconnect(heard.reconnect),
      client.onOutcomeUnknown(heard.unknown),
    ];
    const everything = async () => {
      newest().triggerMessage({ seq: 1, event: "x", company_id: "c1", data: {} });
      newest().triggerMessage({ seq: 2, event: "connect.changed", data: {} });
      outcome(client.rpc("tasks.create", {} as never));
      await vi.advanceTimersByTimeAsync(1_000);
      client.reconnectNow();
      await login();
    };
    client.connect("tok");
    expect(heard.state.mock.calls[0]![0]).toMatchObject({ state: "connecting" });
    await login();
    expect(heard.reconnect).not.toHaveBeenCalled();
    await everything();
    for (const [name, listener] of Object.entries(heard)) expect(listener, name).toHaveBeenCalled();
    expect(heard.event).toHaveBeenCalledTimes(1);
    expect(heard.install).toHaveBeenCalledTimes(1);

    for (const stop of leave) stop();
    for (const listener of Object.values(heard)) listener.mockClear();
    await everything();
    for (const [name, listener] of Object.entries(heard)) expect(listener, name).not.toHaveBeenCalled();
  });

  it("does not take half an envelope for an event or an answer", async () => {
    const client = await connected();
    const event = vi.fn();
    client.onEvent(event);
    client.onInstallEvent(event);
    const list = outcome(client.rpc("companies.list"));
    const id = newest().sent[1]!.id;
    for (const half of [{ event: "x", company_id: "c1" }, { seq: 4, company_id: "c1" }, { id }, { ok: true }, null, 3]) {
      newest().triggerMessage(half);
    }
    newest().onmessage?.({ data: new ArrayBuffer(2) });
    await settle();
    expect(event).not.toHaveBeenCalled();
    expect(list).toEqual({});
    newest().replyOk(id, "here");
    await settle();
    expect(list.value).toBe("here");
  });
});

describe("signing out and disconnecting", () => {
  it("signing out ends every request, forgets the device and its companies, and never connects by itself", async () => {
    const client = await connected();
    client.subscribeCompany("c1" as never);
    const first = newest();
    const sent = outcome(client.rpc("companies.list"));
    client.disconnect("unpaired");
    const error = { code: "unauthenticated", message: "Device is not paired." };
    await settle();
    expect(first.closed).toBe(true);
    expect(sent.error).toEqual(error);
    expect(client.getSnapshot()).toMatchObject({ state: "unpaired", device: null, lastError: null });
    expect(outcome(client.rpc("companies.list"))).toEqual({});
    await expect(client.rpc("companies.list")).rejects.toMatchObject(error);

    client.reconnectNow();
    await expect(client.checkLiveness()).resolves.toBe(false);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sockets).toHaveLength(1);

    // The next person to pair hears of no reconnect, and the last one's companies are gone.
    const reconnected = vi.fn();
    client.onReconnect(reconnected);
    client.connect("other");
    await login();
    expect(reconnected).not.toHaveBeenCalled();
    expect(methods(newest())).toEqual(["auth.login"]);
    expect(newest().sent[0]!.params).toEqual({ token: "other" });
  });

  it("signing out of the relay lets go of the wish to connect", async () => {
    const client = await relayed();
    client.disconnect("unpaired");
    client.reconnectNow();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sockets).toHaveLength(1);
  });

  it("does not connect through the relay before it is asked to", () => {
    create(relay).reconnectNow();
    expect(sockets).toHaveLength(0);
  });

  it("disconnecting keeps the device, says what happened, and can be undone", async () => {
    const client = await connected();
    client.subscribeCompany("c1" as never);
    const sent = outcome(client.rpc("companies.list"));
    client.disconnect();
    await settle();
    expect(sent.error).toEqual({ code: "internal", message: "Disconnected from server." });
    expect(client.getSnapshot()).toMatchObject({ state: "disconnected", device: SAMPLE_DEVICE });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sockets).toHaveLength(1);
    client.reconnectNow();
    await login();
    expect(methods(newest())).toEqual(["auth.login", "events.subscribe"]);
  });

  it("disconnecting while it waits to try again cancels that try, and ends what waited", async () => {
    const client = await connected();
    newest().triggerClose();
    const waiting = outcome(client.rpc("companies.list"));
    client.disconnect();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sockets).toHaveLength(1);
    expect(waiting.error!.message).toBe("Disconnected from server.");
    expect(client.getSnapshot()).toMatchObject({ state: "disconnected", retryAt: null, reconnectAttempt: 0 });
  });

  it("a device revoked in the middle is told so, once, and stays away", async () => {
    const client = await connected();
    const asked = outcome(client.rpc("companies.list"));
    const other = outcome(client.rpc("devices.list"));
    newest().replyError(newest().sent[1]!.id, "unauthenticated", "This device was revoked.");
    await settle();
    expect(newest().closed).toBe(true);
    expect(asked.error!.message).toBe("This device was revoked.");
    expect(other.error).toEqual({ code: "unauthenticated", message: "This device was revoked." });
    expect(client.getSnapshot()).toMatchObject({ state: "revoked", device: null, lastError: "This device was revoked." });
    await expect(client.rpc("companies.list")).rejects.toMatchObject({
      code: "unauthenticated",
      message: "This device was revoked. Pair again to continue.",
    });
    await expect(client.checkLiveness()).resolves.toBe(false);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sockets).toHaveLength(1);
  });
});

describe("taking a request back", () => {
  const cancelled = { code: "internal", message: "Request cancelled before it was sent." };

  it("never sends one that was cancelled before, or while it waited", async () => {
    const client = create();
    client.connect("tok");
    const before = new AbortController();
    before.abort();
    const early = outcome(client.rpc("companies.list", undefined, { signal: before.signal }));
    const during = new AbortController();
    const waiting = outcome(client.rpc("companies.list", undefined, { signal: during.signal }));
    const kept = outcome(client.rpc("devices.list", undefined, { signal: new AbortController().signal }));
    during.abort();
    await settle();
    expect(early.error).toEqual(cancelled);
    expect(waiting.error).toEqual(cancelled);
    await login();
    expect(methods(newest())).toEqual(["auth.login", "devices.list"]);
    newest().replyOk(newest().sent[1]!.id, "kept");
    await settle();
    expect(kept.value).toBe("kept");
  });

  it("does not take back one that was sent: its answer still counts", async () => {
    const client = create();
    client.connect("tok");
    const control = new AbortController();
    const call = outcome(client.rpc("tasks.create", {} as never, { signal: control.signal }));
    const other = outcome(client.rpc("devices.list"));
    await login();
    control.abort();
    newest().replyOk(newest().sent[1]!.id, "made");
    newest().replyOk(newest().sent[2]!.id, "listed");
    await settle();
    expect(call.value).toBe("made");
    expect(other.value).toBe("listed");
  });

  it("listens to the signal no longer than the request waits", async () => {
    const client = create();
    client.connect("tok");
    const control = new AbortController();
    const off = vi.spyOn(control.signal, "removeEventListener");
    const late = outcome(client.rpc("companies.list", undefined, { signal: control.signal }));
    await vi.advanceTimersByTimeAsync(1_000);
    expect(late.error!.message).toBe(
      "Could not reach the server in time to send companies.list. Your request was not sent.",
    );
    expect(off).toHaveBeenCalledTimes(1);
    // The one that ran out of time is gone from the queue, and takes no other with it.
    outcome(client.rpc("devices.list"));
    control.abort();
    await login();
    expect(methods(newest())).toEqual(["auth.login", "devices.list"]);
  });
});

describe("a request for this connection only", () => {
  it("is refused at once when there is no connection, and sent when there is", async () => {
    const client = create();
    client.connect("tok");
    const early = outcome(client.rpc("companies.list", undefined, { connectionScoped: true }));
    await settle();
    expect(early.error).toEqual({ code: "internal", message: LOST_UNSENT });
    await login();
    outcome(client.rpc("devices.list", undefined, { connectionScoped: true }));
    expect(methods(newest())).toEqual(["auth.login", "devices.list"]);
    newest().readyState = 2; // CLOSING
    const closing = outcome(client.rpc("devices.list", undefined, { connectionScoped: true }));
    await settle();
    expect(closing.error!.message).toBe(LOST_UNSENT);
  });

  it("is never sent on the next connection, while an ordinary one that waited beside it is, once", async () => {
    const client = await relayed();
    outcome(client.rpc("companies.list"));
    outcome(client.rpc("companies.list"));
    const scoped = [0, 1].map(() => outcome(client.rpc("tasks.create", {} as never, { connectionScoped: true })));
    const plain = outcome(client.rpc("devices.list"));
    newest().triggerClose({ code: 1006 });
    await settle();
    for (const call of scoped) expect(call.error).toEqual({ code: "internal", message: LOST_UNSENT });
    expect(plain).toEqual({});
    await vi.advanceTimersByTimeAsync(100);
    await verify();
    expect(sockets).toHaveLength(2);
    expect(methods(newest())).toEqual(["connect.status", "devices.list", "devices.list"]);
  });
});

describe("a computer that stops answering", () => {
  it("is asked once however often the page looks, and is fine when it answers", async () => {
    const client = await connected();
    const looks = [client.checkLiveness(), client.checkLiveness()];
    expect(methods(newest())).toEqual(["auth.login", "devices.list"]);
    newest().replyOk(newest().sent[1]!.id, { devices: [] });
    await expect(Promise.all(looks)).resolves.toEqual([true, true]);
    void client.checkLiveness();
    expect(newest().sent).toHaveLength(3);
    expect(sockets).toHaveLength(1);
  });

  it("is left for a new connection, and what was asked of it is not sent again", async () => {
    const client = await connected();
    const change = outcome(client.rpc("tasks.create", {} as never));
    const read = outcome(client.rpc("companies.list"));
    const alive = outcome(client.checkLiveness());
    await vi.advanceTimersByTimeAsync(300);
    expect(alive.value).toBe(false);
    expect(sockets[0]!.closed).toBe(true);
    expect(sockets).toHaveLength(2);
    expect(client.getSnapshot()).toMatchObject({ state: "connecting", reconnectAttempt: 0, lastError: null });
    expect(change.error!.message).toMatch(/^Connection lost while sending your request\. Your change may have been saved/);
    expect(read.error!.message).toBe("Connection lost (Connection unresponsive).");
    await login();
    expect(methods(newest())).toEqual(["auth.login"]);
  });

  it("a socket that closed without a word is replaced at once", async () => {
    const client = await connected();
    newest().readyState = 3;
    await expect(client.checkLiveness()).resolves.toBe(false);
    expect(sockets).toHaveLength(2);
  });

  it("looking again cuts an ordinary wait short, and leaves a connection being made alone", async () => {
    const client = await connected();
    newest().triggerClose();
    await expect(client.checkLiveness()).resolves.toBe(false);
    expect(sockets).toHaveLength(2);
    await expect(client.checkLiveness()).resolves.toBe(false);
    expect(sockets).toHaveLength(2);
    // The wait it replaced opens no other.
    await vi.advanceTimersByTimeAsync(500);
    expect(sockets).toHaveLength(2);

    client.disconnect();
    await expect(client.checkLiveness()).resolves.toBe(false);
    expect(sockets).toHaveLength(3);
  });

  it("looking again never lifts a stop: only the owner does", async () => {
    const client = await relayed();
    newest().triggerClose({ code: 4401, reason: "device_refused" });
    expect(client.getSnapshot().state).toBe("blocked");
    await expect(client.checkLiveness()).resolves.toBe(false);
    await expect(client.rpc("companies.list")).rejects.toMatchObject({
      code: "internal",
      message: client.getSnapshot().problem!.title,
    });
    await vi.advanceTimersByTimeAsync(300_000);
    expect(sockets).toHaveLength(1);
  });

  it("a look that ends after its connection was replaced changes nothing", async () => {
    const client = await connected();
    const look = outcome(client.checkLiveness());
    client.reconnectNow();
    await login();
    expect(look.value).toBe(false);
    expect(sockets).toHaveLength(2);
    expect(client.getSnapshot().state).toBe("connected");
  });
});

describe("a replaced socket", () => {
  it("is closed and no longer listened to", async () => {
    const client = await connected();
    const [old] = sockets;
    client.connect("tok-2");
    expect(old!.closed).toBe(true);
    expect([old!.onopen, old!.onclose, old!.onerror, old!.onmessage]).toEqual([null, null, null, null]);
    await login();
    old!.triggerClose();
    expect(client.getSnapshot().state).toBe("connected");
  });

  it("a socket that throws when it is closed stops nothing", async () => {
    const client = await connected();
    newest().close = () => {
      throw new Error("already gone");
    };
    client.reconnectNow();
    await login();
    expect(client.getSnapshot().state).toBe("connected");
  });

  it("connecting again cancels the wait to try again", async () => {
    const client = await connected();
    newest().triggerClose();
    client.connect("tok-2");
    await vi.advanceTimersByTimeAsync(500);
    expect(sockets).toHaveLength(2);
  });

  it("the old connection's calm does not reset the new one's count of tries", async () => {
    const client = await connected();
    newest().triggerClose();
    await vi.advanceTimersByTimeAsync(100);
    await login(); // calm after 5 s, unless it drops
    await vi.advanceTimersByTimeAsync(4_000);
    newest().triggerClose();
    await vi.advanceTimersByTimeAsync(200);
    await login();
    await vi.advanceTimersByTimeAsync(1_500);
    expect(client.getSnapshot().reconnectAttempt).toBe(2);
    await vi.advanceTimersByTimeAsync(3_500);
    expect(client.getSnapshot().reconnectAttempt).toBe(0);
  });
});

describe("sending", () => {
  it("says why one could not be handed to the socket, and is ready for the next", async () => {
    const client = await connected();
    const send = newest().send.bind(newest());
    newest().send = () => {
      throw new Error("buffer full");
    };
    await expect(client.rpc("companies.list")).rejects.toMatchObject({ code: "internal", message: "buffer full" });
    newest().send = () => {
      throw "odd";
    };
    await expect(client.rpc("companies.list")).rejects.toMatchObject({ message: "Failed to send request." });
    newest().send = send;
    outcome(client.rpc("devices.list"));
    expect(methods(newest())).toEqual(["auth.login", "devices.list"]);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(client.getSnapshot().state).toBe("connected");
  });

  it("a login that gets no answer is tried again", async () => {
    const client = create();
    client.connect("tok");
    newest().triggerOpen();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(sockets[0]!.closed).toBe(true);
    expect(client.getSnapshot()).toMatchObject({ state: "reconnecting", reconnectAttempt: 1 });
    expect(client.getSnapshot().lastError).toMatch(/auth\.login timed out/);
    await vi.advanceTimersByTimeAsync(100);
    await login();
    expect(client.getSnapshot().state).toBe("connected");
  });

  it("an ordinary refusal of a login is tried again too, and is not taken for a revoked device", async () => {
    const client = create();
    client.connect("tok");
    newest().triggerOpen();
    newest().replyError("1", "not_found", "No such thing");
    await settle();
    expect(client.getSnapshot()).toMatchObject({ state: "reconnecting", lastError: "No such thing", problem: null });
  });

  it("follows a company once, unfollows it once, and asks nothing of a connection that is not up", async () => {
    const client = create();
    const c = "c1" as never;
    client.connect("tok");
    client.subscribeCompany(c);
    client.unsubscribeCompany(c);
    client.subscribeCompany(c);
    await login();
    client.subscribeCompany(c);
    expect(methods(newest())).toEqual(["auth.login", "events.subscribe"]);
    client.unsubscribeCompany(c);
    client.unsubscribeCompany(c);
    expect(methods(newest())).toEqual(["auth.login", "events.subscribe", "events.unsubscribe"]);
    client.reconnectNow();
    await login();
    expect(methods(newest())).toEqual(["auth.login"]);
  });

  it("through the relay an answer frees the place of the request that waited longest", async () => {
    const client = await relayed();
    for (const method of ["companies.list", "devices.list"] as const) outcome(client.rpc(method));
    outcome(client.rpc("tasks.list", {} as never));
    outcome(client.rpc("agents.list", {} as never));
    expect(newest().sent).toHaveLength(4);
    newest().replyOk(newest().sent[2]!.id, {});
    expect(methods(newest()).slice(4)).toEqual(["tasks.list"]);
    newest().replyOk(newest().sent[3]!.id, {});
    expect(methods(newest()).slice(4)).toEqual(["tasks.list", "agents.list"]);
  });
});
