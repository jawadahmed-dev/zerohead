package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ID = "0f8fad5b-d9cb-469f-a165-70867728950e"

private val answers = SETTINGS_ANSWERS + mapOf(
    "connect.status" to SETTINGS_ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":82"),
    "telemetry.status" to """{"enabled":true,"notice":true}""",
    "telemetry.update" to """{"enabled":true,"notice":true}""",
    "telemetry.preview" to """{"message":{"install_id":"$ID","runs":3}}""",
)

/** Usage statistics (`plan/54`). */
class TelemetryTest {
    private fun TestPhone.said() = computer.params("telemetry.update").map { it.toString() }

    @Test
    fun theNotice() = everyLook("telemetry-notice", answers) { see("zerohead sends usage statistics once a day") }

    @Test
    fun theCard() = everyLook("telemetry-card", answers) {
        press("See what is sent")
        see("Send usage statistics")
        press("See what is sent")
        see(ID)
    }

    @Test
    fun itSaysThatItWasShownAndOkClosesIt() = openApp(answers) {
        see("zerohead sends usage statistics once a day")
        waitFor("the notice to be reported") { said() == listOf("""{"notice":"shown"}""") }
        computer.answers["telemetry.update"] = """{"enabled":true,"notice":false}"""
        press("OK")
        gone("zerohead sends usage statistics once a day")
        assertTrue("""{"notice":"closed"}""" in said())
    }

    @Test
    fun turnOffInTheNoticeTurnsItOffInSettingsToo() = openApp(answers) {
        see("Turn off")
        waitFor("the notice to be reported") { said().isNotEmpty() }
        computer.answers["telemetry.update"] = """{"enabled":false,"notice":false}"""
        press("Turn off")
        gone("Turn off")
        assertTrue("""{"enabled":false}""" in said())
        openSettings()
        scrollTo("Send usage statistics")
        assertFalse(has("See what is sent"))
    }

    @Test
    fun anOlderComputerIsAskedNothing() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        scrollTo("Updates")
        assertFalse(has("Usage statistics"))
        assertTrue(computer.params("telemetry.status").isEmpty())
    }
}
