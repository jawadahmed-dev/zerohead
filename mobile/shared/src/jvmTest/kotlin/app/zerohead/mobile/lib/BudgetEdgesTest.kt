package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Budget
import kotlin.test.*

class BudgetEdgesTest {
    private val budget = Budget("b-1", "company", limitE7 = 100_000_000, reservationE7 = 5_000_000)

    @Test
    fun wholePercentagesDoNotLoseOneToRounding() {
        for (p in 0..250) assertEquals(p, budgetStatus(budget, p * 1_000_000L).percent)
        val big = budget.copy(limitE7 = Long.MAX_VALUE)
        assertEquals(99, budgetStatus(big, Long.MAX_VALUE - 1).percent)
        assertTrue(budgetStatus(big, Long.MAX_VALUE - 1).blocksNewRuns)
        assertEquals(100, budgetStatus(big, Long.MAX_VALUE).percent)
        assertEquals(0, budgetStatus(budget.copy(limitE7 = 0), 0).percent)
        assertEquals(100, budgetStatus(budget.copy(limitE7 = 0), 1).percent)
    }

    @Test
    fun aReservationThatStillFitsDoesNotHoldARun() {
        assertEquals(79, budgetStatus(budget, 79_999_999).percent)
        assertEquals(BudgetLevel.WARNING, budgetStatus(budget, 80_000_000).level)
        assertFalse(budgetStatus(budget, 95_000_000).blocksNewRuns)
        val short = budgetStatus(budget, 95_000_001)
        assertTrue(short.blocksNewRuns)
        assertEquals(4_999_999L, short.remainingE7)
        assertFalse(budgetStatus(budget.copy(hardStop = false), 99_000_000).blocksNewRuns)
        assertFalse(budgetStatus(budget.copy(reservationE7 = 0), 99_999_999).blocksNewRuns)
        val over = budgetStatus(budget, 100_000_000)
        assertEquals(BudgetLevel.OVER, over.level)
        assertFalse(over.blocksNewRuns)
        assertEquals(0L, over.remainingE7)
    }
}
