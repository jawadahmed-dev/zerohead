package app.zerohead.mobile.lib

import app.zerohead.mobile.model.RoutineSchedule
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RoutineTimesTest {
    @Test
    fun aRangeOnlyFillsInTimes() {
        for ((interval, count) in mapOf(1 to 24, 2 to 12, 3 to 8, 4 to 6, 6 to 4, 8 to 3, 12 to 2)) {
            val range = ScheduleDraft("daily", "00:30", mode = "range", until = "23:30", interval = interval)
            assertNull(range.problem())
            assertEquals(count, range.times().size)
            val saved = Json.decodeFromString<RoutineSchedule>(range.wire().toString())
            assertEquals(range.times(), saved.times)
            assertEquals(range.wire(), saved.draft().wire())
        }
        val range = ScheduleDraft(mode = "range")
        assertEquals("09:00, 11:00, 13:00, 15:00, 17:00 · 25 runs a week", range.preview())
        assertEquals("09:00, 11:00, 13:00, 15:00, 17:00 · 35 runs a week", range.copy(kind = "daily").preview())
        assertEquals("Every 2 hours from 09:00 to 17:00, every weekday", scheduleWords(Json.decodeFromString(range.wire().toString())))
        assertNotNull(range.copy(until = "08:00").problem())
    }

    @Test
    fun chosenTimesKeepTheirMinutesAndMustLeaveAnHourAcrossMidnight() {
        val draft = ScheduleDraft("daily", "00:15", mode = "choose", also = listOf("11:45", "23:15"))
        assertNull(draft.problem())
        val saved = Json.decodeFromString<RoutineSchedule>(draft.wire().toString())
        assertEquals("Every day at 00:15, 11:45, 23:15", scheduleWords(saved))
        assertEquals(draft.wire(), saved.draft().wire())
        for (time in listOf("23:16", "00:15", "01:14", "99:00", "")) assertNotNull(draft.copy(also = listOf(time)).problem())
        assertNotNull(draft.copy(also = listOf("13:00", "11:00")).problem())
        assertEquals(ScheduleDraft("daily", "00:15").wire(), draft.copy(mode = "once").wire())
    }
}
