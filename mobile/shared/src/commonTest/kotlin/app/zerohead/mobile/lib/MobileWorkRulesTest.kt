package app.zerohead.mobile.lib

import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.UsageWindow
import kotlinx.serialization.json.*
import kotlin.test.*

class MobileWorkRulesTest {
    @Test
    fun scheduleValidationAndOrdering() {
        assertEquals("Every weekday at 09:00", scheduleWords(RoutineSchedule("weekdays", "09:00", listOf("wed", "fri", "mon", "tue", "thu"))))
        assertEquals("Every Saturday and Sunday at 18:00", scheduleWords(RoutineSchedule("weekdays", "18:00", listOf("sun", "sat"))))
        assertEquals("Choose at least one day.", ScheduleDraft(days = emptyList()).problem())
        assertNotNull(ScheduleDraft(at = "24:10").problem())
        assertNotNull(ScheduleDraft(kind = "every_hours", hours = "25").problem())
        assertEquals(JsonPrimitive(4), ScheduleDraft(kind = "every_hours", hours = " 04 ").wire()["hours"])
        val first = Routine("one", "One", agentId = "a", schedule = RoutineSchedule("daily"), nextDueAt = 200)
        val second = first.copy(id = "two", nextDueAt = 100)
        val third = first.copy(id = "three", paused = true, nextDueAt = null)
        assertEquals(listOf(second, first, third), visibleRoutines(listOf(first, third, second), "all", "", "due"))
        assertEquals(listOf(third), visibleRoutines(listOf(first, third, second), "paused", "", "list"))
    }

    @Test
    fun aRoutineSaysWhichTaskItWaitsFor() {
        val routine = Routine("r", "R", agentId = "a", schedule = RoutineSchedule("daily"), timeZone = "Asia/Kuala_Lumpur", openTaskId = "t")
        // 11 December 2026, 23:00 in UTC.
        val task = Task("t", 9, "Morning check", status = "in_review", createdAt = 1_797_030_000_000)
        assertEquals("t" to "Waits until you close the task of 12 December.", waitsForOwner(routine, listOf(task)))
        for (status in listOf("in_progress", "done", "blocked")) assertNull(waitsForOwner(routine, listOf(task.copy(status = status))))
        assertNull(waitsForOwner(routine.copy(paused = true), listOf(task)))
        assertNull(waitsForOwner(routine, emptyList()))
    }

    @Test
    fun folderNamesAndHiddenSandboxOptions() {
        assertEquals("", projectBasename("\\\\machine\\share\\"))
        assertEquals("", projectBasename("C:\\"))
        assertEquals("app", projectBasename("C:\\dev\\app\\"))
        assertEquals("app", projectBasename("/srv/app/"))
        val old = buildJsonObject { put("cpus", 4); put("host", "other") }
        val next = environmentConfig("docker", old, "  image  ", "none", "", "", "")
        assertEquals(buildJsonObject { put("image", "image"); put("network", "none"); put("cpus", 4) }, next)
    }

    @Test
    fun unpricedUsageAndResetBoundaries() {
        assertEquals("—", pricedCell(CostRow(costE7 = 0, unpricedInputTokens = 1)))
        assertEquals("—", pricedCell(CostRow(costE7 = 0, estimatedCostE7 = 1)))
        assertEquals("$0.01", pricedCell(CostRow(costE7 = 1)))
        assertEquals(3_600_010L, windowHoldEnd(UsageWindow("claude_code", "five_hour", 100.0, observedAt = 10L)))
        assertEquals(691_200_010L, windowHoldEnd(UsageWindow("claude_code", "five_hour", 100.0, 999_999_999L, 10L)))
        assertNull(windowHoldEnd(UsageWindow("claude_code", "five_hour", 99.9, observedAt = 10L)))
    }
}
