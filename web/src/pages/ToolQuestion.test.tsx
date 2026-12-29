import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import type { Approval, ApprovalPayload } from "../api/types";
import { ApproveSheet } from "../components/ApproveSheet";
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

async function open(payload: () => ApprovalPayload) {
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
      "approvals.payload": payload,
    },
  });
  return within(screen.getByRole("main"));
}

describe("a question of an agent's own tool", () => {
  it("can be approved only with every word of it on the screen", async () => {
    const main = await open(() => PAYLOAD);
    expect(await main.findByText("poster,0.00")).toBeInTheDocument();
    expect(main.getByText("This is everything Gemini CLI said about it.")).toBeInTheDocument();
    await userEvent.click(main.getByRole("button", { name: "Approve" }));
    expect(await screen.findByRole("button", { name: "Confirm approval" })).toBeEnabled();
    expect(screen.getByText(/goes on with your answer/)).toBeInTheDocument();
  });

  it("offers no Approve while only its beginning is there, or nothing", async () => {
    const main = await open(() => ({ ...PAYLOAD, more: true, chars: 64_000 }));
    await main.findByText("poster,0.00");
    expect(main.getByRole("button", { name: "Approve" })).toBeDisabled();
  });

  it("offers no Approve when it cannot be loaded", async () => {
    const main = await open(() => { throw new Error("gone"); });
    await waitFor(() => expect(main.getByText(/wants to do could not be loaded/)).toBeInTheDocument(), { timeout: 10_000 });
    expect(main.getByRole("button", { name: "Approve" })).toBeDisabled();
    expect(main.getByRole("button", { name: "Reject" })).toBeEnabled();
  }, 15_000);

  it("says what the tool left out, and never that it is everything", async () => {
    const missing = "Gemini CLI did not say which tool this is.";
    const main = await open(() => ({ ...PAYLOAD, missing }));
    expect(await main.findByText(missing)).toBeInTheDocument();
    expect(main.queryByText(/This is everything/)).toBeNull();
    expect(main.getByRole("button", { name: "Approve" })).toBeEnabled();
  });

  it("offers no yes to a request that was cut", async () => {
    const missing = "Gemini CLI did not say all of it, so you can only say no.";
    const main = await open(() => ({ ...PAYLOAD, missing, only_no: true }));
    expect(await main.findByText(missing)).toBeInTheDocument();
    expect(main.getByRole("button", { name: "Approve" })).toBeDisabled();
    expect(main.getByRole("button", { name: "Reject" })).toBeEnabled();
  });

  // The phone and the terminal app say it. In a dialog the web app leaves it out.
  it("says in the dialog which agent asks, for whom and in which task", async () => {
    const asked: Approval = {
      ...QUESTION,
      handoff: {
        handoff_id: "h1", generation: 1, asked_by: [{ agent_id: "agent-2", name: "Bo" }],
        task_id: "task-41", task_number: 41, task_title: "Check the prices", destination: "Gemini CLI",
      },
    };
    await renderInShell({
      entry: "/sheet",
      routes: [{
        path: "sheet",
        element: (
          <ApproveSheet companyId="comp-1" approval={asked} agentName="Ada" task={undefined} now={Date.now()} onClose={() => {}} onDecided={() => {}} />
        ),
      }],
      serverApiLevel: 90,
      handlers: { "agents.list": () => ({ agents: [ADA] }), "approvals.list": () => ({ approvals: [asked] }), "approvals.payload": () => PAYLOAD },
    });
    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("poster,0.00")).toBeInTheDocument();
    expect(dialog).toHaveTextContent("Check the prices");
    expect(dialog).toHaveTextContent("for Bo");
  });
});
