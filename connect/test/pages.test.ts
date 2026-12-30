import { exports } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { BASE_URL } from "./helpers.js";

function get(path: string, method = "GET") {
  return exports.default.fetch(new Request(`${BASE_URL}${path}`, {
    method, headers: { Accept: "text/html", "Sec-Fetch-Mode": "navigate", "If-None-Match": "*" },
  }));
}

describe("old addresses", () => {
  it("shows the same download link even on a deep link", async () => {
    const page = await (await get("/")).text();
    expect(page).toContain('href="https://zerohead.app/docs/get-started/install"');
    expect(page).not.toContain("<script");
    for (const path of ["/index.html", "/tasks/abc", "/chats/a/t", "/settings/devices", "/pair", "/memory/page/notes/readme.md"]) {
      expect(await (await get(path)).text(), path).toBe(page);
    }
    expect((await get("/tasks", "POST")).status).toBe(405);
    expect(await (await get("/", "HEAD")).text()).toBe("");
  });

  it("keeps missing assets and API routes missing, including navigations", async () => {
    for (const path of ["/assets/index-Abc123xyz.js", "/manifest.webmanifest", "/push-sw.js", "/theme-boot.js", "/favicon.svg", "/v1/missing", "/api/missing", "/.well-known/missing", "/hooks/missing"]) {
      const res = await get(path);
      expect(res.status, path).toBe(404);
      expect(res.headers.get("content-type")).toContain("application/json");
    }
    expect(await (await get("/health/")).json()).toMatchObject({ ok: true });
    expect(await (await get("/device/?user_code=ABCD1234")).text()).toContain("Approve Computer");
    expect((await get("/v1/relay/device/abc?device_id=x")).status).toBe(426);
    expect((await get("/v1/me")).status).toBe(401);
  });

  it("allows only the confirmation script and no third-party loads", async () => {
    for (const path of ["/", "/settings", "/sw.js", "/confirm-email", "/assets/gone.js"]) {
      const res = await get(path);
      const policy = res.headers.get("content-security-policy")!;
      expect(policy).toContain("default-src 'none'");
      expect(policy).toContain("frame-ancestors 'none'");
      expect(policy).not.toMatch(/unsafe|\*|https?:|blob:|data:/);
      expect(policy.includes("script-src 'sha256-")).toBe(path === "/confirm-email");
      expect(policy.includes("connect-src 'self'")).toBe(path === "/confirm-email");
      expect(res.headers.get("cache-control")).toBe("no-store");
      expect(res.headers.get("strict-transport-security")).toBe("max-age=31536000");
      expect(res.headers.get("x-content-type-options")).toBe("nosniff");
      expect(res.headers.get("x-frame-options")).toBe("DENY");
      expect(res.headers.get("referrer-policy")).toBe("no-referrer");
      if (path === "/sw.js") expect(res.headers.get("content-type")).toContain("javascript");
    }
  });
});
