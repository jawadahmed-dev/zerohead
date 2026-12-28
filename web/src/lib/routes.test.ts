import { expect, it } from "vitest";
import type { MediaLibraryItem } from "../api/types";
import { listRouteForDetailPath, mediaSourceRoute } from "./routes";
import { parseSettingsSection, sectionForSettingsHash, SETTINGS_HASH_SECTIONS, SETTINGS_SECTIONS, settingsSectionMeta } from "./settings";

// The ID in the address belongs to the company that is left, so it must not be asked for at the next one.
it.each([
  ["/views/v1", "/views"],
  ["/skills/s1", "/skills"],
  ["/memory/skills/s1", "/memory/skills"],
  ["/memory/page/notes/a.md", "/memory"],
  ["/memory/new", "/memory"],
  ["/chat/c1", "/chat"],
  ["/chats/a1/t1", "/chats"],
  ["/assistants/a1", "/assistants"],
  ["/tasks/t1", "/tasks"],
  ["/agents/a1/memory", "/agents"],
  ["/runs/r1", "/tasks"],
  ["/approvals/p1", "/approvals"],
  ["/connectors/c1", "/connectors"],
  ["/routines/r1", "/routines"],
])("%s goes back to %s", (path, list) => expect(listRouteForDetailPath(path)).toBe(list));

it("stays on a screen that names nothing of a company", () => {
  for (const path of ["/", "/tasks", "/chats", "/memory", "/memory/changes", "/settings/tools"]) {
    expect(listRouteForDetailPath(path)).toBeNull();
  }
});

it("opens where a file came from, on a new computer and an older one", () => {
  const item = (source_kind: string, attachment: object, extra = {}) => ({ source_kind, attachment, ...extra }) as MediaLibraryItem;
  const at = (apiLevel: number) => ({ version: "1", apiLevel, minAppLevel: 1 });
  expect(mediaSourceRoute(item("task", { task_id: "t1" }), null)).toBe("/tasks/t1");
  expect(mediaSourceRoute(item("task", {}), null)).toBe("/tasks");
  expect(mediaSourceRoute(item("standalone_chat", { chat_id: "c1" }), null)).toBe("/chat/c1");
  expect(mediaSourceRoute(item("standalone_chat", {}), null)).toBe("/chat");
  const said = item("assistant", { agent_id: "a2", task_id: "t1" }, { assistant_id: "a1" });
  expect(mediaSourceRoute(said, at(77))).toBe("/chats/a1/t1");
  expect(mediaSourceRoute(said, at(76))).toBe("/assistants/a1/t1");
  expect(mediaSourceRoute(item("assistant", { agent_id: "a2", task_id: "t1" }), at(76))).toBe("/assistants/a2/t1");
  expect(mediaSourceRoute(item("assistant", { agent_id: "a2" }), at(76))).toBe("/assistants");
});

it("finds the section of a Settings card, with and without #", () => {
  expect(sectionForSettingsHash("#voice")).toBe("tools");
  expect(sectionForSettingsHash("hiring")).toBe("company");
  expect([sectionForSettingsHash("#nothing"), sectionForSettingsHash(""), sectionForSettingsHash(undefined)]).toEqual([null, null, null]);
  for (const section of Object.values(SETTINGS_HASH_SECTIONS)) expect(settingsSectionMeta(section).id).toBe(section);
});

it("reads only a section there is", () => {
  for (const { id, path } of SETTINGS_SECTIONS) {
    expect(parseSettingsSection(id)).toBe(id);
    expect(path).toBe(`/settings/${id}`);
  }
  expect([parseSettingsSection("agent-tools"), parseSettingsSection(undefined)]).toEqual([null, null]);
});
