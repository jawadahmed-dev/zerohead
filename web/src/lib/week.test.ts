import { describe, expect, it } from "vitest";
import type { Routine } from "../api/types";
import { dueBetween, weekOf } from "./week";

const HOUR = 3_600_000;
const iso = (times: number[]) => times.map((at) => new Date(at).toISOString().slice(0, 16));
const due = (at: string, zone: string, from: string, to: string) =>
  iso(dueBetween({ kind: "daily", at }, zone, Date.parse(from), Date.parse(to)));

describe("dueBetween", () => {
  it("shows every clock time and merges times that coincide in spring", () => {
    expect(iso(dueBetween({ kind: "daily", at: "02:30", also: ["03:30", "05:00"] }, "Europe/Berlin",
      Date.parse("2026-03-29T00:00Z"), Date.parse("2026-03-29T23:00Z")))).toEqual(["2026-03-29T01:30", "2026-03-29T03:00"]);
  });

  it("works out the clock of the routine's own zone, from the first moment until before the last", () => {
    expect(due("09:00", "Asia/Kuala_Lumpur", "2026-01-14T01:00Z", "2026-01-16T01:00Z")).toEqual([
      "2026-01-14T01:00",
      "2026-01-15T01:00",
    ]);
    // Far from UTC on both sides, where the day there is another one.
    expect(due("00:30", "Pacific/Kiritimati", "2026-01-14T00:00Z", "2026-01-15T00:00Z")).toEqual(["2026-01-14T10:30"]);
    expect(due("23:30", "Pacific/Pago_Pago", "2026-01-14T00:00Z", "2026-01-15T00:00Z")).toEqual(["2026-01-14T10:30"]);
  });

  it("is one hour later on the day whose hour is left out in spring", () => {
    expect(due("02:30", "America/New_York", "2026-03-07T00:00Z", "2026-03-10T00:00Z")).toEqual([
      "2026-03-07T07:30",
      // 03:30 there.
      "2026-03-08T07:30",
      "2026-03-09T06:30",
    ]);
    expect(due("02:30", "Europe/Berlin", "2026-03-29T00:00Z", "2026-03-30T00:00Z")).toEqual(["2026-03-29T01:30"]);
  });

  it("is due once, the first time, when an hour comes twice in autumn", () => {
    expect(due("01:30", "America/New_York", "2026-10-31T00:00Z", "2026-11-03T00:00Z")).toEqual([
      "2026-10-31T05:30",
      "2026-11-01T05:30",
      "2026-11-02T06:30",
    ]);
    expect(due("02:30", "Pacific/Auckland", "2026-04-04T00:00Z", "2026-04-05T00:00Z")).toEqual(["2026-04-04T13:30"]);
  });

  it("keeps to the weekdays of that zone, and not of UTC", () => {
    const times = dueBetween(
      { kind: "weekdays", days: ["mon", "fri"], at: "09:00" },
      "Pacific/Auckland",
      Date.parse("2026-07-05T00:00Z"),
      Date.parse("2026-07-13T00:00Z"),
    );
    // Monday and Friday morning there are still Sunday and Thursday in UTC.
    expect(iso(times)).toEqual(["2026-07-05T21:00", "2026-07-09T21:00", "2026-07-12T21:00"]);
  });
});

describe("weekOf", () => {
  // The days are those of this device, so the routine's zone is this device's too.
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const local = (day: number, hour: number, minute = 0) => new Date(2026, 0, day, hour, minute).getTime();
  const now = local(14, 12);
  const routine = (extra: Partial<Routine> = {}): Routine => ({
    id: "r1",
    title: "Morning check",
    instructions: "",
    agent_id: "ada",
    schedule: { kind: "daily", at: "09:00" },
    time_zone: zone,
    paused: false,
    notify: "each_time",
    steps: [],
    created_at: 1,
    updated_at: 1,
    ...extra,
  });
  const items = (...routines: Routine[]) =>
    weekOf(routines, now).map((day) => day.items.map(({ at, hours, past }) => ({ at, hours, past })));

  it("is seven days from midnight today, each in the order of the clock", () => {
    const week = weekOf([routine({ id: "late", schedule: { kind: "daily", at: "18:00" } }), routine()], now);
    expect(week.map((day) => day.start)).toEqual([14, 15, 16, 17, 18, 19, 20].map((day) => local(day, 0)));
    expect(week.map((day) => day.items.map((item) => [item.routine.id, item.at]))).toEqual([
      [["late", local(14, 18)]],
      ...[15, 16, 17, 18, 19, 20].map((day) => [["r1", local(day, 9)], ["late", local(day, 18)]]),
    ]);
  });

  it("says of a time earlier today only what the computer kept", () => {
    const today = (extra: Partial<Routine>) => items(routine(extra))[0];
    const at = local(14, 9);
    expect(today({})).toEqual([]);
    // Yesterday's record says nothing about today, and neither does Run now later in the morning.
    expect(today({ last_at: local(13, 9), last_outcome: "created" })).toEqual([]);
    expect(today({ last_at: local(14, 11), last_outcome: "created" })).toEqual([]);
    expect(today({ last_at: at })).toEqual([]);

    const last_at = at + 5_000;
    expect(today({ last_at, last_outcome: "created" })).toEqual([{ at, past: "made" }]);
    expect(today({ last_at, last_outcome: "created", open_task_id: "t1" })).toEqual([{ at, past: "open" }]);
    // It was left out because the last one is still open.
    expect(today({ last_at, last_outcome: "skipped", open_task_id: "t1" })).toEqual([{ at, past: "skipped" }]);
  });

  it("puts one that comes every few hours once on each day, at its first time there", () => {
    const every = (hours: number, next_due_at: number) =>
      items(routine({ schedule: { kind: "every_hours", hours }, next_due_at }));
    expect(every(5, local(14, 13)).slice(0, 3)).toEqual([
      [{ at: local(14, 13), hours: 5 }],
      [{ at: local(14, 13) + 15 * HOUR, hours: 5 }],
      [{ at: local(14, 13) + 35 * HOUR, hours: 5 }],
    ]);
    // Every two days or so: the days between have nothing.
    expect(every(48, local(15, 8)).map((day) => day.length)).toEqual([0, 1, 0, 1, 0, 1, 0]);
  });

  it("keeps a paused routine at its clock time, and leaves out a paused one that counts hours", () => {
    expect(items(routine({ paused: true }))[1]).toEqual([{ at: local(15, 9) }]);
    const hourly = { schedule: { kind: "every_hours", hours: 3 } } as const;
    expect(items(routine({ ...hourly, paused: true, next_due_at: local(14, 13) })).flat()).toEqual([]);
    expect(items(routine(hourly)).flat()).toEqual([]);
  });
});
