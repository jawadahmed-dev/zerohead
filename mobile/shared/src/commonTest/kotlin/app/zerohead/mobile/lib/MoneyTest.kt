package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.CostRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MoneyTest {
    @Test
    fun aCostIsNeverShownAsLessThanItWas() {
        assertEquals("$0.01", money(1_000))
        assertEquals("$0.00", money(0))
        assertEquals("$12.50", money(125_000_000))
        assertEquals("$1,234,567.89", money(12_345_678_900_000))
        assertEquals("-$0.01", money(-1))
        assertEquals("Less than $0.01 remaining", remainingBudget(99_999))
        assertEquals("$0.01 remaining", remainingBudget(199_999))
    }

    @Test
    fun whatIsTypedIsExact() {
        assertEquals(125_000_000, assertIs<Dollars.Ok>(parseDollars(" 12.50 ")).e7)
        assertEquals(1, assertIs<Dollars.Ok>(parseDollars("0.0000001")).e7)
        for (wrong in listOf("", "-1", "1,000", "$5", "1.", "0.00000001", "99999999999999999999")) assertIs<Dollars.Wrong>(parseDollars(wrong), wrong)
        assertEquals("12.5", plainDollars(125_000_000))
        assertEquals("25", plainDollars(250_000_000))
    }

    @Test
    fun aBudget() {
        val budget = Budget("b", "company", limitE7 = 1_000, warnPercent = 80, hardStop = true, reservationE7 = 100)
        assertEquals(BudgetLevel.OK, budgetStatus(budget, 799).level)
        assertEquals(BudgetLevel.WARNING, budgetStatus(budget, 800).level)
        assertTrue(budgetStatus(budget, 901).blocksNewRuns)
        assertEquals(99, budgetStatus(budget, 999).percent)
        assertEquals(BudgetLevel.OVER, budgetStatus(budget, 1_000).level)
    }

    @Test
    fun anUnknownPriceIsNotNothing() {
        val totals = totalCosts(listOf(CostRow("a", costE7 = 5, estimatedCostE7 = 2), CostRow("b", costE7 = 0, unpricedInputTokens = 9)))
        assertEquals(7, totals.countedE7)
        assertTrue(totals.hasUnpriced && totals.hasEstimated)
    }
}
