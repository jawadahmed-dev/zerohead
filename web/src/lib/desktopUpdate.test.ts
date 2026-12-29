import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { holdsWork, takeNewerApp } from "./desktopUpdate";
import { registerServiceWorker } from "./pwa";

const serves = (name: string) =>
  vi.stubGlobal("fetch", vi.fn(async () => new Response(`<script type="module" src="${name}"></script>`)));

beforeEach(() => {
  vi.useFakeTimers();
  document.head.innerHTML = '<script type="module" src="/assets/old.js"></script>';
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  sessionStorage.clear();
  document.head.innerHTML = "";
  document.body.innerHTML = "";
  delete window.__ZEROHEAD_DESKTOP__;
});

describe("a new zerohead in the desktop app", () => {
  it("is taken by itself, and an unchanged one is left alone", async () => {
    const reload = vi.fn();
    serves("/assets/old.js");
    takeNewerApp(reload);
    await vi.advanceTimersByTimeAsync(10_000);
    expect(reload).not.toHaveBeenCalled();
    serves("/assets/new.js");
    takeNewerApp(reload);
    await vi.advanceTimersByTimeAsync(0);
    expect(reload).toHaveBeenCalledOnce();
  });

  it("waits while words are typed, and for a computer that does not answer", async () => {
    const reload = vi.fn();
    vi.stubGlobal("fetch", vi.fn(async () => { throw new Error("restarting"); }));
    document.body.innerHTML = "<textarea>Dear Marta</textarea>";
    takeNewerApp(reload);
    await vi.advanceTimersByTimeAsync(7_000);
    serves("/assets/new.js");
    await vi.advanceTimersByTimeAsync(7_000);
    expect(reload).not.toHaveBeenCalled();
    document.querySelector("textarea")!.value = "";
    await vi.advanceTimersByTimeAsync(3_000);
    expect(reload).toHaveBeenCalledOnce();
  });

  it("does not come once it was stopped", async () => {
    const reload = vi.fn();
    serves("/assets/new.js");
    takeNewerApp(reload)();
    await vi.advanceTimersByTimeAsync(10_000);
    expect(reload).not.toHaveBeenCalled();
  });

  it("knows open questions, files and unsaved changes", () => {
    expect(holdsWork()).toBe(false);
    for (const html of ['<div role="dialog"></div>', '<li class="chat-chip"></li>', '<div class="media-chip"></div>']) {
      document.body.innerHTML = html;
      expect(holdsWork(), html).toBe(true);
    }
    document.body.innerHTML = "";
    const guard = (event: Event) => event.preventDefault();
    window.addEventListener("beforeunload", guard);
    expect(holdsWork()).toBe(true);
    window.removeEventListener("beforeunload", guard);
  });

  it("leaves no service worker there", async () => {
    window.__ZEROHEAD_DESKTOP__ = { version: "1", platform: "windows" };
    const unregister = vi.fn(async () => true);
    const register = vi.fn();
    vi.stubGlobal("navigator", { serviceWorker: { register, getRegistrations: async () => [{ unregister }] } });
    registerServiceWorker({ force: true });
    await vi.advanceTimersByTimeAsync(0);
    expect(unregister).toHaveBeenCalledOnce();
    expect(register).not.toHaveBeenCalled();
  });
});
