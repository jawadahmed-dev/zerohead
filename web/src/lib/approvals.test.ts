import { describe, expect, it } from "vitest";
import { ApiError } from "../api/types";
import { approvalAsk, approvalDecisionPath, describeDecideError, findApprovalDecisionPath } from "./approvals";

describe("approvalAsk", () => {
  it("takes the command from the first code block and the reason from the first sentence", () => {
    const ask = approvalAsk({
      details:
        "It adds an expiry time to sessions, which is what stops the loop. It changes the production database.\n\n```sh\nsqlx migrate run --source migrations/\n```\n",
    });
    expect(ask).toEqual({
      reason: "It adds an expiry time to sessions, which is what stops the loop.",
      command: "sqlx migrate run --source migrations/",
      moreBlocks: 0,
    });
  });

  it("reads a heading or a list item as a sentence, and has no command without a block", () => {
    expect(approvalAsk({ details: "## Why\n\n- **Needed** to ship" })).toEqual({
      reason: "Why Needed to ship",
      command: null,
      moreBlocks: 0,
    });
  });

  it("says an outside call with its stored arguments", () => {
    expect(
      approvalAsk({
        details: "ignored",
        external: { connector_name: "GitHub", tool: "create_issue", arguments_summary: '{"title":"Bug"}' },
      }),
    ).toEqual({ reason: "It calls create_issue on GitHub.", command: '{"title":"Bug"}', moreBlocks: 0 });
  });

  // The owner agrees to these words, so a name in them must read as the agent wrote it.
  it.each([
    ["Drop the table `user_sessions` in prod.", "Drop the table user_sessions in prod."],
    ["Drop the table user_sessions in prod.", "Drop the table user_sessions in prod."],
    ["Delete `logs/*.gz` and `tmp/*.gz` now.", "Delete logs/*.gz and tmp/*.gz now."],
    ["Change `__init__.py` first.", "Change __init__.py first."],
    ["Set MAX_RUNS_PER_HOUR to 5 * 3.", "Set MAX_RUNS_PER_HOUR to 5 * 3."],
    ["It is **not** _reversible_, see [the *plan*](https://x.example/a_b).", "It is not reversible, see the plan."],
  ])("keeps the names in %j", (details, reason) => expect(approvalAsk({ details }).reason).toBe(reason));

  it("cuts a sentence of more than 240 characters, and shows that it did", () => {
    expect(approvalAsk({ details: "w".repeat(240) }).reason).toBe("w".repeat(240));
    expect(approvalAsk({ details: "w".repeat(241) }).reason).toBe(`${"w".repeat(240)}…`);
  });

  it("ends the reason at a sentence, not at a point inside a word", () => {
    expect(approvalAsk({ details: "Needs v1.2.3 of it. Then more." }).reason).toBe("Needs v1.2.3 of it.");
    expect(approvalAsk({ details: "Is it safe?\nYes." }).reason).toBe("Is it safe?");
    expect(approvalAsk({ details: "12. Ship   it\n- now" }).reason).toBe("Ship it now");
  });

  it("has no command for an empty block or empty arguments", () => {
    expect(approvalAsk({ details: "Why.\n```\n\n```" })).toMatchObject({ reason: "Why.", command: null });
    const external = { connector_name: "GitHub", tool: "list", arguments_summary: "  " };
    expect(approvalAsk({ details: "", external }).command).toBeNull();
  });

  describe("an update to a tracker", () => {
    const request = (action: object) =>
      JSON.stringify({
        integration_id: "i", integration_name: "Eng", kind: "linear", task_id: "t", task_number: 1,
        external_id: "x", external_key: "ENG-1", external_url: "https://linear.app/x", actor: "user", action,
      });
    const comment = request({ type: "post_comment", body: "All **done**.", comment_id: "c" });

    it("says what is written, with a comment word for word", () => {
      expect(approvalAsk({ kind: "tracker_write", details: comment })).toEqual({
        reason: "Post comment to Linear ENG-1: “All **done**.”",
        command: "All **done**.",
        moreBlocks: 0,
      });
      const status = request({
        type: "update_status", from_status: "todo", to_status: "done", external_state_id: "s", external_state_name: "Done",
      });
      expect(approvalAsk({ kind: "tracker_write", details: status })).toMatchObject({
        reason: "Update Linear ENG-1 status (To do → Done, external: Done).",
        command: null,
      });
    });

    it("is not believed from an approval of another kind, nor from details that cannot be read", () => {
      expect(approvalAsk({ kind: "plan", details: comment }).reason).not.toContain("Post comment");
      expect(approvalAsk({ kind: "tracker_write", details: "Please post it." }).reason).toBe("Please post it.");
    });
  });

  it("does not invent a reason", () => {
    expect(approvalAsk({ details: "  " })).toEqual({ reason: "The agent gave no details.", command: null, moreBlocks: 0 });
  });

  it("says how many more code blocks there are than the one it shows", () => {
    const details = "Two steps.\n\n```\nfirst\n```\n\nthen\n\n```\nsecond\n```\n\n```\nthird\n```";
    expect(approvalAsk({ details })).toMatchObject({ command: "first", moreBlocks: 2 });
    expect(approvalAsk({ details: "One.\n\n```\nonly\n```" })).toMatchObject({ command: "only", moreBlocks: 0 });
    expect(approvalAsk({ details: "No blocks." })).toMatchObject({ command: null, moreBlocks: 0 });
  });
});

describe("the page a decision was written to", () => {
  const find = (...paths: string[]) => findApprovalDecisionPath("ap1", paths);
  it("is the newest one when an earlier page had its name", () => {
    expect(approvalDecisionPath("ap1")).toBe("decisions/approval-ap1.md");
    expect(find("decisions/approval-ap1.md")).toBe("decisions/approval-ap1.md");
    expect(find("decisions/approval-ap1-10.md", "decisions/approval-ap1.md", "decisions/approval-ap1-9.md")).toBe(
      "decisions/approval-ap1-10.md",
    );
  });
  it("is never another approval's", () => {
    expect(
      find("decisions/approval-ap12.md", "decisions/approval-ap1-x.md", "decisions/approval-ap1-2.txt", "decisions/approval-ap1-2a.md"),
    ).toBeNull();
    expect(find()).toBeNull();
  });
});

describe("a decision that was refused", () => {
  const says = (code: string, message: string, tracker = false) =>
    describeDecideError(new ApiError({ code: code as never, message }), { isTrackerWrite: tracker });

  it("says that the approval counts when only the tracker could not be reached", () => {
    const words = says("conflict", "Tracker write failed or is no longer applicable: 503", true);
    expect(words).toMatchObject({ stale: true, message: expect.stringMatching(/^Your approval was recorded, but/) });
    // The same words with another code are not that.
    expect(says("invalid", "Tracker write failed or is no longer applicable").stale).toBe(false);
  });

  it("says that nothing changed when it was decided before, or is gone", () => {
    expect(says("conflict", "already decided")).toMatchObject({ stale: true, message: expect.stringMatching(/Nothing was changed\.$/) });
    expect(says("conflict", "already decided", true)).toMatchObject({ stale: true, message: expect.stringMatching(/^This tracker update was already/) });
    expect(says("not_found", "x")).toEqual({ stale: true, message: "This approval no longer exists. Nothing was changed." });
    expect(says("not_found", "x", true)).toEqual({ stale: true, message: "This approval no longer exists." });
  });

  it("leaves the approval open for every other refusal, and passes its words on", () => {
    expect(says("invalid", " No reason given. ")).toEqual({ stale: false, message: "The server refused the decision: No reason given." });
    expect(says("invalid", " ")).toEqual({ stale: false, message: "The server refused the decision." });
    expect(describeDecideError(new Error("Connection lost."))).toEqual({ stale: false, message: "Connection lost." });
    for (const error of [new Error(" "), "text", undefined]) {
      expect(describeDecideError(error)).toEqual({ stale: false, message: expect.stringMatching(/^Could not save the decision/) });
    }
  });
});
