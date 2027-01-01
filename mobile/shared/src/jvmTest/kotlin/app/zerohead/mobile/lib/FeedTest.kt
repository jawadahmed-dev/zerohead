package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import app.zerohead.mobile.model.Run
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class FeedTest {
    private fun at(time: String) = Instant.parse(time).toEpochMilliseconds()
    private val now = at("2027-01-01T09:18:00Z")
    private fun run(id: String, ended: String, task: String? = id, status: String = "succeeded", purpose: String? = "work") =
        Run(id, "a1", task, status, purpose = purpose, createdAt = 0, finishedAt = at(ended))

    private fun days(vararg runs: Run, carded: Set<String> = emptySet()) =
        feedDays(runs.toList(), carded, { null }, now, TimeZone.UTC).map { it.title to it.runs.map(Run::id) }

    @Test
    fun workIsToldByDayAndATaskOnceADay() = assertEquals(
        listOf("Earlier today" to listOf("r5", "r4"), "Yesterday" to listOf("r3"), "Wednesday" to listOf("r2"), "20 December 2026" to listOf("r1")),
        days(
            run("r1", "2026-12-20T10:00:00Z"), run("r2", "2026-12-30T10:00:00Z"), run("r3", "2026-12-31T23:59:00Z"),
            run("old", "2027-01-01T06:00:00Z", task = "t"), run("r4", "2027-01-01T07:00:00Z", task = "t"), run("r5", "2027-01-01T08:00:00Z"),
        ),
    )

    @Test
    fun whatIsToldElsewhereIsNotInIt() = assertEquals(
        listOf("Earlier today" to listOf("bad", "work")),
        days(
            run("work", "2027-01-01T06:00:00Z"), run("answer", "2027-01-01T07:00:00Z", purpose = "chat"), run("bad", "2027-01-01T07:10:00Z", status = "failed", purpose = "chat"),
            run("sum", "2027-01-01T07:20:00Z", purpose = "summary"), run("card", "2027-01-01T07:30:00Z"), run("goes", "2027-01-01T07:40:00Z", status = "running"), carded = setOf("card"),
        ),
    )

    @Test
    fun whatIsPlannedComesDownToNow() {
        fun routine(id: String, due: String?, paused: Boolean = false) = Routine(id, id, agentId = "a1", schedule = RoutineSchedule("daily", "15:00"), paused = paused, nextDueAt = due?.let(::at))
        val plans = planned(
            listOf(
                routine("post", "2027-01-01T20:00:00Z"), routine("stock", "2027-01-01T15:00:00Z"), routine("inbox", "2027-01-02T08:00:00Z"), routine("far", "2027-01-20T08:00:00Z"),
                routine("paused", "2027-01-01T12:00:00Z", paused = true), routine("late", "2027-01-01T09:00:00Z"), routine("none", null),
            ),
            now, TimeZone.UTC,
        )
        assertEquals(listOf("20 Jan", "Sat", "20:00", "15:00"), plans.map { it.at })
        assertEquals(listOf(false, false, true, true), plans.map { it.today })
    }

    @Test
    fun theDayHasItsName() = assertEquals("Friday", weekdayOf(now, TimeZone.UTC))
}
