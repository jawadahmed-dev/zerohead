// Steps that follow each other (`plan/59`), in words: what is wrong with a line of steps before it
// is sent, and how far the last occasion came.
import type { Agent, AgentId, NextStep, Occasion, OccasionStep } from "../api/types";
import { TASK_STATUS_LABELS } from "./format";

export const MAX_NEXT_STEPS = 5;
export const STEP_CHARS = 4_000;

/**
 * Why the computer would refuse these steps, or null. `first` does the task before them. The words
 * of an agent with low trust reach the owner and never another agent.
 */
export function stepsProblem(
  steps: readonly NextStep[],
  first: AgentId | undefined,
  agents: readonly Agent[],
): string | null {
  const agentOf = (id: AgentId | undefined) => agents.find((agent) => agent.id === id);
  let before = agentOf(first);
  for (const [index, step] of steps.entries()) {
    const number = index + 2;
    if (!step.agent_id) return `Choose who does step ${number}.`;
    if (!step.instructions.trim()) return `Say what step ${number} should do.`;
    if ([...step.instructions].length > STEP_CHARS) {
      return `What step ${number} should do is at most ${STEP_CHARS} characters.`;
    }
    const agent = agentOf(step.agent_id);
    if (before?.trust === "low" && before.id !== step.agent_id) {
      return `${before.name} has low trust, so its words are not handed to ${agent?.name ?? "another agent"}. Put it last, or change its trust on its page.`;
    }
    before = agent;
  }
  return null;
}

/** The steps as they are sent. */
export const cleanSteps = (steps: readonly NextStep[]): NextStep[] =>
  steps.map((step) => ({ ...step, instructions: step.instructions.trim() }));

/** The list with the step at `from` moved by one place, up (-1) or down (1). */
export function moveStep(steps: readonly NextStep[], from: number, by: -1 | 1): NextStep[] {
  const to = from + by;
  if (to < 0 || to >= steps.length) return [...steps];
  const next = [...steps];
  [next[from], next[to]] = [next[to]!, next[from]!];
  return next;
}

/** How one step stands: "Not started", "In progress", "Done". */
export function stepStateWords(step: OccasionStep): string {
  switch (step.state) {
    case "waiting":
      return "Not started";
    case "done":
      return "Done";
    case "cancelled":
      return "Cancelled";
    case "open":
      return step.task_status ? TASK_STATUS_LABELS[step.task_status] : "Open";
  }
}

/** One sentence about an occasion: how far it came, and why it stopped. */
export function occasionWords(occasion: Occasion): string {
  const total = occasion.steps.length;
  const at = occasion.position + 1;
  switch (occasion.state) {
    case "done":
      return `All ${total} steps are done.`;
    case "open":
      return `At step ${at} of ${total}.`;
    case "stopped":
      return `Stopped at step ${at} of ${total}. ${occasion.why ?? ""}`.trim();
  }
}

/** Which step a task is, counted from 1, or null. */
export function stepNumberOf(occasion: Occasion, taskId: string): number | null {
  const index = occasion.steps.findIndex((step) => step.task_id === taskId);
  return index < 0 ? null : index + 1;
}
