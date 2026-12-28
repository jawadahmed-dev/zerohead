import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ROUTINES_API_LEVEL } from "../../api/serverInfo";
import type { Routine } from "../../api/types";
import { ADA, COMPANY, renderInShell, type RpcHandlers } from "../../test/harness";
import { WeekView } from "./WeekView";

const DAILY: Routine = {
  id: "routine-1",
  title: "Morning news",
  instructions: "Read the news.",
  agent_id: ADA.id,
  schedule: { kind: "daily", at: "09:00" },
  time_zone: Intl.DateTimeFormat().resolvedOptions().timeZone,
  paused: false,
  notify: "each_time",
  next_due_at: new Date(2026, 0, 14, 9, 0).getTime(),
  steps: [],
  created_at: 1,
  updated_at: 1,
};

beforeEach(() => {
  // The date alone stands still. Timers run.
  vi.useFakeTimers({ toFake: ["Date"], now: new Date(2026, 0, 14, 8, 0) });
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  window.localStorage.clear();
});

async function week(routines: Routine[], handlers: RpcHandlers = {}) {
  const view = await renderInShell({
    entry: "/week",
    routes: [{ path: "week", element: <WeekView companyId={COMPANY.id} /> }],
    serverApiLevel: ROUTINES_API_LEVEL,
    handlers: { "agents.list": () => ({ agents: [ADA] }), "routines.list": () => ({ routines }), ...handlers },
  });
  const sent = (method: string) => view.calls.filter((call) => call.method === method).map((call) => call.params);
  return { ...view, sent };
}

const ONE = { company_id: COMPANY.id, routine_id: DAILY.id };

describe("Every week", () => {
  it("shows seven days from today, with who does what and when, and says a day with nothing", async () => {
    await week([DAILY, { ...DAILY, id: "routine-2", title: "Weekly report", schedule: { kind: "weekdays", days: ["fri"], at: "16:00" } }]);
    const days = Array.from((await screen.findByRole("list", { name: "The next seven days" })).children) as HTMLElement[];
    expect(days.map((day) => within(day).getByRole("heading").textContent)).toEqual([
      "Wed 14Today", "Thu 15", "Fri 16", "Sat 17", "Sun 18", "Mon 19", "Tue 20",
    ]);
    for (const day of days) {
      const link = within(day).getByRole("link", { name: /Morning news/ });
      expect(link).toHaveAttribute("href", "/routines/routine-1");
      await waitFor(() => expect(link).toHaveTextContent("Ada, 09:00Morning news"));
    }
    expect(days.map((day) => within(day).queryAllByRole("link", { name: /Weekly report/ }).length)).toEqual([0, 0, 1, 0, 0, 0, 0]);
    expect(screen.getByRole("region", { name: "Next up" })).toHaveTextContent("Today at 09:00.");
    cleanup();

    await week([{ ...DAILY, schedule: { kind: "weekdays", days: ["fri"], at: "09:00" } }]);
    expect(await screen.findAllByText("Nothing")).toHaveLength(6);
  });

  it("sends Pause once for a press, and Resume after it", async () => {
    let routine = DAILY;
    const change = (paused: boolean) => () => ({ routine: (routine = { ...routine, paused }) });
    const { sent } = await week([DAILY], { "routines.pause": change(true), "routines.resume": change(false) });
    const pause = await screen.findByRole("button", { name: "Pause Morning news" });
    fireEvent.click(pause);
    // Pressed again before the page is drawn anew.
    fireEvent.click(pause);
    const resume = await screen.findByRole("button", { name: "Resume Morning news" });
    expect(sent("routines.pause")).toEqual([ONE]);
    expect(screen.getByRole("region", { name: "Next up" })).toHaveTextContent("Paused.");
    await waitFor(() => expect(resume).toBeEnabled());
    fireEvent.click(resume);
    expect(await screen.findByRole("button", { name: "Pause Morning news" })).toBeInTheDocument();
    expect(sent("routines.resume")).toEqual([ONE]);
  });

  it("asks before Do it now, and makes the task once and only after the yes", async () => {
    const user = userEvent.setup();
    const { sent } = await week([DAILY], {
      "routines.run_now": () => ({ routine: { ...DAILY, open_task_id: "task-9" }, task: { id: "task-9", number: 9 } }),
    });
    const press = async () => {
      await user.click(await screen.findByRole("button", { name: "Do it now: Morning news" }));
      return within(await screen.findByRole("dialog", { name: "Give Ada this task now?" }));
    };
    await user.click((await press()).getByRole("button", { name: "Go back" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    const dialog = await press();
    expect(sent("routines.run_now")).toEqual([]);
    await user.dblClick(dialog.getByRole("button", { name: "Make the task" }));
    const said = await screen.findByText(/Ada has it now, as task 9\./);
    expect(within(said).getByRole("link", { name: "Open" })).toHaveAttribute("href", "/tasks/task-9");
    expect(sent("routines.run_now")).toEqual([ONE]);
  });

  it("says when nothing is regular yet, and offers to add something", async () => {
    await week([]);
    expect(await screen.findByText(/^Nothing is regular yet\./)).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "The next seven days" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Add something regular" }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
  });
});
