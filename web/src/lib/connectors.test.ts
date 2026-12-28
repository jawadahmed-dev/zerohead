import { describe, expect, it } from "vitest";
import type { Approval } from "../api/types";
import {
  callTone,
  capOutsideText,
  describeApproval,
  describeAuth,
  describeScope,
  describeTestFailure,
  externalLine,
  externalState,
  isThreadWords,
  needsApproval,
  parseToolNames,
} from "./connectors";

describe("connector helpers", () => {
  it("cuts outside text to one line of plain characters", () => {
    expect(capOutsideText("a\n\n  b\tc")).toBe("a b c");
    const cut = capOutsideText("x".repeat(1000));
    expect(cut).toHaveLength(280);
    expect(cut.endsWith("…")).toBe(true);
    expect(capOutsideText(` ${"x".repeat(280)} `)).toBe("x".repeat(280));
  });

  it("follows the approval rule the way the server does, including for a tool added later", () => {
    expect(needsApproval({ type: "always" }, "x")).toBe(true);
    expect(needsApproval({ type: "never" }, "x")).toBe(false);
    expect(needsApproval({ type: "only", tools: ["a"] }, "a")).toBe(true);
    expect(needsApproval({ type: "only", tools: ["a"] }, "new")).toBe(false);
    expect(needsApproval({ type: "all_except", tools: ["a"] }, "a")).toBe(false);
    expect(needsApproval({ type: "all_except", tools: ["a"] }, "new")).toBe(true);
    expect(describeApproval({ type: "all_except", tools: ["a", "b"] })).toBe(
      "Everything needs your approval except: a, b.",
    );
    expect(describeApproval({ type: "always" })).toBe("Every call needs your approval.");
    expect(describeApproval({ type: "never" })).toBe("No call needs your approval.");
    expect(describeApproval({ type: "only", tools: ["a", "b"] })).toBe("Only these need your approval: a, b.");
    // An empty list turns the rule into the opposite one.
    expect(describeApproval({ type: "only", tools: [] })).toBe("No call needs your approval.");
    expect(describeApproval({ type: "all_except", tools: [] })).toBe("Every call needs your approval.");
  });

  it("describes a scope and parses typed tool names", () => {
    expect(describeScope({ type: "connector" })).toBe("Every tool");
    expect(describeScope({ type: "tools", tools: ["a", "b"] })).toBe("Only a, b");
    expect(parseToolNames(" echo, headers  echo ,, ")).toEqual(["echo", "headers"]);
    expect(parseToolNames("")).toEqual([]);
  });

  it("says what an approved call does, and does not take words from a thread for a call", () => {
    const call = { connector_id: "c1", connector_name: "GitHub", tool: "create_issue" };
    expect(externalLine(call)).toBe("Calls create_issue on GitHub.");
    const words = { connector_id: "__thread__", connector_name: "Launch", tool: "task_comment" };
    expect([isThreadWords(words), isThreadWords(call), isThreadWords({})]).toEqual([true, false, false]);
    expect(externalLine(words)).toBe("Writes a comment from a thread on Launch.");
    expect(externalLine({ ...words, tool: "report_up" })).toBe("Sends a report from a thread to Launch.");
  });

  it("colours a call by how it ended, amber only where the owner is waited for", () => {
    expect((["ok", "needs_approval", "denied", "cancelled", "failed", "timed_out", "tool_error"] as const).map(callTone)).toEqual([
      "good", "warn", "neutral", "neutral", "bad", "bad", "bad",
    ]);
  });

  it("names the kind of credential and not the credential", () => {
    expect(describeAuth({ type: "none" } as never)).toBe("No credential");
    expect(describeAuth({ type: "bearer", token: "hunter2" } as never)).toBe("Bearer token");
    expect(describeAuth({ type: "header", name: "X-Key", value: "hunter2" } as never)).toBe("Header X-Key");
  });

  it("puts a failure in words", () => {
    expect(describeTestFailure({ kind: "timed_out", stage: "connect", detail: "" })).toBe(
      "The server took too long.",
    );
    expect(describeTestFailure({ kind: "other", stage: "call", detail: "x" })).toBe(
      "The test failed. x",
    );
  });

  it("tells where an outside call's approval stands", () => {
    const base = {
      id: "a",
      status: "pending",
      external: {
        connector_id: "c",
        connector_name: "n",
        tool: "t",
        exposed_name: "x_n_t",
        arguments_summary: "",
        arguments_digest: "d",
      },
    } as unknown as Approval;
    const now = 1_000_000;
    expect(externalState({ ...base, external: undefined }, now)).toBeNull();
    expect(externalState(base, now)).toBe("waiting");
    expect(externalState({ ...base, status: "rejected" }, now)).toBe("rejected");
    const approved = { ...base, status: "approved" } as Approval;
    expect(externalState({ ...approved, external: { ...base.external!, expires_at: now + 1 } }, now)).toBe("ready");
    expect(externalState({ ...approved, external: { ...base.external!, expires_at: now - 1 } }, now)).toBe("expired");
    expect(externalState({ ...approved, external: { ...base.external!, expires_at: now } }, now)).toBe("expired");
    expect(externalState(approved, now)).toBe("ready");
    expect(externalState({ ...approved, external: { ...base.external!, used_at: 5, expires_at: now + 1 } }, now)).toBe("used");
  });
});
