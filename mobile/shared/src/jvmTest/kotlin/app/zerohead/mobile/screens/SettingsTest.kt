package app.zerohead.mobile.screens

import app.zerohead.mobile.parts.ON_THE_COMPUTER
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsTest {
    @Test
    fun general() = everyLook("settings-general", SETTINGS_ANSWERS) { openSettings(); see("Appearance") }

    @Test
    fun company() = everyLook("settings-company", SETTINGS_ANSWERS) { openSettings("Company"); see("Instructions") }

    @Test
    fun tools() = everyLook("settings-tools", SETTINGS_ANSWERS) { openSettings("Tools & integrations"); see("Agent tools") }

    @Test
    fun notifications() = everyLook("settings-notifications", SETTINGS_ANSWERS) {
        openSettings("Notifications & bridge")
        see("Notifications for this phone are not in the app yet.")
        see("Chat bridge")
    }

    @Test
    fun devices() = everyLook("settings-devices", SETTINGS_ANSWERS) { openSettings("Devices & remote"); see("This phone") }

    @Test
    fun agentTools() = everyLook("settings-agent-tools", SETTINGS_ANSWERS) {
        openSettings("Tools & integrations")
        press("Open the list")
        see("Claude Code")
        see("signed in")
    }

    @Test
    fun theLookChangesAtOnce() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        press("Switch to Alpine")
        see("Switch to Classic")
        press("Use light theme")
        see("Use dark theme")
        picture("settings-appearance-changed")
        press("Open with Chats")
        see("Open with Workspace")
    }

    @Test
    fun cardsFollowTheWebOrder() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        for (label in listOf("Old chats", "Runs at once", "Runs per agent per hour", "Ada", "Update now")) scrollTo(label)
        scrollTo("Settings")
        press("Company")
        for (label in listOf("Instructions", "Hiring", "Company skills", "Sub-agent control", "Connectors for agents", "Outside tools",
            "Agents that ask each other", "Worktrees and sandboxes", "Default fallback models", "Company bundle",
        )) scrollTo(label)
        scrollTo("Settings")
        press("Tools & integrations")
        for (label in listOf("Agent tools", "OpenRouter", "Managed browser", "Project trackers", "Composio", "Voice", "Advanced")) scrollTo(label)
        assertFalse(has("Operator"))
        press("Advanced")
        scrollTo("Operator")
        scrollTo("Settings")
        press("Devices & remote")
        for (label in listOf("Connection", "This phone", "Pair a device", "Remote access", "Other computers", "Paired devices")) scrollTo(label)
        see("Studio tablet")
    }

    @Test
    fun olderComputerLeavesItsSettingsReadOnly() = openApp(SETTINGS_ANSWERS +
        ("connect.status" to SETTINGS_ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":79")),
    ) {
        openSettings()
        scrollTo("Runs at once")
        see("2 runs at once (default)")
        see(ON_THE_COMPUTER)
        assertFalse(has("Maximum concurrent runs"))
        scrollTo("Updates")
        assertFalse(has("Check now"))
        scrollTo("Settings")
        press("Tools & integrations")
        scrollTo("OpenRouter")
        see(ON_THE_COMPUTER)
        assertFalse(has("Save and test key"))
        scrollTo("Voice")
        see(ON_THE_COMPUTER)
        assertFalse(has("Install whisper-cli"))
        scrollTo("Settings")
        press("Company")
        scrollTo("Instructions")
        assertTrue(enabled("Agents can change their own instructions"))
    }

    @Test
    fun installSettingsAreAvailableWithoutACompany() = openApp(SETTINGS_ANSWERS + ("companies.list" to """{"companies":[]}""")) {
        see("Start with one bot")
        press("Settings")
        see("Appearance")
        press("Tools & integrations")
        see("Agent tools")
        scrollTo("Project trackers")
        see("Create or select a company")
        assertTrue(computer.params("companies.settings").isEmpty())
        assertTrue(computer.params("trackers.list").isEmpty())
    }
}
