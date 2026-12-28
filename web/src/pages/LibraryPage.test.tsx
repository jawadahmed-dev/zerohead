import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MEDIA_LIBRARY_API_LEVEL } from "../api/serverInfo";
import type { MediaLibraryItem, MemoryPageInfo } from "../api/types";
import { clearAttachmentMediaCache } from "../lib/useAttachmentMedia";
import { ADA, COMPANY, renderInShell, RpcFailure, type RpcHandlers } from "../test/harness";
import { LibraryPage } from "./LibraryPage";

const NOW = Date.now();
const MIN = 60_000;
const company_id = COMPANY.id;

const page = (path: string, title: string, ago: number, by: string): MemoryPageInfo => ({
  path, title, changed_at: NOW - ago * MIN, changed_by: { name: by, id: by },
});
const file = (id: string, title: string, ago: number, agent_id?: string): MediaLibraryItem => ({
  source_kind: "task", task_number: 4, task_title: "Launch", ...(agent_id ? { agent_name: "Ada" } : {}),
  attachment: { id, task_id: "t", title, kind: "image", bytes: 10, created_at: NOW - ago * MIN, ...(agent_id ? { agent_id } : {}) },
});

const PLAN = page("decisions/plan.md", "Launch plan", 5, "user");
const PRICES = page("knowledge/prices.md", "Prices", 60, `agent:${ADA.id}`);
const POSTER = file("poster", "Poster", 1, ADA.id);
const SKETCH = file("sketch", "Sketch", 30);

function open(handlers: RpcHandlers = {}, serverApiLevel = MEDIA_LIBRARY_API_LEVEL) {
  return renderInShell({
    entry: "/library",
    routes: [{ path: "library", element: <LibraryPage /> }],
    serverApiLevel,
    handlers: {
      "agents.list": (p) => ({ agents: p.archived || p.deleted ? [] : [ADA] }),
      "memory.list": () => ({ pages: [PRICES, PLAN] }),
      "attachments.list_company": () => ({ items: [POSTER, SKETCH], total_count: 2 }),
      ...handlers,
    },
  });
}

const main = () => within(screen.getByRole("main"));
/** The titles on the screen, in their order. */
const titles = () =>
  [...screen.getByRole("main").querySelectorAll(".library-grid > li")].map((li) => li.querySelector(".library-title, h2")?.textContent);

beforeEach(() => {
  vi.stubGlobal("fetch", vi.fn().mockResolvedValue({ ok: true }));
});
afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
  clearAttachmentMediaCache();
});

describe("the Library", () => {
  it("shows pages and files in one list, newest first, and who made each", async () => {
    await open();
    await waitFor(() => expect(titles()).toEqual(["Poster", "Launch plan", "Sketch", "Prices"]));
    expect(main().getByRole("link", { name: /^Launch plan.*You, 5 min/ })).toHaveAttribute("href", "/memory/page/decisions/plan.md");
    expect(main().getByRole("link", { name: /^Prices.*Ada, / })).toBeInTheDocument();
    expect(main().getByRole("button", { name: "Open image: Poster" })).toBeInTheDocument();
    expect(main().queryByRole("button", { name: "Show more" })).toBeNull();
  });

  it("asks memory and files for the words, once he pauses, and shows what matches", async () => {
    const user = userEvent.setup();
    const { calls } = await open({
      "memory.search": () => ({
        hits: [{ path: PRICES.path, title: "Prices", score: 1, snippet: [{ text: "The ", matched: false }, { text: "poster", matched: true }, { text: " costs 20", matched: false }] }],
      }),
      "attachments.list_company": (p) => ({ items: p.query ? [POSTER] : [POSTER, SKETCH], total_count: 1 }),
    });
    await waitFor(() => expect(titles()).toHaveLength(4));
    await user.type(main().getByRole("searchbox", { name: "Search everything" }), " poster ");
    await waitFor(() => expect(titles()).toEqual(["Poster", "Prices"]));
    // The page is found by what is in it, and says where.
    expect(main().getByText("poster")).toBeInTheDocument();
    const asked = (method: string) => calls.filter((call) => call.method === method).map((call) => call.params);
    expect(asked("memory.search")).toEqual([expect.objectContaining({ company_id, query: "poster" })]);
    expect(asked("attachments.list_company")).toEqual([
      { company_id, media_only: true },
      { company_id, media_only: true, query: "poster" },
    ]);
  });

  it("shows what one of them made, and says so when that is nothing", async () => {
    const user = userEvent.setup();
    const list = vi.fn((p: Record<string, unknown>) => ({
      items: p.owner_only ? [SKETCH] : p.agent_id ? [POSTER] : [POSTER, SKETCH], total_count: 1,
    }));
    await open({ "attachments.list_company": list });
    await waitFor(() => expect(titles()).toHaveLength(4));
    const maker = main().getByRole("combobox", { name: "Made by" });
    await user.selectOptions(maker, "Ada");
    await waitFor(() => expect(titles()).toEqual(["Poster", "Prices"]));
    expect(list).toHaveBeenLastCalledWith({ company_id, media_only: true, agent_id: ADA.id });
    await user.selectOptions(maker, "You");
    await waitFor(() => expect(titles()).toEqual(["Launch plan", "Sketch"]));
    expect(list).toHaveBeenLastCalledWith({ company_id, media_only: true, owner_only: true });
    list.mockReturnValue({ items: [], total_count: 0 });
    await user.type(main().getByRole("searchbox", { name: "Search everything" }), "zebra");
    expect(await main().findByText("Nothing here matches.")).toBeInTheDocument();
  });

  it("asks an older computer for no files, and still shows its pages", async () => {
    const { calls } = await open({}, MEDIA_LIBRARY_API_LEVEL - 1);
    await waitFor(() => expect(titles()).toEqual(["Launch plan", "Prices"]));
    expect(main().queryByRole("status")).toBeNull();
    expect(calls.filter((call) => call.method.startsWith("attachments."))).toEqual([]);
  });

  it("fetches the next files with Show more, and holds older pages back until then", async () => {
    const user = userEvent.setup();
    const list = vi.fn((p: Record<string, unknown>) =>
      p.cursor ? { items: [SKETCH], total_count: 2 } : { items: [POSTER], next_cursor: "next", total_count: 2 },
    );
    await open({ "attachments.list_company": list });
    // The plan is older than the last file that came, so a file could still belong above it.
    await waitFor(() => expect(titles()).toEqual(["Poster"]));
    await user.click(main().getByRole("button", { name: "Show more" }));
    await waitFor(() => expect(titles()).toEqual(["Poster", "Launch plan", "Sketch", "Prices"]));
    expect(list.mock.calls.map(([p]) => p.cursor)).toEqual([undefined, "next"]);
    expect(main().queryByRole("button", { name: "Show more" })).toBeNull();
  });

  it("keeps the pages on the screen when the files cannot be loaded, and tries only those again", async () => {
    const user = userEvent.setup();
    let broken = true;
    const { calls } = await open({
      "attachments.list_company": () => {
        if (broken) throw new RpcFailure("internal", "The disk is away.");
        return { items: [POSTER], total_count: 1 };
      },
    });
    const alert = await main().findByRole("alert");
    expect(titles()).toEqual(["Launch plan", "Prices"]);
    broken = false;
    await user.click(within(alert).queryByRole("button") ?? main().getByRole("button", { name: /again|retry/i }));
    await waitFor(() => expect(titles()).toEqual(["Poster", "Launch plan", "Prices"]));
    expect(calls.filter((call) => call.method === "memory.list")).toHaveLength(1);
  });
});
