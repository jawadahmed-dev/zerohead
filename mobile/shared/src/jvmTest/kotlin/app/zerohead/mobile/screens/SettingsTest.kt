package app.zerohead.mobile.screens

import app.zerohead.mobile.parts.ON_THE_COMPUTER
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val RULES = "Your team’s rules"
private const val TOOLS = "Apps and tools"

class SettingsTest {
    @Test
    fun general() = everyLook("settings-general", SETTINGS_ANSWERS) { openSettings(); see("Theme") }

    @Test
    fun company() = everyLook("settings-company", SETTINGS_ANSWERS) { openSettings(RULES); see("What they may do alone") }

    @Test
    fun tools() = everyLook("settings-tools", SETTINGS_ANSWERS) { openSettings(TOOLS); see("Agent tools") }

    @Test
    fun notifications() = everyLook("settings-notifications", SETTINGS_ANSWERS) {
        openSettings("Notifications")
        see("Notifications for this phone are not in the app yet.")
        see("Chat bridge")
    }

    @Test
    fun devices() = everyLook("settings-devices", SETTINGS_ANSWERS) { openSettings("Phone and other devices"); scrollTo("This phone") }

    @Test
    fun agentTools() = everyLook("settings-agent-tools", SETTINGS_ANSWERS) {
        openSettings(TOOLS)
        press("Open the list")
        see("Claude Code")
        see("signed in")
    }

    @Test
    fun theLookChangesAtOnce() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        press("Use light theme")
        see("Use dark theme")
        picture("settings-appearance-changed")
        press("Photocopy")
        picture("settings-photocopy")
        check("Settings in Photocopy")
    }

    @Test
    fun aSettingIsFoundByItsNameOrAnotherWord() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        type("Search settings", "teammate approval")
        see("1 setting")
        picture("settings-search")
        press("Hiring and deleting agents")
        see("Agents hire without asking you")
        scrollTo("Settings")
        type("Search settings", "nothing like this")
        see("No setting matches “nothing like this”.")
    }

    @Test
    fun whatIsLeftOfASubscriptionIsShownOnlyWhereAToolSaysIt() = openApp(SETTINGS_ANSWERS +
        ("usage.windows" to """{"windows":[{"adapter":"claude_code","label":"five_hour","used_pct":29.5,"resets_at":${NOW + 3_600_000},"observed_at":$NOW}]}"""),
    ) {
        openSettings(TOOLS)
        see("70% left until")
        press("Notifications")
        type("Search settings", "subscriptions")
        see("1 setting")
        computer.answers["usage.windows"] = """{"windows":[]}"""
        computer.event("usage.updated")
        see("No setting matches")
    }

    @Test
    fun cardsFollowTheWebOrder() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        for (label in listOf("Old chats", "Runs at once", "Runs per agent per hour", "Update now")) scrollTo(label)
        scrollTo("Runs per agent per hour")
        press("Change Runs per agent per hour")
        scrollTo("Ada")
        scrollTo("Settings")
        press(RULES)
        for (label in listOf("Ask me before outside tool calls", "Agents hire without asking you", "Agents can change their own instructions", "Granular connector control",
            "Agents that ask each other", "Worktrees and sandboxes", "Default fallback models", "Company bundle",
        )) scrollTo(label)
        scrollTo("Settings")
        press(TOOLS)
        for (label in listOf("Agent tools", "OpenRouter", "Managed browser", "Project trackers", "Composio", "Voice", "Advanced")) scrollTo(label)
        assertFalse(has("Operator"))
        press("Advanced")
        scrollTo("Operator")
        scrollTo("Settings")
        press("Phone and other devices")
        for (label in listOf("Connection", "This phone", "Pair a device", "Remote access", "Other computers", "Paired devices")) scrollTo(label)
        see("Studio tablet")
    }

    @Test
    fun olderComputerLeavesItsSettingsReadOnly() = openApp(SETTINGS_ANSWERS +
        ("connect.status" to SETTINGS_ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":79")),
    ) {
        openSettings()
        scrollTo("Runs at once")
        see("2 runs at once")
        see(ON_THE_COMPUTER)
        assertFalse(has("Maximum concurrent runs"))
        scrollTo("Updates")
        assertFalse(has("Check now"))
        scrollTo("Settings")
        press(TOOLS)
        scrollTo("OpenRouter")
        see(ON_THE_COMPUTER)
        assertFalse(has("Save and test key"))
        scrollTo("Voice")
        see(ON_THE_COMPUTER)
        assertFalse(has("Install whisper-cli"))
        scrollTo("Settings")
        press(RULES)
        scrollTo("Agents can change their own instructions")
        assertTrue(enabled("Agents can change their own instructions"))
    }

    @Test
    fun installSettingsAreAvailableWithoutACompany() = openApp(SETTINGS_ANSWERS + ("companies.list" to """{"companies":[]}""")) {
        see("Start with one bot")
        press("Settings")
        see("Appearance")
        press(TOOLS)
        see("Agent tools")
        scrollTo("Project trackers")
        see("Create or select a company")
        assertTrue(computer.params("companies.settings").isEmpty())
        assertTrue(computer.params("trackers.list").isEmpty())
    }
}
