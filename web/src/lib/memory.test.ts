import { describe, expect, it } from "vitest";
import type { Agent } from "../api/types";
import {
  decodeMemoryPageSplat,
  formatMemoryAuthor,
  getMemoryFolder,
  isHandoffPath,
  memoryAuthorAgent,
  memoryPageHref,
  memorySentence,
  normalizeNewMemoryPath,
  pagesByRecency,
  safeExternalUrl,
  teamMemoryPath,
  withoutTitleHeading,
} from "./memory";

// Pages are written by agents and by what they read outside, so a link in one can be anything.
describe("safeExternalUrl", () => {
  it.each([
    ["https://x.example/a?b=1#c", "https://x.example/a?b=1#c"],
    [" http://x.example ", "http://x.example/"],
    ["HTTPS://X.example", "https://x.example/"],
    ["mailto:a@x.example", "mailto:a@x.example"],
  ])("opens %j", (raw, url) => expect(safeExternalUrl(raw)).toBe(url));

  it.each([
    "javascript:alert(1)",
    "JaVaScRiPt:alert(1)",
    "java\nscript:alert(1)",
    "https://x.example/\u0000",
    "https://x.example/\u001fa",
    "https://x.example/\u007fa",
    "data:text/html,<script>1</script>",
    "file:///etc/passwd",
    "//x.example",
    "/memory",
    "  ",
    "",
    null,
    undefined,
  ])("does not open %j", (raw) => expect(safeExternalUrl(raw)).toBeNull());
});

describe("normalizeNewMemoryPath", () => {
  it.each([
    ["notes", "idea", "notes/idea.md"],
    [" /notes// ", " idea.md ", "notes/idea.md"],
    ["knowledge", "/billing/refunds", "knowledge/billing/refunds.md"],
    ["notes", "v1.2", "notes/v1.2.md"],
  ])("puts %j + %j at %j", (folder, name, path) =>
    expect(normalizeNewMemoryPath(folder, name)).toEqual({ path, error: null }),
  );

  it.each([
    ["", /required/],
    [" / ", /required/],
    ["../secret", /parent paths/],
    ["a..b", /parent paths/],
    ["a\\b", /backslashes/],
    ["a//b", /invalid/],
    [".hidden", /invalid/],
    ["a/.git", /invalid/],
    ["./a", /invalid/],
    ["a:b", /invalid/],
    ["what?", /invalid/],
    ["a/", /invalid/],
  ])("refuses %j", (name, error) =>
    expect(normalizeNewMemoryPath("notes", name)).toEqual({ path: null, error: expect.stringMatching(error) }),
  );
});

describe("a page's address", () => {
  it("survives the way there and back", () => {
    const path = "notes/50% off? #1.md";
    const href = memoryPageHref(path);
    expect(href).toBe("/memory/page/notes/50%25%20off%3F%20%231.md");
    expect(decodeMemoryPageSplat(href.slice("/memory/page/".length))).toBe(path);
  });
  it("is under the memory it belongs to", () => {
    expect(memoryPageHref("a.md", "/agents/a1/memory")).toBe("/agents/a1/memory/page/a.md");
    expect(memoryPageHref("a.md", (path) => `/for-${path}`)).toBe("/for-a.md/page/a.md");
  });
  it("is taken as it is when it cannot be decoded", () => {
    expect(decodeMemoryPageSplat("50%")).toBe("50%");
    expect(decodeMemoryPageSplat("")).toBeNull();
    expect(decodeMemoryPageSplat(undefined)).toBeNull();
  });
  it("tells its folder", () => {
    expect([getMemoryFolder("notes/a/b.md"), getMemoryFolder("a.md")]).toEqual(["notes", ""]);
    expect([isHandoffPath("handoffs/a.md"), isHandoffPath("notes/handoffs/a.md")]).toEqual([true, false]);
  });
  it("names a team's folder, and keeps the ID of a team it does not know", () => {
    const teams = [{ id: "t1", name: "Design" }];
    expect(teamMemoryPath("teams/t1/a/b.md", teams)).toBe("teams/Design/a/b.md");
    expect(teamMemoryPath("teams/t2/a.md", teams)).toBe("teams/t2/a.md");
    expect(teamMemoryPath("notes/teams/t1/a.md", teams)).toBe("notes/teams/t1/a.md");
    expect(teamMemoryPath("teams/t1", teams)).toBe("teams/t1");
  });
});

it("names who wrote a page", () => {
  const agents = new Map([["a1", { name: "Ada" } as Agent]]);
  const words = (id: string, name = "") => formatMemoryAuthor(id, name, agents);
  expect(words("user")).toBe("You");
  expect(words("system")).toBe("zerohead");
  expect(words("agent:a1", "Old name")).toBe("Ada");
  expect(words("agent:gone", " Bo ")).toBe("Bo");
  expect(words("agent:0123456789", " ")).toBe("Agent 01234567");
  expect(words("git", " Jawad ")).toBe("Jawad");
  expect(words("git", " ")).toBe("git");
  expect([memoryAuthorAgent("agent:a1"), memoryAuthorAgent("user"), memoryAuthorAgent(undefined)]).toEqual(["a1", undefined, undefined]);
});

it("says whose memory it is when it is one agent's own", () => {
  expect(memorySentence(0, 0, "Sol").sub).toBe("Write a page, or let Sol write one as it works.");
  expect(memorySentence(1, 0, "Sol").sub).toBe("Only Sol reads it, before it works.");
  expect(memorySentence(2, 0, "Sol").sub).toBe("Only Sol reads them, before it works.");
  expect(memorySentence(0, 1, "Sol").sub).toBe("Sol cannot read it until you approve it.");
});

it("does not change the list it orders", () => {
  const pages = [{ path: "a.md", title: "a", changed_at: 1 }, { path: "b.md", title: "b", changed_at: 2 }];
  expect(pagesByRecency(pages).map((page) => page.path)).toEqual(["b.md", "a.md"]);
  expect(pages.map((page) => page.path)).toEqual(["a.md", "b.md"]);
});

it("takes out only a first heading that is the title", () => {
  expect(withoutTitleHeading("\n# Refunds \r\n\r\nText", " Refunds")).toBe("Text");
  expect(withoutTitleHeading("# Refunds", "Refunds")).toBe("");
  for (const kept of ["# Other\nText", "## Refunds\nText", "Text\n# Refunds", "#Refunds\nText"]) {
    expect(withoutTitleHeading(kept, "Refunds")).toBe(kept);
  }
  expect(withoutTitleHeading("# Refunds\nText", null)).toBe("# Refunds\nText");
});
