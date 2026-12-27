package app.zerohead.mobile.screens

internal val runLimits = """{"settings":{"max_runs":2,"default_max_runs":2,"min_max_runs":1,"max_max_runs":64,"max_runs_source":"default","runs_per_hour":12,"default_runs_per_hour":12,"min_runs_per_hour":1,"max_runs_per_hour":240,"runs_per_hour_source":"default"}}"""
internal val settingsUpdate = """{"mode":"notify","running":"0.35.0","available":"0.36.0","available_notes":[{"version":"0.36.0","notes":"More room for notes."}],"installed_notes":[{"version":"0.35.0","notes":"Better task lists."}],"phase":{"state":"idle"},"runs_going":0,"can_update":true}"""
internal val settingsHarness = """{"harness":"claude_code","label":"Claude Code","state":"connected","program":"claude","version":"2.0","check":{"sign_in":"signed_in"}}"""
internal val codexInstaller = """{"harness":"codex","label":"Codex","state":"not_installed","program":"codex","install":{"supported":true,"command":"npm install -g @openai/codex","vendor_url":"https://example.com"}}"""
internal val settingsBrowser = """{"status":"ok","ready":true,"message":"Chromium is ready.","binary":{"kind":"chromium","source":"path","path":"/bin/chromium"},"warnings":[],"config":{"max_concurrent_pages":4,"idle_shutdown_secs":300},"profiles":[{"company_id":"c1","profile_dir":"/home/studio/browser"}],"active_sessions":[]}"""
internal val settingsBrowserPolicy = """{"policy":{"approval_policy":"consequential_writes","allow_localhost":false,"allowed_domains":[],"blocked_domains":[]}}"""
internal val settingsVoice = """{"mode":"local","api_key_set":false,"checks":[{"id":"binary","status":"ok","label":"whisper-cli","message":"The binary is ready."}],"model_presets":[],"binary_install":{"automated":true,"instructions":""}}"""
internal val settingsBridge = """{"channels":[{"platform":"telegram","state":"connected","token_set":true,"bot_label":"Studio bot","paired":true,"paired_label":"Owner","config":{"enabled":true,"titles_only":false,"confirm_approvals":false,"confirm_delete_by_reply":false,"in_review_notify":false,"max_tasks_per_hour":10,"voice_mode":"off","voice_confirm_first":true,"voice_target":"task"}}]}"""
internal val settingsTracker = """{"integration":{"id":"tr1","name":"Engineering","kind":"linear","auth_kind":"api_token","has_webhook_secret":true,"webhook_enabled":false,"webhook_path_hint":"/api/webhooks/trackers/…","workspace_name":"Engineering","sync_mode":"approval_required","poll_interval_s":120,"pull_enabled":true,"push_status_enabled":false,"push_comments_enabled":false,"status_map":[],"last_sync_status":"idle"},"enabled":true,"linked_task_count":3,"pending_task_count":1,"failed_task_count":0,"mappings":[]}"""
internal val trackerContainers = """[{"id":"tc1","name":"Software","kind":"team","states":[{"id":"todo","name":"Todo","state_type":"unstarted"}],"parents":[]}]"""
internal val bundlePreview = """{"filename":"acme.zerohead.tar.gz","preview":{"company_name":"Acme Robotics","teams":[],"agents":[],"routines":[],"budgets":[],"memory_page_count":0},"warnings":[{"path":"notes/one.md","line":4,"kind":"looks like a key"}],"stripped_counts":{"secrets_stripped":0,"connectors_stripped":0,"archived_agents_stripped":0,"runtime_rows_stripped":0}}"""

internal val SETTINGS_ANSWERS = ANSWERS + mapOf(
    "connect.status" to """{"server":{"version":"0.35.0","api_level":80,"min_app_level":1},"status":{"linked":true,"relay":"online","service_url":"https://connect.zerohead.app","computer_id":"studio","devices":[{"connect_device_id":"p1","name":"Pixel","refused":false,"sessions":1}]}}""",
    "devices.list" to """{"devices":[{"id":"d1","name":"Studio tablet","created_at":${NOW - 60000},"last_seen_at":null}]}""",
    "harness.list" to """{"harnesses":[$settingsHarness,$codexInstaller]}""",
    "harness.check" to """{"harness":$settingsHarness}""",
    "harness.models" to """{"catalogs":[{"harness":"claude_code","account_note":"Claude Max","models":[{"id":"sonnet","label":"Claude Sonnet"}]}]}""",
    "openrouter.models" to """{"models":[{"id":"anthropic/claude-sonnet","label":"Claude Sonnet"}]}""",
    "standalone_chat.list" to """{"chats":[{"id":"old1","title":"First chat"}]}""",
    "instance.settings" to runLimits,
    "instance.run_usage" to """{"agents":[{"company_id":"c1","company_name":"Acme Robotics","agent_name":"Ada","runs":12,"next_start_at":$NOW}]}""",
    "update.status" to settingsUpdate,
    "companies.settings" to """{"settings":{}}""",
    "companies.export" to bundlePreview,
    "handoffs.settings" to """{"mode":"team","paused":false,"pairs":[{"from_id":"a1","to_id":"a2"}],"revision":34,"held":0}""",
    "operator.config_get" to """{"config":{"enabled":false,"adapter":null,"model":null,"max_turns_per_hour":30},"adapters":[{"adapter":"pi","eligible":true,"reason":"Pi is connected"}],"turns_last_hour":2}""",
    "browser.status" to settingsBrowser,
    "browser.policy_get" to settingsBrowserPolicy,
    "trackers.list" to """{"integrations":[$settingsTracker]}""",
    "trackers.discover" to trackerContainers,
    "composio.status" to """{"key":{"set":false},"triggers":{"on":false,"linked":true}}""",
    "composio.cli_status" to """{"offered":true,"phase":"signed_out","install":{"output":[]}}""",
    "voice.status" to settingsVoice,
    "chat.status" to settingsBridge,
)

internal fun TestPhone.openSettings(section: String = "General") {
    see("needs you")
    press("More")
    press("Settings")
    see("Theme, run limits, updates and account preferences.")
    if (section != "General") press(section)
}
