import type { Routine, RoutineSchedule, Weekday } from "../api/types";
import { clockTimes, WEEKDAYS } from "./routines";

/**
 * The regular work of the next days (plan/56 §2). A routine is worked out in its own time zone, as
 * the computer does it, and shown on the days and at the times of this device.
 */

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/** The clock of `zone` at a moment, as if it were UTC, so two clocks can be compared. */
function clockIn(format: Intl.DateTimeFormat, ms: number): number {
  const part: Record<string, number> = {};
  for (const { type, value } of format.formatToParts(ms)) part[type] = Number(value);
  return Date.UTC(part.year!, part.month! - 1, part.day!, part.hour!, part.minute!, part.second!);
}

function clockOf(zone: string): Intl.DateTimeFormat {
  const options = {
    year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
  } as const;
  try {
    return new Intl.DateTimeFormat("en-GB", { ...options, timeZone: zone });
  } catch {
    return new Intl.DateTimeFormat("en-GB", { ...options, timeZone: "UTC" });
  }
}

/**
 * The moment a clock shows `wall`. In the hour that is skipped in spring it is one hour later, and in
 * the one that comes twice in autumn it is the first.
 */
function momentOf(format: Intl.DateTimeFormat, wall: number): number {
  const offset = (at: number) => clockIn(format, at) - at;
  const before = wall - offset(wall - DAY);
  const after = wall - offset(wall + DAY);
  const right = [before, after].filter((at) => clockIn(format, at) === wall);
  return right.length > 0 ? Math.min(...right) : before;
}

/** When a clock schedule is due from `from` until before `to`. */
export function dueBetween(schedule: Exclude<RoutineSchedule, { kind: "every_hours" }>, zone: string, from: number, to: number): number[] {
  const format = clockOf(zone);
  const offsets = clockTimes(schedule).map((time) => {
    const [hour, minute] = time.split(":").map(Number) as [number, number];
    return hour * HOUR + minute * 60_000;
  });
  const days: ReadonlySet<Weekday> = new Set(schedule.kind === "weekdays" ? schedule.days : WEEKDAYS);
  const times: number[] = [];
  const first = clockIn(format, from) - DAY;
  let last = -Infinity;
  for (let day = first - (first % DAY); day <= to + 2 * DAY; day += DAY) {
    // The first of January 1970 was a Thursday.
    if (!days.has(WEEKDAYS[(day / DAY + 3) % 7]!)) continue;
    for (const at of offsets.map((offset) => momentOf(format, day + offset)).sort((a, b) => a - b)) {
      if (at - last < HOUR) continue;
      last = at;
      if (at >= from && at < to) times.push(at);
    }
  }
  return times;
}

export interface WeekItem {
  routine: Routine;
  /** When it is due. For one that comes every few hours, the first of that day. */
  at: number;
  /** "Every 3 hours", in place of a time. */
  hours?: number;
  /** Its time today has passed. `skipped`: nothing was made. */
  past?: "made" | "open" | "skipped";
}

export interface WeekDay {
  /** Midnight on this device. */
  start: number;
  items: WeekItem[];
}

/** How late the computer may still make the task of a due time. */
const LATE = 16 * 60_000;

/**
 * Seven days from today. Of what was due earlier today only that is shown of which the computer kept
 * a record, because a time that passed says nothing about what was done.
 */
export function weekOf(routines: readonly Routine[], now: number): WeekDay[] {
  const today = new Date(now);
  const midnight = (plus: number) => new Date(today.getFullYear(), today.getMonth(), today.getDate() + plus).getTime();
  return Array.from({ length: 7 }, (_, i) => {
    const start = midnight(i);
    const end = midnight(i + 1);
    const items = routines.flatMap((routine): WeekItem[] => {
      const { schedule } = routine;
      if (schedule.kind === "every_hours") {
        const next = routine.next_due_at;
        // While it is paused nobody knows when it would go on.
        if (routine.paused || next === undefined || next >= end) return [];
        const step = schedule.hours * HOUR;
        const at = next >= start ? next : next + Math.ceil((start - next) / step) * step;
        return at < end ? [{ routine, at, hours: schedule.hours }] : [];
      }
      return dueBetween(schedule, routine.time_zone, start, end).flatMap((at): WeekItem[] => {
        if (at >= now) return [{ routine, at }];
        const last = routine.last_at;
        if (last === undefined || last < at || last > at + LATE || !routine.last_outcome) return [];
        const past = routine.last_outcome !== "created" ? "skipped" : routine.open_task_id ? "open" : "made";
        return [{ routine, at, past }];
      });
    });
    return { start, items: items.sort((a, b) => a.at - b.at || a.routine.title.localeCompare(b.routine.title)) };
  });
}

/** "Today at 16:00", "Tomorrow at 8:30", "Friday at 9:00", "12 January at 9:00", on this device. */
export function dayAndTime(at: number, now: number): string {
  const date = new Date(at);
  const time = date.toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" });
  const from = new Date(now);
  const days = Math.round(
    (new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime() -
      new Date(from.getFullYear(), from.getMonth(), from.getDate()).getTime()) / DAY,
  );
  const day =
    days === 0 ? "Today"
    : days === 1 ? "Tomorrow"
    : days < 7 ? date.toLocaleDateString("en-GB", { weekday: "long" })
    : date.toLocaleDateString("en-GB", { day: "numeric", month: "long" });
  return `${day} at ${time}`;
}
