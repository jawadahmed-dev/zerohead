package app.zerohead.mobile.screens

import app.zerohead.mobile.lib.matchingZones
import app.zerohead.mobile.lib.zoneWords
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val UPDATE = "instance.update_settings"
private val automatic = runLimits.dropLast(2) + ""","time_zone":"Asia/Kuala_Lumpur","automatic_time_zone":"Asia/Kuala_Lumpur","time_zone_source":"automatic"}}"""
private val chosen = automatic.replace("\"time_zone\":\"Asia/Kuala_Lumpur\"", "\"time_zone\":\"Asia/Kathmandu\"").replace("\"automatic\"", "\"chosen\"")
internal val zoneAnswers = mapOf(
    "connect.status" to SETTINGS_ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
    "instance.settings" to automatic,
    UPDATE to chosen,
    "telemetry.status" to """{"on":false,"notice_seen":true}""",
)

class TimeZoneTest {
    @Test fun citiesAndOffsets() {
        fun at(date: String) = zoneWords("America/New_York", Instant.parse(date).toEpochMilliseconds())
        assertEquals("New York (UTC-5)", at("2026-01-01T00:00:00Z"))
        assertEquals("New York (UTC-4)", at("2026-07-01T00:00:00Z"))
        assertEquals(listOf("Asia/Kuala_Lumpur"), matchingZones("kuala lumpur"))
        assertEquals(listOf("Asia/Kathmandu"), matchingZones("Asia/Kathmandu"))
        assertTrue(matchingZones("").none { it in setOf("Factory", "US/Eastern", "Asia/Calcutta", "Europe/Kiev", "GMT0") })
    }

    @Test fun general() = everyLook("zone-phone", SETTINGS_ANSWERS + zoneAnswers) {
        openSettings()
        scrollTo("Automatic, Kuala Lumpur (UTC+8)")
        assertTrue(computer.params(UPDATE).isEmpty())
    }

    @Test fun picker() = everyLook("zone-phone-picker", SETTINGS_ANSWERS + zoneAnswers) {
        openSettings()
        scrollTo("Automatic, Kuala Lumpur")
        press("Change time zone")
        type("Search time zones", "kath")
        press("Kathmandu (UTC+5:45)")
        assertTrue(enabled("Save"))
    }

    @Test fun aPhoneChoosesButNeverReports() = openApp(SETTINGS_ANSWERS + zoneAnswers) {
        openSettings()
        type("Search settings", "timezone")
        press("Time zone")
        press("Change time zone")
        type("Search time zones", "kathmandu")
        press("Kathmandu (UTC+5:45)")
        press("Save")
        val change = sent(UPDATE)
        assertEquals(setOf("time_zone"), change.keys)
        assertEquals("Asia/Kathmandu", change.word("time_zone"))
    }

    @Test fun automaticIsAnExplicitNull() = openApp(SETTINGS_ANSWERS + zoneAnswers + ("instance.settings" to chosen) + (UPDATE to automatic)) {
        openSettings()
        scrollTo("Kathmandu (UTC+5:45)")
        press("Change time zone")
        press("Automatic")
        press("Save")
        assertEquals(JsonNull, sent(UPDATE)["time_zone"])
    }

    @Test fun oldComputer() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        assertFalse(has("Change time zone"))
        type("Search settings", "timezone")
        see("No setting matches")
    }

    @Test fun aNewRoutineUsesTheComputerEvenOnAPhone() = openApp(SETTINGS_ANSWERS + zoneAnswers + ("routines.list" to """{"routines":[]}""")) {
        see("need you")
        press("More")
        press("Routines")
        press("New routine")
        see("Asia/Kuala_Lumpur")
        type("Time zone", "Europe/Paris")
        computer.answers["instance.settings"] = chosen
        computer.event("instance.settings_changed")
        waitFor("settings to refresh") { computer.params("instance.settings").size >= 2 }
        see("Europe/Paris")
    }
}
