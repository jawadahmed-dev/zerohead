import { describe, expect, it } from "vitest";
import type { OperatorConfig } from "../api/types";
import {
  classifyOperatorIntent,
  fuzzyScore,
  isOperatorConfigured,
  isValidOperatorModel,
  normalizeOpenRouterModel,
  summarizeOperatorConversation,
} from "./operator";

describe("isValidOperatorModel", () => {
  it.each([
    "openrouter/openai/gpt-6",
    "  openrouter/openai/gpt-6  ",
    "openrouter/a/b",
    "openrouter/meta-llama/llama_4.1-70b",
    `openrouter/v/${"m".repeat(158)}`,
  ])("takes %s", (model) => expect(isValidOperatorModel(model)).toBe(true));

  it.each([
    ["no provider", "openai/gpt-6"],
    ["nothing after the provider", "openrouter/"],
    ["no vendor", "openrouter//gpt-6"],
    ["no model", "openrouter/openai/"],
    ["one part only", "openrouter/auto"],
    ["a fourth part", "openrouter/openai/gpt-6/free"],
    ["the provider as its vendor", "openrouter/openrouter/auto"],
    ["a vendor that starts with a dash", "openrouter/-openai/gpt-6"],
    ["a model that starts with a dash", "openrouter/openai/-gpt"],
    ["a space in the vendor", "openrouter/open ai/gpt-6"],
    ["a variant after a colon", "openrouter/openai/gpt-6:free"],
    ["161 characters", `openrouter/v/${"m".repeat(159)}`],
  ])("refuses %s", (_name, model) => expect(isValidOperatorModel(model)).toBe(false));
});

it("puts the provider in front of a model once", () => {
  expect(normalizeOpenRouterModel(" openai/gpt-6 ")).toBe("openrouter/openai/gpt-6");
  expect(normalizeOpenRouterModel("openrouter/openai/gpt-6")).toBe("openrouter/openai/gpt-6");
  expect(normalizeOpenRouterModel("  ")).toBe("");
});

it("is configured only when it is on, runs on Pi and has a model", () => {
  const config = { enabled: true, adapter: "pi", model: "openrouter/a/b" } as OperatorConfig;
  expect(isOperatorConfigured(config)).toBe(true);
  expect(isOperatorConfigured({ ...config, enabled: false })).toBe(false);
  expect(isOperatorConfigured({ ...config, adapter: "codex" })).toBe(false);
  expect(isOperatorConfigured({ ...config, model: null })).toBe(false);
  expect(isOperatorConfigured(null)).toBe(false);
});

// A wrong answer here sends what the owner typed to a paid model outside, so a search must stay one.
describe("classifyOperatorIntent", () => {
  it.each([
    ["why did Ada stop?", "question"],
    ["who failed?", "question"],
    ["why are three agents paused", "instruction"],
    ["how much did we spend", "instruction"],
    ["Summarize the failed runs today", "instruction"],
    ["  pause every routine tonight  ", "instruction"],
  ])("%j is %j", (query, intent) => expect(classifyOperatorIntent(query)).toBe(intent));

  it.each([
    "",
    "   ",
    "?",
    "budget?",
    "Q4 Launch Plan",
    "quarterly payroll archive for finance",
    "explain the failure",
    "why are agents",
    "the reason why are agents paused",
    "explaining our whole pricing page",
  ])("%j stays a search", (query) => expect(classifyOperatorIntent(query)).toBeNull());
});

describe("fuzzyScore", () => {
  it("ranks the same words over a start, a part, scattered words and first letters", () => {
    const scores = [
      fuzzyScore("Settings", "settings"),
      fuzzyScore("Settings / General", "settings"),
      fuzzyScore("Open settings", "settings"),
      fuzzyScore("Settings / General", "general settings"),
      fuzzyScore("Settings / General", "sg"),
    ];
    expect([...scores].sort((a, b) => b - a)).toEqual(scores);
    expect(new Set(scores).size).toBe(scores.length);
    expect(scores.at(-1)).toBeGreaterThan(0);
  });

  it("prefers the shorter label, and the earlier place in it", () => {
    expect(fuzzyScore("Memory", "mem")).toBeGreaterThan(fuzzyScore("Memory changes", "mem"));
    expect(fuzzyScore("a payroll", "payroll")).toBeGreaterThan(fuzzyScore("the big payroll", "payroll"));
  });

  it("finds words far into a long title", () => {
    for (const before of [299, 300, 5_000]) {
      expect(fuzzyScore(`${"x".repeat(before)} payroll`, "payroll")).toBeGreaterThan(0);
    }
    expect(fuzzyScore(`payroll ${"x".repeat(100_000)}`, "payroll")).toBeGreaterThan(0);
    expect(fuzzyScore(`payroll ${"x".repeat(100_000)} april`, "april payroll")).toBeGreaterThan(0);
  });

  it("takes first letters only from the start of words", () => {
    expect(fuzzyScore("Pause all routines", "par")).toBeGreaterThan(0);
    expect(fuzzyScore("notes/pricing-page", "npp")).toBeGreaterThan(0);
    expect(fuzzyScore("Pause all routines", "pro")).toBeGreaterThan(0);
    expect(fuzzyScore("Pause all routines", "pue")).toBe(0);
    expect(fuzzyScore("Pause all routines", "rap")).toBe(0);
  });

  it("matches nothing else, and everything when nothing is typed", () => {
    expect(fuzzyScore("Memory", "budget")).toBe(0);
    expect(fuzzyScore("Memory", "x")).toBe(0);
    expect(fuzzyScore("Memory pages", "memory budget")).toBe(0);
    expect(fuzzyScore("Memory", "  ")).toBeGreaterThan(0);
  });
});

describe("summarizeOperatorConversation", () => {
  const turn = (prompt: string, blockCount = 0) => ({ prompt, text: "", blockCount });
  it("counts turns and cards and quotes the first question", () => {
    expect(summarizeOperatorConversation([turn(" Who is paused? ")])).toBe("1 turn — “Who is paused?”");
    expect(summarizeOperatorConversation([turn("a", 1)])).toBe("1 turn · 1 card — “a”");
    expect(summarizeOperatorConversation([turn("  "), turn("a", 1), turn("b", 2)])).toBe("2 turns · 3 cards — “a”");
    expect(summarizeOperatorConversation([turn(" ")])).toBe("");
  });
  it("cuts a first question of more than 72 characters", () => {
    expect(summarizeOperatorConversation([turn("q".repeat(72))])).toBe(`1 turn — “${"q".repeat(72)}”`);
    expect(summarizeOperatorConversation([turn("q".repeat(73))])).toBe(`1 turn — “${"q".repeat(71)}…”`);
  });
});
