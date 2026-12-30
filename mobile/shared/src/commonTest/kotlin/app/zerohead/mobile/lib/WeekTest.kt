package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The cases of `web/src/lib/week.test.ts`. */
class WeekTest {
    private fun iso(times: List<Long>) = times.map { Instant.fromEpochMilliseconds(it).toString().take(16) }
    private fun utc(text: String) = Instant.parse("$text:00Z").toEpochMilliseconds()
    private fun due(at: String, zone: String, from: String, to: String) = iso(dueBetween(RoutineSchedule("daily", at), zone, utc(from), utc(to)))

    @Test
    fun theClockOfTheRoutinesOwnZone() {
        assertEquals(listOf("2026-01-14T01:00", "2026-01-15T01:00"), due("09:00", "Asia/Kuala_Lumpur", "2026-01-14T01:00", "2026-01-16T01:00"))
        // Far from UTC on both sides, where the day there is another one.
        assertEquals(listOf("2026-01-14T10:30"), due("00:30", "Pacific/Kiritimati", "2026-01-14T00:00", "2026-01-15T00:00"))
        assertEquals(listOf("2026-01-14T10:30"), due("23:30", "Pacific/Pago_Pago", "2026-01-14T00:00", "2026-01-15T00:00"))
    }

    @Test
    fun oneHourLaterWhereSpringLeavesAnHourOut() {
        assertEquals(listOf("2026-03-07T07:30", "2026-03-08T07:30", "2026-03-09T06:30"), due("02:30", "America/New_York", "2026-03-07T00:00", "2026-03-10T00:00"))
        assertEquals(listOf("2026-03-29T01:30"), due("02:30", "Europe/Berlin", "2026-03-29T00:00", "2026-03-30T00:00"))
    }

    @Test
    fun theFirstTimeWhereAnHourComesTwiceInAutumn() {
        assertEquals(listOf("2026-10-31T05:30", "2026-11-01T05:30", "2026-11-02T06:30"), due("01:30", "America/New_York", "2026-10-31T00:00", "2026-11-03T00:00"))
        assertEquals(listOf("2026-04-04T13:30"), due("02:30", "Pacific/Auckland", "2026-04-04T00:00", "2026-04-05T00:00"))
    }

    @Test
    fun theWeekdaysOfThatZone() {
        val times = dueBetween(RoutineSchedule("weekdays", "09:00", listOf("mon", "fri")), "Pacific/Auckland", utc("2026-07-05T00:00"), utc("2026-07-13T00:00"))
        // Monday and Friday morning there are still Sunday and Thursday in UTC.
        assertEquals(listOf("2026-07-05T21:00", "2026-07-09T21:00", "2026-07-12T21:00"), iso(times))
    }

    private val zone: TimeZone = TimeZoneContext.System.get("Asia/Kuala_Lumpur")
    private fun local(day: Int, hour: Int, minute: Int = 0) = LocalDateTime(2026, 1, day, hour, minute).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()
    private val now = local(14, 12)
    private val hour = 3_600_000L
    private val routine = Routine("r1", "Morning check", agentId = "ada", schedule = RoutineSchedule("daily", "09:00"), timeZone = zone.id)
    private fun items(one: Routine) = weekOf(listOf(one), now, zone).map { day -> day.items.map { Triple(it.at, it.hours, it.past) } }

    @Test
    fun everyClockTimeOnItsOwnDaysAndOnlyOnceWhenClocksChange() {
        val schedule = RoutineSchedule("weekdays", "09:00", listOf("mon", "fri"), also = listOf("11:00", "15:30"))
        val week = weekOf(listOf(routine.copy(schedule = schedule)), local(14, 0), zone)
        assertEquals(listOf(0, 0, 3, 0, 0, 3, 0), week.map { it.items.size })
        assertEquals(listOf(local(16, 9), local(16, 11), local(16, 15, 30)), week[2].items.map { it.at })
        val daily = RoutineSchedule("daily", "01:30", also = listOf("02:30", "03:30"))
        fun on(date: String) = iso(dueBetween(daily, "America/New_York", utc("${date}T00:00"), utc("${date}T12:00")))
        assertEquals(listOf("2026-03-08T06:30", "2026-03-08T07:30"), on("2026-03-08"))
        assertEquals(listOf("2026-11-01T05:30", "2026-11-01T07:30", "2026-11-01T08:30"), on("2026-11-01"))
    }

    @Test
    fun sevenDaysInTheOrderOfTheClock() {
        val week = weekOf(listOf(routine.copy(id = "late", schedule = RoutineSchedule("daily", "18:00")), routine), now, zone)
        assertEquals((14..20).toList(), week.map { it.date.day })
        assertEquals(
            listOf(listOf("late" to local(14, 18))) + (15..20).map { listOf("r1" to local(it, 9), "late" to local(it, 18)) },
            week.map { day -> day.items.map { it.routine.id to it.at } },
        )
    }

    @Test
    fun ofEarlierTodayOnlyWhatTheComputerKept() {
        fun today(one: Routine) = items(one)[0].map { it.third }
        val at = local(14, 9)
        assertEquals(emptyList(), today(routine))
        // Yesterday's record says nothing about today, and neither does Run now later in the morning.
        assertEquals(emptyList(), today(routine.copy(lastAt = local(13, 9), lastOutcome = "created")))
        assertEquals(emptyList(), today(routine.copy(lastAt = local(14, 11), lastOutcome = "created")))
        assertEquals(emptyList(), today(routine.copy(lastAt = at)))
        val made = routine.copy(lastAt = at + 5_000, lastOutcome = "created")
        assertEquals(listOf<PastDue?>(PastDue.MADE), today(made))
        assertEquals(listOf<PastDue?>(PastDue.OPEN), today(made.copy(openTaskId = "t1")))
        assertEquals(listOf<PastDue?>(PastDue.SKIPPED), today(made.copy(lastOutcome = "skipped", openTaskId = "t1")))
    }

    @Test
    fun everyFewHoursIsOnceOnEachDay() {
        fun every(hours: Int, next: Long) = items(routine.copy(schedule = RoutineSchedule("every_hours", hours = hours), nextDueAt = next))
        assertEquals(listOf(local(14, 13), local(14, 13) + 15 * hour, local(14, 13) + 35 * hour), every(5, local(14, 13)).take(3).map { it.single().first })
        assertEquals(listOf(0, 1, 0, 1, 0, 1, 0), every(48, local(15, 8)).map { it.size })
    }

    @Test
    fun aPausedOneKeepsItsClockTimeButNotItsHours() {
        assertEquals(local(15, 9), items(routine.copy(paused = true))[1].single().first)
        val hourly = routine.copy(schedule = RoutineSchedule("every_hours", hours = 3))
        assertEquals(emptyList(), items(hourly.copy(paused = true, nextDueAt = local(14, 13))).flatten())
        assertEquals(emptyList(), items(hourly).flatten())
    }

    @Test
    fun theDayInWords() {
        assertEquals("Today at 16:00", dayAndTime(local(14, 16), now, zone))
        assertEquals("Tomorrow at 08:30", dayAndTime(local(15, 8, 30), now, zone))
        assertEquals("Friday at 09:00", dayAndTime(local(16, 9), now, zone))
        assertEquals("21 January at 09:00", dayAndTime(local(21, 9), now, zone))
    }
}
