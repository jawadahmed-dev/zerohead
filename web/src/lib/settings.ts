import {
  SETTINGS_HASH_SECTIONS,
  SETTINGS_INDEX,
  SETTINGS_PATHS,
  SETTINGS_SECTIONS,
  type SettingsSection,
  type SettingsSectionMeta,
} from "../../../contract/settingsIndex";

// The sections and what the search knows are in contract/: the phone apps are held to them.
export * from "../../../contract/settingsIndex";

export const VOICE_SETTINGS_PATH = `${SETTINGS_PATHS.tools}#voice`;
export const BROWSER_SETTINGS_PATH = `${SETTINGS_PATHS.tools}#browser`;
export const OPERATOR_SETTINGS_PATH = `${SETTINGS_PATHS.tools}#operator`;
export const TRACKERS_SETTINGS_PATH = `${SETTINGS_PATHS.tools}#trackers`;
export const COMPOSIO_SETTINGS_PATH = `${SETTINGS_PATHS.tools}#composio`;
export const CONNECTORS_SETTINGS_PATH = `${SETTINGS_PATHS.company}#connectors`;
export const HANDOFFS_SETTINGS_PATH = `${SETTINGS_PATHS.company}#handoffs`;
export const NOTIFICATIONS_SETTINGS_PATH = SETTINGS_PATHS.notifications;
export const CHAT_BRIDGE_SETTINGS_PATH = `${SETTINGS_PATHS.notifications}#chat-bridge`;
export const REMOTE_ACCESS_SETTINGS_PATH = `${SETTINGS_PATHS.devices}#remote-access`;
export const OTHER_COMPUTERS_SETTINGS_PATH = `${SETTINGS_PATHS.devices}#other-computers`;

/** Settings → General → Usage statistics. */
export const TELEMETRY_PATH = `${SETTINGS_PATHS.general}#usage-statistics`;

const SECTION_SET = new Set<string>(SETTINGS_SECTIONS.map((s) => s.id));

export interface SettingFound {
  label: string;
  section: string;
  to: string;
}

/** Every word he typed must be in the name, the other words or the section of a setting. */
export function findSettings(
  query: string,
  sections: readonly SettingsSectionMeta[] = SETTINGS_SECTIONS,
  /** Settings this computer or this browser does not have. */
  without: ReadonlySet<string> = new Set(),
): SettingFound[] {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean);
  if (words.length === 0) return [];
  return SETTINGS_INDEX.flatMap(({ hash, label, words: other }) => {
    const section = sections.find((one) => one.id === SETTINGS_HASH_SECTIONS[hash]);
    if (!section || without.has(hash)) return [];
    const text = `${label} ${other} ${section.label}`.toLowerCase();
    return words.every((word) => text.includes(word)) ? [{ label, section: section.label, to: `${section.path}#${hash}` }] : [];
  });
}

export function parseSettingsSection(value: string | undefined): SettingsSection | null {
  if (!value) return null;
  return SECTION_SET.has(value) ? (value as SettingsSection) : null;
}

export function sectionForSettingsHash(hash: string | undefined): SettingsSection | null {
  if (!hash) return null;
  const key = hash.startsWith("#") ? hash.slice(1) : hash;
  return SETTINGS_HASH_SECTIONS[key] ?? null;
}

export function settingsSectionMeta(id: SettingsSection): SettingsSectionMeta {
  return SETTINGS_SECTIONS.find((s) => s.id === id) ?? SETTINGS_SECTIONS[0]!;
}
