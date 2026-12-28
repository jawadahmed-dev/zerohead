import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { appRoutes } from "./App";
import type { Agent, Approval, Company, InboxItem, Run, Task } from "./api/types";
import { endFirstStart, firstStart } from "./lib/firstStart";
import { forgetStores } from "./lib/botChats/useStores";
import { botEntry, botRun, FakeBotChats, isFailure } from "./test/botChats";
import { ADA, COMPANY, renderInShell, RpcFailure, type RpcHandlers } from "./test/harness";

/** Chats and the rest as one app (`plan/56`), with the app's own routes. */

const BO: Agent = { ...ADA, id: "agent-2", name: "Bo", title: "Designer" };
const chatTask = (id: string, title: string): Task => ({
  id, number: 9, title, description: "", status: "in_progress", kind: "chat", priority: "medium", project_id: null,
  assignee_agent_id: ADA.id, parent_task_id: null, created_by: "user", checkout_run_id: null, blocked_by: [], status_version: 1,
  created_at: 1, updated_at: 1,
});
const run = (extra: Partial<Run>): Run => ({
  id: "run-b", agent_id: ADA.id, task_id: "t-email", status: "succeeded", purpose: "chat", started_at: 1, finished_at: Date.now(), exit_code: 0,
  error: null, session_id: null, result_text: "The email is ready.", input_tokens: null, output_tokens: null, cost_e7: null, created_at: 1, updated_at: 1, ...extra,
});
const APPROVAL: Approval = {
  id: "ap-1", kind: "general", title: "Send the email", details: "", agent_id: ADA.id, run_id: "run-b", task_id: "t-email", blocked_task: false,
  status: "pending", decided_by: null, decided_at: null, reason: null, created_at: 1, updated_at: 1,
};
const summary = (id: string, title: string) => ({
  id, agent_id: ADA.id, title, status: "in_progress", last_message_at: 1, last_preview: "", has_running_run: false, pending_approvals: 0,
  unseen_failed: false, cost_e7: 0, created_at: 1,
});

let fake: FakeBotChats;

async function open(entry: string, options: { level?: number; handlers?: RpcHandlers; companies?: Company[] } = {}) {
  const companies = options.companies ?? [COMPANY];
  const chats: RpcHandlers = {};
  for (const method of ["list", "open", "entries", "read", "search", "archived_threads", "results", "send"]) {
    chats[`bot_chats.${method}`] = (params) => {
      try {
        return fake.answer(`bot_chats.${method}`, params);
      } catch (error) {
        throw isFailure(error) ? new RpcFailure(error.code, error.message) : error;
      }
    };
  }
  const shell = await renderInShell({
    entry,
    root: appRoutes,
    routes: [],
    companies,
    serverApiLevel: options.level ?? 73,
    handlers: {
      "companies.list": () => ({ companies }),
      "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [ADA, BO] }),
      "agents.get": () => ({ agent: ADA }),
      "tasks.get": (p) => ({ task: p.task_id === "chat-ada" ? chatTask("chat-ada", "Chat") : chatTask("t-email", "Launch email") }),
      "tasks.comments": () => ({ comments: [] }),
      "assistants.list_threads": () => ({ threads: [summary("chat-ada", "Chat"), summary("t-email", "Launch email")] }),
      "runs.get": () => ({ run: run({}) }),
      "runs.log": () => ({ entries: [] }),
      "slash.catalog": () => ({ entries: [] }),
      "bot_files.get": () => ({ agent_id: ADA.id, revision: 1, company_read: false, files: [] }),
      "approvals.get": () => ({ approval: APPROVAL }),
      "ui_blocks.list": () => [],
      "instance.settings": () => ({ settings: { max_runs: 2, runs_per_hour: 12 } }),
      ...chats,
      ...options.handlers,
    },
  });
  const path = () => shell.router.state.location.pathname + shell.router.state.location.search;
  const back = () => act(async () => void shell.router.navigate(-1));
  const asked = (method: string) => shell.calls.filter((call) => call.method === method);
  return { ...shell, path, back, asked };
}

const unread = (agentId: string, taskId: string, count: number) =>
  fake.chat(agentId, taskId, Array.from({ length: count }, (_, i) => botEntry(i + 1, "reply", { text: "News", run: botRun(`run-${i}`) })), { last_read_seq: 0, unread: count });
const press = (name: string | RegExp) => userEvent.click(screen.getByRole("button", { name }));
const sidebar = () => screen.findByRole("complementary", { name: "Sidebar" }, { timeout: 5_000 });
const chatWith = (name: string) => screen.findByRole("region", { name: `Chat with ${name}` }, { timeout: 5_000 });
const thread = () => screen.findByRole("region", { name: "Thread Launch email with Ada" }, { timeout: 5_000 });

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  endFirstStart();
  forgetStores();
  fake = new FakeBotChats();
  fake.bot(ADA, { task_id: "chat-ada" });
  fake.chat(ADA.id, "chat-ada", [botEntry(1, "owner", { text: "Hello Ada" }), botEntry(2, "reply", { text: "Hello.", run: botRun("run-a") })]);
  fake.thread(ADA.id, "t-email", "Launch email", [
    botEntry(1, "owner", { text: "Write the email" }),
    botEntry(2, "reply", { text: "The email is ready.", run: botRun("run-b") }),
  ]);
  fake.bot(BO);
});
afterEach(cleanup);

describe("one app", () => {
  it("opens a teammate's chat from the sidebar, which stays, and Back returns", async () => {
    const { path, back } = await open("/tasks?show=all");
    const side = await sidebar();
    await userEvent.click(await within(side).findByRole("link", { name: /^Ada/ }));
    await chatWith("Ada");
    expect(path()).toBe("/chats/agent-1");
    expect(within(await sidebar()).getByRole("link", { name: /^Ada/ })).toHaveAttribute("aria-current", "page");
    await back();
    expect(path()).toBe("/tasks?show=all");
  });

  it("opens the chat of a teammate the list of chats has not heard of yet, and an agent's page for a program", async () => {
    const eve = { ...ADA, id: "agent-9", name: "Eve" };
    const script = { ...ADA, id: "agent-8", name: "Script", adapter: "process" };
    const { path } = await open("/tasks", {
      handlers: { "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [ADA, eve, script] }) },
    });
    const side = await sidebar();
    await userEvent.click(await within(side).findByRole("link", { name: /^Eve/ }));
    expect(path()).toBe("/chats/agent-9");
    expect(await screen.findByText("Loading the chat…")).toBeInTheDocument();
    expect(within(await sidebar()).getByRole("link", { name: /^Script/ })).toHaveAttribute("href", "/agents/agent-8");
  });

  it("starts on Today, and an address opens where it leads", async () => {
    const { path, router } = await open("/");
    await sidebar();
    expect(await within(await sidebar()).findByRole("link", { name: /^Today/ })).toHaveAttribute("aria-current", "page");
    expect(path()).toBe("/");
    await act(async () => void router.navigate("/chats/agent-2"));
    await chatWith("Bo");
    expect(path()).toBe("/chats/agent-2");
  });

  it("marks who has something new, plainly, with one request, without muted ones", async () => {
    unread(ADA.id, "chat-ada", 3);
    fake.bot({ id: "agent-3", name: "Cy" }, { task_id: "chat-cy", muted: true });
    unread("agent-3", "chat-cy", 4);
    const { asked } = await open("/tasks", {
      handlers: { "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [ADA, BO, { ...ADA, id: "agent-3", name: "Cy" }] }) },
    });
    const side = await sidebar();
    const row = await within(side).findByRole("link", { name: /^Ada.*3 new$/ });
    // New words are no need of the owner.
    expect(row.querySelector(".needs-disc")).toBeNull();
    expect(within(side).getByRole("link", { name: /^Cy/ })).not.toHaveTextContent("new");
    expect(within(side).getByRole("link", { name: /^Bo/ })).not.toHaveTextContent("new");
    expect(asked("bot_chats.list")).toHaveLength(1);
  });

  it("marks who has something new in a thread", async () => {
    fake.thread(ADA.id, "t-new", "Party", [botEntry(1, "reply", { text: "I found two places.", run: botRun("run-p") })], { last_read_seq: 0, unread: 1 });
    await open("/tasks");
    expect(await within(await sidebar()).findByRole("link", { name: /^Ada.*1 new$/ })).toBeInTheDocument();
  });

  it("leads to an agent's page on an older computer, which is asked for no chats", async () => {
    const { path, asked } = await open("/", { level: 72 });
    const side = await sidebar();
    expect(await within(side).findByRole("link", { name: /^Ada/ })).toHaveAttribute("href", "/agents/agent-1");
    expect(path()).toBe("/");
    expect(asked("bot_chats.list")).toHaveLength(0);
  });
});

describe("addresses of before", () => {
  it("opens an assistant's thread in Chats, and Back leaves it", async () => {
    const { path, back, router } = await open("/tasks");
    await sidebar();
    await act(async () => void router.navigate("/assistants/agent-1/t-email"));
    await thread();
    expect(path()).toBe("/chats/agent-1/t-email");
    await back();
    expect(path()).toBe("/tasks");
  });

  it("keeps the screen of before on an older computer", async () => {
    const { path } = await open("/assistants/agent-1/t-email", { level: 72 });
    await sidebar();
    expect(path()).toBe("/assistants/agent-1/t-email");
  });

  it("opens a chat named as a task in Chats, except for its browser", async () => {
    const { path, router } = await open("/tasks/t-email");
    await thread();
    expect(path()).toBe("/chats/agent-1/t-email");
    await act(async () => void router.navigate("/tasks/chat-ada?browser=open"));
    await sidebar();
    expect(path()).toBe("/tasks/chat-ada?browser=open");
  });
});

describe("links into chats", () => {
  it("leads from a run to its chat, at the message once it is known", async () => {
    const { path, router } = await open("/runs/run-b");
    expect(await screen.findByRole("heading", { name: "Ada in “Launch email”" }, { timeout: 5_000 })).toBeInTheDocument();
    await userEvent.click(screen.getByRole("link", { name: "Open the chat" }));
    await thread();
    expect(path()).toBe("/chats/agent-1/t-email");
    await waitFor(() => expect(document.querySelector(".bot-transcript")).toHaveTextContent("The email is ready."));
    await act(async () => void router.navigate("/runs/run-b"));
    expect(await screen.findByRole("link", { name: "Open the chat" })).toHaveAttribute("href", "/chats/agent-1/t-email?at=2");
  });

  it("leads from an approval, the Inbox and Today to the chat that asked", async () => {
    // As a computer sends it: without `options`, because there are none.
    const item: InboxItem = {
      id: "i-1", kind: "question", title: "Which day?", body: "", agent_id: ADA.id, task_id: "t-email", run_id: "run-b",
      created_at: 1, updated_at: 1, read_at: 1, done_at: null,
    } as unknown as InboxItem;
    const { router } = await open("/approvals/ap-1", {
      handlers: {
        "inbox.list": () => ({ items: [item, { ...item, id: "i-2", kind: "approval", title: "Send the email", approval_id: "ap-1" }], unread_count: 0, needs_count: 2 }),
        "approvals.list": () => ({ approvals: [APPROVAL] }),
        "runs.list": (p) => ({ runs: p.unseen_failed ? [] : [run({})] }),
      },
    });
    expect(await screen.findByRole("link", { name: "Thread: Launch email" }, { timeout: 5_000 })).toHaveAttribute("href", "/chats/agent-1/t-email");
    await act(async () => void router.navigate("/inbox"));
    await waitFor(() => expect(screen.getAllByRole("link", { name: "Open chat" }).map((link) => link.getAttribute("href"))).toEqual(["/chats/agent-1/t-email", "/chats/agent-1/t-email"]));
    expect(screen.getByRole("link", { name: "Open approval" })).toHaveAttribute("href", "/approvals/ap-1");
    await act(async () => void router.navigate("/"));
    // The approval and the question both lead there.
    await waitFor(() => expect(screen.getAllByRole("link", { name: "Look first" }).map((link) => link.getAttribute("href"))).toEqual(["/chats/agent-1/t-email", "/chats/agent-1/t-email"]));
  });

  it("says on Today what a chat's run was", async () => {
    await open("/", { handlers: { "runs.list": (p) => ({ runs: p.unseen_failed ? [] : [run({}), run({ id: "run-s", purpose: "summary" })] }) } });
    const done = await screen.findByRole("region", { name: "Finished today" }, { timeout: 5_000 });
    expect(await within(done).findByRole("link", { name: /Ada answered in its chat/ })).toHaveAttribute("href", "/chats/agent-1/t-email");
    expect(within(done).getByRole("link", { name: /Ada summed up older messages/ })).toBeInTheDocument();
  });

  it("offers Talk to on an agent's page, not for the owner's own script", async () => {
    unread(ADA.id, "chat-ada", 2);
    const { router } = await open("/agents/agent-1", {
      handlers: { "agents.get": (p) => ({ agent: p.agent_id === ADA.id ? ADA : { ...BO, adapter: "process" } }) },
    });
    expect(await screen.findByRole("link", { name: "Talk to Ada, 2 new" }, { timeout: 5_000 })).toHaveAttribute("href", "/chats/agent-1");
    await act(async () => void router.navigate("/agents/agent-2"));
    expect(await screen.findByRole("heading", { name: "Bo" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /^Talk to/ })).toBeNull();
  });
});

describe("Ctrl/Cmd+K", () => {
  const search = async (words: string) => {
    await userEvent.keyboard("{Control>}k{/Control}");
    await userEvent.type(await screen.findByRole("searchbox"), words);
    return screen.findByRole("dialog");
  };

  it("finds bots, threads and messages, and asks for messages when he pauses", async () => {
    const { asked, path } = await open("/tasks");
    await sidebar();
    const found = await search("email");
    expect(await within(found).findByRole("link", { name: /Launch email.*Thread with Ada/ })).toHaveAttribute("href", "/chats/agent-1/t-email");
    const messages = await within(found).findByRole("region", { name: "Messages" });
    const hit = within(messages).getAllByRole("link").find((link) => link.getAttribute("href")!.includes("at=2"))!;
    expect(asked("bot_chats.search")).toHaveLength(1);
    await userEvent.click(hit);
    await thread();
    expect(path()).toBe("/chats/agent-1/t-email?at=2");
  });

  it("asks an older computer for no message", async () => {
    const { asked } = await open("/tasks", { level: 72 });
    await sidebar();
    const found = await search("email");
    await waitFor(() => expect(within(found).queryByText(/^Searching/)).toBeNull());
    expect(asked("bot_chats.search")).toHaveLength(0);
    expect(within(found).queryByRole("button", { name: /Open Chats/ })).toBeNull();
  });
});

describe("the first start", () => {
  let companies: Company[];
  let agents: Agent[];
  /** What goes wrong once: before it is made, or with the answer. */
  let wrong: { company?: "refused" | "lost"; agent?: "refused" | "lost" };
  const tool = (state: string) => ({ harness: "claude_code", state, install: {}, sign_in: { state: "unknown" } });
  const handlers = (tools: () => unknown[] = () => [tool("connected")]): RpcHandlers => {
    const make = <T,>(what: "company" | "agent", list: T[], one: T) => {
      const how = wrong[what];
      delete wrong[what];
      if (how === "refused") throw new RpcFailure("invalid", `No ${what} now.`);
      list.push(one);
      if (how === "lost") throw new RpcFailure("internal", "The connection was lost.");
      return one;
    };
    return {
      "harness.list": () => ({ harnesses: tools() }),
      "companies.list": () => ({ companies: [...companies] }),
      "companies.create": (p) => ({ company: make("company", companies, { ...COMPANY, name: p.name as string }) }),
      "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [...agents] }),
      "agents.create": (p) => {
        const agent = make("agent", agents, { ...ADA, id: "agent-1", name: p.name as string });
        return { agent };
      },
      "templates.list": () => ({ templates: [] }),
    };
  };
  const fill = async (name = "Ada", what = "Help me plan") => {
    await userEvent.type(await screen.findByLabelText("Bot’s name", {}, { timeout: 5_000 }), name);
    await userEvent.type(screen.getByLabelText("What should it help with?"), what);
  };

  beforeEach(() => {
    companies = [];
    agents = [];
    wrong = {};
    // The chat is made when it is first opened.
    fake.bot(ADA, { task_id: undefined });
  });

  it("makes a company and a bot with one press and opens its chat, where the bot writes first", async () => {
    const { path, asked } = await open("/", { companies: [], handlers: handlers() });
    await fill();
    expect(screen.getByLabelText("Company name")).toHaveValue("Personal");
    await userEvent.dblClick(screen.getByRole("button", { name: "Start chatting" }));
    await chatWith("Ada");
    expect(path()).toBe("/chats/agent-1");
    expect(asked("companies.create").map((call) => call.params)).toEqual([{ name: "Personal" }]);
    expect(asked("agents.create").map((call) => call.params)).toEqual([
      { company_id: COMPANY.id, name: "Ada", title: "Help me plan", adapter: "claude_code", introduce: true },
    ]);
    expect(asked("bot_chats.send")).toHaveLength(0);
    expect(firstStart().name).toBe("");
  });

  it.each([
    ["company", "refused"], ["company", "lost"], ["agent", "refused"], ["agent", "lost"],
  ] as const)("is finished by the next press when the %s was %s, and makes nothing twice", async (what, how) => {
    wrong = { [what]: how };
    const { path } = await open("/", { companies: [], handlers: handlers() });
    await fill();
    await press("Start chatting");
    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(screen.getByLabelText("Bot’s name")).toHaveValue("Ada");
    await press("Start chatting");
    await chatWith("Ada");
    expect(path()).toBe("/chats/agent-1");
    expect([companies.length, agents.length]).toEqual([1, 1]);
  });

  it("can be left with only the company, after the bot was refused", async () => {
    wrong = { agent: "refused" };
    const { path } = await open("/", { companies: [], handlers: handlers() });
    await fill();
    await press("Start chatting");
    expect(await screen.findByText("It is made already. Only the bot is missing.")).toBeInTheDocument();
    expect(screen.getByLabelText("Company name")).toBeDisabled();
    await press("Go on without a bot");
    await sidebar();
    expect(path()).toBe("/");
  });

  it("asks for a tool first, and keeps what was written on the way there and back", async () => {
    let connected = false;
    const { path } = await open("/", { companies: [], handlers: handlers(() => [tool(connected ? "connected" : "found")]) });
    await screen.findByText(/^Connect a tool first/, {}, { timeout: 5_000 });
    await fill("Ada", "Plan my week");
    expect(screen.getByRole("button", { name: "Start chatting" })).toBeDisabled();
    await userEvent.click(screen.getByRole("link", { name: "Open Agent tools" }));
    expect(path()).toBe("/settings/agent-tools");
    connected = true;
    await userEvent.click(await screen.findByRole("link", { name: "Back to your first bot" }, { timeout: 5_000 }));
    expect(await screen.findByLabelText("What should it help with?")).toHaveValue("Plan my week");
    expect(screen.getByLabelText("Bot’s name")).toHaveValue("Ada");
  });

  it("signs in to the tool on the first screen, and only then starts", async () => {
    const claude: Record<string, unknown> = { ...tool("connected"), label: "Claude Code", program: "claude", can_sign_in: true };
    await open("/", {
      companies: [],
      handlers: {
        ...handlers(() => [claude]),
        // The computer does not know yet: it is asked once.
        "harness.check": () => {
          claude.check = { sign_in: "not_signed_in", checked_at: 1 };
          return { harness: claude };
        },
        "harness.sign_in_start": () => {
          claude.signing_in = { state: "waiting", url: "https://claude.ai/x", takes_code: true, started_at: 1 };
          return { harness: claude };
        },
      },
    });
    await fill();
    await press("Sign in to Claude Code");
    expect(await screen.findByRole("link", { name: "Open the sign-in page" })).toHaveAttribute("href", "https://claude.ai/x");
    expect(screen.getByRole("button", { name: "Start chatting" })).toBeDisabled();
    claude.signing_in = undefined;
    claude.check = { sign_in: "signed_in", checked_at: 2 };
    await waitFor(() => expect(screen.getByRole("button", { name: "Start chatting" })).toBeEnabled(), { timeout: 4_000 });
    expect(screen.getByLabelText("Bot’s name")).toHaveValue("Ada");
  });

  it("has the other ways one press away, and none of it on an older computer", async () => {
    await open("/", { companies: [], handlers: handlers() });
    await press("Use a template").catch(async () => {
      await screen.findByLabelText("Bot’s name");
      await press("Use a template");
    });
    expect(await screen.findByRole("tab", { name: "Template" })).toHaveAttribute("aria-selected", "true");
    await press("Start with a bot");
    await press("Only a company");
    expect(await screen.findByRole("tab", { name: "Blank" })).toHaveAttribute("aria-selected", "true");
    cleanup();
    await open("/", { companies: [], level: 72, handlers: handlers() });
    expect(await screen.findByText("Create your first company")).toBeInTheDocument();
    expect(screen.queryByLabelText("Bot’s name")).toBeNull();
  });
});
