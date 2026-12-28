import { QueryClient, type QueryKey } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import {
  applyEventToQueryCache,
  applyStandaloneChatDeleted,
  applyStandaloneChatDelta,
  applyStandaloneChatUpdated,
  invalidateCompanyQueries,
  mergeStandaloneChatMessage,
  queryKeys,
  subscribeStandaloneChatDelta,
} from "./events";
import type { EventFrame, StandaloneChatMessage, StandaloneChatSummary, Task } from "./types";

type Name = keyof typeof queryKeys;
const NAMES = Object.keys(queryKeys) as Name[];
const keyOf = (name: Name, company: string, id: string): QueryKey => {
  const key = queryKeys[name] as unknown;
  return typeof key === "function" ? (key as (...args: string[]) => QueryKey)(company, id) : (key as QueryKey);
};

/** Every query there is, open for two companies and two things in each, and which of them an event makes old. */
function screens() {
  const client = new QueryClient();
  const open = (key: QueryKey) => client.getQueryCache().build(client, { queryKey: key });
  for (const name of NAMES) for (const company of ["c1", "c2"]) for (const id of ["x", "y"]) open(keyOf(name, company, id));
  const isOld = (key: QueryKey) => client.getQueryState(key)?.isInvalidated === true;
  return {
    client,
    /** What is old of `c1`, by name; one thing's own query only when it is `x`. */
    old: () => NAMES.filter((name) => isOld(keyOf(name, "c1", "x"))),
    otherThing: () => NAMES.filter((name) => isOld(keyOf(name, "c1", "y"))),
    /** `runUsage` is of the whole install, and its key has a number where others have the company. */
    otherCompany: () =>
      NAMES.filter((name) => name !== "runUsage" && JSON.stringify(keyOf(name, "c2", "x")) !== JSON.stringify(keyOf(name, "c1", "x")) && isOld(keyOf(name, "c2", "x"))),
  };
}
const send = (client: QueryClient, event: string, data: object) =>
  applyEventToQueryCache(client, { company_id: "c1", seq: 1, event, data } as unknown as EventFrame);

const task = { id: "x", kind: "work", status: "todo", blocked_by: [] };
const run = { id: "x", agent_id: "x", task_id: "x", status: "running", created_at: 1 };
const approval = { id: "x", agent_id: "x", status: "pending", created_at: 1 };

// What a screen would go on showing wrongly if the event did not reach it.
const EVENTS: [event: string, data: object, reaches: Name[]][] = [
  ["project.created", { project: { id: "x" } }, ["activityAll"]],
  ["agent.updated", { agent: { id: "x" } }, ["slashCatalog", "botFiles", "activityAll"]],
  ["agent.deleted", { agent_id: "x" }, ["agent", "deletedAgents", "budgets", "slashCatalog"]],
  ["task.created", { task }, ["tasksAll", "tasks", "stepsAll", "inbox", "assistantThreadsAll", "activityAll"]],
  ["task.updated", { task: { ...task, status: "done" } }, ["tasksAll", "inbox", "uiBlocksAll"]],
  ["comment.created", { comment: { id: "x", task_id: "x" } }, ["inbox", "assistantThreadsAll", "activityAll"]],
  ["run.updated", { run }, ["inbox", "assistantThreadsAll"]],
  ["run.started", { run }, ["runsAll", "runUsageAll", "costsAll", "handoffsAll"]],
  ["run.finished", { run }, ["runsAll", "runUsageAll", "costsAll", "inbox"]],
  ["approval.requested", { approval }, ["inbox", "activityAll", "handoffsAll"]],
  ["approval.decided", { approval }, ["inbox", "tasksAll"]],
  ["approval.updated", { approval_id: "x" }, ["approvalsAll", "approval", "inbox", "trackerLinksAll"]],
  ["tracker.updated", { integration_id: "x" }, ["trackers", "tracker", "trackerLinksAll", "approvalsAll", "inbox"]],
  ["tracker.synced", { integration_id: "x" }, ["trackers", "tracker", "trackerLinksAll", "tasksAll", "inbox"]],
  ["tracker.deleted", { integration_id: "x" }, ["trackers", "trackerLinksAll", "approvalsAll", "inbox"]],
  ["connector.updated", { connector: { id: "x" } }, ["signInApps", "approvalsAll", "composioAccountsAll", "inbox"]],
  ["connector.deleted", { connector_id: "x" }, ["signInApps", "connectorGrantsAll", "approvalsAll", "inbox"]],
  ["connector.revoked", {}, ["connectorGrantsAll", "activityAll"]],
  ["connector.call", {}, ["connectorCallsAll", "activityAll"]],
  ["app_sign_in.changed", { sign_in: { id: "x" } }, ["signInApps"]],
  ["trigger.deleted", { trigger_id: "x" }, ["triggerEventsAll"]],
  ["trigger.event", {}, ["triggerEventsAll", "activityAll"]],
  ["routine.updated", { routine: { id: "x" } }, ["activityAll", "inbox", "stepsAll"]],
  ["trigger.updated", { trigger: { id: "x" } }, ["stepsAll"]],
  ["routine.deleted", { routine_id: "x" }, ["inbox"]],
  ["team.updated", { team: { id: "x" } }, ["activityAll", "slashCatalog"]],
  ["team.deleted", { team_id: "x" }, ["activityAll", "budgets"]],
  ["bot_chat.changed", { agent_id: "x", task_id: "x" }, ["botChat", "botArchived", "botResults"]],
  ["inbox.updated", { item: { id: "x" } }, ["inbox", "uiBlocksAll", "handoffsAll"]],
  ["inbox.bulk_read", {}, ["inbox"]],
  ["handoffs.settings_changed", {}, ["handoffSettings"]],
  ["fallback.changed", { cooldowns: [] }, ["agents"]],
  ["skill.sources_updated", {}, ["skillSources", "skillsAll", "slashCatalog"]],
  ["task.worktree_updated", { task_id: "x", worktree: {} }, ["worktreeDiff", "tasksAll"]],
];

describe("what an event makes old", () => {
  it.each(EVENTS)("%s reaches its screens, and none of another company", (event, data, reaches) => {
    const { client, old, otherCompany } = screens();
    send(client, event, data);
    expect(old()).toEqual(expect.arrayContaining(reaches));
    expect(otherCompany()).toEqual([]);
    // Asked again with every event, these would be a request for each line of every run.
    for (const name of ["health", "devices", "companies", "harnesses", "updateStatus", "telemetry"] as const) expect(old()).not.toContain(name);
  });

  it("leaves another task, run or chat of the company alone", () => {
    for (const [event, data, own] of [
      ["bot_chat.changed", { agent_id: "x", task_id: "x" }, ["botChat", "botArchived", "botResults"]],
      ["tracker.synced", { integration_id: "x" }, ["tracker"]],
      ["task.worktree_updated", { task_id: "x", worktree: {} }, ["worktreeDiff"]],
      ["agent.deleted", { agent_id: "x" }, ["agent"]],
    ] as const) {
      const { client, otherThing } = screens();
      send(client, event, data);
      for (const name of own) expect(otherThing()).not.toContain(name);
    }
  });

  it("makes everything of one company old on a new connection, and nothing else", async () => {
    const { client, old, otherCompany } = screens();
    await invalidateCompanyQueries(client, "c1");
    expect(otherCompany()).toEqual([]);
    expect(old()).toEqual(expect.arrayContaining(["tasksAll", "inbox", "agents", "approval", "botChat"]));
    expect(old()).not.toContain("companies");
  });

  it("asks for costs and usage only when the log has news of them", () => {
    const after = (type: string) => {
      const { client, old } = screens();
      send(client, "run.event", { run_id: "x", entry: { seq: 1, at: 1, event: { type } } });
      return (["costsAll", "usageWindows", "activityAll"] as const).filter((name) => old().includes(name));
    };
    expect([after("text"), after("usage"), after("usage_window"), after("tool_result")]).toEqual([[], ["costsAll"], ["usageWindows"], ["activityAll"]]);
  });
});

describe("lists that are loaded", () => {
  it.each([
    ["connectors", "connector", "connector.updated", "connector.deleted", "connector_id"],
    ["triggers", "trigger", "trigger.updated", "trigger.deleted", "trigger_id"],
    ["routines", "routine", "routine.updated", "routine.deleted", "routine_id"],
    ["teams", "team", "team.updated", "team.deleted", "team_id"],
  ] as const)("%s take a change and lose what was deleted", (name, field, updated, deleted, id) => {
    const client = new QueryClient();
    const list = () => client.getQueryData(keyOf(name, "c1", ""));
    send(client, updated, { [field]: { id: "a", name: "A" } });
    expect(list()).toBeUndefined();
    client.setQueryData(keyOf(name, "c1", ""), [{ id: "a", name: "A" }, { id: "b", name: "B" }]);
    client.setQueryData(keyOf(name, "c2", ""), [{ id: "a", name: "A" }]);
    send(client, updated, { [field]: { id: "a", name: "New" } });
    send(client, updated, { [field]: { id: "c", name: "C" } });
    expect(list()).toEqual([{ id: "a", name: "New" }, { id: "b", name: "B" }, { id: "c", name: "C" }]);
    send(client, deleted, { [id]: "b" });
    expect(list()).toEqual([{ id: "a", name: "New" }, { id: "c", name: "C" }]);
    expect(client.getQueryData(keyOf(name, "c2", ""))).toEqual([{ id: "a", name: "A" }]);
  });

  it("forget a tracker's page with the tracker", () => {
    const client = new QueryClient();
    client.setQueryData(queryKeys.tracker("c1", "x"), {});
    client.setQueryData(queryKeys.tracker("c1", "y"), {});
    send(client, "tracker.deleted", { integration_id: "x" });
    expect(client.getQueryData(queryKeys.tracker("c1", "x"))).toBeUndefined();
    expect(client.getQueryData(queryKeys.tracker("c1", "y"))).toEqual({});
  });

  // The computer drops the link and its waiting updates by itself, and says only that the task changed.
  it("lose a task's tracker link when it becomes personal", () => {
    const links = queryKeys.trackerLinks("c1");
    const after = (before: string, now: Partial<Task>, event = "task.updated") => {
      const client = new QueryClient();
      client.setQueryData(queryKeys.task("c1", "x"), { ...task, kind: before });
      client.setQueryData(links, { x: [{}], y: [{}] });
      client.setQueryData(queryKeys.approvalsAll("c1"), []);
      send(client, event, { task: { ...task, ...now } });
      return [Object.keys(client.getQueryData(links)!), client.getQueryState(queryKeys.approvalsAll("c1"))!.isInvalidated];
    };
    expect(after("work", { kind: "personal" })).toEqual([["y"], true]);
    expect(after("personal", { kind: "personal" })).toEqual([["y"], true]);
    expect(after("work", { kind: "work" })).toEqual([["x", "y"], false]);
    expect(after("personal", { kind: "work" })).toEqual([["x", "y"], false]);
  });

  it("never take a chat for a task", () => {
    const client = new QueryClient();
    client.setQueryData(queryKeys.tasks("c1", {}), []);
    send(client, "task.created", { task: { ...task, kind: "chat" } });
    expect(client.getQueryData(queryKeys.tasks("c1", {}))).toEqual([]);
    send(client, "task.created", { task });
    expect(client.getQueryData(queryKeys.tasks("c1", {}))).toHaveLength(1);
  });
});

describe("an old chat's messages", () => {
  const message = (id: string, extra: Partial<StandaloneChatMessage> = {}) =>
    ({ id, role: "assistant", status: "done", content: id, created_at: 1, ...extra }) as StandaloneChatMessage;
  const ids = (messages: StandaloneChatMessage[]) => messages.map((m) => m.id);

  it("stand in the order they were written, whatever came first", () => {
    const list = [message("a", { created_at: 1 }), message("c", { created_at: 3 })];
    expect(ids(mergeStandaloneChatMessage(list, message("b", { created_at: 2 })))).toEqual(["a", "b", "c"]);
    expect(ids(mergeStandaloneChatMessage(list, message("d", { created_at: 3 })))).toEqual(["a", "c", "d"]);
    // In the same moment, the question stands before its answer.
    expect(ids(mergeStandaloneChatMessage(list, message("q", { created_at: 3, role: "user" })))).toEqual(["a", "q", "c"]);
    const asked = [message("u", { role: "user" })];
    expect(ids(mergeStandaloneChatMessage(asked, message("v", { role: "user" })))).toEqual(["u", "v"]);
  });

  it("never lose words that were there already", () => {
    const running = message("a", { status: "running", content: "Hello" });
    expect(mergeStandaloneChatMessage([running], { ...running, content: "He" })[0]!.content).toBe("Hello");
    expect(mergeStandaloneChatMessage([running], { ...running, content: "Hello you" })[0]!.content).toBe("Hello you");
    const finished = [message("a", { content: "Hello you." })];
    expect(mergeStandaloneChatMessage(finished, running)).toBe(finished);
    expect(mergeStandaloneChatMessage([running], message("a", { content: "Hi" }))[0]).toMatchObject({ content: "Hi", status: "done" });
  });

  const chat = (id: string, extra: Partial<StandaloneChatSummary> = {}) =>
    ({ id, title: id, archived_at: null, last_message_at: 1, updated_at: 1, ...extra }) as StandaloneChatSummary;

  it("move their chat up, and out of the list when it is archived", () => {
    const client = new QueryClient();
    const [open, all] = [queryKeys.standaloneChats(false), queryKeys.standaloneChats(true)];
    for (const key of [open, all]) client.setQueryData(key, [chat("a", { last_message_at: 5 }), chat("b")]);
    const seen = (key: QueryKey) => client.getQueryData<StandaloneChatSummary[]>(key)!.map((c) => c.id);
    applyStandaloneChatUpdated(client, chat("b", { last_message_at: 9 }));
    applyStandaloneChatUpdated(client, chat("c", { last_message_at: 7 }));
    expect(seen(open)).toEqual(["b", "c", "a"]);
    applyStandaloneChatUpdated(client, chat("c", { last_message_at: 7, archived_at: 8 }));
    expect([seen(open), seen(all)]).toEqual([["b", "a"], ["b", "c", "a"]]);
    client.setQueryData(queryKeys.standaloneChat("a"), {});
    client.setQueryData(queryKeys.standaloneChat("b"), {});
    applyStandaloneChatDeleted(client, "a");
    expect([seen(open), seen(all)]).toEqual([["b"], ["b", "c"]]);
    expect([client.getQueryData(queryKeys.standaloneChat("a")), client.getQueryData(queryKeys.standaloneChat("b"))]).toEqual([undefined, {}]);
  });

  it("grow with the words that arrive, only while they are written", () => {
    const client = new QueryClient();
    const key = queryKeys.standaloneChat("a");
    const heard = vi.fn();
    const stop = subscribeStandaloneChatDelta(heard);
    const delta = (message_id: string, words: string) => applyStandaloneChatDelta(client, { chat_id: "a", message_id, seq: 1, delta: words } as never);
    delta("m", "early");
    expect(client.getQueryData(key)).toBeUndefined();
    client.setQueryData(key, { chat: chat("a"), messages: [message("m", { status: "running", content: "Hel" }), message("n")] });
    delta("m", "lo");
    delta("n", "no");
    delta("gone", "no");
    delta("m", "");
    expect(client.getQueryData<{ messages: StandaloneChatMessage[] }>(key)!.messages.map((m) => m.content)).toEqual(["Hello", "n"]);
    expect(heard).toHaveBeenCalledTimes(5);
    stop();
    delta("m", "!");
    expect(heard).toHaveBeenCalledTimes(5);
  });

  it("keep the newer state of their chat", () => {
    const client = new QueryClient();
    const key = queryKeys.standaloneChat("a");
    const title = () => client.getQueryData<{ chat: StandaloneChatSummary }>(key)!.chat.title;
    client.setQueryData(key, { chat: chat("a", { title: "now", updated_at: 5 }), messages: [message("m")] });
    applyStandaloneChatUpdated(client, chat("a", { title: "older", updated_at: 4 }));
    expect(title()).toBe("now");
    applyStandaloneChatUpdated(client, chat("a", { title: "late", updated_at: 6 }), message("m", { status: "running", content: "" }));
    expect(title()).toBe("now");
    applyStandaloneChatUpdated(client, chat("a", { title: "newer", updated_at: 6 }));
    expect(title()).toBe("newer");
  });
});
