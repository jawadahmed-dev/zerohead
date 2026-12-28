import { describe, expect, it } from "vitest";
import type { UsageWindow } from "../api/types";
import { subscriptionsLeft, windowsLeft } from "./governance";

// The words are of this device's clock, so the times are too.
const NOW = new Date(2026, 0, 14, 10, 0).getTime();
const TODAY = new Date(2026, 0, 14, 14, 0).getTime();
const FRIDAY = new Date(2026, 0, 16, 9, 0).getTime();

const window = (label: string, used_pct: number, resets_at: number | null, extra: Partial<UsageWindow> = {}): UsageWindow => ({
  adapter: "claude_code",
  label,
  used_pct,
  resets_at,
  observed_at: NOW - 60_000,
  ...extra,
});

describe("what is left of a subscription", () => {
  it("names the tightest window of each tool, by the subscription's name", () => {
    expect(
      subscriptionsLeft(
        [
          window("five_hour", 40, TODAY),
          window("seven_day", 71.2, FRIDAY),
          window("five_hour", 10, TODAY, { adapter: "codex" }),
        ],
        NOW,
      ),
    ).toEqual([
      { adapter: "claude_code", name: "Claude", left: 28, until: "Friday" },
      { adapter: "codex", name: "ChatGPT", left: 90, until: "14:00" },
    ]);
  });

  it("leaves out a window whose time passed, even the tightest, and one with no time", () => {
    const windows = [window("five_hour", 100, NOW), window("other", 99, null), window("seven_day", 20, FRIDAY)];
    expect(subscriptionsLeft(windows, NOW)).toEqual([{ adapter: "claude_code", name: "Claude", left: 80, until: "Friday" }]);
    expect(windowsLeft(windows, NOW)).toEqual([
      { adapter: "claude_code", name: "Claude", windows: [{ label: "seven_day", left: 80, until: "Friday" }] },
    ]);
  });

  it("makes up nothing for a tool that said nothing that still counts", () => {
    for (const windows of [[], [window("five_hour", 30, NOW - 1)], [window("five_hour", 30, null)]]) {
      expect(subscriptionsLeft(windows, NOW)).toEqual([]);
      expect(windowsLeft(windows, NOW)).toEqual([]);
    }
  });

  it("never says more than is there, nor less than nothing", () => {
    const left = (used: number) => subscriptionsLeft([window("five_hour", used, TODAY)], NOW)[0]!.left;
    expect([left(99.5), left(100), left(130), left(0), left(-4)]).toEqual([0, 0, 0, 100, 100]);
  });

  it("lists every running window of a tool, the one that ends first in front", () => {
    expect(windowsLeft([window("a_week", 50, FRIDAY), window("b_hours", 5, TODAY)], NOW)[0]!.windows).toEqual([
      { label: "b_hours", left: 95, until: "14:00" },
      { label: "a_week", left: 50, until: "Friday" },
    ]);
  });
});
