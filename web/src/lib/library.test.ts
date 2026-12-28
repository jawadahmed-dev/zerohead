import { describe, expect, it } from "vitest";
import type { MediaLibraryItem, MemoryPageInfo } from "../api/types";
import { makerOf, mergeLibrary } from "./library";

const page = (path: string, changed_at: number | null, by?: string): MemoryPageInfo => ({
  path,
  title: path,
  changed_at,
  changed_by: by === undefined ? null : { name: by, id: by },
});
const file = (id: string, created_at: number, agent_id?: string): MediaLibraryItem => ({
  source_kind: "task",
  attachment: { id, title: id, kind: "image", created_at, ...(agent_id ? { agent_id } : {}) },
});
const keys = (merged: ReturnType<typeof mergeLibrary>) => merged.items.map((item) => item.key);

describe("mergeLibrary", () => {
  const pages = [page("old.md", 10), page("new.md", 50), page("undated.md", null), page("mid.md", 30)];
  const files = [file("b", 40), file("a", 20)];

  it("puts pages and files in one list, newest first, and a page with no date last", () => {
    const all = mergeLibrary(pages, files, false);
    expect(keys(all)).toEqual(["page:new.md", "media:b", "page:mid.md", "media:a", "page:old.md", "page:undated.md"]);
    expect(all.held).toBe(0);
  });

  it("holds back what is older than the last file while more files are left", () => {
    const part = mergeLibrary(pages, files, true);
    expect(keys(part)).toEqual(["page:new.md", "media:b", "page:mid.md", "media:a"]);
    expect(part.held).toBe(2);
    // The next part only adds to the end: nothing comes up above what was shown.
    const next = mergeLibrary(pages, [...files, file("c", 15)], false);
    expect(keys(next).slice(0, 4)).toEqual(keys(part));
    expect(keys(next)[4]).toBe("media:c");
  });

  it("holds nothing back when there is no file at all", () => {
    expect(mergeLibrary(pages, [], true)).toMatchObject({ held: 0 });
    expect(mergeLibrary(pages, [], true).items).toHaveLength(4);
  });

  it("keeps the order of things made at the same moment", () => {
    const same = [page("b.md", 5), page("a.md", 5)];
    expect(keys(mergeLibrary(same, [], false))).toEqual(keys(mergeLibrary([...same].reverse(), [], false)));
  });
});

describe("makerOf", () => {
  const ofPage = (by?: string) => makerOf({ kind: "page", key: "", at: 0, page: page("p.md", 1, by) });
  const ofFile = (agent?: string) => makerOf({ kind: "media", key: "", at: 0, media: file("f", 1, agent) });

  it("names the owner, the agent, or nobody", () => {
    expect(ofPage("user")).toBe("owner");
    expect(ofPage("agent:agent-1")).toBe("agent-1");
    expect(ofPage("system")).toBeNull();
    expect(ofPage()).toBeNull();
    expect(ofFile("agent-1")).toBe("agent-1");
    expect(ofFile()).toBe("owner");
  });
});
