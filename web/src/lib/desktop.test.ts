import { afterEach, describe, expect, it, vi } from "vitest";
import { desktopApp, onDesktopNavigate } from "./desktop";

afterEach(() => {
  delete window.__ZEROHEAD_DESKTOP__;
});

describe("the desktop app", () => {
  it("is known only when it says so", () => {
    expect(desktopApp()).toBeNull();
    window.__ZEROHEAD_DESKTOP__ = { version: "0.1.0", platform: "linux" };
    expect(desktopApp()).toEqual({ version: "0.1.0", platform: "linux" });
  });

  it("opens a clicked notification's screen, and nothing outside the app", () => {
    const go = vi.fn();
    const stop = onDesktopNavigate(go);
    const send = (detail: unknown) =>
      window.dispatchEvent(new CustomEvent("zerohead:navigate", { detail, cancelable: true }));
    expect(send("/tasks/t-1?x=1")).toBe(false);
    expect(go).toHaveBeenCalledExactlyOnceWith("/tasks/t-1?x=1");
    for (const bad of ["//evil.example", "https://evil.example", 4, null]) send(bad);
    expect(go).toHaveBeenCalledOnce();
    stop();
    // Nobody answers now, which is what the desktop app looks for.
    expect(send("/inbox")).toBe(true);
  });
});
