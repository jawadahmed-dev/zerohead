import { describe, expect, it } from "vitest";
import type { Routine } from "../api/types";
import { browserZone, draftOf, dueWords, knownZones, NEW_SCHEDULE, notifyWords, nextWords, routineLine, scheduleOf, scheduleProblem, scheduleWords } from "./routines";

const routine = (over: Partial<Routine> = {}): Routine => ({
  id: "r1",
  title: "Morning check",
  instructions: "",
  agent_id: "a1",
  schedule: { kind: "weekdays", days: ["fri", "mon", "tue", "wed", "thu"], at: "09:00" },
  time_zone: "Asia/Kuala_Lumpur",
  paused: false,
  notify: "each_time",
  steps: [],
  created_at: 0,
  updated_at: 0,
  ...over,
});

// Wed 9 Dec 2026, 10:00 in Kuala Lumpur (UTC+8).
const NOW = Date.UTC(2026, 11, 9, 2, 0);

describe("routines in words", () => {
  it("says each schedule", () => {
    expect(scheduleWords({ kind: "daily", at: "07:30" })).toBe("Every day at 07:30");
    expect(scheduleWords({ kind: "weekdays", days: ["fri", "mon", "tue", "wed", "thu"], at: "09:00" })).toBe(
      "Every weekday at 09:00",
    );
    expect(scheduleWords({ kind: "weekdays", days: ["thu", "mon"], at: "18:30" })).toBe("Every Mon and Thu at 18:30");
    expect(scheduleWords({ kind: "weekdays", days: ["fri", "mon", "wed"], at: "08:00" })).toBe(
      "Every Mon, Wed and Fri at 08:00",
    );
    expect(scheduleWords({ kind: "weekdays", days: ["sat", "sun"], at: "10:00" })).toBe(
      "Every Saturday and Sunday at 10:00",
    );
    expect(scheduleWords({ kind: "every_hours", hours: 1 })).toBe("Every hour");
    expect(scheduleWords({ kind: "every_hours", hours: 6 })).toBe("Every 6 hours");
  });

  it("says the next time in the routine's zone, not the browser's", () => {
    // Thu 10 Dec 09:00 in Kuala Lumpur is 01:00 UTC.
    const r = routine({ next_due_at: Date.UTC(2026, 11, 10, 1, 0) });
    expect(routineLine(r, "Ada", NOW)).toBe(
      "Every weekday at 09:00 (Asia/Kuala_Lumpur) · Ada · next Thu 09:00",
    );
    expect(nextWords(routine({ paused: true }), NOW)).toBe("paused");
    expect(nextWords(routine({ next_due_at: Date.UTC(2026, 11, 20, 1, 0) }), NOW)).toBe("next 20 Dec 09:00");
  });

  it("checks a draft as the computer would and builds the schedule", () => {
    const draft = draftOf({ kind: "daily", at: "09:00" });
    expect(scheduleProblem({ ...draft, at: "9am" })).toBe('"9am" is not a time like 09:00.');
    expect(scheduleProblem({ ...draft, kind: "weekdays", days: [] })).toBe("Choose at least one day.");
    expect(scheduleProblem({ ...draft, kind: "every_hours", hours: "25" })).toBe(
      "Every 1 to 24 hours, as a whole number.",
    );
    expect(scheduleProblem({ ...draft, kind: "every_hours", hours: "1.5" })).toBe(
      "Every 1 to 24 hours, as a whole number.",
    );
    expect(scheduleOf({ ...draft, kind: "weekdays", days: ["fri", "mon"] })).toEqual({
      kind: "weekdays",
      days: ["mon", "fri"],
      at: "09:00",
    });
    expect(scheduleOf({ ...draft, kind: "every_hours", hours: " 3 " })).toEqual({ kind: "every_hours", hours: 3 });
  });

  it.each(["00:00", "09:59", "19:00", "20:00", "23:59"])("takes %s", (at) =>
    expect(scheduleProblem({ ...NEW_SCHEDULE, kind: "daily", at })).toBeNull(),
  );
  it.each(["", "9:00", "24:00", "25:00", "12:60", "109:00", "09:000", "09:00 "])("refuses %j as a time", (at) =>
    expect(scheduleProblem({ ...NEW_SCHEDULE, kind: "daily", at })).toMatch(/is not a time/),
  );
  it.each([["1", true], [" 24 ", true], ["12", true], ["0", false], ["25", false], ["-1", false], ["", false], ["1e1", false], ["3x", false]])(
    "takes every %j hours: %s",
    (hours, good) => expect(scheduleProblem({ ...NEW_SCHEDULE, kind: "every_hours", hours }) === null).toBe(good),
  );

  it("checks only the fields of the kind that is chosen", () => {
    const wrong = { at: "never", days: [], hours: "x" };
    expect(scheduleProblem({ ...wrong, kind: "every_hours", hours: "4" })).toBeNull();
    expect(scheduleProblem({ ...wrong, kind: "daily", at: "09:00" })).toBeNull();
    expect(scheduleProblem({ ...wrong, kind: "weekdays", at: "09:00", days: ["mon"] })).toBeNull();
  });

  it("opens a saved schedule in the form and saves it unchanged", () => {
    for (const schedule of [
      { kind: "daily", at: "07:30" },
      { kind: "daily", at: "07:30", also: ["08:30", "14:15"] },
      { kind: "weekdays", days: ["tue"], at: "08:30", also: ["14:15"] },
      { kind: "weekdays", days: ["mon", "sat"], at: "18:00" },
      { kind: "every_hours", hours: 6 },
    ] as const) {
      expect(scheduleOf(draftOf(schedule as never))).toEqual(schedule);
    }
    // The fields of the other kinds have something to start with.
    expect(draftOf({ kind: "every_hours", hours: 6 })).toMatchObject({ at: "09:00", days: ["mon", "tue", "wed", "thu", "fri"] });
    expect(draftOf({ kind: "daily", at: "07:30" }).hours).toBe("4");
    expect(NEW_SCHEDULE).toMatchObject({ kind: "weekdays", at: "09:00", days: ["mon", "tue", "wed", "thu", "fri"] });
  });

  it("says days that are nearly a week as the days they are", () => {
    const at = "09:00";
    expect(scheduleWords({ kind: "weekdays", days: ["sun", "mon", "tue", "wed", "thu", "fri", "sat"], at })).toBe("Every day at 09:00");
    expect(scheduleWords({ kind: "weekdays", days: ["mon", "tue", "wed", "thu", "sat"], at })).toBe("Every Mon, Tue, Wed, Thu and Sat at 09:00");
    expect(scheduleWords({ kind: "weekdays", days: ["mon", "tue", "wed", "thu", "fri", "sat"], at })).toBe("Every Mon, Tue, Wed, Thu, Fri and Sat at 09:00");
    expect(scheduleWords({ kind: "weekdays", days: ["sun"], at })).toBe("Every Sun at 09:00");
  });

  it("says a date from six days on, when the weekday alone could be today's", () => {
    const day = 86_400_000;
    expect(dueWords(NOW + 6 * day - 1, "UTC", NOW)).toMatch(/^Tue /);
    expect(dueWords(NOW + 6 * day, "UTC", NOW)).toBe("15 Dec 02:00");
    expect(nextWords(routine(), NOW)).toBe("not due");
  });

  it("says what is told, each time unless it was chosen", () => {
    expect([undefined, "each_time", "only_when_needed", "never"].map((notify) => notifyWords(notify as never))).toEqual([
      "Each time", "Each time", "Only when it needs me", "Never",
    ]);
  });

  it("knows zones, and does without a browser that does not", () => {
    expect(knownZones()).toContain("Asia/Kuala_Lumpur");
    expect(browserZone()).toBe(Intl.DateTimeFormat().resolvedOptions().timeZone);
    const { supportedValuesOf, DateTimeFormat } = Intl as unknown as Record<string, unknown>;
    try {
      Object.assign(Intl, { supportedValuesOf: undefined, DateTimeFormat: () => ({ resolvedOptions: () => ({}) }) });
      expect([knownZones(), browserZone()]).toEqual([[], "UTC"]);
      const fails = () => {
        throw new RangeError("no");
      };
      Object.assign(Intl, { supportedValuesOf: fails, DateTimeFormat: fails });
      expect([knownZones(), browserZone()]).toEqual([[], "UTC"]);
    } finally {
      Object.assign(Intl, { supportedValuesOf, DateTimeFormat });
    }
  });

  it("says a time in UTC, and names UTC, for a zone this browser does not know", () => {
    // 9 Dec 2026 is a Wednesday; 09:00 UTC.
    const at = Date.UTC(2026, 11, 9, 9, 0);
    expect(() => new Intl.DateTimeFormat("en-GB", { timeZone: "Nowhere/Here" })).toThrow();
    expect(dueWords(at, "Nowhere/Here", at - 3_600_000)).toBe("Wed 09:00 UTC");
    expect(nextWords(routine({ time_zone: "Nowhere/Here", next_due_at: at }), at - 3_600_000)).toBe(
      "next Wed 09:00 UTC",
    );
  });
});
