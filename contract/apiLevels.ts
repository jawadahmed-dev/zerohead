/**
 * From which API level the computer has each thing the apps ask for. The server's own number
 * and the whole list are in `crates/core/src/connect.rs`. The apps' contract tests read this
 * history. An old entry does not mean a retired method is still available.
 */

/**
 * From this level the computer has the seen mark on runs and `runs.list {unseen_failed}`. Below
 * it, failed runs are left out of what needs the owner and are never marked seen (`plan/05` §9).
 */
export const SEEN_MARK_API_LEVEL = 2;

/**
 * From this level the computer answers `costs.by_task`: what each task has cost, in one call.
 * Below it the Tasks list leaves the cost out (it never asks one request per task).
 */
export const TASK_COSTS_API_LEVEL = 3;

/**
 * From this level the computer supports agent onboarding: `agents.create {introduce: true}`
 * creates an introduction task and wakes the new agent once, `Agent` carries who last wrote its
 * instructions, and the agent can call `set_my_instructions`. Below it New agent opens
 * the same steps and sends no `introduce`.
 */
export const ONBOARD_API_LEVEL = 6;

/**
 * From this level the computer remembers other computers (`remotes.list`, `remotes.add_by_code`,
 * `remotes.rename`, `remotes.remove`, `remotes.changed`, and `remote_id` on `auth.login`).
 * Below it a client does not call those methods and does not send `remote_id`.
 */
export const REMOTES_API_LEVEL = 7;

/**
 * From this level the computer updates itself (`update.status`, `update.check`, `update.apply`,
 * `update.set_mode` and the `update.changed` event). Below it a client calls none of them and
 * shows nothing about updates (`plan/10`).
 */
export const UPDATE_API_LEVEL = 8;

/**
 * From this level the computer verifies and serves signed release notes on `update.status`
 * (`available_notes`, `installed_notes`, `whats_new_unseen`) and accepts `update.dismiss_notes`
 * (`plan/37`).
 */
export const UPDATE_NOTES_API_LEVEL = 36;

/**
 * From this level the computer archives and deletes agents (`agents.archive`, `agents.restore`,
 * `agents.delete`, `agents.list {archived}` and the `agent.deleted` event). Below it the app shows
 * no Archive action and no archive (`plan/12`).
 */
export const ARCHIVE_API_LEVEL = 9;

/**
 * From this level an agent can work on its own (`independent` on agents, `agent_id` on every
 * `memory.*` call and event, `plan/14`). Below it a client sends neither and shows no switch.
 */
export const INDEPENDENT_API_LEVEL = 10;

/**
 * From this level the computer supports Composio (`composio.status`, `set_key`, `remove_key`,
 * `test_key`, `toolkits`, `connect`, `accounts`, `disconnect`, `toolkit_tools`,
 * `update_version` and the `composio.changed` event, `plan/11`). Below it the app hides all
 * Composio controls and calls none of those methods.
 */
export const COMPOSIO_API_LEVEL = 11;

/**
 * From this level the computer can sign in to Composio through its CLI
 * (`composio.cli_status`, `cli_login`, `cli_logout`, `cli_install`; `plan/28`).
 */
export const COMPOSIO_CLI_API_LEVEL = 30;

/**
 * From this level the computer supports Composio triggers (`composio.set_triggers`,
 * `triggers.*`, the `trigger.*` events and `triggers` on the Composio status, `plan/11` §6).
 * Below it the app shows no Triggers section and calls none of those methods.
 */
export const TRIGGERS_API_LEVEL = 12;

/**
 * From this level Claude Code takes `disallowed_tools` (Tools blocked), and a run always loads the
 * owner's own settings and MCP servers (no Maximum turns or "Load my…" switches any more).
 */
export const BLOCK_TOOLS_API_LEVEL = 16;

/**
 * From this level the computer keeps one OpenRouter key for the install (`openrouter.*`, the
 * `openrouter.changed` event, `plan/15`). Below it the app offers no OpenRouter chip, card or line.
 */
export const OPENROUTER_API_LEVEL = 13;

/**
 * From this level `agents.create` takes `paused` (`plan/16` §4): the agent is made paused and its
 * introduction waits for Resume. Below it the steps show no "Wait before its first run".
 */
export const PAUSED_CREATE_API_LEVEL = 14;

/**
 * From this level `connect.account` takes `marketing_opt_in` on a sign-up ("Email me news about
 * zerohead", plan/18) and passes it to the service. Below it the form shows no box and sends
 * nothing, which the service reads as "no".
 */
export const MARKETING_API_LEVEL = 15;

/** From this level the computer keeps routines (`routines.*`, `routine.*` events; `plan/20`). */
export const ROUTINES_API_LEVEL = 17;

/**
 * From this level the computer can link itself to Connect from the app and show a pairing code
 * (`connect.account`, `connect.pair_start`, `connect.pair_cancel`, `connect.remove_device`).
 * Below it the app says to update the computer, and the command line still links it.
 */
export const PAIR_API_LEVEL = 5;

/**
 * From this level the computer has `harness.*`: which agent tools (Claude Code, Codex, ...) are
 * installed and connected, and it starts no run for an agent whose tool is not connected. Below
 * it the app shows no Agent tools screen and never says an agent waits for a connection.
 */
export const HARNESS_API_LEVEL = 4;

/**
 * From this level the computer has the company's settings (`companies.settings`,
 * `companies.update_settings`, `company.settings_updated`) and `can_edit_own_instructions` on
 * agents (`plan/21`). Below it the app calls none of them and shows neither switch.
 */
export const OWN_INSTRUCTIONS_API_LEVEL = 18;

/** Agents hiring without the owner's approval, a company setting (API level 25). */
export const HIRE_WITHOUT_APPROVAL_API_LEVEL = 25;

/**
 * Every agent can use every enabled connector by default (`agents_use_all_connectors` on
 * `CompanySettings`, `use_all_connectors` on `Agent`; API level 26).
 */
export const ALL_CONNECTORS_API_LEVEL = 26;

/**
 * Composio accounts read directly (`composio.import`, multiple accounts per toolkit, all
 * toolkits/tools paged) and `outside_calls_need_approval` on `CompanySettings` (API level 27).
 */
export const COMPOSIO_DIRECT_API_LEVEL = 27;

/**
 * From this level the computer has teams (`teams.*`, `team.updated`, `team.deleted`, `team_id` on
 * agents and `agents.update`; `plan/22`). Below it the app calls none of them and draws no team.
 */
export const TEAMS_API_LEVEL = 19;

/** From this level a budget can cover a team (`scope: "team"`, `team_id`; plan/22 milestone 2). */
export const TEAM_BUDGET_API_LEVEL = 20;

/**
 * From this level a task can be given to a team (`assignee_team_id` on tasks and on
 * `tasks.create`/`tasks.update`, `asked_agent_id` on tasks; plan/22 milestone 3). Below it the
 * app offers no team in a task's assignee and says no team task needs the owner.
 */
export const TEAM_TASKS_API_LEVEL = 21;

/**
 * From this level company memory has a folder per team (`teams/<team id>/`, plan/22 milestone 4)
 * that only the team's people and the agent above it reach. The memory screens name it by its
 * team only from here.
 */
export const TEAM_MEMORY_API_LEVEL = 22;

/**
 * From this level the computer has the live notification (`live` on `push.subscribe`,
 * `push.set_live`; plan/27). Below it the switch is hidden and `live` is not sent.
 */
export const LIVE_API_LEVEL = 29;

/** The level at which managers may delete without the owner's approval (`agents_delete_without_approval`). */
export const DELETE_WITHOUT_APPROVAL_API_LEVEL = 28;

/**
 * From this level the computer keeps the owner's Inbox (`inbox.*`, `inbox.updated`,
 * `inbox.bulk_read`), `flag_for_owner`, `report_up`, and routine `notify` (`plan/29`).
 */
export const INBOX_API_LEVEL = 31;

/**
 * From this level the computer discovers and caches model catalogs (`harness.models`,
 * `openrouter.models`, `harness.models_updated`, `openrouter.models_updated`, and unified
 * `effort` in `adapter_config`; `plan/30`). Below it a client makes zero catalog calls and
 * falls back cleanly to its built-in proper-name catalog.
 */
export const MODEL_CATALOG_API_LEVEL = 32;

/**
 * From this level the computer supports chat-first Personal Assistants (`assistants.*`,
 * `Task.last_message_at`, `Task.promoted_from_task_id`, `kind`/`include_chat` on `tasks.list`;
 * `plan/31`).
 */
export const ASSISTANTS_API_LEVEL = 33;

/**
 * From this level the computer supports automatic fallback models on quota, sign-out, or
 * transient overload (`fallback_chain`/`fallback_mode` on agents, `default_fallback_chain` on
 * company settings, `fallback.cooldowns`, `fallback.clear_cooldown`, `fallback.changed`;
 * `plan/32`).
 */
export const FALLBACK_MODELS_API_LEVEL = 34;

/**
 * From this level the computer supports Company Skills, run feedback, and external skill folders
 * (`skills.*`, `skills.sources.*`, `company_skills_need_approval`, `skill.feedback_updated`,
 * `skill.sources_updated`; `plan/33`).
 */
export const SKILLS_API_LEVEL = 35;

/**
 * From this level the computer supports the Antigravity (`agy`) agent harness
 * (`AdapterKind::Antigravity`; `plan/38`). Below it the app does not offer Antigravity.
 */
export const ANTIGRAVITY_API_LEVEL = 37;

/**
 * From this level the computer supports company starter templates and portable bundle export/import
 * (`templates.list`, `companies.export`, `companies.import_preview`, `companies.import`; `plan/36`).
 */
export const TEMPLATES_API_LEVEL = 38;

/**
 * From this level the computer supports per-task Git worktrees and optional execution sandboxes
 * (`projects.inspect_git`, `tasks.worktree_*`, `environments.check`, `task.worktree_updated`;
 * `plan/34`).
 */
export const WORKTREES_API_LEVEL = 39;

/**
 * From this level the computer supports the chat-app bridge (Telegram, Slack, WhatsApp:
 * `chat.*` RPCs and `chat.changed` install event; `plan/35`).
 */
export const CHAT_BRIDGE_API_LEVEL = 40;

/**
 * From this level the computer supports per-tool enable/disable (`Connector.disabled_tools`,
 * `ConnectorsUpdateParams.disabled_tools`) and the company-wide granular connector access switch
 * (`CompanySettings.granular_connector_access`; `plan/41`).
 */
export const CONNECTOR_TOOL_CONTROLS_API_LEVEL = 41;

/**
 * From this level the computer supports standalone continuous chat (`standalone_chat.*` RPCs and
 * `standalone_chat.{updated,delta,deleted}` install events; `plan/42`).
 */
export const STANDALONE_CHAT_API_LEVEL = 42;

/**
 * From this level the computer supports host directory browsing and folder creation
 * (`fs.list_dirs`, `fs.create_dir`; `plan/43`).
 */
export const FOLDER_PICKER_API_LEVEL = 43;

/**
 * From this level the computer supports agent media attachments (`attachments.list`,
 * `attachments.read`, `attachments.delete`, `standalone_chat.attachments`,
 * `attachment.{created,deleted}`, `standalone_chat.attachment_{created,deleted}`, and local
 * HTTP `/api/attachments/*` delivery; `plan/44`).
 */
export const ATTACHMENTS_API_LEVEL = 44;

/**
 * From this level `tasks.update` accepts `include_subtasks: true` alongside `status: "done"` to
 * atomically mark open non-chat descendant subtasks done in the same transaction. Below it, the
 * task header offers only the single-task Mark as done button.
 */
export const TASK_CASCADE_DONE_API_LEVEL = 48;

/**
 * From this level a task can carry its own model and effort override (`Task.model_override`,
 * `Task.effort_override`, `Task.model_override_set_by`, `TasksCreateParams`/`TasksUpdateParams`
 * override fields, and `Run.model_source`), and `tasks.update` accepts `model_override` /
 * `effort_override` (a `null` clears one). Below it the task page shows no override controls and
 * runs never say "task override" (`plan/49`).
 */
export const TASK_MODEL_OVERRIDE_API_LEVEL = 49;

/**
 * From this level agents carry projects (`Agent.project_ids`, `Agent.default_project_id`,
 * `agents.create`/`agents.update`/`hire_agent` accept them, `tasks.create` inherits an
 * assignee's default project; `plan/50`). Below it the agent page shows no Projects line and
 * the New agent steps no project picker.
 */
export const AGENT_PROJECTS_API_LEVEL = 50;

/**
 * From this level a company can turn on full sub-agent control by default
 * (`CompanySettings.agents_full_subagent_control`, `companies.update_settings` accepts it),
 * agents carry `Agent.full_subagent_control` (null = follow the company, some = this agent's
 * own), `agents.create`/`agents.update` accept it, and a gated agent gets the tree-scoped MCP
 * tools (`agent_list`, `team_list`, `task_list_below`, …) plus the extra `agent_update`
 * properties; `plan/49`, API level 51. Below it the Settings card, the agent page's line and
 * the hire facts say nothing about it.
 */
export const SUBAGENT_CONTROL_API_LEVEL = 51;

/** Owner task uploads and the company Media library. */
export const MEDIA_LIBRARY_API_LEVEL = 52;

/** Quick Capture, voice settings and people resolution. */
export const QUICK_CAPTURE_API_LEVEL = 53;

/** Chat bridge voice-to-note routing (`ChatVoiceTarget`) and the `/note` DM command. */
export const CHAT_VOICE_NOTES_API_LEVEL = 54;

/** Note action checks and source links on outside calls. */
export const ACTION_POLICY_API_LEVEL = 55;

/** Recency-weighted FTS5 recall (`folder`, `recency_weighted`, `person_slug`) and `personal-voice-notes`. */
export const NOTE_RECALL_API_LEVEL = 56;

export const PERSONAL_SKILLS_API_LEVEL = 57;

export const SLASH_COMMANDS_API_LEVEL = 58;

export const SLASH_DISPATCH_API_LEVEL = 59;

/**
 * From this level the computer exposes install-wide settings (`instance.settings`,
 * `instance.update_settings`, and the `instance.settings_changed` install event), including the
 * live-configurable concurrent agent run limit (`max_runs`).
 */
export const INSTANCE_SETTINGS_API_LEVEL = 60;

/**
 * From this level the computer supports local `whisper-cli` GGML model paths, structured voice
 * readiness checks, real end-to-end `voice.test`, and `voice.install` /
 * `voice.install_cancel`.
 */
export const VOICE_SETUP_API_LEVEL = 61;

/**
 * From this level the computer exposes the native managed browser MCP tools, adaptive live
 * screencast streaming, human takeover/handback/stop RPCs, and per-agent `browser_enabled`
 * controls (`plan/49`).
 */
export const MANAGED_BROWSER_API_LEVEL = 62;

export const PERSONAL_TODOS_API_LEVEL = 63;

/**
 * From this level the computer supports schema-driven interactive UI blocks (`ui_blocks.list`,
 * `ui_blocks.resolve`, `ui_blocks.toggle_check`, `standalone_chat.ui_blocks`,
 * `standalone_chat.resolve_ui_block`, and `ui_block.*` / `standalone_chat.ui_block_*` events;
 * `plan/46` Phase 1).
 */
export const UI_BLOCKS_API_LEVEL = 64;

/**
 * From this level the computer supports the control-plane Operator (`operator.config_get`,
 * `operator.config_set`, `operator.ask`, `operator.cancel`, `operator.apply_plan`,
 * `operator.promote`, and connection-scoped `operator.{delta,completed,failed}` events;
 * `plan/46` Phase 2).
 */
export const OPERATOR_API_LEVEL = 65;

export const LENSES_API_LEVEL = 66;

export const TRACKERS_API_LEVEL = 67;

export const AUDIO_ATTACHMENTS_API_LEVEL = 68;

export const DOCUMENT_ATTACHMENTS_API_LEVEL = 88;

/** First level whose install-wide settings hold the hourly run limit (`runs_per_hour`). */
export const RUNS_PER_HOUR_API_LEVEL = 69;

/**
 * From this level work that reaches its time limit goes on by itself once (`plan/57`): `run_minutes`
 * and `continue_after_time_limit` in the install-wide settings, `continues` of a run, Inbox items
 * of kind `time_limit`, and `runs.continue`.
 */
export const TIME_LIMIT_API_LEVEL = 87;

/** First level that reports each agent's use of the hourly run limit (`instance.run_usage`). */
export const RUN_USAGE_API_LEVEL = 70;

/**
 * From this level every agent has its own `soul.md`, `memory.md` and memory
 * (`bot_files.{get,resolve,set_access}`, `bot_files.changed`), `memory.search` takes `both`, and
 * a used skill says whose memory it is in (`plan/51` §6).
 */
export const BOT_FILES_API_LEVEL = 72;

/**
 * From this level every agent has one main chat and threads (`bot_chats.*`, `bot_chat.changed`),
 * and `runs.list` never leaves out a run that is going (`plan/51` §4).
 */
export const BOT_CHATS_API_LEVEL = 73;

/**
 * From this level a bot starts threads and work from its chat: `BotWork` on cards and threads,
 * `bot_chats.stop_work`, `retry_work`, `dismiss_result`, `continue_as_work` and `looking`.
 */
export const CHAT_WORK_API_LEVEL = 75;

/**
 * From this level the owner signs in to an app from zerohead instead of pasting a key
 * (`app_sign_in.*`, `app_sign_in.changed`, `sign_in` on a connector; `plan/52`).
 */
export const APP_SIGN_IN_API_LEVEL = 76;

export const RUN_LIMIT_API_LEVEL = 71;

export const CHAT_PARITY_API_LEVEL = 77;

/** A bot's look and voice, and what it does at this moment (`plan/51`). */
export const BOT_CHARACTER_API_LEVEL = 79;

/** Bots that ask each other (`handoffs.*`, `plan/51` §5). */
export const HANDOFFS_API_LEVEL = 78;

/**
 * From this level the computer serves `memory.graph`: safe metadata and resolved links
 * between company memory pages, notes and people.
 */
export const MEMORY_GRAPH_API_LEVEL = 74;

/**
 * From this level a paired device that comes through the relay (the hosted app, or another
 * computer's app) changes what only the computer's own app could before: run limits, updates,
 * keys, voice, the browser, trackers, the chat bridge, the operator, folders and worktrees.
 * Pairing devices, remembered computers and files named by a path stay on the computer.
 */
export const REMOTE_SETTINGS_API_LEVEL = 80;

/** Usage statistics (`telemetry.*`, `plan/54`). */
export const TELEMETRY_API_LEVEL = 82;

/** Emojis on messages in chats (`bot_chats.react`, and `reactions` of an entry). */
export const REACTIONS_API_LEVEL = 83;

/**
 * From this level the computer sends its alerts and live statuses over `/ws` to a program on it
 * that asks (`notices.listen`, `plan/55`). The desktop app uses it.
 */
export const NOTICES_API_LEVEL = 84;

/** Alerts of the desktop app on or off, and a test (`notices.status`, `_update`, `_test`). */
export const NOTICE_CONTROLS_API_LEVEL = 85;

/** The owner's own order of the agents (`agents.arrange`, `agent.arranged`). */
export const AGENT_ORDER_API_LEVEL = 86;

/** Steps that follow each other: `steps` on routines and triggers, `steps.of_task`, `steps.go_on`. */
export const STEPS_API_LEVEL = 89;

/** More clock times on the same days of a routine. */
export const ROUTINE_TIMES_API_LEVEL = 90;

/** Accounts with a list of trusted devices (`account.*`, `trust.*`, `agents.hold_status`). */
export const ACCOUNT_API_LEVEL = 90;

/** Local save and restore, plan 61 §11. */
export const BACKUP_API_LEVEL = 90;

/** A page in a conversation and its previews, read by card. */
export const PAGE_CARD_API_LEVEL = 90;

/** The owner's time zone, and the local desktop's report. */
export const TIME_ZONE_API_LEVEL = 90;

/** The approved apps with their groups, and a bot's card that asks to connect one (`plan/73`). */
export const APPROVED_APPS_API_LEVEL = 92;
