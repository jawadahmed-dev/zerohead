import { describe, expect, it } from "vitest";
import type { Activity } from "../api/types";
import { activityActor, activityWords } from "./activityWords";

const entry = (action: string, details: unknown = {}, actor: Activity["actor"] = "user") =>
  ({ id: "a", actor, action, entity_type: "task", entity_id: "t", details, created_at: 1 }) as Activity;

describe("the words of the activity log", () => {
  it.each([
    [entry("task.created"), "created the task"],
    [entry("tool.hire_agent"), "asked to hire an agent"],
    [entry("tool.x_shop_send_mail"), "used x shop send mail"],
    [entry("run.finished", { status: "failed" }), "could not finish a run"],
    [entry("run.finished", { status: "a new one" }), "ended a run"],
    // From a newer computer: no code on the screen, and nothing borrowed from an object's own names.
    [entry("space_ship.took_off"), "space ship took off"],
    [entry("constructor"), "constructor"],
  ])("%o", (one, words) => {
    expect(activityWords(one)).toBe(words);
    expect(activityWords(one)).not.toMatch(/[._]/);
  });

  it("gives a run to the agent that did it", () => {
    expect(activityActor(entry("run.finished", { agent_id: "ada" }, "system"))).toBe("agent:ada");
    expect(activityActor(entry("run.finished", null, "system"))).toBe("system");
    expect(activityActor(entry("task.created"))).toBe("user");
  });
});
