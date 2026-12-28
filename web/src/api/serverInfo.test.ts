import { expect, it } from "vitest";
import {
  canChangeSettings,
  hasActionPolicy,
  hasChatVoiceNotes,
  hasInstanceSettings,
  hasRunsPerHour,
  hasRunUsage,
  hasRunLimits,
  hasBotFiles,
  hasBotChats,
  hasManagedBrowser,
  hasNoteRecall,
  hasPersonalSkills,
  hasPersonalTodos,
  hasQuickCapture,
  hasSlashCommands,
  hasSlashDispatch,
  hasUiBlocks,
  hasVoiceSetup,
  hasTrackers,
  hasAudioAttachments,
  hasDocumentAttachments,
  hasStandaloneChatUploads,
} from "./serverInfo";

it.each([
  ["Quick Capture", 53, hasQuickCapture],
  ["chat voice notes", 54, hasChatVoiceNotes],
  ["action policy", 55, hasActionPolicy],
  ["note recall", 56, hasNoteRecall],
  ["personal skills", 57, hasPersonalSkills],
  ["slash catalog", 58, hasSlashCommands],
  ["slash dispatch", 59, hasSlashDispatch],
  ["instance settings", 60, hasInstanceSettings],
  ["voice setup", 61, hasVoiceSetup],
  ["managed browser", 62, hasManagedBrowser],
  ["personal todos", 63, hasPersonalTodos],
  ["UI blocks", 64, hasUiBlocks],
  ["project trackers", 67, hasTrackers],
  ["audio attachments", 68, hasAudioAttachments],
  ["document attachments", 88, hasDocumentAttachments],
  ["chat uploads", 68, hasStandaloneChatUploads],
  ["runs per hour", 69, hasRunsPerHour],
  ["run usage", 70, hasRunUsage],
  ["run limits", 71, hasRunLimits],
  ["bot files", 72, hasBotFiles],
  ["bot chats", 73, hasBotChats],
] as const)("enables %s starting at API level %i", (_, level, supported) => {
  const server = { version: null, apiLevel: level, minAppLevel: 1 };
  expect(supported(null)).toBe(false);
  expect(supported({ ...server, apiLevel: level - 1 })).toBe(false);
  expect(supported(server)).toBe(true);
  expect(supported({ ...server, apiLevel: level + 1 })).toBe(true);
});

it("lets a paired device change the computer's settings from API level 80, and its own app always", () => {
  const at = (apiLevel: number | null) => ({
    server: apiLevel === null ? null : { version: null, apiLevel, minAppLevel: 1 },
  });
  for (const session of [
    { hosted: true, isRemote: false },
    { hosted: false, isRemote: true },
  ]) {
    expect(canChangeSettings({ ...session, connection: at(null) })).toBe(false);
    expect(canChangeSettings({ ...session, connection: at(79) })).toBe(false);
    expect(canChangeSettings({ ...session, connection: at(80) })).toBe(true);
  }
  expect(canChangeSettings({ hosted: false, isRemote: false, connection: at(1) })).toBe(true);
});
