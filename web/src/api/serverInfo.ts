/**
 * What the computer says about itself in its first answer (`connect.status`, `auth.login`):
 * `server: {version, api_level, min_app_level}`. The app has two numbers of its own, and judges
 * by them. The server's version text is only for showing.
 */

// The levels are in contract/, where the phone apps' tests read them too.
import {
  SEEN_MARK_API_LEVEL,
  TASK_COSTS_API_LEVEL,
  ONBOARD_API_LEVEL,
  REMOTES_API_LEVEL,
  UPDATE_API_LEVEL,
  UPDATE_NOTES_API_LEVEL,
  ARCHIVE_API_LEVEL,
  INDEPENDENT_API_LEVEL,
  COMPOSIO_API_LEVEL,
  COMPOSIO_CLI_API_LEVEL,
  TRIGGERS_API_LEVEL,
  BLOCK_TOOLS_API_LEVEL,
  OPENROUTER_API_LEVEL,
  PAUSED_CREATE_API_LEVEL,
  MARKETING_API_LEVEL,
  ROUTINES_API_LEVEL,
  PAIR_API_LEVEL,
  HARNESS_API_LEVEL,
  OWN_INSTRUCTIONS_API_LEVEL,
  HIRE_WITHOUT_APPROVAL_API_LEVEL,
  ALL_CONNECTORS_API_LEVEL,
  COMPOSIO_DIRECT_API_LEVEL,
  TEAMS_API_LEVEL,
  TEAM_BUDGET_API_LEVEL,
  TEAM_TASKS_API_LEVEL,
  TEAM_MEMORY_API_LEVEL,
  LIVE_API_LEVEL,
  DELETE_WITHOUT_APPROVAL_API_LEVEL,
  INBOX_API_LEVEL,
  MODEL_CATALOG_API_LEVEL,
  ASSISTANTS_API_LEVEL,
  FALLBACK_MODELS_API_LEVEL,
  SKILLS_API_LEVEL,
  ANTIGRAVITY_API_LEVEL,
  TEMPLATES_API_LEVEL,
  WORKTREES_API_LEVEL,
  CHAT_BRIDGE_API_LEVEL,
  CONNECTOR_TOOL_CONTROLS_API_LEVEL,
  STANDALONE_CHAT_API_LEVEL,
  FOLDER_PICKER_API_LEVEL,
  ATTACHMENTS_API_LEVEL,
  TASK_CASCADE_DONE_API_LEVEL,
  TASK_MODEL_OVERRIDE_API_LEVEL,
  AGENT_PROJECTS_API_LEVEL,
  SUBAGENT_CONTROL_API_LEVEL,
  MEDIA_LIBRARY_API_LEVEL,
  QUICK_CAPTURE_API_LEVEL,
  CHAT_VOICE_NOTES_API_LEVEL,
  ACTION_POLICY_API_LEVEL,
  NOTE_RECALL_API_LEVEL,
  PERSONAL_SKILLS_API_LEVEL,
  SLASH_COMMANDS_API_LEVEL,
  SLASH_DISPATCH_API_LEVEL,
  INSTANCE_SETTINGS_API_LEVEL,
  VOICE_SETUP_API_LEVEL,
  MANAGED_BROWSER_API_LEVEL,
  PERSONAL_TODOS_API_LEVEL,
  UI_BLOCKS_API_LEVEL,
  OPERATOR_API_LEVEL,
  LENSES_API_LEVEL,
  TRACKERS_API_LEVEL,
  AUDIO_ATTACHMENTS_API_LEVEL,
  DOCUMENT_ATTACHMENTS_API_LEVEL,
  RUNS_PER_HOUR_API_LEVEL,
  TIME_LIMIT_API_LEVEL,
  RUN_USAGE_API_LEVEL,
  BOT_FILES_API_LEVEL,
  BOT_CHATS_API_LEVEL,
  CHAT_WORK_API_LEVEL,
  APP_SIGN_IN_API_LEVEL,
  RUN_LIMIT_API_LEVEL,
  CHAT_PARITY_API_LEVEL,
  BOT_CHARACTER_API_LEVEL,
  HANDOFFS_API_LEVEL,
  MEMORY_GRAPH_API_LEVEL,
  REMOTE_SETTINGS_API_LEVEL,
  TELEMETRY_API_LEVEL,
  REACTIONS_API_LEVEL,
  NOTICE_CONTROLS_API_LEVEL,
  AGENT_ORDER_API_LEVEL,
  STEPS_API_LEVEL,
} from "../../../contract/apiLevels";
export * from "../../../contract/apiLevels";

/** This app's level. It goes up when the app starts to need a newer computer (below) or the app changes in a way an old computer cannot serve. */
export const APP_LEVEL = 1;
/** The lowest `api_level` the computer must have for this app to work with it. */
export const MIN_SERVER_API_LEVEL = 1;

/** Whether the computer supports the New agent steps and the introduction run. */
export function hasAgentOnboarding(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ONBOARD_API_LEVEL;
}

/** Whether the computer can remember other computers. */
export function hasRemotes(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= REMOTES_API_LEVEL;
}

/** Whether the computer can update itself. */
export function hasUpdates(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= UPDATE_API_LEVEL;
}

/** Whether the computer provides signed release notes on `update.status`. */
export function hasUpdateNotes(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= UPDATE_NOTES_API_LEVEL;
}

/** Whether the computer can archive and delete agents. */
export function hasArchive(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ARCHIVE_API_LEVEL;
}

/** Whether agents can work on their own on this computer. */
export function hasIndependentAgents(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= INDEPENDENT_API_LEVEL;
}

/** Whether the computer supports Composio toolkits and sign-in. */
export function hasComposio(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= COMPOSIO_API_LEVEL;
}

/** Whether the computer offers Composio's CLI as well as a project key. */
export function hasComposioCli(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= COMPOSIO_CLI_API_LEVEL;
}

/** Whether the computer supports Composio triggers. */
export function hasTriggers(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TRIGGERS_API_LEVEL;
}

/** Whether the computer can block tools for a Claude Code agent. */
export function hasBlockTools(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= BLOCK_TOOLS_API_LEVEL;
}

/** Whether the computer keeps an OpenRouter key for agents on Pi and OpenCode. */
export function hasOpenRouter(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= OPENROUTER_API_LEVEL;
}

/** Whether the computer can make an agent paused. */
export function hasPausedCreate(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= PAUSED_CREATE_API_LEVEL;
}

/** Whether the computer passes the sign-up's choice about email on. */
export function hasMarketingOptIn(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= MARKETING_API_LEVEL;
}

/** Whether the computer keeps routines: More → Routines and an agent's routines. */
export function hasRoutines(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ROUTINES_API_LEVEL;
}

/** Whether the computer can pair a device by code from the app. */
export function hasPairing(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= PAIR_API_LEVEL;
}

/** Whether the computer has the agent tools list and the connection rule. */
export function hasHarnesses(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= HARNESS_API_LEVEL;
}

/** Whether agents can be let change their own instructions. */
export function hasOwnInstructions(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= OWN_INSTRUCTIONS_API_LEVEL;
}

export function hasHireWithoutApproval(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= HIRE_WITHOUT_APPROVAL_API_LEVEL;
}

export function hasAllConnectors(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ALL_CONNECTORS_API_LEVEL;
}

export function hasComposioDirect(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= COMPOSIO_DIRECT_API_LEVEL;
}

/** Whether the computer groups agents in teams. */
export function hasTeams(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TEAMS_API_LEVEL;
}

/** Whether the computer has team budgets. */
export function hasTeamBudgets(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TEAM_BUDGET_API_LEVEL;
}

/** Whether the computer can give a task to a team. */
export function hasTeamTasks(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TEAM_TASKS_API_LEVEL;
}

/** Whether the computer has team memory. */
export function hasTeamMemory(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TEAM_MEMORY_API_LEVEL;
}

/** Whether the computer can say what each task has cost. */
export function hasTaskCosts(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TASK_COSTS_API_LEVEL;
}

/** Whether the computer has the seen mark on runs. */
export function hasSeenMark(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= SEEN_MARK_API_LEVEL;
}

export interface ServerInfo {
  version: string | null;
  apiLevel: number;
  minAppLevel: number;
}

function level(value: unknown): number {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 ? Math.floor(value) : 0;
}

/** A missing `server` field, or a missing number in it, counts as level 0: a computer from before it existed. */
export function readServerInfo(answer: unknown): ServerInfo {
  const server =
    answer && typeof answer === "object" ? (answer as { server?: unknown }).server : undefined;
  const fields = server && typeof server === "object" ? (server as Record<string, unknown>) : {};
  return {
    version: typeof fields["version"] === "string" ? fields["version"] : null,
    apiLevel: level(fields["api_level"]),
    minAppLevel: level(fields["min_app_level"]),
  };
}

/** Which side has to be updated, if either. The computer being too old comes first: reloading would not help. */
export function versionProblem(info: ServerInfo): "server_outdated" | "app_outdated" | null {
  if (info.apiLevel < MIN_SERVER_API_LEVEL) return "server_outdated";
  if (APP_LEVEL < info.minAppLevel) return "app_outdated";
  return null;
}

/** Whether this computer can show one notification that follows the agents. */
export function hasLiveNotifications(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= LIVE_API_LEVEL;
}

export function hasDeleteWithoutApproval(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= DELETE_WITHOUT_APPROVAL_API_LEVEL;
}

export function hasInbox(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= INBOX_API_LEVEL;
}

export function hasModelCatalog(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= MODEL_CATALOG_API_LEVEL;
}

export function hasAssistants(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ASSISTANTS_API_LEVEL;
}

export function hasFallbackModels(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= FALLBACK_MODELS_API_LEVEL;
}

export function hasSkills(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= SKILLS_API_LEVEL;
}

export function hasAntigravity(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ANTIGRAVITY_API_LEVEL;
}

export function hasTemplates(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TEMPLATES_API_LEVEL;
}

export function hasWorktrees(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= WORKTREES_API_LEVEL;
}

export function hasChatBridge(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= CHAT_BRIDGE_API_LEVEL;
}

export function hasConnectorToolControls(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= CONNECTOR_TOOL_CONTROLS_API_LEVEL;
}

export function hasStandaloneChat(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= STANDALONE_CHAT_API_LEVEL;
}

export function hasFolderPicker(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= FOLDER_PICKER_API_LEVEL;
}

export function hasAttachments(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ATTACHMENTS_API_LEVEL;
}

/** Whether the computer supports cascading Mark as done to open subtasks in one transaction. */
export function hasTaskCascadeDone(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TASK_CASCADE_DONE_API_LEVEL;
}

/** Whether the computer supports per-task model and effort overrides. */
export function hasTaskModelOverride(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TASK_MODEL_OVERRIDE_API_LEVEL;
}

/** Whether the computer supports attaching projects to agents. */
export function hasAgentProjects(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= AGENT_PROJECTS_API_LEVEL;
}

/** Whether the computer supports full sub-agent control. */
export function hasSubagentControl(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= SUBAGENT_CONTROL_API_LEVEL;
}

export function hasMediaLibrary(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= MEDIA_LIBRARY_API_LEVEL;
}

export function hasQuickCapture(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= QUICK_CAPTURE_API_LEVEL;
}

export function hasChatVoiceNotes(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= CHAT_VOICE_NOTES_API_LEVEL;
}

export function hasActionPolicy(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= ACTION_POLICY_API_LEVEL;
}

export function hasNoteRecall(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= NOTE_RECALL_API_LEVEL;
}

export function hasPersonalSkills(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= PERSONAL_SKILLS_API_LEVEL;
}

export function hasSlashCommands(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= SLASH_COMMANDS_API_LEVEL;
}

export function hasSlashDispatch(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= SLASH_DISPATCH_API_LEVEL;
}

/** Whether the computer supports install-wide settings. */
export function hasInstanceSettings(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= INSTANCE_SETTINGS_API_LEVEL;
}

/** Whether the computer supports structured voice readiness checks and local install controls. */
export function hasVoiceSetup(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= VOICE_SETUP_API_LEVEL;
}

/** Whether the computer supports native managed browser RPCs and live takeover. */
export function hasManagedBrowser(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= MANAGED_BROWSER_API_LEVEL;
}

export function hasPersonalTodos(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= PERSONAL_TODOS_API_LEVEL;
}

/** Whether the computer supports interactive UI blocks in Tasks, Inbox, Assistants, and Chat. */
export function hasUiBlocks(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= UI_BLOCKS_API_LEVEL;
}

export function hasLenses(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= LENSES_API_LEVEL;
}

/** Whether the computer supports the control-plane Operator and its settings. */
export function hasOperator(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= OPERATOR_API_LEVEL;
}

export function hasTrackers(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TRACKERS_API_LEVEL;
}

export function hasDocumentAttachments(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= DOCUMENT_ATTACHMENTS_API_LEVEL;
}

export function hasAudioAttachments(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= AUDIO_ATTACHMENTS_API_LEVEL;
}

export function hasStandaloneChatUploads(server: ServerInfo | null): boolean {
  return hasAudioAttachments(server);
}

export function hasRunsPerHour(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= RUNS_PER_HOUR_API_LEVEL;
}

export function hasTimeLimit(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TIME_LIMIT_API_LEVEL;
}

export function hasRunUsage(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= RUN_USAGE_API_LEVEL;
}

export function hasBotFiles(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= BOT_FILES_API_LEVEL;
}

export function hasBotChats(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= BOT_CHATS_API_LEVEL;
}

export function hasChatWork(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= CHAT_WORK_API_LEVEL;
}

export function hasAppSignIn(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= APP_SIGN_IN_API_LEVEL;
}

export function hasRunLimits(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= RUN_LIMIT_API_LEVEL;
}

export function hasChatParity(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= CHAT_PARITY_API_LEVEL;
}

/** Old computers still have the separate Chat writer. New ones keep its history. */
export function hasChatWriter(server: ServerInfo | null): boolean {
  return hasStandaloneChat(server) && !hasChatParity(server);
}

/** Settings became accessible before the first company at level 42. */
export function hasCompanyFreeSettings(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= 42;
}

export function hasBotCharacter(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= BOT_CHARACTER_API_LEVEL;
}

export function hasHandoffs(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= HANDOFFS_API_LEVEL;
}

export function hasMemoryGraph(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= MEMORY_GRAPH_API_LEVEL;
}

/** Whether this app may change the computer's own settings. Takes the value of `useApi()`. */
export function canChangeSettings(session: {
  hosted: boolean;
  isRemote: boolean;
  connection: { server: ServerInfo | null };
}): boolean {
  if (!session.hosted && !session.isRemote) return true;
  return (session.connection.server?.apiLevel ?? 0) >= REMOTE_SETTINGS_API_LEVEL;
}

export function hasTelemetry(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= TELEMETRY_API_LEVEL;
}

export function hasReactions(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= REACTIONS_API_LEVEL;
}

export function hasNoticeControls(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= NOTICE_CONTROLS_API_LEVEL;
}

export function hasAgentOrder(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= AGENT_ORDER_API_LEVEL;
}

export function hasSteps(server: ServerInfo | null): boolean {
  return (server?.apiLevel ?? 0) >= STEPS_API_LEVEL;
}

/** Accounts with a list of trusted devices (`account.*`, `plan/61`). The new apps use it, not this one. */
export const ACCOUNT_API_LEVEL = 90;
