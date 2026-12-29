import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import type { HarnessInfo } from "../api/types";
import { ADA, renderInShell, type RpcHandlers } from "../test/harness";
import { fiveTools, tool } from "../test/harnessTools";
import { AgentDetailPage } from "./AgentDetailPage";
import { AgentToolsPage } from "./AgentToolsPage";
import { HomePage } from "./HomePage";
import { SettingsPage } from "./SettingsPage";

afterEach(() => window.localStorage.clear());

const ROUTES = [
  { index: true, element: <HomePage /> },
  { path: "settings", element: <SettingsPage /> },
  { path: "settings/:section", element: <SettingsPage /> },
  { path: "settings/agent-tools", element: <AgentToolsPage /> },
  { path: "agents/:agentId", element: <AgentDetailPage /> },
];

/** A computer whose tools change as the app presses its buttons. */
function computer(initial: HarnessInfo[], waiting: unknown[] = []) {
  const rows = [...initial];
  const set = (harness: string, change: Partial<HarnessInfo>) => {
    const at = rows.findIndex((row) => row.harness === harness);
    rows[at] = { ...rows[at]!, ...change } as HarnessInfo;
    return rows[at]!;
  };
  const handlers: RpcHandlers = {
    "harness.list": () => ({ harnesses: rows }),
    "harness.check": (p) => ({ harness: rows.find((row) => row.harness === p["harness"]) }),
    "harness.waiting": () => ({ agents: waiting }),
    "harness.connect": (p) => ({
      harness: set(String(p["harness"]), {
        state: "connected",
        path: String(p["path"] ?? "/usr/bin/codex"),
        version: "codex-cli 0.172.0",
        connected_at: 5,
      }),
    }),
    "harness.disconnect": (p) => ({ harness: set(String(p["harness"]), { state: "not_connected" }) }),
    "harness.install": (p) => ({
      harness: set(String(p["harness"]), {
        install: {
          ...rows.find((row) => row.harness === p["harness"])!.install,
          run: { state: "running", output: ["$ curl …", "downloading"], started_at: 1 },
        },
      }),
    }),
    "agents.list": () => ({ agents: [ADA] }),
    "agents.get": () => ({ agent: ADA }),
  };
  return { rows, handlers };
}

async function open(entry: string, handlers: RpcHandlers, level?: number) {
  return renderInShell({ entry, routes: ROUTES, handlers, ...(level ? { serverApiLevel: level } : {}) });
}

const details = (row: HTMLElement) => row.querySelector("details") as HTMLDetailsElement;

describe("Agent tools", () => {
  it("is one quiet row per tool: its name, its state in words, one action, and Details closed", async () => {
    const { handlers } = computer(fiveTools());
    await open("/settings/agent-tools", handlers);
    const claude = await screen.findByTestId("tool-claude_code");
    await waitFor(() =>
      expect(within(claude).getByTestId("tool-state")).toHaveTextContent(
        "Connected · 2.1.332 (Claude Code) · signed in",
      ),
    );
    expect(within(claude).getByRole("button", { name: "Disconnect Claude Code" })).toBeInTheDocument();
    expect(within(screen.getByTestId("tool-codex")).getByTestId("tool-state")).toHaveTextContent(
      "Installed, not connected",
    );
    expect(within(screen.getByTestId("tool-pi")).getByTestId("tool-state")).toHaveTextContent(
      "Not installed",
    );
    // One action each: nothing else is a button outside Details.
    for (const name of ["codex", "pi"]) {
      const row = screen.getByTestId(`tool-${name}`);
      const outside = within(row)
        .getAllByRole("button")
        .filter((button) => !details(row).contains(button));
      expect(outside).toHaveLength(1);
    }
    // Everything else is under Details, closed.
    for (const row of screen.getAllByRole("listitem").filter((li) => li.querySelector("details"))) {
      expect(details(row).open).toBe(false);
    }
    expect(within(claude).getByText("/home/me/.local/bin/claude")).toBeInTheDocument();
    expect(within(claude).getByText(/adds nothing to Claude Code's own settings/)).toBeInTheDocument();
  });

  it("connects a tool only when its button is pressed", async () => {
    const { handlers } = computer(fiveTools());
    const view = await open("/settings/agent-tools", handlers);
    const codex = await screen.findByTestId("tool-codex");
    await waitFor(() => expect(view.calls.some((c) => c.method === "harness.check")).toBe(true));
    expect(view.calls.some((c) => c.method === "harness.connect")).toBe(false);
    await userEvent.setup().click(within(codex).getByRole("button", { name: "Connect Codex" }));
    await waitFor(() =>
      expect(within(codex).getByTestId("tool-state")).toHaveTextContent(/^Connected/),
    );
    expect(view.calls.filter((c) => c.method === "harness.connect")).toHaveLength(1);
    expect(within(codex).getByText("codex-cli 0.172.0")).toBeInTheDocument();
  });

  it("asks before disconnecting, says what stops, and shows what was left behind", async () => {
    const LEFT =
      "Claude Code is disconnected. zerohead left its entry in /x/mcp.json because it is not strict JSON; remove it yourself.";
    const { rows, handlers } = computer(fiveTools());
    handlers["harness.disconnect"] = (p) => {
      const left = tool(p["harness"] as "claude_code", { state: "not_connected", path: "/x/claude" });
      rows[0] = left;
      return { harness: left, notice: LEFT };
    };
    const view = await open("/settings/agent-tools", handlers);
    const claude = await screen.findByTestId("tool-claude_code");
    const user = userEvent.setup();
    await user.click(within(claude).getByRole("button", { name: "Disconnect Claude Code" }));
    expect(within(claude).getByText(/start no new run until you connect it again/)).toBeInTheDocument();
    expect(view.calls.some((c) => c.method === "harness.disconnect")).toBe(false);
    await user.click(within(claude).getByRole("button", { name: "Disconnect Claude Code" }));
    await waitFor(() =>
      expect(within(claude).getByTestId("tool-state")).toHaveTextContent("Installed, not connected"),
    );
    expect(within(claude).getByRole("status")).toHaveTextContent("remove it yourself");
  });

  it("Install says what happens in plain words, keeps the exact command one press away, and sends it as the confirmation only from the second press", async () => {
    const { handlers } = computer(fiveTools());
    const view = await open("/settings/agent-tools", handlers);
    const pi = await screen.findByTestId("tool-pi");
    const user = userEvent.setup();
    expect(details(pi).open).toBe(false);
    await user.click(within(pi).getByRole("button", { name: "Install Pi" }));
    const ask = within(pi).getByTestId("install-ask");
    expect(within(ask).getByRole("link", { name: "its maker's own installer" })).toHaveAttribute("href", expect.stringContaining("vendor.test"));
    expect(ask).toHaveTextContent("on this computer, for you only. zerohead does not check that installer.");
    const command = within(ask).getByLabelText("Pi install command");
    expect(command).toHaveTextContent("curl -fsSL https://vendor.test/pi/install.sh | bash");
    expect(command.closest("details")!.open).toBe(false);
    await user.click(within(ask).getByText("What will be run"));
    expect(command.closest("details")!.open).toBe(true);
    expect(view.calls.some((c) => c.method === "harness.install")).toBe(false);
    await user.click(within(pi).getByRole("button", { name: "Install it" }));
    await waitFor(() => expect(view.calls.some((c) => c.method === "harness.install")).toBe(true));
    expect(view.calls.find((c) => c.method === "harness.install")!.params).toEqual({
      harness: "pi",
      confirm: "curl -fsSL https://vendor.test/pi/install.sh | bash",
    });
    expect(await within(pi).findByLabelText("Pi installer output")).toHaveTextContent("downloading");
  });

  it("says on the row what to do about a connected tool that is not signed in", async () => {
    const { handlers } = computer([
      tool("claude_code", { state: "connected", path: "/x/claude", check: { sign_in: "not_signed_in" } as HarnessInfo["check"] }),
      ...fiveTools().slice(1),
    ]);
    await open("/settings/agent-tools", handlers);
    const claude = await screen.findByTestId("tool-claude_code");
    const advice = within(claude).getByText(/is not signed in, so your bots cannot answer with it yet/);
    expect(advice.closest("details")).toBeNull();
    expect(advice).toHaveTextContent("On the computer, open a terminal, type");
  });

  it("names the newer tools, says what they need, and leaves a program by its path out", async () => {
    const { handlers } = computer([
      tool("acp_goose", { label: "goose", state: "not_connected", path: "/x/goose", notes: ["goose needs a model provider of your own."] }),
      tool("acp_kimi", { label: "Kimi Code", state: "connected", path: "/x/kimi", can_sign_in: true, check: { sign_in: "unknown" } as HarnessInfo["check"] }),
      tool("acp_other", { label: "Another program", state: "not_installed", program: "" }),
    ]);
    await open("/settings/agent-tools", handlers);
    expect(within(await screen.findByTestId("tool-acp_goose")).getByText("goose needs a model provider of your own.")).toBeInTheDocument();
    expect(within(screen.getByTestId("tool-acp_kimi")).getByText(/cannot say whether it is signed in/)).toBeInTheDocument();
    expect(screen.queryByTestId("tool-acp_other")).toBeNull();
  });

  it("signs in from the row: the page, the code it shows, and one try at a time", async () => {
    const { rows, handlers } = computer([
      tool("claude_code", { state: "connected", path: "/x/claude", can_sign_in: true, check: { sign_in: "not_signed_in" } as HarnessInfo["check"] }),
      ...fiveTools().slice(1),
    ]);
    const going = (state: string, more: object = {}) => {
      rows[0] = { ...rows[0]!, signing_in: { state, takes_code: true, started_at: 1, ...more } as HarnessInfo["signing_in"] };
      return { harness: rows[0]! };
    };
    handlers["harness.sign_in_start"] = () => going("waiting", { url: "https://claude.ai/oauth/authorize?z-1" });
    handlers["harness.sign_in_code"] = (p) => (p["code"] === "good" ? going("finishing") : going("failed", { error: "The code did not work. Sign in again to get a new one." }));
    const view = await open("/settings/agent-tools", handlers);
    const claude = await screen.findByTestId("tool-claude_code");
    const user = userEvent.setup();
    await user.dblClick(within(claude).getByRole("button", { name: "Sign in to Claude Code" }));
    const page = await within(claude).findByRole("link", { name: "Open the sign-in page" });
    expect(page).toHaveAttribute("href", "https://claude.ai/oauth/authorize?z-1");
    expect(page).toHaveAttribute("rel", "noopener noreferrer");
    expect(view.calls.filter((c) => c.method === "harness.sign_in_start")).toHaveLength(1);
    // No terminal and no command on the way.
    expect(within(claude).getByTestId("tool-sign-in")).not.toHaveTextContent(/terminal|command|token|key/i);

    await user.type(within(claude).getByLabelText(/paste it here/), " bad {Enter}");
    expect(await within(claude).findByRole("alert")).toHaveTextContent("The code did not work.");
    await user.click(within(claude).getByRole("button", { name: "Try again" }));
    const box = await within(claude).findByLabelText(/paste it here/);
    expect(box).toHaveValue("");
    await user.type(box, "good{Enter}");
    expect(await within(claude).findByText("Checking the sign-in…")).toBeInTheDocument();
    rows[0] = { ...rows[0]!, signing_in: undefined, check: { sign_in: "signed_in", checked_at: 2 } as HarnessInfo["check"] };
    await waitFor(() => expect(within(claude).queryByTestId("tool-sign-in")).toBeNull(), { timeout: 3_000 });
    expect(within(claude).getByTestId("tool-state")).toHaveTextContent("signed in");
  });

  it("shows a code to type on the page, and Cancel ends it", async () => {
    const { rows, handlers } = computer([
      ...fiveTools().slice(0, 1),
      tool("codex", {
        state: "connected", path: "/x/codex", can_sign_in: true, check: { sign_in: "not_signed_in" } as HarnessInfo["check"],
        signing_in: { state: "waiting", url: "https://auth.openai.com/codex/device", code: "ABCD-EFGH5", takes_code: false, started_at: 1 },
      }),
      ...fiveTools().slice(2),
    ]);
    handlers["harness.sign_in_cancel"] = () => {
      rows[1] = { ...rows[1]!, signing_in: undefined };
      return { harness: rows[1]! };
    };
    await open("/settings/agent-tools", handlers);
    const codex = await screen.findByTestId("tool-codex");
    expect(within(codex).getByLabelText("Code for Codex")).toHaveTextContent("ABCD-EFGH5");
    expect(within(codex).queryByLabelText(/paste it here/)).toBeNull();
    await userEvent.setup().click(within(codex).getByRole("button", { name: "Cancel" }));
    expect(await within(codex).findByRole("button", { name: "Sign in to Codex" })).toBeInTheDocument();
  });

  it("where it cannot install, it says to follow the vendor's steps and offers no Install", async () => {
    const { handlers } = computer([
      tool("claude_code", {
        install: { supported: false, command: "curl x | bash", vendor_url: "https://vendor.test/c" },
      }),
      tool("codex"),
      tool("cursor"),
      tool("opencode"),
      tool("pi"),
    ]);
    await open("/settings/agent-tools", handlers);
    const claude = await screen.findByTestId("tool-claude_code");
    expect(within(claude).getByText(/cannot install Claude Code on this computer/)).toBeInTheDocument();
    expect(within(claude).queryByRole("button", { name: /Install/ })).toBeNull();
  });

  it("says a failed install in words, keeps its output, and opens the details itself", async () => {
    const { rows, handlers } = computer(fiveTools());
    rows[4] = {
      ...rows[4]!,
      install: {
        ...rows[4]!.install,
        run: {
          state: "failed",
          output: ["no space left"],
          started_at: 1,
          finished_at: 2,
          error: "the vendor's installer exited with code 7. Read its output above.",
        },
      },
    };
    await open("/settings/agent-tools", handlers);
    const pi = await screen.findByTestId("tool-pi");
    expect(within(pi).getByTestId("tool-state")).toHaveTextContent("The install failed");
    expect(details(pi).open).toBe(true);
    expect(within(pi).getByText(/exited with code 7/)).toBeInTheDocument();
    expect(within(pi).getByLabelText("Pi installer output")).toHaveTextContent("no space left");
    expect(within(pi).getByRole("button", { name: "Install Pi" })).toHaveTextContent("Try again");
  });

  it("an install that finished but left nothing zerohead can find says to give the full path", async () => {
    const { rows, handlers } = computer(fiveTools());
    rows[4] = {
      ...rows[4]!,
      install: {
        ...rows[4]!.install,
        run: { state: "succeeded", output: ["done"], started_at: 1, finished_at: 2 },
      },
    };
    await open("/settings/agent-tools", handlers);
    const pi = await screen.findByTestId("tool-pi");
    expect(within(pi).getByTestId("tool-state")).toHaveTextContent(
      "Installed, but zerohead could not find it. Give its full path.",
    );
    expect(details(pi).open).toBe(true);
    expect(within(pi).getByLabelText(/Give its full path/)).toBeInTheDocument();
    expect(within(pi).getByRole("button", { name: "Connect" })).toBeInTheDocument();
    expect(within(pi).queryByText(/Press Connect to use it/)).toBeNull();
  });

  it("Cursor's row says zerohead puts its entry back before each run while it is connected", async () => {
    const { handlers } = computer([
      tool("claude_code"),
      tool("codex"),
      tool("cursor", {
        state: "connected",
        path: "/x/cursor-agent",
        version: "1",
        settings_file: "/home/me/.cursor/mcp.json",
      }),
      tool("opencode"),
      tool("pi"),
    ]);
    await open("/settings/agent-tools", handlers);
    const cursor = await screen.findByTestId("tool-cursor");
    expect(within(cursor).getByText(/puts it back before each run/)).toBeInTheDocument();
    expect(within(cursor).getByText("/home/me/.cursor/mcp.json")).toBeInTheDocument();
  });

  it("a computer without agent tools is told to update, and none are asked for", async () => {
    const view = await open("/settings/agent-tools", {}, 3);
    expect(await screen.findByText(/older than this app/)).toBeInTheDocument();
    expect(view.calls.some((c) => c.method.startsWith("harness."))).toBe(false);
  });

  it("Settings has a card that opens the list", async () => {
    const { handlers } = computer(fiveTools());
    await open("/settings/tools", handlers);
    const card = await screen.findByTestId("agent-tools-summary");
    await waitFor(() => expect(card).toHaveTextContent("1 of 5 agent tools are connected"));
    expect(within(card).getByRole("link", { name: "Open the list" })).toHaveAttribute(
      "href",
      "/settings/agent-tools",
    );
  });
});

describe("An agent whose tool is not connected", () => {
  it("is on Home as a thing that needs the owner, with the way to the list", async () => {
    const { handlers } = computer([
      tool("claude_code", { state: "not_connected", path: "/usr/bin/claude" }),
      tool("codex"),
      tool("cursor"),
      tool("opencode"),
      tool("pi"),
    ]);
    await open("/", handlers);
    const main = await screen.findByRole("main");
    expect(await within(main).findByText("Claude Code")).toBeInTheDocument();
    expect(within(main).getByText(/is not connected\./)).toBeInTheDocument();
    expect(within(main).getByText(/Ada waits for it and will not start a run/)).toBeInTheDocument();
    expect(within(main).getByRole("heading", { level: 1 })).toHaveTextContent("One thing needs you.");
    expect(within(main).getByRole("link", { name: "Open Agent tools" })).toHaveAttribute(
      "href",
      "/settings/agent-tools",
    );
  });

  it("says how many runs wait for it, and that old ones are dropped when it is connected", async () => {
    const { handlers } = computer(
      [
        tool("claude_code", { state: "not_connected", path: "/usr/bin/claude" }),
        tool("codex"),
        tool("cursor"),
        tool("opencode"),
        tool("pi"),
      ],
      [{ agent_id: ADA.id, harness: "claude_code", runs: 3 }],
    );
    await open("/", handlers);
    const main = await screen.findByRole("main");
    expect(await within(main).findByText(/Ada has 3 runs waiting for Claude Code/)).toBeInTheDocument();
    expect(within(main).getByText(/runs older than 7 days are dropped then/)).toBeInTheDocument();
  });

  it("is no thing at all once its tool is connected, or on a computer without tools", async () => {
    const { handlers } = computer(fiveTools());
    await open("/", handlers);
    const main = await screen.findByRole("main");
    await waitFor(() => expect(within(main).getByRole("heading", { level: 1 })).toHaveTextContent(/All quiet/));
    expect(within(main).queryByText(/is not connected/)).toBeNull();
  });

  it("cannot be run now: the button is off and the page says Connect Claude Code first", async () => {
    const { handlers } = computer([
      tool("claude_code", { state: "not_connected", path: "/usr/bin/claude" }),
      tool("codex"),
      tool("cursor"),
      tool("opencode"),
      tool("pi"),
    ]);
    await open(`/agents/${ADA.id}`, handlers);
    const notice = await screen.findByTestId("tool-notice");
    expect(notice).toHaveTextContent("Connect Claude Code first.");
    expect(notice).toHaveTextContent("Ada starts no run until it is connected.");
    expect(within(notice).getByRole("link", { name: "Open Agent tools" })).toHaveAttribute(
      "href",
      "/settings/agent-tools",
    );
    expect(screen.getByRole("button", { name: /Run now/ })).toBeDisabled();
  });
});
