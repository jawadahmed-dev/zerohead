import { expect, it } from "vitest";
import {
  agentMemoryScope,
  COMPANY_MEMORY,
  hitPlace,
  memoryName,
  memoryReaders,
  memoryScreenPath,
  readOnlyNote,
  scopeParams,
} from "./memoryScope";

it("sends an agent's ID only for that agent's own memory", () => {
  expect(scopeParams("a1")).toEqual({ agent_id: "a1" });
  // An ID that is there but empty would be another request than one without it.
  for (const none of [null, undefined, ""]) expect(Object.keys(scopeParams(none))).toEqual([]);
});

it("names a memory, its readers and why it cannot change", () => {
  const sol = agentMemoryScope("a/1", "Sol");
  expect(sol.base).toBe("/agents/a%2F1/memory");
  expect([memoryName(sol), memoryReaders(sol), readOnlyNote(sol)]).toEqual(["Sol's memory", "Sol", null]);
  expect([memoryName(COMPANY_MEMORY), memoryReaders(COMPANY_MEMORY)]).toEqual(["company memory", "agents"]);
  const gone = agentMemoryScope("a1", null, true);
  expect([memoryName(gone), memoryReaders(gone)]).toEqual(["this agent's memory", "its agent"]);
  expect(readOnlyNote(gone)).toMatch(/^This agent is archived\./);
  expect(readOnlyNote(agentMemoryScope("a1", "Sol", true))).toBe("Sol is archived. Its memory can be read; restore Sol to change it.");
});

it.each([
  ["/memory", "/memory"],
  ["/memory/changes", "/memory/changes"],
  ["/agents/a1/memory", "/memory"],
  ["/agents/a1/memory/page/a.md", "/memory/page/a.md"],
  ["/memoryless", null],
  ["/agents/a1", null],
  ["/agents/a1/memoryless", null],
  ["/x/agents/a1/memory", null],
])("%s is the memory screen %s", (path, screen) => expect(memoryScreenPath(path)).toBe(screen));

it("opens a search hit in the memory it was found in", () => {
  const sol = agentMemoryScope("a1", "Sol");
  expect(hitPlace(sol, { scope: "company" })).toEqual({ label: "Company memory", base: "/memory" });
  expect(hitPlace(sol, { scope: "mine" })).toEqual({ label: "Only Sol reads it", base: sol.base });
  expect(hitPlace(sol, {})).toEqual({ label: null, base: sol.base });
});
