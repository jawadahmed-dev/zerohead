import { describe, expect, it } from "vitest";
import type { Agent, NextStep, Occasion } from "../api/types";
import { cleanSteps, moveStep, occasionWords, stepNumberOf, stepStateWords, stepsProblem } from "./steps";

const agent = (id: string, trust: Agent["trust"] = "trusted") => ({ id, name: id, trust }) as Agent;
const step = (agent_id: string, instructions = "Check it."): NextStep => ({ agent_id, instructions });
const AGENTS = [agent("Ada"), agent("Bo"), agent("Cy", "low")];

describe("steps that follow each other", () => {
  it("says what is missing, by the number the owner sees", () => {
    expect(stepsProblem([], "Ada", AGENTS)).toBeNull();
    expect(stepsProblem([step("Bo")], "Ada", AGENTS)).toBeNull();
    expect(stepsProblem([step("")], "Ada", AGENTS)).toBe("Choose who does step 2.");
    expect(stepsProblem([step("Bo"), step("Ada", "  ")], "Ada", AGENTS)).toBe("Say what step 3 should do.");
    expect(stepsProblem([step("Bo", "é".repeat(4_000))], "Ada", AGENTS)).toBeNull();
    expect(stepsProblem([step("Bo", "é".repeat(4_001))], "Ada", AGENTS)).toContain("at most 4000 characters");
  });

  it("never hands the words of an agent with low trust to another one", () => {
    expect(stepsProblem([step("Bo")], "Cy", AGENTS)).toContain("Cy has low trust");
    expect(stepsProblem([step("Cy"), step("Bo")], "Ada", AGENTS)).toContain("Cy has low trust");
    expect(stepsProblem([step("Cy"), step("Cy")], "Ada", AGENTS)).toBeNull();
    expect(stepsProblem([step("Bo"), step("Cy")], "Ada", AGENTS)).toBeNull();
  });

  it("moves a step by one place and stops at the ends", () => {
    const steps = [step("Ada"), step("Bo"), step("Cy")];
    const who = (list: NextStep[]) => list.map((s) => s.agent_id).join(" ");
    expect(who(moveStep(steps, 1, -1))).toBe("Bo Ada Cy");
    expect(who(moveStep(steps, 1, 1))).toBe("Ada Cy Bo");
    expect(who(moveStep(steps, 0, -1))).toBe("Ada Bo Cy");
    expect(who(moveStep(steps, 2, 1))).toBe("Ada Bo Cy");
    expect(who(steps)).toBe("Ada Bo Cy");
    expect(cleanSteps([step("Bo", " Check it.\n")])).toEqual([step("Bo")]);
  });

  it("tells how far an occasion came", () => {
    const occasion: Occasion = {
      id: "o1",
      title: "Post — 9 Dec",
      state: "open",
      position: 1,
      steps: [
        { agent_id: "Ada", instructions: "", state: "done", task_id: "t1", task_number: 7, task_status: "done" },
        { agent_id: "Bo", instructions: "Check it.", state: "open", task_id: "t2", task_number: 8, task_status: "in_progress" },
        { agent_id: "Cy", instructions: "Post it.", state: "waiting" },
      ],
      can_go_on: false,
      needs_agent: false,
      started_at: 1,
      updated_at: 1,
    };
    expect(occasionWords(occasion)).toBe("At step 2 of 3.");
    expect(occasionWords({ ...occasion, state: "done", position: 2 })).toBe("All 3 steps are done.");
    expect(occasionWords({ ...occasion, state: "stopped", why: "Its task was cancelled." })).toBe(
      "Stopped at step 2 of 3. Its task was cancelled.",
    );
    expect(occasion.steps.map(stepStateWords)).toEqual(["Done", "In progress", "Not started"]);
    expect(stepNumberOf(occasion, "t2")).toBe(2);
    expect(stepNumberOf(occasion, "t9")).toBeNull();
  });
});
