export type SettingsSection =
  | "general"
  | "company"
  | "tools"
  | "notifications"
  | "devices";

export interface SettingsSectionMeta {
  id: SettingsSection;
  path: string;
  label: string;
  description: string;
  scope: "app" | "company" | "install";
}

export const SETTINGS_PATHS = {
  root: "/settings",
  general: "/settings/general",
  company: "/settings/company",
  tools: "/settings/tools",
  notifications: "/settings/notifications",
  devices: "/settings/devices",
} as const;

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

export const SETTINGS_SECTIONS: readonly SettingsSectionMeta[] = [
  {
    id: "general",
    path: SETTINGS_PATHS.general,
    label: "General",
    description: "Theme, run limits, updates and account preferences.",
    scope: "app",
  },
  {
    id: "company",
    path: SETTINGS_PATHS.company,
    label: "Your team’s rules",
    description: "What your team may do alone, and how it works.",
    scope: "company",
  },
  {
    id: "tools",
    path: SETTINGS_PATHS.tools,
    label: "Apps and tools",
    description: "Agent tools, browser, project trackers, voice, OpenRouter and Composio.",
    scope: "install",
  },
  {
    id: "notifications",
    path: SETTINGS_PATHS.notifications,
    label: "Notifications",
    description: "Alerts on this device and the chat bridge.",
    scope: "install",
  },
  {
    id: "devices",
    path: SETTINGS_PATHS.devices,
    label: "Phone and other devices",
    description: "Connection state, this device, Connect and paired devices.",
    scope: "install",
  },
];

/** Settings → General → Usage statistics. */
export const TELEMETRY_PATH = `${SETTINGS_PATHS.general}#usage-statistics`;

const SECTION_SET = new Set<string>(SETTINGS_SECTIONS.map((s) => s.id));

/** Maps every card anchor hash (without `#`) to the section that owns it. */
export const SETTINGS_HASH_SECTIONS: Readonly<Record<string, SettingsSection>> = {
  appearance: "general",
  concurrency: "general",
  "runs-per-hour": "general",
  "time-limit": "general",
  "continue-by-itself": "general",
  updates: "general",
  "usage-statistics": "general",
  "news-by-email": "general",
  instructions: "company",
  hiring: "company",
  "company-skills": "company",
  "subagent-control": "company",
  "outside-tools": "company",
  handoffs: "company",
  connectors: "company",
  worktrees: "company",
  "fallback-models": "company",
  "company-bundle": "company",
  subscriptions: "tools",
  "agent-tools": "tools",
  operator: "tools",
  browser: "tools",
  trackers: "tools",
  openrouter: "tools",
  composio: "tools",
  voice: "tools",
  notifications: "notifications",
  "chat-bridge": "notifications",
  connection: "devices",
  "this-device": "devices",
  "pair-device": "devices",
  "remote-access": "devices",
  "other-computers": "devices",
  "paired-devices": "devices",
};

/**
 * What the search in Settings knows: each setting by its name on the screen, with other words an owner
 * may look for. Its `hash` is the anchor, so the section and the place follow from it.
 */
export const SETTINGS_INDEX: readonly { hash: string; label: string; words: string }[] = [
  { hash: "appearance", label: "Appearance", words: "theme look dark light colour color night ashfall photocopy" },
  { hash: "concurrency", label: "Runs at once", words: "same time parallel limit speed faster" },
  { hash: "runs-per-hour", label: "Runs per agent per hour", words: "limit hourly speed" },
  { hash: "time-limit", label: "Time limit of one run", words: "minutes long timeout stop" },
  { hash: "continue-by-itself", label: "Continue by itself when time runs out", words: "timeout go on automatic" },
  { hash: "updates", label: "Updates", words: "version new install automatic" },
  { hash: "usage-statistics", label: "Usage statistics", words: "privacy telemetry data sent" },
  { hash: "instructions", label: "Agents can change their own instructions", words: "learn rules soul" },
  { hash: "hiring", label: "Hiring and deleting agents", words: "teammate new agent approval ask" },
  { hash: "company-skills", label: "Approval for company-wide skill edits", words: "skills" },
  { hash: "subagent-control", label: "What managing agents may do", words: "manager lead control below" },
  { hash: "connectors", label: "Who may use which app", words: "connectors access gmail slack" },
  { hash: "outside-tools", label: "Ask me before outside tool calls", words: "approval send email order apps" },
  { hash: "handoffs", label: "Agents that ask each other", words: "hand-off bots work together" },
  { hash: "worktrees", label: "Where agents work", words: "folder worktree sandbox docker" },
  { hash: "fallback-models", label: "When a model is not available", words: "fallback model limit other" },
  { hash: "company-bundle", label: "Export the company", words: "template copy backup download" },
  { hash: "subscriptions", label: "Subscriptions", words: "usage left claude chatgpt limit" },
  { hash: "agent-tools", label: "Agent tools", words: "claude codex cursor opencode pi connect sign in" },
  { hash: "openrouter", label: "OpenRouter", words: "models provider" },
  { hash: "browser", label: "Managed browser", words: "web chrome pages" },
  { hash: "trackers", label: "Project trackers", words: "linear clickup sync" },
  { hash: "composio", label: "Composio", words: "apps gmail slack google" },
  { hash: "voice", label: "Voice", words: "dictation microphone speech notes" },
  { hash: "operator", label: "Operator", words: "command bar ask" },
  { hash: "notifications", label: "Notifications on this device", words: "push alert phone sound" },
  { hash: "chat-bridge", label: "Telegram, Slack and WhatsApp", words: "chat bridge message phone" },
  { hash: "connection", label: "Connection", words: "server computer offline" },
  { hash: "this-device", label: "This device", words: "name sign out" },
  { hash: "pair-device", label: "Pair a device", words: "phone code add mobile" },
  { hash: "remote-access", label: "Remote access", words: "connect away internet account" },
  { hash: "other-computers", label: "Other computers", words: "switch remote" },
  { hash: "paired-devices", label: "Paired devices", words: "phone revoke remove" },
];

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
