import { describe, expect, it } from "vitest";
import type { BotFileInfo, BotFilesView, InboxItem } from "../api/types";
import {
  agentFileHref,
  charCount,
  fileLineWords,
  fileOf,
  fileQuestionFromInbox,
  fileQuestions,
  fileStateWords,
  longWords,
  lookalikeWords,
  questionWords,
  sameQuestion,
  textDiff,
  untilDecided,
  unusableWords,
} from "./botFiles";

const file = (over: Partial<BotFileInfo> = {}): BotFileInfo => ({
  path: "soul.md",
  approved: "Be brief.",
  state: "saved",
  ...over,
});
const view = (...files: BotFileInfo[]): BotFilesView => ({
  agent_id: "a1",
  revision: 3,
  company_read: false,
  files,
});
const ADA = { name: "Ada", archived: false };

describe("what the owner is asked about an agent's files", () => {
  it("is a changed file with an open question, and a suggestion, each by itself", () => {
    const proposal = { review_id: "r2", text: "x", message: "why", created_at: 1 };
    expect(fileQuestions(undefined)).toEqual([]);
    expect(fileQuestions(view(file()))).toEqual([]);
    expect(
      fileQuestions(view(file({ state: "changed", review_id: "r1", proposal }), file({ path: "memory.md", proposal }))),
    ).toEqual([
      { path: "soul.md", kind: "changed" },
      { path: "soul.md", kind: "suggested" },
      { path: "memory.md", kind: "suggested" },
    ]);
  });

  it("is nothing for an archived agent, whose changed file has no question", () => {
    expect(fileQuestions(view(file({ state: "changed" })))).toEqual([]);
  });

  it("asks about a file that is gone or cannot be read, and not about one that is only not written yet", () => {
    const asked = (state: string) => fileQuestions(view(file({ state: state as never, review_id: "r1" }))).map((q) => q.kind);
    expect([asked("deleted"), asked("unusable"), asked("waiting"), asked("saved")]).toEqual([["deleted"], ["unusable"], [], []]);
  });

  it("reads the same question from the Inbox, and none from an item that is done or another kind", () => {
    const item = (title: string, over: Partial<InboxItem> = {}) =>
      ({ kind: "bot_file", title, bot_file_path: "soul.md", done_at: null, ...over }) as InboxItem;
    const kind = (title: string) => fileQuestionFromInbox(item(title))?.kind;
    expect(kind("Ada's instructions were changed outside zerohead")).toBe("changed");
    expect(kind("Ada's instructions were deleted outside zerohead")).toBe("deleted");
    expect(kind("Ada's instructions file cannot be read")).toBe("unusable");
    expect(kind("Ada suggested a change to its instructions")).toBe("suggested");
    for (const over of [{ done_at: 1 }, { kind: "approval" }, { bot_file_path: null }, { bot_file_path: "notes/a.md" }]) {
      expect(fileQuestionFromInbox(item("x", over as never))).toBeNull();
    }
    const [soul, notes] = [{ path: "soul.md", kind: "changed" }, { path: "memory.md", kind: "changed" }] as const;
    expect([sameQuestion(soul, { ...soul }), sameQuestion(soul, notes), sameQuestion(soul, { ...soul, kind: "deleted" })]).toEqual([true, false, false]);
  });

  it("opens the page at a file only for a file that has one", () => {
    expect(agentFileHref("a/1")).toBe("/agents/a%2F1");
    expect(agentFileHref("a1", "memory.md")).toBe("/agents/a1?file=memory.md");
    expect(agentFileHref("a1", "notes/a.md")).toBe("/agents/a1");
    expect(fileOf(view(file(), file({ path: "memory.md", approved: "n" })), "memory.md")?.approved).toBe("n");
    expect([fileOf(view(file()), "memory.md"), fileOf(null, "soul.md")]).toEqual([undefined, undefined]);
  });

  it("is said in one sentence, whatever is asked", () => {
    const q = (kind: "changed" | "deleted" | "unusable" | "suggested", path = "soul.md") => ({ kind, path });
    expect(`Ada${questionWords([q("changed")])}`).toBe("Ada's soul.md was changed outside zerohead.");
    expect(`Ada${questionWords([q("deleted")])}`).toBe("Ada's soul.md was deleted outside zerohead.");
    expect(`Ada${questionWords([q("unusable")])}`).toBe("Ada's soul.md cannot be read.");
    expect(`Ada${questionWords([q("suggested", "memory.md")])}`).toBe("Ada suggests a change to its memory.md.");
    expect(`Ada${questionWords([q("changed"), q("suggested", "memory.md")])}`).toBe(
      "Ada's soul.md and memory.md wait for you.",
    );
    expect(`Ada${questionWords([q("changed"), q("suggested")])}`).toBe("Ada's soul.md waits for you.");
    expect(fileLineWords([q("changed"), q("suggested")])).toBe("soul.md waits for you");
    expect(fileLineWords([q("changed"), q("changed", "memory.md")])).toBe("Its files wait for you");
    expect(untilDecided("Ada", [q("suggested")])).toBe("Nothing changes until you say so.");
    expect(untilDecided("Ada", [q("suggested"), q("changed")])).toMatch(/^Ada keeps using the text saved/);
  });
});

describe("a file's state in words", () => {
  it("says every state, with what is used meanwhile", () => {
    const words = (over: Partial<BotFileInfo>) => fileStateWords(file(over), ADA);
    expect(words({})).toBe("Saved on the computer.");
    expect(words({ state: "waiting" })).toMatch(/Not in the file yet/);
    expect(words({ state: "changed" })).toBe(
      "The file was changed outside zerohead. Ada keeps using this text until you decide.",
    );
    expect(words({ state: "deleted" })).toMatch(/was deleted outside/);
    expect(
      words({
        state: "unusable",
        problem: "soul.md is a link to another file. The approved text is used until you decide.",
      }),
    ).toBe("soul.md is a link to another file. Ada keeps using this text until you decide.");
    expect(words({ state: "too_large" })).toMatch(/Over 256 KiB/);
    expect(words({ state: "unavailable" })).toMatch(/cannot be opened/);
    expect(unusableWords(file({ state: "unusable" }))).toBe("soul.md cannot be read.");
  });

  it("offers an archived agent no decision", () => {
    expect(fileStateWords(file({ state: "changed" }), { name: "Ada", archived: true })).toBe(
      "The file was changed outside zerohead. Restore Ada to decide about it.",
    );
    expect(fileStateWords(file({ state: "waiting" }), { name: "Ada", archived: true })).not.toMatch(/tries again/);
  });

  it("names the files that only look the same", () => {
    expect(lookalikeWords(file())).toBeNull();
    expect(lookalikeWords(file({ lookalikes: ["SOUL.md", "Soul.md"] }))).toBe(
      "There is also SOUL.md and Soul.md in the folder. Only soul.md is used.",
    );
  });

  it("warns above 8,000 characters, counted as the computer counts them", () => {
    expect(charCount("é🙂")).toBe(2);
    expect(longWords("soul.md", "x".repeat(8_000))).toBeNull();
    expect(longWords("soul.md", "🙂".repeat(8_001))).toMatch(/^This has 8,001 characters.*All of it is in every run/);
    expect(longWords("memory.md", "x".repeat(9_000))).toMatch(/Only the first 4,000 are in every run/);
  });
});

describe("the difference between two texts", () => {
  it("shows what is taken out and added, near what stays", () => {
    expect(textDiff("a\nb\nc\n", "a\nB\nc\n")).toBe("@@\n a\n-b\n+B\n c");
    expect(textDiff("", "one\ntwo")).toBe("@@\n+one\n+two");
    expect(textDiff("one", "")).toBe("@@\n-one");
    expect(textDiff("same", "same")).toBe("");
    // Lines that only moved apart are not said twice.
    expect(textDiff("a\nb\nc", "a\nx\nb\ny\nc")).toBe("@@\n a\n+x\n b\n+y\n c");
  });

  // The owner decides from this text, so what it shows must be exactly the two texts.
  it("gives both texts back, and never says more changed than did", () => {
    const pieces = ["a", "b", "c", "a b", ""];
    let seed = 7;
    const next = (below: number) => (seed = (seed * 48_271) % 2_147_483_647) % below;
    const some = () => Array.from({ length: next(7) + 1 }, () => pieces[next(pieces.length)]!);
    const longest = (a: string[], b: string[]): number =>
      !a.length || !b.length
        ? 0
        : a[0] === b[0]
          ? 1 + longest(a.slice(1), b.slice(1))
          : Math.max(longest(a.slice(1), b), longest(a, b.slice(1)));
    for (let round = 0; round < 300; round += 1) {
      const [a, b] = [["start", ...some(), "end"], ["start", ...some(), "end"]];
      const diff = textDiff(a.join("\n"), b.join("\n")).split("\n").filter((line) => line !== "@@" && line !== "");
      const side = (mark: string) => diff.filter((line) => line[0] === mark).map((line) => line.slice(1));
      const same = longest(a, b);
      expect([side("-").length, side("+").length]).toEqual([a.length - same, b.length - same]);
      // Where nothing was left out, each side reads as its text.
      if (side(" ").length === same) {
        const reads = (mark: string) => diff.filter((line) => line[0] === " " || line[0] === mark).map((line) => line.slice(1));
        expect([reads("-"), reads("+")]).toEqual([a, b]);
      }
    }
  });

  it("shows three lines on each side of a change", () => {
    const lines = Array.from({ length: 9 }, (_, i) => `${i}`);
    expect(textDiff(lines.join("\n"), lines.with(4, "new").join("\n"))).toBe("@@\n 1\n 2\n 3\n-4\n+new\n 5\n 6\n 7");
  });

  it("leaves out what is far from any change", () => {
    const before = Array.from({ length: 20 }, (_, i) => `line ${i}`);
    const after = [...before];
    after[1] = "new 1";
    after[18] = "new 18";
    const diff = textDiff(before.join("\n"), after.join("\n")).split("\n");
    expect(diff.filter((line) => line === "@@")).toHaveLength(2);
    expect(diff).not.toContain(" line 10");
  });

  it("does not take long for two long texts", () => {
    const long = (word: string) => Array.from({ length: 5_000 }, (_, i) => `${word} ${i}`).join("\n");
    const diff = textDiff(long("a"), long("b")).split("\n");
    expect(diff).toHaveLength(10_001);
  });
});
