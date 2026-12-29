import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import type { Occasion, Routine, Task } from "../api/types";
import { ADA, renderInShell, type RpcHandlers } from "../test/harness";
import { InboxPage } from "./InboxPage";
import { RoutineDetailPage } from "./RoutineDetailPage";
import { RoutinesPage } from "./RoutinesPage";
import { TaskDetailPage } from "./TaskDetailPage";

afterEach(() => {
  cleanup();
  window.localStorage.clear();
});

const BO = { ...ADA, id: "agent-bo", name: "Bo" };
const CY = { ...ADA, id: "agent-cy", name: "Cy" };
const ROUTES = [
  { path: "routines", element: <RoutinesPage /> },
  { path: "routines/:routineId", element: <RoutineDetailPage /> },
  { path: "tasks/:taskId", element: <TaskDetailPage /> },
  { path: "inbox", element: <InboxPage /> },
];

const STOPPED: Occasion = {
  id: "occ-1",
  routine_id: "routine-1",
  title: "Evening post — 9 Dec 2026",
  state: "stopped",
  position: 1,
  why: "Its task was cancelled.",
  steps: [
    { agent_id: ADA.id, instructions: "Write a post.", state: "done", task_id: "t1", task_number: 7, task_status: "done" },
    { agent_id: BO.id, instructions: "Check it.", state: "cancelled", task_id: "t2", task_number: 8, task_status: "cancelled" },
    { agent_id: CY.id, instructions: "Publish it.", state: "waiting" },
  ],
  can_go_on: true,
  needs_agent: false,
  started_at: 1,
  updated_at: 1,
};

const ROUTINE: Routine = {
  id: "routine-1",
  title: "Evening post",
  instructions: "Write a post.",
  agent_id: ADA.id,
  schedule: { kind: "daily", at: "18:00" },
  time_zone: "UTC",
  paused: false,
  notify: "each_time",
  next_due_at: Date.UTC(2030, 0, 1, 18, 0),
  steps: [
    { agent_id: BO.id, instructions: "Check it." },
    { agent_id: CY.id, instructions: "Publish it." },
  ],
  last_occasion: STOPPED,
  created_at: 1,
  updated_at: 1,
};

const TASK: Task = {
  id: "t2",
  number: 8,
  title: "Evening post — 9 Dec 2026 (step 2 of 3)",
  description: "Check it.",
  status: "cancelled",
  kind: "routine_run",
  priority: "medium",
  assignee_agent_id: BO.id,
  parent_task_id: null,
  project_id: null,
  created_by: "user",
  checkout_run_id: null,
  blocked_by: [],
  status_version: 1,
  created_at: 1,
  updated_at: 1,
};

function computer(routine: Routine = ROUTINE): RpcHandlers {
  return {
    "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [ADA, BO, CY] }),
    "routines.list": () => ({ routines: [routine] }),
    "routines.update": (p) => ({ routine: { ...routine, ...(p as object) } }),
    "routines.create": () => ({ routine }),
    "tasks.list": () => ({ tasks: [] }),
    "tasks.get": () => ({ task: TASK }),
    "tasks.comments": () => ({ comments: [] }),
    "runs.list": () => ({ runs: [] }),
    "projects.list": () => ({ projects: [] }),
    "steps.of_task": () => ({ occasion: routine.last_occasion }),
    "steps.go_on": () => ({ occasion: { ...STOPPED, state: "open", can_go_on: false } }),
  };
}

const show = (entry: string, handlers = computer(), serverApiLevel = 89) =>
  renderInShell({ entry, routes: ROUTES, handlers, serverApiLevel });

describe("steps that follow each other (plan/59)", () => {
  it("are set up in sentences, moved with buttons, and sent in one call", async () => {
    const { calls } = await show("/routines");
    const main = await screen.findByRole("main");
    await userEvent.click(await within(main).findByRole("button", { name: "New routine" }));
    const dialog = await screen.findByRole("dialog", { name: "New routine" });
    await userEvent.type(within(dialog).getByLabelText("Title"), "Evening post");
    await userEvent.click(within(dialog).getByRole("button", { name: "Add a step" }));
    await userEvent.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await screen.findByText("Say what step 2 should do.")).toBeInTheDocument();
    expect(calls.filter((c) => c.method === "routines.create")).toEqual([]);

    await userEvent.selectOptions(within(dialog).getByLabelText("Who does step 2"), "Cy");
    await userEvent.type(within(dialog).getByLabelText("What step 2 should do"), "Publish it.");
    await userEvent.click(within(dialog).getByRole("button", { name: "Add a step" }));
    await userEvent.selectOptions(within(dialog).getByLabelText("Who does step 3"), "Bo");
    await userEvent.type(within(dialog).getByLabelText("What step 3 should do"), "Check it.");
    await userEvent.click(within(dialog).getByRole("button", { name: "Move step 3 up" }));
    await userEvent.click(within(dialog).getByRole("button", { name: "Create" }));
    await waitFor(() => expect(calls.filter((c) => c.method === "routines.create")).toHaveLength(1));
    expect(calls.find((c) => c.method === "routines.create")!.params.steps).toEqual(ROUTINE.steps);
  });

  it("are changed on the routine's page, five at most", async () => {
    const { calls } = await show("/routines/routine-1");
    const box = await screen.findByTestId("routine-steps");
    expect(box).toHaveTextContent("Then Bo: Check it.Then Cy: Publish it.");
    await userEvent.click(within(box).getByRole("button", { name: "What follows. Press to change." }));
    await userEvent.click(within(box).getByRole("button", { name: "Remove step 3" }));
    for (let i = 0; i < 4; i += 1) await userEvent.click(within(box).getByRole("button", { name: "Add a step" }));
    expect(within(box).queryByRole("button", { name: "Add a step" })).toBeNull();
    for (let i = 6; i > 2; i -= 1) await userEvent.click(within(box).getByRole("button", { name: `Remove step ${i}` }));
    await userEvent.click(within(box).getByRole("button", { name: "Save" }));
    await waitFor(() => expect(calls.filter((c) => c.method === "routines.update")).toHaveLength(1));
    expect(calls.find((c) => c.method === "routines.update")!.params).toMatchObject({ steps: [ROUTINE.steps[0]] });
  });

  it("show how far the last time came, with its tasks and one Go on", async () => {
    const { calls } = await show("/routines/routine-1");
    const line = await screen.findByTestId("occasion");
    expect(line).toHaveTextContent("Stopped at step 2 of 3. Its task was cancelled.");
    expect(within(line).getByRole("link", { name: /1\. Ada/ })).toHaveAttribute("href", "/tasks/t1");
    expect(within(line).getByText("3. Cy").closest("a")).toBeNull();
    await userEvent.dblClick(within(line).getByRole("button", { name: "Go on" }));
    await waitFor(() => expect(calls.filter((c) => c.method === "steps.go_on")).toHaveLength(1));
    expect(calls.find((c) => c.method === "steps.go_on")!.params).toMatchObject({ occasion_id: "occ-1" });
    expect(calls.find((c) => c.method === "steps.go_on")!.params).not.toHaveProperty("agent_id");
  });

  it("ask who goes on when the next agent is gone", async () => {
    const { calls } = await show("/routines/routine-1", computer({ ...ROUTINE, last_occasion: { ...STOPPED, needs_agent: true } }));
    const line = await screen.findByTestId("occasion");
    await userEvent.click(within(line).getByRole("button", { name: "Go on" }));
    expect(await within(line).findByText("Choose who does the next step.")).toBeInTheDocument();
    expect(calls.filter((c) => c.method === "steps.go_on")).toEqual([]);
    await userEvent.selectOptions(within(line).getByLabelText("Who does it in place of Cy"), "Ada");
    await userEvent.click(within(line).getByRole("button", { name: "Go on" }));
    await waitFor(() => expect(calls.filter((c) => c.method === "steps.go_on")).toHaveLength(1));
    expect(calls.find((c) => c.method === "steps.go_on")!.params.agent_id).toBe(ADA.id);
  });

  it("stand on the page of each step's task, with links to the others", async () => {
    await show("/tasks/t2");
    const line = await screen.findByTestId("occasion");
    expect(within(line).getByRole("link", { name: /1\. Ada/ })).toHaveAttribute("href", "/tasks/t1");
    expect(within(line).getByText("2. Bo").closest("li")).toHaveAttribute("aria-current", "step");
    expect(within(line).getByText("2. Bo").closest("a")).toBeNull();
  });

  it("ask nothing of a computer that has no steps", async () => {
    const { steps: _steps, last_occasion: _occasion, ...older } = ROUTINE;
    const { calls } = await show("/routines/routine-1", computer(older as Routine), 85);
    expect(await screen.findByRole("heading", { level: 1, name: "Evening post" })).toBeInTheDocument();
    expect(screen.queryByTestId("routine-steps")).toBeNull();
    cleanup();
    const task = await show("/tasks/t2", computer(older as Routine), 85);
    expect(await screen.findByText("Tasks", { selector: ".crumb a" })).toBeInTheDocument();
    expect([...calls, ...task.calls].filter((c) => c.method.startsWith("steps."))).toEqual([]);
  });

  it("say in the Inbox that they stopped, and lead to the task", async () => {
    await show("/inbox", {
      ...computer(),
      "inbox.list": () => ({
        items: [{ id: "i1", kind: "steps_stopped", title: "Evening post stopped at step 2 of 3", body: "Its task was cancelled. You can let it go on from there.", task_id: "t2", routine_id: "routine-1", occasion_id: "occ-1", agent_id: BO.id, created_at: 1, updated_at: 1 }],
        unread_count: 1,
        needs_count: 0,
      }),
    });
    const main = await screen.findByRole("main");
    expect(await within(main).findByRole("heading", { name: "Evening post stopped at step 2 of 3" })).toBeInTheDocument();
    expect(within(main).getAllByText("Steps stopped").length).toBeGreaterThan(0);
    expect(within(main).getByRole("button", { name: "Open task" })).toBeInTheDocument();
  });
});
