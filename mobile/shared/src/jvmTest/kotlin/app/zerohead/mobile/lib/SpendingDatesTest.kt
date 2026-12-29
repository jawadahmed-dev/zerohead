package app.zerohead.mobile.lib

import app.zerohead.mobile.model.*
import kotlin.test.*
import kotlin.time.Instant

class SpendingDatesTest {
    private fun at(text: String) = Instant.parse("2026-${text}:00Z").toEpochMilliseconds()

    @Test
    fun amountsKeepEveryDigitUntilTheyAreShown() {
        for (text in listOf("0", "25", "0.07", "1.1", "4.35", "8.2", "123456.7890123", "0.0000001", "900719925.4740991")) {
            assertEquals(text, plainDollars(assertIs<Dollars.Ok>(parseDollars(text)).e7))
        }
        assertEquals(Dollars.Ok(125_000_000), parseDollars("0012.5"))
        for (text in listOf("900719925.4740992", "1e3", "abc", "1.2.3", ".5", "5.", "+5", "0x10", "５")) {
            assertIs<Dollars.Wrong>(parseDollars(text), text)
        }
        assertEquals(listOf("$1.01", "$1.01", "$10.00", "-$0.02", "$900,719,925.48"),
            listOf(10_050_000L, 10_000_001, 99_999_999, -123_000, 9_007_199_254_740_991).map(::money))
    }

    @Test
    fun onlyPricesAndEstimatesCountTowardsABudget() {
        val rows = listOf(CostRow("a", costE7 = 1_000_000, estimatedCostE7 = 4_000_000),
            CostRow("b", costE7 = 2_000_000, unpricedInputTokens = 120, unpricedOutputTokens = 30),
            CostRow("c", costE7 = 0, estimatedCostE7 = 500_000, unpricedInputTokens = 500))
        val total = totalCosts(rows)
        assertEquals(3_000_000L, total.pricedE7)
        assertEquals(4_500_000L, total.estimatedE7)
        assertEquals(7_500_000L, total.countedE7)
        assertTrue(total.hasUnpriced)
        assertFalse(totalCosts(rows.take(1)).hasUnpriced)
        assertEquals("—", pricedCell(CostRow(costE7 = 0, unpricedOutputTokens = 1)))
        assertEquals("$0.00", pricedCell(CostRow(costE7 = 0)))
    }

    @Test
    fun periodsEndAtTheNextUtcMidnight() {
        val now = at("11-29T13:30")
        assertEquals(at("11-01T00:00") to at("12-01T00:00"), spendingRange("this_month", now))
        assertEquals(at("11-23T00:00") to at("11-30T00:00"), spendingRange("last_7_days", now))
        assertEquals(at("12-01T00:00"), spendingRange("this_month", at("12-01T00:00") - 1).second)
        val last = spendingRange("last_month", at("01-15T00:00"))
        assertEquals("2025-12-01", utcDate(last.first))
        assertEquals("2026-01-01 00:00 UTC", utcWords(last.second))
        val full = UsageWindow("claude_code", "5-hour", 100.0, now + 3_600_000, now - 60_000)
        assertEquals(now + 3_600_000, windowHoldEnd(full))
        assertNull(windowHoldEnd(full.copy(usedPercent = 99.9)))
    }

    @Test
    fun dueInTheRoutinesZoneUntilSixDaysAway() {
        val now = at("12-09T02:00")
        val routine = Routine("r1", "Morning check", agentId = "a1", timeZone = "Asia/Kuala_Lumpur",
            schedule = RoutineSchedule("weekdays", "09:00", listOf("fri", "mon", "tue", "wed", "thu")), nextDueAt = at("12-10T01:00"))
        assertEquals("Every weekday at 09:00 (Asia/Kuala_Lumpur) · Ada · next Thu 09:00", routineLine(routine, "Ada", now))
        assertEquals("paused", nextWords(routine.copy(paused = true), now))
        assertEquals("not due", nextWords(routine.copy(nextDueAt = null), now))
        assertEquals("next 20 Dec 09:00", nextWords(routine.copy(nextDueAt = at("12-20T01:00")), now))
        assertEquals("Tue 01:59", dueWords(now + 6 * 86_400_000 - 1, "UTC", now))
        assertEquals("15 Dec 02:00", dueWords(now + 6 * 86_400_000, "UTC", now))
        assertEquals("Wed 09:00 UTC", dueWords(at("12-09T09:00"), "Nowhere/Here", now))
    }

    @Test
    fun onlyTheChosenScheduleIsCheckedAndSent() {
        for (time in listOf("00:00", "09:59", "19:00", "20:00", "23:59")) {
            assertNull(ScheduleDraft("daily", time, emptyList(), "x").problem())
        }
        for (time in listOf("", "9:00", "24:00", "25:00", "12:60", "109:00", "09:000", "09:00 ")) {
            assertNotNull(ScheduleDraft("daily", time).problem(), time)
        }
        for (hours in listOf("1", " 24 ", "12", "0", "25", "-1", "", "1e1", "3x", "1.5")) {
            assertEquals(hours in listOf("1", " 24 ", "12"), ScheduleDraft("every_hours", "never", emptyList(), hours).problem() == null)
        }
        for (schedule in listOf(RoutineSchedule("daily", "07:30"), RoutineSchedule("weekdays", "18:00", listOf("mon", "sat")),
            RoutineSchedule("every_hours", hours = 6))) {
            assertEquals(schedule, kotlinx.serialization.json.Json.decodeFromString<RoutineSchedule>(schedule.draft().wire().toString()))
        }
        assertEquals("Every Mon, Wed and Fri at 08:00", scheduleWords(RoutineSchedule("weekdays", "08:00", listOf("fri", "mon", "wed"))))
        assertEquals("Every hour", scheduleWords(RoutineSchedule("every_hours", hours = 1)))
    }
}
