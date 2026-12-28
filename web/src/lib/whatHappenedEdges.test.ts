import { describe, expect, it } from "vitest";
import type { Approval, Run, RunEvent, RunLogEntry, TaskComment } from "../api/types";
import {
  describeRun,
  errorWords,
  latestStep,
  needsFromYou,
  partsText,
  rawLines,
  roundWords,
  runLead,
  runOutcome,
  runStory,
  shortPath,
  spanWords,
  stepText,
  whatHappened,
  type RunInput,
  type SayContext,
} from "./whatHappened";

// The tools, commands and orders the other files on whatHappened do not reach: each said while it
// goes, once it is over, and folded with others.

const BASE = Date.UTC(2026, 11, 28, 9, 0, 0);
const SEC = 1_000;
const MIN = 60 * SEC;
const log = (events: readonly RunEvent[], start = BASE): RunLogEntry[] =>
  events.map((event, i) => ({ seq: i + 1, at: start + i * SEC, event }));
const call = (name: string, summary = ""): RunEvent => ({ type: "tool_call", name, summary });
const result = (name: string, ok = true, summary = ""): RunEvent => ({ type: "tool_result", name, ok, summary });
const did = (name: string, summary = ""): RunEvent[] => [call(name, summary), result(name)];
const text = (value: string): RunEvent => ({ type: "text", text: value });
const finished = (result_text: string | null = null): RunEvent => ({
  type: "finished",
  outcome: "succeeded",
  exit_code: 0,
  result_text,
  error: null,
});
const steps = (events: readonly RunEvent[], context: SayContext = {}) =>
  describeRun(log(events), context).steps.map(stepText);
const past = (name: string, summary = "", context: SayContext = {}) => steps(did(name, summary), context)[0];
const now = (name: string, summary = "") => latestStep(log([call(name, summary)]));
/** The one line the calls fold into, under what the agent said. */
const fold = (...calls: RunEvent[][]) => partsText(describeRun(log(calls.flat()), {}).before[0]!.parts);
const z = (name: string) => `mcp__zerohead__${name}`;

describe("each tool, over and going on", () => {
  it.each<[string, string, string, string]>([
    ["Read", "", "Read a file.", "Reading a file."],
    ["Edit", "", "Changed a file.", "Changing a file."],
    ["Grep", "", "Searched the code.", "Searching the code."],
    ["Bash", "", "Ran a command.", "Running a command."],
    ["WebFetch", "", "Read a web page.", "Reading a web page."],
    ["WebFetch", "https://docs.test/a?b=1", "Read the web page docs.test.", "Reading the web page docs.test."],
    ["WebFetch", "not an address", "Read the web page not an address.", "Reading the web page not an address."],
    ["WebSearch", "", "Searched the web.", "Searching the web."],
    ["WebSearch", " rust 2026 ", "Searched the web for rust 2026.", "Searching the web for rust 2026."],
    ["Task", "", "Started a helper.", "Running a helper."],
    ["Task", "Check the links", "Started a helper: Check the links.", "Running a helper: Check the links."],
    [z("memory_read"), "", "Read a memory page.", "Reading a memory page."],
    [z("memory_search"), "", "Searched the memory.", "Searching the memory."],
    [z("memory_search"), "prices", "Searched the memory for prices.", "Searching the memory for prices."],
    [z("memory_list"), "", "Looked through the memory pages.", "Looking through the memory pages."],
    [z("memory_write"), "", "Wrote a memory page.", "Writing a memory page."],
    [z("memory_write"), " a/login--flow.md ", "Wrote the memory page Login flow.", "Writing the memory page Login flow."],
    [z("chat_search"), "", "Searched this conversation.", "Searching this conversation."],
    [z("chat_search"), "logo", "Searched this conversation for logo.", "Searching this conversation for logo."],
    [z("message_react"), "👍", "Reacted with 👍.", "Reacting with 👍."],
    [z("message_react"), "", "Took an emoji away.", "Taking an emoji away."],
    [z("task_list_mine"), "", "Looked at its tasks.", "Looking at its tasks."],
    [z("task_create"), "", "Created the task.", "Creating the task."],
    [z("task_create"), " Buy milk ", "Created the task: Buy milk.", "Creating the task: Buy milk."],
    [z("task_set_status"), "in_review", "Set the task to in review.", "Setting the task to in review."],
    [z("approval_request"), "Delete v1.0 now?!", "Asked you to approve: Delete v1.0 now.", "Asking you to approve: Delete v1.0 now."],
    [z("set_my_instructions"), "", "Wrote its instructions.", "Writing its instructions."],
  ])("%s %s", (name, summary, over, going) => {
    expect(past(name, summary)).toBe(over);
    expect(now(name, summary)).toBe(going);
  });

  it("knows zerohead's tools and connectors under each name an agent gives them, and no one else's", () => {
    const connectors = [
      { slug: "clickup", name: "ClickUp" },
      { slug: "github", name: "GitHub" },
    ];
    expect(past(" zerohead_task_get ")).toBe("Read the task.");
    expect(past("zerohead-task_get")).toBe("Read the task.");
    expect(past("task_get")).toBe("Read the task.");
    for (const name of ["zerohead_x_github_list__pull-requests", z("x_github_list_pull_requests")]) {
      expect(past(name, "", { connectors })).toBe("Asked GitHub to list pull requests.");
    }
    expect(past(z("x_linear"), "", { connectors })).toBe("Asked Linear.");
    // Another server's tool is that server's, also under a name zerohead or a connector has.
    expect(past("mcp__my_server__task_get")).toBe("Used my server: task get.");
    expect(past("mcp__other__x_github_list", "", { connectors })).toBe("Used other: x github list.");
    for (const name of ["zerohead_other", "my_zerohead_task_get", "x_github_list", "", "  "]) {
      expect(steps(did(name)), name).toEqual([]);
    }
  });
});

describe("what a command is", () => {
  const TESTS = "Ran the tests.";
  const BUILD = "Built the project.";
  it.each<[string, string]>([
    ["cargo nextest run", TESTS],
    ["cargo t", TESTS],
    ["cargo +nightly test", TESTS],
    ["cargo b", BUILD],
    [`cargo "test"`, TESTS],
    ["npm t", TESTS],
    ["npm run-script test", TESTS],
    ["npm run build:prod", BUILD],
    ["pnpm -C web -w x test:unit", TESTS],
    ["pnpm exec vitest run", TESTS],
    ["pnpm dlx jest", TESTS],
    ["npx vitest", TESTS],
    ["bunx jest", TESTS],
    ["pnpx mocha", TESTS],
    ["python -m pytest -q", TESTS],
    ["python3 -m unittest", TESTS],
    ["go test ./...", TESTS],
    ["go build ./...", BUILD],
    ["dotnet test", TESTS],
    ["dotnet build", BUILD],
    ["mvn test", TESTS],
    ["mvn package", BUILD],
    ["mvn compile", BUILD],
    ["./gradlew test", TESTS],
    ["gradle assemble", BUILD],
    ["./gradlew build", BUILD],
    ["make all", BUILD],
    ["make check", TESTS],
    ["make test", TESTS],
    ["vite build", BUILD],
    ["webpack", BUILD],
    ["cmake --build out", BUILD],
    ["sudo env A=1 pytest", TESTS],
    // Any of its commands decides, and tests win.
    ["echo a; cargo test", TESTS],
    ["echo a\ncargo test", TESTS],
    ["echo a || cargo test", TESTS],
    ["echo a & cargo test", TESTS],
    ["cargo build && cargo test", TESTS],
    ["bash -c 'cargo test'", TESTS],
    [`/bin/sh -lc "cargo test"`, TESTS],
  ])("%s: %s", (command, words) => {
    expect(past("Bash", command)).toBe(words);
  });

  it.each([
    "cargo run test",
    "npm install test",
    "npm run latest",
    "npm run rebuild",
    "npm run",
    "pnpm exec prettier",
    "npx prettier",
    "npx",
    "python test.py",
    "python -m http.server",
    "go vet",
    "dotnet run",
    "mvn clean",
    "gradle tasks",
    "vite dev",
    "vite",
    "cmake -S .",
    "echo 'a; cargo test'",
    "echo 'a; cargo test b'",
    'echo "a; cargo test b"',
    `echo "it's && cargo test"`,
    "echo a \\; b",
    "crash -c 'cargo'",
  ])("%s is only a command", (command) => {
    expect(past("Bash", command)).toMatch(/^Ran (?!the tests)/);
  });

  it("a command that is only assignments or spaces is still one", () => {
    expect(past("Bash", "env")).toBe("Ran env.");
    expect(past("Bash", "  ls    -la  ")).toBe("Ran ls -la.");
  });
});

describe("words cut to fit", () => {
  it("cuts a long one at a space when one is near the end, else where it must", () => {
    const at = (summary: string) => past("Grep", summary);
    expect(at("a".repeat(48))).toBe(`Searched the code for ${"a".repeat(48)}.`);
    expect(at("a".repeat(49))).toBe(`Searched the code for ${"a".repeat(48)}…`);
    expect(at(`${"a".repeat(40)} ${"b".repeat(20)}`)).toBe(`Searched the code for ${"a".repeat(40)}…`);
    expect(at(`${"a".repeat(10)} ${"b".repeat(60)}`)).toBe(`Searched the code for ${"a".repeat(10)} ${"b".repeat(37)}…`);
    expect(at(`${"a".repeat(47)} bcd`)).toBe(`Searched the code for ${"a".repeat(47)}…`);
  });

  it("says a path from the project's folder, else by its end", () => {
    expect(shortPath(" /w/site//a.rs ", "/w/site//")).toBe("/a.rs");
    expect(shortPath("/w/site-two/a.rs", "/w/site")).toBe("/w/site-two/a.rs");
    expect(shortPath("/a/b/c.rs")).toBe("/a/b/c.rs");
    expect(shortPath("/a/b/c/d.rs", "")).toBe("b/c/d.rs");
    expect(shortPath("C:/a/b/c/d.rs", null)).toBe("b/c/d.rs");
    expect(shortPath("a/b/c/d/e.rs")).toBe("a/b/c/d/e.rs");
  });

  it("names a page by its file when it has no title", () => {
    expect(past(z("memory_read"), "notes/how_we-ship.md")).toBe("Read the memory page How we ship.");
    expect(past(z("memory_read"), "a.mdx.md")).toBe("Read the memory page A.mdx.");
    expect(past(z("memory_read"), "x/-.md")).toBe("Read the memory page x/-.md.");
  });

  it("says how long, at the edges", () => {
    expect([0, 59 * SEC, 60 * SEC, 59 * MIN, 60 * MIN, 120 * MIN, 61 * MIN].map((ms) => spanWords(0, ms))).toEqual([
      "1 s", "59 s", "1 min", "59 min", "1 h", "2 h", "1 h 1 min",
    ]);
  });

  it("a program's error keeps its lines, without the empty ones", () => {
    expect(errorWords("exited with code 1: first  \n\n    second  \n")).toEqual({
      sentence: "Exited with code 1.",
      lines: ["first", "    second"],
      first: "first",
    });
    expect(errorWords("  the disk \n is   full ").sentence).toBe("The disk is full.");
  });
});

describe("folded lines", () => {
  it("counts each kind in its own words", () => {
    expect(fold(did("WebFetch", "https://a.test"), did("WebFetch", "https://b.test"), did("WebFetch", "https://a.test"))).toBe("Read 2 web pages.");
    expect(fold(did("WebSearch", "a"), did("WebSearch", "b"))).toBe("Searched the web 2 times.");
    expect(fold(did("Task"), did("Task"))).toBe("Started 2 helpers.");
    expect(fold(did(z("memory_search"), "a"), did(z("memory_search"), "b"))).toBe("Searched the memory 2 times.");
    expect(fold(did(z("task_create"), "a"), did(z("task_create"), "b"))).toBe("Created 2 tasks.");
    expect(fold(did("Bash", "make"), did("Bash", "make"))).toBe("Built the project 2 times.");
    expect(fold(did("Read"), did("Read"), did("Read", "a.rs"))).toBe("Read 3 files.");
    expect(fold(did(z("memory_write"), "a.md"), did(z("memory_write"), " a.md "))).toBe("Wrote the memory page A.");
    expect(fold(did(z("memory_read")), did(z("memory_read")))).toBe("Read 1 memory page.");
  });

  it("keeps two connectors, two statuses and two requests apart, and joins equal ones", () => {
    const github = did(z("x_github_list_issues"));
    expect(fold(github, github)).toBe("Asked Github to list issues 2 times.");
    expect(fold(github, did(z("x_linear_list_issues")))).toBe("Asked Github to list issues and Linear to list issues.");
    expect(fold(did(z("task_set_status"), "todo"), did(z("task_set_status"), "done"))).toBe("Set the task to todo and the task to done.");
    expect(fold(did("mcp__a__b"), did("mcp__a__b"))).toBe("Used a: b 2 times.");
  });

  it("joins two kinds with and, and three or a shared verb with commas", () => {
    expect(fold(did("Read", "a"), did("Edit", "b"))).toBe("Read 1 file and changed 1 file.");
    expect(fold(did("Read", "a"), did("Edit", "b"), did("Bash", "ls"))).toBe("Read 1 file, changed 1 file, and ran 1 command.");
    expect(fold(did("Bash", "cargo test"), did("Bash", "ls"), did("Edit", "b"))).toBe("Ran the tests and 1 command, and changed 1 file.");
    expect(fold(did("Read", "a"), did(z("task_get")), did("WebFetch", "https://a.test"))).toBe("Read 1 file, the task and 1 web page.");
  });

  it("lists pages written in the steps, and builds by their count", () => {
    const pages = ["a", "b", "c", "d"].flatMap((name) => did(z("memory_write"), `${name}.md`));
    expect(steps(pages)).toEqual(["Wrote 4 memory pages: A, B, C and 1 more."]);
    expect(steps([...did("Bash", "make"), ...did("Bash", "vite build")])).toEqual(["Built the project 2 times."]);
    const issues = did(z("x_github_list_issues"));
    expect(steps([...issues, ...issues, ...did(z("x_github_get_issue"))])).toEqual([
      "Asked Github to list issues 2 times.",
      "Asked Github to get issue.",
    ]);
  });
});

describe("messages", () => {
  it("JSON is no message, a sentence in brackets is", () => {
    expect(steps([text(' {"a": 1} '), text("[1, 2]"), text("[draft] Hello"), text("see [1]")])).toEqual(["[draft] Hello", "see [1]"]);
  });

  it("Pi's pieces stop at a call or its result, and start again after it", () => {
    const pi: SayContext = { adapter: "pi" };
    expect(steps([text("One"), ...did("Read", "a.rs"), text("Tw"), text("o")], pi)).toEqual(["One", "Read a.rs.", "Two"]);
    expect(steps([text("One"), result("unknown"), text("Two")], pi)).toEqual(["One", "Two"]);
    expect(steps([text("One"), call("unknown"), text("Two")], pi)).toEqual(["One", "Two"]);
  });

  it("the last words are the answer only when nothing was done after them", () => {
    const last = (...events: RunEvent[]) => describeRun(log(events), {}).lastWords;
    expect(last(text(" All done. "))).toBe("All done.");
    expect(last(text("Now I look"), ...did("Read", "a"))).toBeNull();
    expect(last(text("Now I look"), ...did("a_tool_nobody_knows"))).toBeNull();
    expect(last(...did("Read", "a"))).toBeNull();
  });

  it("says whether it said anything", () => {
    expect(describeRun(log(did("Read", "a")), {}).saidSomething).toBe(false);
    expect(describeRun(log([text("Hi")]), {}).saidSomething).toBe(true);
    expect(describeRun(undefined, {})).toMatchObject({ steps: [], before: [], passages: [], end: null, saidSomething: false });
  });

  it("on Home a long message is whole, on one line", () => {
    const long = `First line.\n\n${"word ".repeat(60)}end`;
    expect(latestStep(log([text(long)]))).toBe(`First line. ${"word ".repeat(60)}end`);
  });

  it("a result without a name answers the oldest call", () => {
    expect(steps([call("Read", "a.rs"), call("Bash", "ls"), result("", false), result("", true)])).toEqual([
      "Read a.rs. It did not work.",
      "Ran ls.",
    ]);
  });
});

const RUN: Run = {
  id: "r1",
  agent_id: "a1",
  task_id: "t1",
  status: "succeeded",
  started_at: BASE,
  finished_at: BASE + 2 * MIN,
  exit_code: 0,
  error: null,
  session_id: null,
  result_text: null,
  input_tokens: 0,
  output_tokens: 0,
  cost_e7: 10_000_000,
  created_at: BASE,
  updated_at: BASE + 2 * MIN,
};
const input = (extra: Partial<Run> = {}, events: RunEvent[] = [], more: Partial<RunInput> = {}): RunInput => ({
  run: { ...RUN, ...extra },
  agentName: "Ada",
  adapter: "claude_code",
  entries: log(events, extra.started_at ?? BASE),
  ...more,
});
const storyOf = (one: RunInput, options?: Parameters<typeof runStory>[2]) =>
  runStory(one, describeRun(one.entries, {}), options).map((p) => partsText(p.parts));

describe("one run's story", () => {
  it("says which other tool or model it ran on, right after it started", () => {
    const own = { effective_adapter: "codex", effective_model: "gpt-6" } as Partial<Run>;
    const told = (extra: Partial<Run>) => {
      const one = input({ ...own, ...extra }, [text("Hi")], { adapter: "codex", primaryAdapter: "claude_code" });
      return runStory(one, describeRun(one.entries, {}));
    };
    const [start, why, hi, end] = told({ fallback_reason: "usage_window" });
    expect([start, hi, end].map((p) => partsText(p!.parts))).toEqual(["Ada started working.", "Hi", "Finished after 2 min. Cost $1.00."]);
    expect(why).toEqual({
      key: "r1:fallback",
      at: BASE,
      tone: "soft",
      parts: [{ kind: "text", text: "Ran on Codex (gpt-6) instead of Claude Code because Claude Code's usage window was full." }],
      did: [],
    });
    expect(told({ model_source: "task_override" })[1]).toEqual({
      key: "r1:override",
      at: BASE,
      tone: "soft",
      parts: [{ kind: "text", text: "Ran on Codex (gpt-6) from the task's override instead of Claude Code." }],
      did: [],
    });
  });

  it("says its answer once: from the run when it sent no message, not at all when it leads the page", () => {
    const silent = input({ result_text: " The answer.\nMore " });
    expect(storyOf(silent)).toEqual(["Ada started working.", "The answer.", "Finished after 2 min. Cost $1.00."]);
    expect(runStory(silent, describeRun(silent.entries, {}))[1]).toMatchObject({ full: "The answer.\nMore", did: [], tone: "said" });
    expect(storyOf(silent, { answerIsLead: true })).toEqual(["Ada started working.", "Finished after 2 min. Cost $1.00."]);

    const spoke = input({ result_text: "Done  now." }, [text("Looking"), text("Done now.")]);
    expect(storyOf(spoke)).toEqual(["Ada started working.", "Looking", "Done now.", "Finished after 2 min. Cost $1.00."]);
    expect(storyOf(spoke, { answerIsLead: true })).toEqual(["Ada started working.", "Looking", "Finished after 2 min. Cost $1.00."]);
    const other = input({ result_text: "Something else." }, [text("Looking")]);
    expect(storyOf(other, { answerIsLead: true })).toContain("Looking");
    // What it did after those words is still told.
    const acted = input({ result_text: "Looking" }, [text("Looking"), ...did("Read", "a")]);
    expect(storyOf(acted, { answerIsLead: true })).toContain("Looking");
  });

  it("has no ending while it goes, and keeps a failure's whole text", () => {
    expect(storyOf(input({ status: "running", finished_at: null, result_text: "early" }))).toEqual(["Ada started working."]);
    const error = `It broke ${"very ".repeat(60)}badly.`;
    const failed = input({ status: "failed", error });
    const end = runStory(failed, describeRun([], {})).at(-1)!;
    expect(partsText(end.parts).length).toBeLessThan(225);
    expect(end.full).toBe(`Failed after 2 min. ${error}`);
    expect(runStory(input(), describeRun([], {})).at(-1)).not.toHaveProperty("full");
  });

  it("a time limit is said in minutes when it is whole ones", () => {
    const words = (seconds: number) => storyOf(input({ status: "timed_out", error: `timed out after ${seconds} s` })).at(-1);
    expect([30, 60, 90, 600].map(words)).toEqual([
      "Ran out of time after 30 seconds.",
      "Ran out of time after 1 minute.",
      "Ran out of time after 90 seconds.",
      "Ran out of time after 10 minutes.",
    ]);
  });

  it("goes by the log for how it ended, else by the run", () => {
    expect(runOutcome({ ...RUN, status: "running" })).toBeNull();
    expect(runOutcome({ ...RUN, status: "queued" })).toBeNull();
    expect(runOutcome({ ...RUN, status: "cancelled" })).toBe("cancelled");
    expect(runOutcome({ ...RUN, status: "failed" }, finished() as never)).toBe("succeeded");
    const answered = input({ result_text: "old" }, [finished(" new ")]);
    expect(runLead(answered, describeRun(answered.entries, {}), { page: "run" })).toEqual({ kind: "answer", text: "new" });
  });
});

const approval = (id: string, extra: Partial<Approval> = {}): Approval => ({
  id,
  kind: "risky_step",
  title: `Step ${id}?!`,
  details: "",
  agent_id: "a1",
  run_id: "r1",
  task_id: "t1",
  blocked_task: true,
  status: "pending",
  decided_by: null,
  decided_at: null,
  reason: null,
  created_at: BASE + MIN,
  updated_at: BASE + MIN,
  ...extra,
});
const comment = (id: string, author: string, body: string, at: number): TaskComment =>
  ({ id, task_id: "t1", author, body, created_at: at }) as TaskComment;
const history = (over: Partial<Parameters<typeof whatHappened>[0]> = {}) =>
  whatHappened({
    task: { title: " Title ", description: " ", created_at: BASE - MIN },
    comments: [],
    runs: [input()],
    approvals: [],
    nameOf: (actor) => (actor === "agent:a1" ? "Ada" : "Bo"),
    context: {},
    now: BASE + 60 * MIN,
    ...over,
  });

describe("a task's history", () => {
  it("leads with the newest request that still waits, wherever it stands in the list", () => {
    const old = approval("old");
    const newer = approval("newer", { created_at: BASE + 90 * SEC });
    const answered = approval("answered", { status: "approved", created_at: BASE + 100 * SEC, decided_at: BASE + 110 * SEC });
    for (const approvals of [[old, newer, answered], [answered, newer, old]]) {
      expect(history({ approvals }).lead).toEqual({ kind: "asked", text: "It ended by asking you to approve: Step newer." });
    }
    expect(history({ approvals: [answered] }).lead).toBeNull();
  });

  it("puts a waiting request after everything its run said, and marks only that one", () => {
    const run = input({}, [text("One"), text("Two")]);
    const [round] = history({ runs: [run], approvals: [approval("a", { created_at: BASE })] }).rounds;
    expect(round!.request).toBe("Title");
    expect(round!.state).toBe("waiting");
    const last = round!.story.at(-1)!;
    expect(partsText(last.parts)).toBe("Asked you to approve: Step a. Waiting for you.");
    expect(last).toMatchObject({ tone: "you", did: [] });
    expect(round!.story.map((p) => partsText(p.parts))).not.toContain("Finished after 2 min. Cost $1.00.");
  });

  it("opens a round for each answer of yours, in the order of time, before the run it caused", () => {
    const runs = [
      input({ id: "r2", created_at: BASE + 10 * MIN, started_at: BASE + 10 * MIN, finished_at: BASE + 11 * MIN }),
      input(),
    ];
    const approvals = [
      approval("no", { status: "rejected", decided_at: BASE + 10 * MIN }),
      approval("open", { run_id: "elsewhere" }),
      approval("odd", { status: "approved", decided_at: null }),
    ];
    const { rounds } = history({ runs, approvals });
    expect(rounds.map((r) => [r.key, r.number, r.request, r.runs.map((x) => x.input.run.id)])).toEqual([
      ["round-1", 1, "Title", ["r1"]],
      ["round-2", 2, "You declined: Step no", ["r2"]],
    ]);
  });

  it("gives an agent's comment to the round of its time when no run wrote it, and orders comments by time", () => {
    const later = BASE + 20 * MIN;
    const comments = [
      comment("c3", "agent:a1", " The last. ", later + 3 * MIN),
      comment("c2", "agent:a1", "Two\nlines", later + 2 * MIN),
      comment("n1", "system", " Moved to review. ", BASE + 3 * MIN),
      comment("n2", "system", "  ", BASE + 3 * MIN),
      comment("c1", "user", " And now? ", later),
      comment("c0", "user", "  ", later),
    ];
    const run = input({ id: "r2", created_at: later + SEC, started_at: later + SEC, finished_at: later + MIN });
    const { rounds } = history({ comments, runs: [input(), run] });
    expect(rounds).toHaveLength(2);
    expect(rounds[0]!.notes.map((n) => n.text)).toEqual(["Moved to review."]);
    expect(rounds[1]!.request).toBe("And now?");
    expect(rounds[1]!.output).toEqual({ text: "The last.", by: "Ada", at: later + 3 * MIN });
    const said = rounds[1]!.story.find((p) => p.key === "comment:c2")!;
    expect(partsText(said.parts)).toBe("Ada commented: Two");
    expect(said).toMatchObject({ full: "Two\nlines", did: [] });
  });

  it("answers with the newest run that said something, and counts files and pages once", () => {
    const events = [...did("Edit", "a.rs"), ...did(z("memory_read"), "p.md"), ...did(z("memory_write"), "q.md")];
    const first = input({ result_text: "First" }, events);
    const second = input({ id: "r2", created_at: BASE + 3 * MIN, started_at: BASE + 3 * MIN, finished_at: BASE + 4 * MIN }, events);
    const all = history({ runs: [second, first] });
    expect(all.rounds[0]!.output).toEqual({ text: "First", by: "Ada", at: BASE + 2 * MIN });
    expect(all.changedFiles).toEqual(["a.rs"]);
    expect(all.pagesRead).toEqual([{ path: "p.md", title: "P" }]);
    expect(all.pagesWritten).toEqual([{ path: "q.md", title: "Q" }]);
    expect(roundWords(all.rounds[0]!)).toBe("Ada · 3 min · $2.00");
    expect(roundWords({ ...all.rounds[0]!, duration: 0 })).toBe("Ada · $2.00");
  });

  it("the call a run is making is its live step, and not a line of its fold", () => {
    const live = input({ status: "running", finished_at: null }, [text("Looking"), call("Read", "a.rs")]);
    const all = history({ runs: [live] });
    expect(all.lead).toMatchObject({ kind: "live", step: { parts: [{ text: "Reading " }, { text: "a.rs" }, { text: "." }] } });
    expect(all.rounds[0]!.story.at(-1)!.did).toEqual([]);
  });
});

describe("the asks of an answer", () => {
  const asks = (value: string) => needsFromYou(value)?.asks;
  it("reads each way a heading and a list are written", () => {
    for (const heading of ["## Questions", "   # To do ##", "###### What I need from you", "**Asks**", "__To do__ :", "**Your asks:**"]) {
      expect(asks(`Intro\n${heading}\n- One\n* Two\n+ Three\n1. Four\n2) Five`), heading).toEqual(["One", "Two", "Three", "Four", "Five"]);
    }
    for (const plain of ["To do", "#To do", "####### To do", "    # To do", "text **To do**", "## Tasks", "## Unasked"]) {
      expect(needsFromYou(`${plain}\n- One`), plain).toBeNull();
    }
  });

  it("keeps an item's further lines, and ends at a paragraph or the end", () => {
    expect(needsFromYou("## Asks\n\n\n- One  \n  more\n\n\n- Two\n\nThanks\n- not an ask")).toEqual({
      asks: ["One\nmore", "Two"],
      rest: "Thanks\n- not an ask",
      question: null,
    });
    expect(asks("## Asks\n- One\n\n")).toEqual(["One"]);
    expect(asks("## Asks\n- One\nplain")).toEqual(["One"]);
    expect(needsFromYou("## Asks\n  indented\n- One")).toBeNull();
    expect(needsFromYou("## Asks\n")).toBeNull();
  });

  it("takes the words after a bold label as the question", () => {
    for (const label of ["**Question:** Which one? ", "**Question**: Which one?", "__Question__ Which one?"]) {
      expect(needsFromYou(`${label}\n- A\n- B`), label).toMatchObject({ question: "Which one?", asks: ["A", "B"] });
    }
  });
});

describe("the raw log", () => {
  const raw = (events: RunEvent[], context: SayContext = {}, live = false) => rawLines(log(events), context, { live });
  it("starts with nothing", () => {
    expect(rawLines(undefined)).toEqual({ lines: [], tech: { pid: null, session: null, windows: [] } });
  });

  it("joins Pi's pieces and a script's lines until something else comes, and nobody else's", () => {
    const pieces = [text("a"), text("b"), ...did("Read", "x"), text("c")];
    const words = (adapter: SayContext["adapter"]) => raw(pieces, { adapter }).lines.filter((l) => l.kind === "says").map((l) => l.text);
    expect(words("pi")).toEqual(["ab", "c"]);
    expect(words("process")).toEqual(["a\nb", "c"]);
    expect(words("codex")).toEqual(["a", "b", "c"]);
    expect(words(null)).toEqual(["a", "b", "c"]);
  });

  it("gives a result to its own call, or to the oldest when it has no name", () => {
    const { lines } = raw([call("Read", " a "), call("Bash", " ls "), result("Bash", false, " No "), result("", true, " OK ")]);
    expect(lines).toEqual([
      { key: "1", at: BASE, kind: "call", name: "Read", text: "a", outcome: "ok", took: 3 * SEC },
      { key: "2", at: BASE + SEC, kind: "call", name: "Bash", text: "ls", outcome: "failed", took: SEC, result: "No" },
    ]);
    expect(raw([result("X", true, "not ok")]).lines[0]).toMatchObject({ name: "X", text: "", result: "not ok" });
  });

  // The same cases are in the phone apps' tests.
  it("hides secrets in commands, output, words and errors, and leaves everything else as it was", () => {
    const value = ["made", "up", "123"].join("");
    const v = (line: string) => line.replaceAll("V", value);
    const command = (line: string) => raw([call("Bash", v(line))]).lines[0]!.text;
    expect(command(`curl -H "X-Api-Key: V" x`)).toBe(`curl -H "X-Api-Key: … x`);
    expect(command(`sh -c 'API_KEY="abc V" ./run --all'`)).toBe("sh -c API_KEY=… ./run --all'");
    expect(command("A=1 ./run")).toBe("A=… ./run");
    for (const same of ["cargo test -p web auth", "docker run -p 80:80 x", "mkdir -p a/b", "ssh -P 22 box"]) expect(command(same)).toBe(same);
    expect(command("sshpass -p V ssh box")).toBe("sshpass -p … ssh box");
    expect(command("docker login -u me -p V")).toBe("docker login -u me -p …");
    expect(command("ls  -la\n  && pwd")).toBe("ls  -la\n  && pwd");

    const output = (line: string) => raw([{ type: "stderr", line: v(line) }]).lines[0]!.text;
    expect(output("  API_KEY=V  failed, exit_status=1")).toBe("  API_KEY=… failed, exit_status=1");
    expect(output("exit_status=1  don't  stop")).toBe("exit_status=1  don't  stop");
    expect(output(`{"api_key": "V W", "id": "7"}`)).toBe(`{"api_key": "…", "id": "7"}`);
    expect(output("one\n  Authorization: Bearer V\n  two")).toBe("one\n  Authorization: Bearer …\n  two");
    expect(output("DATABASE_URL=postgres://me:V@db.test/x")).toBe("DATABASE_URL=postgres://…@db.test/x");

    const answered = raw([call("Bash", "env"), result("Bash", true, v("TOKEN=V"))]).lines[0]!;
    expect(answered.result).toBe("TOKEN=…");
    // A secret that comes in two pieces.
    const pieces = raw([text("Bearer made"), text("up123 ok")], { adapter: "pi" }).lines[0]!;
    expect(pieces.text).toBe("Bearer … ok");
  });

  it("shortens files only, and says how a run ended", () => {
    const context: SayContext = { projectPath: "/w" };
    expect(raw([call("Read", "/w/a.rs"), call("Bash", "/w/a.rs, b"), call("mcp__zerohead__task_get", "{}")], context).lines.map((l) => [l.name, l.text])).toEqual([
      ["Read", "a.rs"],
      ["Bash", "/w/a.rs, b"],
      ["task_get", ""],
    ]);
    const end = (exit_code: number | null) => raw([{ type: "finished", outcome: "timed_out", exit_code, result_text: null, error: null }]).lines[0]!.text;
    expect(end(0)).toBe("timed out, exit 0");
    expect(end(null)).toBe("timed out");
  });
});
