import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { appAnswers, isMissingFile, pageIsNewest, takeReload } from "./staleApp";

beforeEach(() => sessionStorage.clear());
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  document.head.innerHTML = "";
});

describe("isMissingFile", () => {
  it.each([
    "Failed to fetch dynamically imported module: https://x/assets/a.js",
    "error loading dynamically imported module",
    "Importing a module script failed.",
    "Unable to preload CSS for /assets/a.css",
    "'text/html' is not a valid JavaScript MIME type.",
  ])("knows %j", (words) => expect(isMissingFile(new TypeError(words))).toBe(true));

  it("is nothing else", () => {
    expect(isMissingFile(new Error("Cannot read properties of undefined"))).toBe(false);
    expect(isMissingFile("Importing a module script failed.")).toBe(false);
  });
});

// More than one reload by itself would be a page that never stops loading.
describe("takeReload", () => {
  it("gives one, and the next only a minute later", () => {
    expect(takeReload(1_000_000)).toBe(true);
    expect(takeReload(1_000_001)).toBe(false);
    expect(takeReload(1_059_999)).toBe(false);
    expect(takeReload(1_060_000)).toBe(true);
    expect(takeReload(1_060_001)).toBe(false);
  });

  it("gives none when it cannot be remembered", () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new DOMException("full", "QuotaExceededError");
    });
    expect(takeReload(1_000_000)).toBe(false);
  });
});

describe("asking the address", () => {
  const answer = (body: string, status = 200) => {
    const fetch = vi.fn(async (_url: string, _init: RequestInit) => new Response(body, { status }));
    vi.stubGlobal("fetch", fetch);
    return fetch;
  };
  const noAnswer = () => vi.stubGlobal("fetch", async () => Promise.reject(new TypeError("no network")));

  it("goes past every cache, and says whether it answers", async () => {
    const fetch = answer("");
    expect(await appAnswers()).toBe(true);
    expect(fetch.mock.calls[0]![0]).toMatch(/^\/theme-boot\.js\?check=\d+$/);
    expect(fetch.mock.calls[0]![1].cache).toBe("no-store");
    answer("", 502);
    expect(await appAnswers()).toBe(false);
    noAnswer();
    expect(await appAnswers()).toBe(false);
  });

  it("is the newest page only when the address serves the file it runs", async () => {
    answer('<script type="module" src="/assets/index-1.js"></script>');
    expect(await pageIsNewest()).toBe(false);
    document.head.innerHTML = '<script type="module" src="/assets/index-1.js"></script>';
    expect(await pageIsNewest()).toBe(true);
    answer('<script type="module" src="/assets/index-2.js"></script>');
    expect(await pageIsNewest()).toBe(false);
    answer('<script type="module" src="/assets/index-1.js"></script>', 500);
    expect(await pageIsNewest()).toBe(false);
    noAnswer();
    expect(await pageIsNewest()).toBe(false);
  });
});
