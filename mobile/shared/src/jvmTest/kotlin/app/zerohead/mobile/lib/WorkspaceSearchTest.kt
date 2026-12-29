package app.zerohead.mobile.lib

import kotlin.test.*

class WorkspaceSearchTest {
    @Test
    fun aSearchDoesNotBecomeAnOperatorRequestJustBecauseItIsLong() {
        for (text in listOf("", "   ", "?", "budget?", "Q4 Launch Plan", "quarterly payroll archive for finance",
            "explain the failure", "why are agents", "the reason why are agents paused", "explaining our whole pricing page",
            "plan renewal dates this month", "/find all open tasks?")) assertFalse(asksOperator(text), text)
        for (text in listOf("why did Ada stop?", "who failed?", "why are three agents paused", "how much did we spend",
            "Summarize the failed runs today", "  pause every routine tonight  ", "Plan a new team")) assertTrue(asksOperator(text), text)
    }

    @Test
    fun matchesStayAboveZeroEvenFarIntoATitle() {
        for (before in listOf(299, 300, 5_000)) assertTrue(workspaceRank("x".repeat(before) + " payroll", "payroll") > 0)
        val title = "payroll " + "x".repeat(100_000) + " april"
        assertTrue(workspaceRank(title, "payroll") > 0)
        assertTrue(workspaceRank(title, "april payroll") > 0)
        assertTrue(workspaceRank("notes/pricing-page", "npp") > 0)
        assertTrue(workspaceRank("Pause all routines", "pro") > 0)
        assertEquals(0.0, workspaceRank("Pause all routines", "pue"))
        val scores = listOf(workspaceRank("Settings", "settings"), workspaceRank("Settings / General", "settings"),
            workspaceRank("Open settings", "settings"), workspaceRank("Settings / General", "general settings"),
            workspaceRank("Settings / General", "sg"))
        assertTrue(scores.zipWithNext().all { (a, b) -> a > b })
    }
}
