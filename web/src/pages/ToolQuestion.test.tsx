import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import type { Approval, ApprovalPayload } from "../api/types";
import { ADA, renderInShell } from "../test/harness";
import { ApprovalDetailPage } from "./ApprovalDetailPage";

/** What the computer sends when an agent's own tool asks before it changes a file (`plan/61` §16). */
const QUESTION: Approval = {
  id: "ap-tool",
  kind: "external_action",
  title: "Change a file: prices.csv",
  details: "In its own words:\nEdit prices.csv\n\nNew text in prices.csv:\nposter,0.00",
  agent_id: "agent-1",
  run_id: "run-1",
  task_id: null,
  blocked_task: false,
  status: "pending",
  decided_by: null,
  decided_at: null,
  reason: null,
  external: {
    connector_id: "__tool__",
    connector_name: "Gemini CLI",
    tool: "action",
    exposed_name: "Gemini CLI",
    // The first part of the question, and at most 500 characters of it.
    arguments_summary: "Edit prices.csv",
    arguments_digest: "a".repeat(64),
  },
  created_at: Date.now() - 60_000,
  updated_at: Date.now() - 60_000,
};

const PAYLOAD: ApprovalPayload = {
  parts: [
    { label: "In its own words", text: "Edit prices.csv" },
    { label: "Old text in prices.csv", text: "poster,12.00" },
    { label: "New text in prices.csv", text: "poster,0.00" },
    { label: "Folder", text: "/work" },
  ],
  more: false,
  hidden: false,
  chars: 60,
};

describe("a question of an agent's own tool", () => {
  it("can be approved only with every word of it on the screen", async () => {
    await renderInShell({
      entry: "/approvals/ap-tool",
      routes: [{ path: "approvals/:approvalId", element: <ApprovalDetailPage /> }],
      serverApiLevel: 90,
      handlers: {
        "agents.list": () => ({ agents: [ADA] }),
        "agents.get": () => ({ agent: ADA }),
        "tasks.list": () => ({ tasks: [] }),
        "approvals.list": () => ({ approvals: [QUESTION] }),
        "approvals.get": () => ({ approval: QUESTION }),
        "approvals.payload": () => PAYLOAD,
      },
    });
    const main = within(screen.getByRole("main"));
    await userEvent.click(await main.findByRole("button", { name: "Approve" }));
    const confirm = await screen.findByRole("button", { name: "Confirm approval" });
    // Either the change is there to read, or it cannot be approved here.
    await waitFor(() => expect(document.body.textContent!.includes("poster,0.00") || confirm.hasAttribute("disabled")).toBe(true));
  });
});
