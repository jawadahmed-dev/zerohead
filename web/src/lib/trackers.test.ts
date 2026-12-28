import { describe, expect, it } from "vitest";
import type { Agent, TaskTrackerLinkSummary, TrackerWriteRequest } from "../api/types";
import {
  approvalKindLabel,
  formatContainerPath,
  formatPollInterval,
  looksLikeSerializedTrackerWrite,
  parseTrackerWriteRequest,
  safeExternalTrackerUrl,
  trackerLinkBadgeAriaLabel,
  trackerWriteActorName,
  trackerWriteFromApproval,
  trackerWriteSummary,
} from "./trackers";

const base = {
  integration_id: "i1",
  integration_name: "Engineering",
  kind: "linear",
  task_id: "t1",
  task_number: 7,
  external_id: "x1",
  external_key: "ENG-123",
  external_url: "https://linear.app/acme/issue/ENG-123",
  actor: "agent:a1",
};
const status = {
  type: "update_status",
  from_status: "todo",
  to_status: "in_progress",
  external_state_id: "s1",
  external_state_name: "Started",
};
const comment = { type: "post_comment", body: "Done.", comment_id: "c1" };
const parse = (value: unknown) => parseTrackerWriteRequest(JSON.stringify(value));

describe("parseTrackerWriteRequest", () => {
  it("reads a change of status and a comment", () => {
    expect(parse({ ...base, action: status })).toEqual({ ...base, action: status });
    expect(parse({ ...base, kind: "clickup", action: comment })?.action).toEqual(comment);
    expect(parseTrackerWriteRequest(`\n ${JSON.stringify({ ...base, action: comment })} `)).not.toBeNull();
  });

  // The owner approves what these fields say, so one that is missing must never be drawn as if it were there.
  it.each(Object.keys(base))("refuses a request whose %s is missing or not of its type", (field) => {
    const { [field as keyof typeof base]: _gone, ...without } = base;
    expect(parse({ ...without, action: comment })).toBeNull();
    expect(parse({ ...base, [field]: field === "task_number" ? "7" : 7, action: comment })).toBeNull();
  });

  it.each([
    ...Object.keys(status).slice(1).map((field) => [field, status] as const),
    ...Object.keys(comment).slice(1).map((field) => [field, comment] as const),
  ])("refuses an action whose %s is missing", (field, action) => {
    expect(parse({ ...base, action: { ...action, [field]: undefined } })).toBeNull();
    expect(parse({ ...base, action: { ...action, [field]: 1 } })).toBeNull();
  });

  it("refuses a tracker, a status or an action it does not know", () => {
    expect(parse({ ...base, kind: "jira", action: comment })).toBeNull();
    expect(parse({ ...base, action: { ...status, from_status: "gone" } })).toBeNull();
    expect(parse({ ...base, action: { ...status, to_status: "gone" } })).toBeNull();
    expect(parse({ ...base, action: { ...comment, type: "delete_issue" } })).toBeNull();
    expect(parse({ ...base, action: null })).toBeNull();
    expect(parse({ ...base, action: "post_comment" })).toBeNull();
  });

  it.each([null, undefined, "", "  ", "plain words", "[]", "null", '{"integration_id":'])("reads nothing from %j", (raw) =>
    expect(parseTrackerWriteRequest(raw)).toBeNull(),
  );

  it("believes only an approval of its own kind", () => {
    const details = JSON.stringify({ ...base, action: comment });
    expect(trackerWriteFromApproval({ kind: "tracker_write", details })?.external_key).toBe("ENG-123");
    expect(trackerWriteFromApproval({ kind: "external_action", details })).toBeNull();
    expect(trackerWriteFromApproval(null)).toBeNull();
  });
});

describe("looksLikeSerializedTrackerWrite", () => {
  it("knows one from a field only it has, or from two others, also when it was cut", () => {
    expect(looksLikeSerializedTrackerWrite('  {"external_key": "ENG-1", "bo…')).toBe(true);
    expect(looksLikeSerializedTrackerWrite('{"task_id":"t","actor":"user"…')).toBe(true);
  });
  it.each([null, "", '{"task_id":"t"}', '"external_key": "ENG-1"', "{ braces in words }"])("leaves %j alone", (raw) =>
    expect(looksLikeSerializedTrackerWrite(raw)).toBe(false),
  );
});

describe("safeExternalTrackerUrl", () => {
  it("opens an https address", () =>
    expect(safeExternalTrackerUrl(" https://linear.app/a ")).toBe("https://linear.app/a"));
  it.each([
    "http://linear.app/a",
    "javascript:alert(1)",
    "https://user@linear.app/a",
    "https://:secret@linear.app/a",
    "linear.app/a",
    "  ",
    "",
    null,
  ])("does not open %j", (raw) => expect(safeExternalTrackerUrl(raw)).toBeNull());
});

describe("words", () => {
  const request = (action: unknown, extra = {}) => ({ ...base, ...extra, action }) as TrackerWriteRequest;

  it("says what will be written, and where", () => {
    expect(trackerWriteSummary(request(status))).toBe(
      "Update Linear ENG-123 status (To do → In progress, external: Started).",
    );
    expect(trackerWriteSummary(request({ ...comment, body: " two\n\n lines " }, { kind: "clickup" }))).toBe(
      "Post comment to ClickUp ENG-123: “two lines”",
    );
  });

  it("cuts a comment of more than 140 characters, and shows that it did", () => {
    const words = (length: number) => trackerWriteSummary(request({ ...comment, body: "b".repeat(length) }));
    expect(words(140)).toContain(`“${"b".repeat(140)}”`);
    expect(words(141)).toContain(`“${"b".repeat(139)}…”`);
  });

  it("names who asked", () => {
    const agents = new Map([["a1", { name: "Ada" } as Agent]]);
    expect(trackerWriteActorName(request(comment), agents)).toBe("Ada");
    expect(trackerWriteActorName(request(comment, { actor: "agent:0123456789" }))).toBe("Agent 01234567");
    expect(trackerWriteActorName(request(comment, { actor: "user" }))).toBe("You");
    expect(trackerWriteActorName(request(comment, { actor: "system" }))).toBe("System");
  });

  it("says why a link does not sync, and only then", () => {
    const link = { kind: "linear", external_key: "ENG-1", sync_state: "error", last_error: "No access" } as TaskTrackerLinkSummary;
    expect(trackerLinkBadgeAriaLabel(link)).toBe("Linear ENG-1 — Sync error (No access)");
    expect(trackerLinkBadgeAriaLabel({ ...link, last_error: null })).toBe("Linear ENG-1 — Sync error");
    expect(trackerLinkBadgeAriaLabel({ ...link, sync_state: "synced" })).toBe("Linear ENG-1 — Synced");
  });

  it("says how often it asks", () => {
    expect([30, 60, 90, 300].map(formatPollInterval)).toEqual(["Every 30s", "Every 1 min", "Every 90s", "Every 5 min"]);
    expect(formatPollInterval(0)).toBe("Every 0s");
  });

  it("shows where a list stands, without parents that have no name", () => {
    const container = { id: "c", name: "Bugs", parents: [{ id: "a", name: "Acme" }, { id: "b", name: "" }] };
    expect(formatContainerPath(container as never)).toBe("Acme / Bugs");
  });

  it("names an approval's kind, and shows one it does not know as it is", () => {
    expect(approvalKindLabel("tracker_write")).toBe("Tracker update");
    expect(approvalKindLabel("spend_more")).toBe("spend_more");
    // An agent chooses the word, so it can be the name of something every object has.
    expect(approvalKindLabel("constructor")).toBe("constructor");
  });
});
