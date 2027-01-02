# What travels with a saved company

`crates/backup/tests/inventory.rs` compares this list with **every** table and column in both databases. Update the decisions and list together. Every unqualified column below travels as stored: company data, identifiers, history, owner choices and limits, not permission to resume a process. The following exceptions take precedence.

- **Keep from this computer only:** all columns of `account`, `account_last`, `trust_entries`, `trust_branch`, `trust_rejected`, `devices`, `connect_devices`, `push_subscriptions`, `pairing_codes`, `harness_connections`, `harness_paths`, `harness_details` (including `args` and `abilities`), `harness_commands`, `model_catalogs` and `browser_config`. The source harness names inform the checklist, not connections. `had_list` stays set if either side had a list; the destination wins when both did. Link, access, command-device and host keys never travel. `server_identity` travels; the epoch advances only on confirmation or verified account attachment. `agent_holds` keeps destination account holds and adds `restored` plus the external mark. `settings` keeps destination `connect_*` and `vapid_*`, resets the telemetry install ID and last send, discards restore bookkeeping and makes a new checklist. `update_state` keeps just `mode`.
- **Voice and chat:** `voice_config.whisper_path` and `whisper_model_path`, `chat_bridges.config_json.whisper_path` come from here only. API addresses are listed, API keys stay sealed. Bridge credentials travel except WhatsApp, which needs setup again. Pairing IDs, labels, times, codes, hook URLs, callbacks, deliveries, inbound deduplication and rate limits do not travel. `standalone_chats.harness_session_id` is cleared. Both attachment tables accept flat legacy leaves or a validated kind folder and leaf; rename references with their files.
- **Work:** reset `projects.path`, remove host mounts and SSH identity paths from `environment_config`, list SSH destinations and external folders. Replace `task_worktrees` with separate patches and bundles. Clear `runs.pid`, `process_started_at` and `runtime_handle`; session, lane and folder metadata are history. Remove `personal_skill_sources` and `skill_sources` after listing their paths. `agents.adapter_config` loses AI tool command overrides; keep process commands and HTTP destinations, and list these, check-ins, enabled routines and environment names. Keep environment and header values private. Never start work on the strength of a pending approval, automation claim or saved session. A task's card in a chat (`task_cards`, `task_ends`, `task_marks`), its tries (`task_tries`) and a failed part that waits for the agent above (`part_failures`) travel as stored, as waiting `wakeups` do: nothing of it starts while the installation is held for restore.
- **Connections:** `connector.key` travels for sealed keys in `openrouter_config`, `composio_config`, `connectors`, `connector_sign_ins`, `tracker_integrations`, chat and voice. List custom connector addresses. Clear Composio hook settings and local CLI identity, pause `triggers`, disable tracker webhooks, and require a new direct sign-in (`needs_sign_in=1`, `renewing=0`). Historical links, invocation arguments, tool calls and event payloads remain data, not automatic requests.

`chat_kept_hooks` belongs to this computer alone. A WhatsApp delivery waiting here is never part of the file or imported into a restored installation. An older copy without the table migrates to an empty queue.

For archived agents that were not deleted, restore sets `agents.archived_at` to the time of the restore. The 30-day sweep skips every installation still held for restore.

```text
instance.account: one state service account_id email computer_id list_id other_list created_at updated_at
instance.account_last: one head chosen_head accepted_account accepted_list
instance.adapter_cooldowns: adapter model_key reason detail until_at created_at
instance.agent_holds: reason since detail
instance.browser_config: id binary_path max_concurrent_pages idle_shutdown_secs updated_at
instance.chat_bridges: platform enabled config_json secrets_sealed bot_label paired_chat_id paired_user_id paired_label paired_at pair_code_hash pair_code_expires_at cursor hook_url voice_api_key_sealed last_connected_at last_error updated_at
instance.chat_callbacks: token platform company_id action_kind target_id payload_json expires_at consumed_at created_at
instance.chat_deliveries: id platform company_id inbox_item_id task_id approval_id kind external_chat_id external_message_id text_snapshot resolved_at created_at
instance.chat_inbound_seen: platform external_event_id created_at
instance.chat_kept_hooks: id body received_at
instance.chat_rate_limits: id platform created_at
instance.companies: id name created_at updated_at
instance.composio_config: id api_key_sealed key_verified_at key_error updated_at triggers_on triggers_since webhook_subscription_id webhook_secret_sealed calls_via cli_email
instance.connect_devices: connect_device_id name public_key refused_at first_seen_at last_seen_at updated_at computer_id listed_key before_key
instance.devices: id name token_hash last_seen_at created_at updated_at connect_device_id
instance.had_list: one account_id list_id
instance.harness_commands: harness cli_version commands_json discovered_at
instance.harness_connections: harness path version connected_at settings_file
instance.harness_details: harness args name abilities
instance.harness_paths: harness path
instance.model_catalogs: catalog_key source account_note cli_version models_json fetched_at problem
instance.openrouter_config: id api_key_sealed key_verified_at key_error updated_at
instance.operator_claims: plan_id turn_id
instance.operator_config: id config
instance.operator_usage: turn_id company_id source started_at cost_e7 estimate input_tokens output_tokens unpriced_input unpriced_output outcome
instance.pairing_codes: code_hash expires_at used_at created_at
instance.personal_skill_sources: id slug name path last_synced_at last_error created_at updated_at
instance.personal_skill_uses: id skill_path chat_id message_id created_at
instance.push_subscriptions: id device_id endpoint p256dh auth created_at live
instance.server_identity: one server_id epoch
instance.settings: key value created_at updated_at
instance.standalone_chat_attachments: id chat_id message_id kind title caption mime_type file_name bytes sha256 url created_at
instance.standalone_chat_messages: id chat_id role content status error adapter model effort input_tokens output_tokens cost_e7 created_at finished_at invocation_json
instance.standalone_chat_ui_blocks: id chat_id turn_id kind status payload_json resolution_json created_at resolved_at
instance.standalone_chats: id title adapter model effort company_id harness_session_id archived_at created_at updated_at last_message_at compaction_summary compacted_up_to_message_id context_reset_before_message_id
instance.trust_branch: number entry created_at
instance.trust_entries: number entry created_at
instance.trust_rejected: hash
instance.update_state: id mode checked_at checked_ok_at result error available skip phase requested_at finished_at available_notes installed_notes seen_notes_version
instance.usage_limit_state: adapter limited label used_pct resets_at updated_at
instance.usage_windows: adapter label used_pct resets_at observed_at
instance.voice_config: id mode provider whisper_path api_url api_key_sealed updated_at whisper_model_path
company.activity: id actor action entity_type entity_id details created_at
company.agent_projects: agent_id project_id is_default created_at
company.agent_reports: id from_agent_id to_agent_id source_task_id manager_task_id kind wait_blocked answered_at created_at updated_at source_run_id
company.agents: id name title reports_to adapter adapter_config status heartbeat_interval_s instructions created_at updated_at limited_until heartbeat_set_at trust budget_blocked usage_limited_until hold_reason holds intro_task_id instructions_author instructions_updated_at archived_at deleted_at independent can_edit_own_instructions team_id use_all_connectors fallback_chain fallback_mode workspace_mode full_subagent_control browser_enabled
company.approvals: id kind title details agent_id run_id task_id blocked_task status decided_by decided_at reason included_in_run_id created_at updated_at external external_connector_id external_tool external_digest used_at hire delete_agent tracker_link_id tracker_version tracker_fingerprint origin_chat_id origin_chat_generation chain_id handoff ask held_by routine_times
company.attachments: id task_id run_id comment_id agent_id kind title caption mime_type file_name bytes sha256 url created_at
company.automation_requests: id approval_id actor_id run_id root_id kind destination expected_revision payload state created_at claimed_at
company.bot_chat_captures: chat_task_id seq root_id note_path created_at
company.bot_chat_entries: chat_task_id seq generation kind ref_type ref_id text source_chat_id run_id reply_to_seq low_trust created_at
company.bot_chat_reactions: chat_task_id seq who emoji created_at
company.bot_chat_run_inputs: run_id chat_task_id seq root_id generation
company.bot_chat_sends: agent_id key payload task_id seq created_at
company.bot_chat_stars: chat_task_id seq created_at
company.bot_chats: task_id agent_id is_main main_task_id context_source context_text source_chat_id source_generation source_through_seq title_source archived_at deleted_at last_seq last_read_seq delivered_seq context_from_seq summary summary_through_seq generation epoch started_by_run_id brief created_at adapter_override answer_only starting_words
company.bot_file_reviews: id agent_id path source base_revision observed_hash proposal_text message run_id state created_at updated_at
company.bot_files: agent_id soul_written_hash soul_writing_hash approved_notes notes_author notes_updated_at notes_written_hash notes_writing_hash revision company_read
company.bot_looks: agent_id shape color
company.bots: agent_id pinned muted lead threads_return owner_per_hour tone answer_length voice_words
company.browser_policy: id allow_localhost allowed_domains_json blocked_domains_json approval_policy updated_at
company.budget_incidents: id budget_id budget_scope budget_agent_id budget_team_id agent_id kind month spend_e7 limit_e7 reservation_e7 created_at
company.budgets: id scope agent_id team_id limit_e7 warn_percent hard_stop reservation_e7 created_at updated_at
company.changed_chats: id
company.changed_occasions: occasion_id task_id
company.changed_roots: id
company.chat_file_removals: kind name
company.chat_summaries: id chat_task_id kind source_chat_id generation from_seq through_seq covers_seq root_id run_id state reason text created_at ended_at
company.chat_tasks: chat_task_id key seq task_id payload
company.company_settings: id agents_edit_own_instructions updated_at agents_hire_without_approval agents_use_all_connectors outside_calls_need_approval agents_delete_without_approval default_fallback_chain company_skills_need_approval default_workspace_mode low_trust_requires_sandbox granular_connector_access agents_full_subagent_control bot_chats_on agent_order
company.composio_usage: month call_count updated_at
company.connector_calls: id run_id agent_id exposed_name connector_id tool started_at duration_ms status detail approved approval_id arguments_digest arguments_summary result_summary result_bytes created_at sent
company.connector_grants: agent_id connector_id scope created_at
company.connector_sign_ins: connector_id app_id account server sealed known_tools free_calls_per_day catalog needs_sign_in renewing unproven signed_in_at updated_at
company.connectors: id slug name url auth credential_sealed headers enabled approval preset created_at updated_at kind composio_toolkit composio_version composio_account_id composio_account_status composio_auth_config_id composio_user_id composio_imported disabled_tools_json
company.costs: id run_id agent_id adapter model input_tokens output_tokens cost_e7 estimate created_at
company.handoff_asks: id asking_run_id asking_agent_id target_agent_id source_id source_generation in_chat root_id what brief done_when reply files approval_id to_program state why created_at answered_at
company.handoff_pairs: from_agent_id to_agent_id created_at
company.handoff_settings: id mode paused revision
company.handoffs: id generation kind asking_run_id asking_agent_id source_chat_id source_generation target_agent_id thread_id task_id root_id state ended result_run_id after_run_id ended_at stalled_at created_at
company.inbox_items: id cause_key kind source title body options_json agent_id task_id run_id routine_id approval_id connector_id read_at done_at created_at updated_at proposal_id root_id root_revision
company.legacy_decisions: cause_id approval_id
company.occasion_steps: occasion_id position agent_id instructions task_id
company.occasions: id routine_id trigger_id title state position cause why created_at updated_at
company.part_failures: run_id task_id parent_id low_trust state delivery asked_on
company.projects: id name path environment created_at updated_at workspace_mode base_branch environment_config
company.root_extensions: root_id request_id from_revision response
company.roots: id kind source_key used allowed bounded held revision owner_agent_id return_task_id created_at
company.routines: id title instructions agent_id kind at_minute days every_hours time_zone anchor_at paused next_due_at last_outcome last_note last_at created_at updated_at notify authority_revision authorized steps also
company.run_approvals: run_id approval_id
company.run_causes: run_id cause_id attempted_fallbacks
company.run_feedback: id run_id task_id inbox_item_id rating note skill_path created_at updated_at skill_repo_key
company.runs: id agent_id task_id status started_at finished_at exit_code error session_id result_text input_tokens output_tokens cost_e7 created_at updated_at pid process_started_at estimated_cost_e7 seen_at effective_adapter effective_model effective_effort fallback_reason fallback_index worktree_branch runtime_kind runtime_handle model_source root_id origin purpose rate_class parent_run_id chain_id origin_chat_id origin_chat_generation final_answer origin_chat_epoch lane_key shared_folder time_limit_ms chat_through_seq refusal answer_only chat_cleared
company.saved_lenses: id title description sections created_at updated_at
company.skill_sources: id slug name path project_id team_id last_synced_at last_error created_at updated_at
company.skill_uses: id repo_key skill_path run_id task_id agent_id created_at
company.spend_fault: id run_id detail raised_at
company.task_blockers: task_id blocked_by_task_id created_at
company.task_cards: task_id agent_id state turn after_run_id began_at wish_run wish_why wish_epoch wish_generation
company.task_causes: task_id root_id source_run_id chain_id revision
company.task_comments: id task_id author body created_at invocation_json
company.task_ends: task_id agent_id turn chat_id seq ended run_id routine_id earlier earlier_from counts_in read_at ended_at go_on_why
company.task_marks: task_id due thread_id
company.task_tries: run_id note model effort
company.task_worktrees: task_id project_id path branch base_branch base_commit status pr_url created_at updated_at cleaned_at stale_notified_at
company.tasks: id number title description status kind priority project_id assignee_agent_id parent_task_id created_by checkout_run_id status_version created_at updated_at routine_id routine_slot_at assignee_team_id asked_agent_id last_message_at promoted_from_task_id workspace_mode model_override effort_override model_override_set_by invoked_skill_path invocation_json origin_chat_id origin_chat_generation origin_chat_epoch review_ask
company.teams: id name parent_agent_id parent_team_id created_at updated_at
company.tracker_comment_echoes: id link_id external_comment_id content_hash source_comment_id created_at
company.tracker_exclusions: integration_id external_id
company.tracker_integrations: id kind name auth_kind sealed_credentials sealed_webhook_secret workspace_id workspace_name sync_mode poll_interval_s pull_enabled push_status_enabled push_comments_enabled webhook_enabled webhook_token status_map_json sync_cursor last_synced_at last_sync_status last_error created_at updated_at
company.tracker_mappings: id integration_id external_container_id external_container_name external_container_kind project_id assignee_agent_id assignee_team_id default_priority status_map_override_json created_at updated_at
company.tracker_outbox: id link_id actor from_status status_version comment_id requires_approval chain_id
company.tracker_task_links: id integration_id task_id external_id external_key external_url external_container_id external_status external_updated_at last_inbound_hash last_outbound_hash last_pushed_status last_pushed_comment_id last_pushed_at sync_state last_synced_at last_error created_at updated_at
company.trigger_events: id trigger_id webhook_id event_type received_at handled_at summary outcome task_id detail payload
company.triggers: id connector_id slug name composio_trigger_id config rule agent_id template per_hour per_day resume paused held_cap held_at released_at open_task_id last_event_at created_at updated_at authority_revision authorized steps
company.ui_blocks: id company_id run_id task_id comment_id assistant_thread_id assistant_message_id agent_id inbox_item_id kind status payload_json resolution_json state_hash entity_hashes_json claimed created_at resolved_at
company.wake_causes: id wakeup_id root_id origin parent_run_id source_kind source_id chain_id origin_chat_id origin_chat_generation reason purpose rate_class state attempted_fallbacks created_at
company.wakeups: id agent_id task_id reason status run_id created_at updated_at attempted_fallbacks root_id origin purpose rate_class parent_run_id chain_id cause_id
```
