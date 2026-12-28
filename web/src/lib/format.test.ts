import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Agent } from "../api/types";
import {
  formatActor,
  formatDuration,
  formatHeartbeat,
  formatRelativeTime,
  formatTimestamp,
  formatTokens,
  getAdapterConfigRecord,
  getAgentSubtreeIds,
} from "./format";

const NOW = Date.UTC(2026, 11, 28, 12, 0);
const SECOND = 1_000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

describe("formatRelativeTime", () => {
  beforeEach(() => void vi.useFakeTimers({ now: NOW }));
  afterEach(() => void vi.useRealTimers());

  it.each([
    [0, "just now"],
    [4_999, "just now"],
    [5 * SECOND, "5s ago"],
    [59_999, "59s ago"],
    [MINUTE, "1m ago"],
    [HOUR - 1, "59m ago"],
    [HOUR, "1h ago"],
    [DAY - 1, "23h ago"],
    [DAY, "1d ago"],
    [30 * DAY - 1, "29d ago"],
  ])("%i ms ago is %j", (ago, words) => expect(formatRelativeTime(NOW - ago)).toBe(words));

  it("is a date from 30 days on, and Never without a time", () => {
    expect(formatRelativeTime(NOW - 30 * DAY)).toBe(new Date(NOW - 30 * DAY).toLocaleDateString());
    expect([formatRelativeTime(null), formatRelativeTime(undefined)]).toEqual(["Never", "Never"]);
    expect(formatTimestamp(null)).toBe("—");
    expect(formatTimestamp(NOW)).toMatch(/28/);
  });
});

describe("formatDuration", () => {
  it.each([
    [0, "0s"],
    [59 * SECOND, "59s"],
    [59_500, "1m"],
    [MINUTE + SECOND, "1m 1s"],
    [HOUR - SECOND, "59m 59s"],
    [HOUR, "1h 0m"],
    [25 * HOUR + 5 * MINUTE, "25h 5m"],
    [-MINUTE, "0s"],
  ])("%i ms is %j", (ms, words) => expect(formatDuration(NOW, NOW + ms)).toBe(words));

  it("counts to now while it is not over, and says nothing before it began", () => {
    expect(formatDuration(NOW, null, NOW + MINUTE)).toBe("1m");
    expect(formatDuration(NOW, NOW + SECOND, NOW + MINUTE)).toBe("1s");
    expect(formatDuration(null, NOW)).toBe("—");
  });
});

it("says tokens, and nothing when none were reported", () => {
  expect(formatTokens(999, 1_000)).toBe("999 in / 1.0k out");
  expect(formatTokens(null, 12_345)).toBe("0 in / 12.3k out");
  expect(formatTokens(5, undefined)).toBe("5 in / 0 out");
  expect(formatTokens(null, undefined)).toBeNull();
});

it.each([
  [null, "On wake only"],
  [0, "On wake only"],
  [59, "Every 59s"],
  [60, "Every 1m"],
  [90, "Every 90s"],
  [1_800, "Every 30m"],
  [3_600, "Every hour"],
  [5_400, "Every 90m"],
  [7_200, "Every 2h"],
])("wakes every %s seconds: %j", (seconds, words) => expect(formatHeartbeat(seconds)).toBe(words));

it("names who did it", () => {
  const agents = new Map([["a1", { id: "a1", name: "Ada" } as Agent]]);
  expect(formatActor("user", agents)).toBe("You");
  expect(formatActor("system", agents)).toBe("System");
  expect(formatActor("agent:a1", agents)).toBe("Ada");
  expect(formatActor("agent:0123456789", agents)).toBe("Agent 01234567");
  expect(formatActor("something" as never, agents)).toBe("something");
});

it("reads settings only from an object", () => {
  const config = { model: "x" };
  expect(getAdapterConfigRecord(config)).toBe(config);
  for (const other of [null, undefined, "text", 3, ["a"]]) expect(getAdapterConfigRecord(other)).toEqual({});
});

it("finds everyone below an agent in any order, and does not hang on a circle", () => {
  const agent = (id: string, reports_to: string | null) => ({ id, reports_to }) as Agent;
  const agents = [agent("d", "c"), agent("c", "b"), agent("b", "a"), agent("a", null), agent("x", null), agent("y", "x")];
  expect([...getAgentSubtreeIds(agents, "a")].sort()).toEqual(["a", "b", "c", "d"]);
  expect([...getAgentSubtreeIds(agents, "d")]).toEqual(["d"]);
  expect([...getAgentSubtreeIds([agent("a", "b"), agent("b", "a")], "a")].sort()).toEqual(["a", "b"]);
});
