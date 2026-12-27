package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertTrue

class SettingsTest {
    private fun TestPhone.settings() {
        see("needs you")
        press("More")
        press("Settings")
        see("Theme, run limits, updates and account preferences.")
    }

    @Test
    fun general() = everyLook("settings") { settings() }

    @Test
    fun theLookChangesAtOnce() = openApp {
        settings()
        press("Switch to Alpine")
        see("Switch to Classic")
        press("Use light theme")
        see("Use dark theme")
        picture("settings-changed")
        press("Open with Chats")
        see("Open with Workspace")
        assertTrue(has("Settings"))
    }

    @Test
    fun theOtherSectionsSayWhereTheyAre() = openApp {
        settings()
        for (section in listOf("Company", "Tools & integrations", "Notifications & bridge", "Devices & remote")) {
            press(section)
            see("not in the phone app yet")
            check(section)
        }
        see("Studio Mac")
        picture("settings-devices")
    }
}
