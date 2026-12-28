import { describe, expect, it } from "vitest";
import type { Approval, HireRequest, Project } from "../api/types";
import { decidedWords, deleteSummary, hireFacts, hireSummary, ownInstructionsChoice, ownInstructionsCurrent, ownInstructionsWords } from "./hiring";

const hire: HireRequest = {
  name: "Bo",
  title: "Tester",
  adapter: "claude_code",
  model: "sonnet",
  instructions: "Test every change.",
  reason: "Nobody tests.",
};

function approval(over: Partial<Approval>): Approval {
  return {
    id: "ap1",
    kind: "hire_agent",
    title: "Hire Bo",
    details: "",
    agent_id: "ada",
    run_id: "r1",
    task_id: null,
    blocked_task: false,
    status: "pending",
    decided_by: null,
    decided_at: null,
    reason: null,
    hire,
    created_at: 1,
    updated_at: 1,
    ...over,
  };
}

describe("a hire in words", () => {
  it("says who, what, which tool and why", () => {
    expect(hireFacts(hire)).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Why", value: "Nobody tests." },
    ]);
    expect(hireFacts({ ...hire, model: undefined })[2]).toEqual({ label: "Tool", value: "Claude Code" });
    expect(hireSummary(hire)).toBe("Wants to hire Bo, Tester, on Claude Code.");
  });

  it("names the attached projects and which one is default", () => {
    const website: Project = { id: "p1", name: "Website", path: "/repo/website", environment: "local", created_at: 1, updated_at: 1 };
    const docs: Project = { id: "p2", name: "Docs", path: "/repo/docs", environment: "local", created_at: 1, updated_at: 1 };
    const projects = [website, docs];
    const hireWithProjects: HireRequest = {
      ...hire,
      project_ids: ["p1", "p2"],
      default_project_id: "p2",
    };
    expect(hireFacts(hireWithProjects, projects)).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Projects", value: "Website, Docs (default)" },
      { label: "Why", value: "Nobody tests." },
    ]);
    expect(hireFacts(hire, projects)).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Why", value: "Nobody tests." },
    ]);
  });

  it("names the fallback, the workspace and the start state of a full-control hire", () => {
    expect(
      hireFacts({ ...hire, fallback_mode: "off", workspace_mode: "in_place", paused: true }),
    ).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Fallback", value: "Off" },
      { label: "Workspace", value: "In place" },
      { label: "Starts paused", value: "Yes" },
      { label: "Why", value: "Nobody tests." },
    ]);
    expect(
      hireFacts({
        ...hire,
        fallback_mode: "custom",
        fallback_chain: [{ adapter: "codex", model: "o3" }],
      }),
    ).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Fallback", value: "Codex (o3)" },
      { label: "Why", value: "Nobody tests." },
    ]);
    expect(hireFacts({ ...hire, fallback_mode: "inherit" })).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Fallback", value: "Follows company default" },
      { label: "Why", value: "Nobody tests." },
    ]);
    expect(hireFacts({ ...hire, fallback_mode: "custom" })).toEqual([
      { label: "Name", value: "Bo" },
      { label: "Role", value: "Tester" },
      { label: "Tool", value: "Claude Code, model sonnet" },
      { label: "Fallback", value: "None" },
      { label: "Why", value: "Nobody tests." },
    ]);
  });

  // What is left out here is agreed to without being seen.
  it("says every power and setting the hire asks for", () => {
    const facts = (over: Partial<HireRequest>) =>
      Object.fromEntries(hireFacts({ ...hire, ...over }).map(({ label, value }) => [label, value]));
    expect(facts({ team_name: "Design", team_id: "t1" }).Team).toBe("Design");
    expect(facts({ team_id: "t1" }).Team).toBe("t1");
    expect(facts({ heartbeat_interval_s: 3600 }).Wakes).toBe("Every hour");
    expect([facts({ trust: "trusted" })["Memory trust"], facts({ trust: "low" })["Memory trust"]]).toEqual(["Trusted", "Low"]);
    for (const [on, word] of [[true, "On"], [false, "Off"]] as const) {
      expect(facts({ can_edit_own_instructions: on })["Can change its own instructions"]).toBe(word);
      expect(facts({ use_all_connectors: on })["Uses every connector"]).toBe(word);
    }
    expect(facts({ workspace_mode: "worktree" }).Workspace).toBe("Worktree");
    expect(facts({ project_ids: ["p9"] }).Projects).toBe("p9");
    expect(facts({ project_ids: [], default_project_id: "p9" })).not.toHaveProperty("Projects");
    // Without a value nothing is said, not even "Off".
    expect(Object.keys(facts({}))).toEqual(["Name", "Role", "Tool", "Why"]);
  });

  it("says the tool's settings, with names of secrets and never what they hold", () => {
    const adapter_config = {
      model: "sonnet", permission_mode: "bypassPermissions", later_setting: 3, later_switch: false, empty: "", none: null,
      env: { B_TOKEN: "hunter2", A_TOKEN: { set: true } },
    };
    const facts = hireFacts({ ...hire, adapter_config });
    const words = facts.map(({ label, value }) => `${label}: ${value}`);
    expect(words).toContain("Permission mode: bypassPermissions");
    expect(words).toContain("later_setting: 3");
    expect(words).toContain("later_switch: Off");
    expect(words).toContain("Environment: A_TOKEN, B_TOKEN");
    expect(JSON.stringify(facts)).not.toContain("hunter2");
    expect(facts.some(({ label }) => ["empty", "none", "env", "model"].includes(label))).toBe(false);
    // Each once, in an order that does not change, and nothing that has no words of its own.
    expect(new Set(facts.map(({ label }) => label)).size).toBe(facts.length);
    const odd = hireFacts({ ...hire, adapter_config: { zeta: "z", alpha: ["a"], beta: "b", permission_mode: "", effort: null } });
    expect(odd.slice(3, -1)).toEqual([{ label: "beta", value: "b" }, { label: "zeta", value: "z" }]);
    const web = hireFacts({ ...hire, adapter: "http", adapter_config: { headers: { Authorization: "hunter2" } } });
    expect(web).toContainEqual({ label: "Headers", value: "Authorization" });
    expect(hireFacts({ ...hire, adapter_config: { env: {} } }).map(({ label }) => label)).not.toContain("Environment");
  });

  it("says what was sent to a tracker, or that nothing was", () => {
    const details = JSON.stringify({
      integration_id: "i", integration_name: "Eng", kind: "linear", task_id: "t", task_number: 1, external_id: "x", external_key: "ENG-1",
      external_url: "https://linear.app/x", actor: "user", action: { type: "post_comment", body: "b", comment_id: "c" },
    });
    const saved = approval({ kind: "tracker_write", details, hire: undefined });
    expect(decidedWords("approved", saved, "Ada", false)).toBe("Approved. Sent the update to Linear (ENG-1).");
    expect(decidedWords("rejected", saved, "Ada", false)).toBe("Rejected. Nothing was sent to Linear (ENG-1).");
    expect(decidedWords("rejected", { ...saved, details: "" }, "Ada", false)).toBe("Rejected. Nothing was sent to the external tracker.");
  });

  it("does not call a change made that the computer refused", () => {
    const change = approval({ kind: "automation_change", hire: undefined, status: "rejected", reason: " The routine is gone. " });
    expect(decidedWords("approved", change, "Ada", false)).toBe("The routine is gone.");
    expect(decidedWords("approved", { ...change, reason: " " }, "Ada", false)).toBe("The change was not made.");
    expect(decidedWords("approved", { ...change, status: "approved" }, "Ada", false)).toBe("Approved. Ada will run again once.");
    expect(decidedWords("rejected", change, "Ada", false)).toBe("Rejected. Ada will run again once.");
    expect(decidedWords("approved", approval({ status: "rejected" }), "Ada", false)).toMatch(/^Not hired\. Nothing was made\./);
    const tim = { agent_id: "tim", name: "Tim", title: "Toolsmith" };
    const refused = approval({ status: "rejected", hire: undefined, delete: tim });
    expect(decidedWords("approved", refused, "Ada", false)).toMatch(/^Not deleted\. Nothing was deleted\./);
    expect(decidedWords("rejected", refused, "Ada", false)).toBe("Rejected. Ada will run again once.");
  });

  it("says what the decision did", () => {
    const hired = approval({ status: "approved", hire: { ...hire, agent_id: "bo" } });
    expect(decidedWords("approved", hired, "Ada", false)).toBe(
      "Approved. Bo is in the team, paused: resume it to start its introduction. Ada will run again once.",
    );
    const refused = approval({
      status: "rejected",
      reason: "Not hired: Codex is not a connected agent tool, so no agent can run on it.",
    });
    expect(decidedWords("approved", refused, "Ada", false)).toBe(
      "Not hired: Codex is not a connected agent tool, so no agent can run on it. Nothing was made. Ada will run again once.",
    );
    expect(decidedWords("rejected", approval({ status: "rejected" }), "Ada", true)).toBe(
      "Rejected. Ada will run again once, and is shown your reason.",
    );
    expect(decidedWords("approved", approval({ status: "approved", hire: undefined }), "Ada", false)).toBe(
      "Approved. Ada will run again once.",
    );
    const tim = { agent_id: "tim", name: "Tim", title: "Toolsmith" };
    expect(deleteSummary(tim)).toBe("Wants Tim, Toolsmith, deleted for good.");
    expect(decidedWords("approved", approval({ status: "approved", hire: undefined, delete: tim }), "Ada", false)).toBe(
      "Approved. Tim is deleted for good. Ada will run again once.",
    );
    expect(
      decidedWords(
        "approved",
        approval({ status: "rejected", hire: undefined, delete: tim, reason: "Not deleted: Tim is no longer below Ada." }),
        "Ada",
        false,
      ),
    ).toBe("Not deleted: Tim is no longer below Ada. Nothing was deleted. Ada will run again once.");
  });
});

describe("own instructions", () => {
  it("names the effective value and where it comes from", () => {
    expect(ownInstructionsWords(undefined, false)).toBe("Company setting (Off)");
    expect(ownInstructionsWords(null, true)).toBe("Company setting (On)");
    expect(ownInstructionsWords(true, false)).toBe("On");
    expect(ownInstructionsWords(false, true)).toBe("Off");
  });

  it("chooses what the agent has now", () => {
    expect([undefined, null, true, false].map(ownInstructionsCurrent)).toEqual(["company", "company", "on", "off"]);
  });

  it("turns a choice into what agents.update sends", () => {
    expect(ownInstructionsChoice("company")).toBeNull();
    expect(ownInstructionsChoice("on")).toBe(true);
    expect(ownInstructionsChoice("off")).toBe(false);
  });
});
