package app.zerohead.mobile.lib

/** One setting by its name on the screen, with other words an owner may look for. [card] is where it is in its [section]. */
data class SettingEntry(val section: String, val card: String, val label: String, val words: String)

/**
 * What the search in Settings knows: `SETTINGS_INDEX` in `contract/settingsIndex.ts`, and [appSettings],
 * which the web app does not have. A new setting goes in here too.
 */
val settingsIndex: List<SettingEntry> get() = webSettings + appSettings

internal val appSettings = listOf(
    SettingEntry("general", "time-zone", "Time zone", "timezone city clock automatic local time UTC routines"),
    SettingEntry("devices", "account", "Account and devices", "email password recovery code device remove sign out delete approve phone computer news newsletter"),
)

internal val webSettings = listOf(
    SettingEntry("general", "appearance", "Appearance", "theme look dark light colour color night ashfall photocopy"),
    SettingEntry("general", "concurrency", "Runs at once", "same time parallel limit speed faster"),
    SettingEntry("general", "runs-per-hour", "Runs per agent per hour", "limit hourly speed"),
    SettingEntry("general", "time-limit", "Time limit of one run", "minutes long timeout stop"),
    SettingEntry("general", "continue-by-itself", "Continue by itself when time runs out", "timeout go on automatic"),
    SettingEntry("general", "updates", "Updates", "version new install automatic"),
    SettingEntry("general", "usage-statistics", "Usage statistics", "privacy telemetry data sent"),
    SettingEntry("company", "instructions", "Agents can change their own instructions", "learn rules soul"),
    SettingEntry("company", "hiring", "Hiring and deleting agents", "teammate new agent approval ask"),
    SettingEntry("company", "company-skills", "Approval for company-wide skill edits", "skills"),
    SettingEntry("company", "subagent-control", "What managing agents may do", "manager lead control below"),
    SettingEntry("company", "connectors", "Who may use which app", "connectors access gmail slack"),
    SettingEntry("company", "outside-tools", "Ask me before outside tool calls", "approval send email order apps"),
    SettingEntry("company", "handoffs", "Agents that ask each other", "hand-off bots work together"),
    SettingEntry("company", "worktrees", "Where agents work", "folder worktree sandbox docker"),
    SettingEntry("company", "fallback-models", "When a model is not available", "fallback model limit other"),
    SettingEntry("company", "company-bundle", "Export the company", "template copy backup download"),
    SettingEntry("tools", "subscriptions", "Subscriptions", "usage left claude chatgpt limit"),
    SettingEntry("tools", "agent-tools", "Agent tools", "claude codex cursor opencode pi connect sign in"),
    SettingEntry("tools", "openrouter", "OpenRouter", "models provider"),
    SettingEntry("tools", "browser", "Managed browser", "web chrome pages"),
    SettingEntry("tools", "trackers", "Project trackers", "linear clickup sync"),
    SettingEntry("tools", "composio", "Composio", "apps gmail slack google"),
    SettingEntry("tools", "voice", "Voice", "dictation microphone speech notes"),
    SettingEntry("tools", "operator", "Operator", "command bar ask"),
    SettingEntry("notifications", "notifications", "Notifications on this phone", "push alert phone sound"),
    SettingEntry("notifications", "chat-bridge", "Telegram, Slack and WhatsApp", "chat bridge message phone"),
    SettingEntry("devices", "connection", "Connection", "server computer offline"),
    SettingEntry("devices", "this-device", "This phone", "name sign out"),
    SettingEntry("devices", "pair-device", "Pair a device", "phone code add mobile"),
    SettingEntry("devices", "remote-access", "Remote access", "connect away internet account"),
    SettingEntry("devices", "other-computers", "Other computers", "switch remote"),
    SettingEntry("devices", "paired-devices", "Paired devices", "phone revoke remove"),
)

/** Every word that was typed must be in the name, the other words or the section of a setting. */
fun findSettings(query: String, sections: Map<String, String>, without: Set<String> = emptySet(), index: List<SettingEntry> = settingsIndex): List<SettingEntry> {
    val words = query.lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
    if (words.isEmpty()) return emptyList()
    return index.filter { entry ->
        val section = sections[entry.section]
        section != null && entry.card !in without && "${entry.label} ${entry.words} $section".lowercase().let { text -> words.all { it in text } }
    }
}
