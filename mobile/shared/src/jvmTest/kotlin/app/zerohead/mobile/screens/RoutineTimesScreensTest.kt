package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.everyWindow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RoutineTimesScreensTest {
    private val schedule = """{"kind":"weekdays","days":["mon","tue","wed","thu","fri"],"at":"09:00","also":["11:00","13:00","15:00","17:00"]}"""
    private val routine = """{"id":"rt1","title":"Check the inbox","instructions":"Answer new questions and leave the rest for me.","agent_id":"a1","schedule":$schedule,"time_zone":"Asia/Kuala_Lumpur","paused":false,"next_due_at":${kotlin.time.Instant.parse("2027-01-04T01:00:00Z").toEpochMilliseconds()}}"""
    private val answers = ANSWERS + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
        "routines.list" to """{"routines":[$routine]}""",
        "routines.create" to """{"routine":$routine}""",
        "routines.update" to """{"routine":$routine}""",
    )

    private fun TestPhone.routines() {
        see("need you")
        press("More")
        press("Routines")
        see("Check the inbox")
    }

    private fun TestPhone.page() {
        routines()
        press("Check the inbox")
        see("Run now")
        see("Every 2 hours from 09:00 to 17:00, every weekday")
    }

    private fun TestPhone.edit() {
        page()
        press("When")
        type("Until", "18:00")
        see("09:00, 11:00, 13:00, 15:00, 17:00 · 25 runs a week")
    }

    @Test fun phonePage() = everyLook("routine-times-page", answers) { page() }
    @Test fun phoneDialog() = everyLook("routine-times-dialog", answers) { edit() }
    @Test fun windowPage() = everyWindow("routine-times-page", answers) { page() }
    @Test fun windowDialog() = everyWindow("routine-times-dialog", answers) { edit() }

    @Test fun createFromARange() = openApp(answers) {
        routines()
        press("New routine")
        type("Title", "Check the inbox")
        press("Once a day")
        press("Every few hours")
        see("25 runs a week")
        press("Create")
        assertEquals(Json.parseToJsonElement(schedule), sent("routines.create")["schedule"])
    }

    @Test fun chooseAndRemoveTimes() = openApp(answers) {
        edit()
        press("Every few hours")
        press("At times I choose")
        press("Remove time 5")
        press("Add a time")
        type("Time 5", "15:20")
        press("Save")
        see("at least an hour apart")
        assertEquals(0, computer.params("routines.update").size)
        type("Time 5", "16:45")
        press("Save")
        assertEquals(Json.parseToJsonElement(schedule.replace("17:00", "16:45")), sent("routines.update")["schedule"])
    }

    @Test fun anOlderComputerOnlyGetsOneTime() = openApp(answers + ("connect.status" to ANSWERS.getValue("connect.status"))) {
        routines()
        press("New routine")
        type("Title", "Morning check")
        assertFalse(has("How often"))
        press("Create")
        assertFalse("also" in sent("routines.create").getValue("schedule").jsonObject)
    }
}
