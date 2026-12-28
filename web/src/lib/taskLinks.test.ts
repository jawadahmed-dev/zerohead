import { describe, expect, it } from "vitest";
import type { RunLogEntry, TaskComment } from "../api/types";
import { taskLinks } from "./taskLinks";

const comment = (author: string, body: string, at: number) =>
  ({ id: `c${at}`, task_id: "t1", author, body, created_at: at }) as unknown as TaskComment;
const text = (body: string, at: number) =>
  ({ seq: at, at, event: { type: "text", text: body } }) as unknown as RunLogEntry;

describe("taskLinks", () => {
  it("lists what agents wrote, pull requests first, once each, without the owner's links", () => {
    const links = taskLinks({
      comments: [
        comment("user", "see https://example.com/mine", 1),
        comment("agent:a1", "Opened https://github.com/Adoms-io/zerohead/pull/93.", 2),
        comment("agent:a1", "Docs at (https://zerohead.app/docs/install), and https://github.com/Adoms-io/zerohead/pull/93", 5),
      ],
      logs: [[text("Merge request: https://gitlab.com/group/sub/proj/-/merge_requests/7, then **https://x.dev/a**", 3)], undefined],
      answers: [{ text: "Done: https://zerohead.app/docs/install", at: 6 }, { text: null, at: 7 }],
    });
    expect(links.map((l) => [l.label, l.pullRequest])).toEqual([
      ["Adoms-io/zerohead #93", true],
      ["group/sub/proj #7", true],
      ["zerohead.app/docs/install", false],
      ["x.dev/a", false],
    ]);
    expect(links[0]!.url).toBe("https://github.com/Adoms-io/zerohead/pull/93");
    expect(links[0]!.at).toBe(5);
  });

  const label = (url: string) => taskLinks({ comments: [comment("agent:a1", url, 1)], logs: [], answers: [] })[0]?.label;
  it("shortens a long address, and shows that it did", () => {
    expect(label(`https://x.dev/${"a".repeat(42)}`)).toBe(`x.dev/${"a".repeat(42)}`);
    expect(label(`https://x.dev/${"a".repeat(43)}`)).toBe(`x.dev/${"a".repeat(41)}…`);
    expect([label("https://x.dev/"), label("https://x.dev/a/")]).toEqual(["x.dev", "x.dev/a"]);
    expect(label("https://bitbucket.org/a/b/pull-requests/4/diff")).toBe("a/b #4");
  });

  it("names an attached link by its title, but a pull request by its number", () => {
    const attached = (title: string | undefined, url: string | null = "https://x.dev/a", created_at = 1) => ({ url, title, created_at });
    const labels = (...linkAttachments: ReturnType<typeof attached>[]) =>
      taskLinks({ comments: [], logs: [], answers: [], linkAttachments }).map((link) => link.label);
    expect(labels(attached(" The plan "))).toEqual(["The plan"]);
    expect(labels(attached("t".repeat(48)))).toEqual(["t".repeat(48)]);
    expect(labels(attached("t".repeat(49)))).toEqual([`${"t".repeat(47)}…`]);
    expect(labels(attached(" "), attached(undefined, "https://x.dev/b"))).toEqual(["x.dev/a", "x.dev/b"]);
    expect(labels(attached("My change", "https://github.com/a/b/pull/3"))).toEqual(["a/b #3"]);
    expect(labels(attached("x", null), attached("x", "https://"), attached("x", "javascript:alert(1)"))).toEqual([]);
  });

  it("is as new as the last time it was written, in whatever order that is read", () => {
    const links = taskLinks({
      comments: [comment("agent:a1", "https://x.dev/a", 9), comment("agent:a1", "https://x.dev/a https://x.dev/b", 5)],
      logs: [[{ seq: 1, at: 99, event: { type: "tool_call", text: "https://x.dev/tool" } } as unknown as RunLogEntry]],
      answers: [{ text: "https://x.dev/b", at: 7 }],
      linkAttachments: [{ url: "https://x.dev/a", title: "A", created_at: 1 }, { url: "https://x.dev/a", title: "A", created_at: 3 }],
    });
    expect(links.map((link) => [link.label, link.at])).toEqual([["A", 9], ["x.dev/b", 7]]);
  });

  it("keeps a bracket that belongs to the address and drops what is not a web address", () => {
    const links = taskLinks({
      comments: [comment("agent:a1", "https://en.wikipedia.org/wiki/Rust_(language) javascript:alert(1) ftp://x", 1)],
      logs: [],
      answers: [],
    });
    expect(links.map((l) => l.url)).toEqual(["https://en.wikipedia.org/wiki/Rust_(language)"]);
  });
});
