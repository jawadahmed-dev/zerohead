package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MobileSpendingScreensTest {
    private val companyBudget = """{"id":"b1","scope":"company","limit_e7":2000000000,"warn_percent":80,"hard_stop":true,"reservation_e7":5000000}"""
    private val answers = ANSWERS + mapOf(
        "budgets.incidents" to """{"incidents":[]}""",
        "budgets.set" to """{"budget":$companyBudget}""",
        "budgets.delete" to "{}",
        "usage.windows" to """{"windows":[{"adapter":"claude_code","label":"five_hour","used_pct":100,"resets_at":${NOW + 3600000},"observed_at":$NOW}]}""",
        "usage.clear" to """{"windows":[]}""",
        "fallback.cooldowns" to """{"cooldowns":[]}""",
        "costs.summary" to """{"rows":[{"agent_id":"a1","day":"2026-12-27","cost_e7":0,"estimated_cost_e7":0,"unpriced_input_tokens":1200,"unpriced_output_tokens":100}]}""",
    )

    private fun TestPhone.spending() {
        see("need you")
        press("More")
        press("Spending")
        see("Spending")
        see("$200.00")
    }

    /** Two with a price, one of them with a budget, and one whose price nobody knows. */
    private val month = answers + mapOf(
        "budgets.list" to """{"budgets":[$companyBudget,{"id":"b2","scope":"agent","agent_id":"a1","limit_e7":600000000,"warn_percent":80,"hard_stop":true,"reservation_e7":5000000}]}""",
        "costs.summary" to """{"rows":[{"agent_id":"a1","day":"2026-12-27","cost_e7":620000000,"estimated_cost_e7":20000000,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
            {"agent_id":"a2","day":"2026-12-26","cost_e7":118000000,"estimated_cost_e7":0,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
            {"agent_id":"a3","day":"2026-12-26","cost_e7":0,"estimated_cost_e7":0,"unpriced_input_tokens":1200,"unpriced_output_tokens":100}]}""",
        "budgets.incidents" to """{"incidents":[{"id":"x1","budget_scope":"agent","budget_agent_id":"a1","agent_id":"a1","kind":"stop","month":"2026-12","spend_e7":640000000,"limit_e7":600000000,"reservation_e7":5000000,"created_at":$NOW}]}""",
    )

    @Test fun theMonth() = everyLook("spending-month", month) { spending(); see("$75.80+"); see("No price"); assertFalse(has("$0.00")) }

    @Test
    fun theMonthPrinted() {
        for (look in TestLook.entries) openApp(month, look, chosen = mapOf("zerohead.design" to "photocopy")) {
            spending()
            picture("spending-month-photocopy-${look.file}")
            check("spending, photocopy, ${look.file}")
        }
    }

    @Test
    fun whatMayBeSpentStandsUnderIt() = everyLook("spending-budgets", month) {
        spending()
        scrollTo("Limit reached. No new run starts until you raise it or the month ends.")
        scrollTo("Warnings and stops, 1")
        press("Warnings and stops, 1")
        scrollTo("Ada's budget")
    }

    @Test
    fun aBudgetForOneBot() = openApp(month) {
        spending()
        scrollTo("Budget for one agent or team")
        press("Budget for one agent or team")
        picture("spending-budget-for")
        check("who gets a budget")
        press("Kit")
        type("Monthly limit (dollars)", "5")
        press("Set budget")
        assertEquals("a3", sent("budgets.set").word("agent_id"))
    }

    /** Usage whose price nobody knows is never nothing. */
    @Test
    fun withoutAnyPrice() = everyLook("spending-no-price", answers) { spending(); see("No price"); assertFalse(has("$0.00")) }

    @Test fun costs() = everyLook("spending-costs", month) { spending(); scrollTo("Day by day"); press("Day by day, and last month"); see("By agent"); scrollTo("27 December") }
    @Test fun usage() = everyLook("spending-usage", answers) { spending(); scrollTo("Subscriptions in full"); press("Subscriptions in full"); see("Five-hour window") }
    @Test fun budgetEditor() = everyLook("spending-company-budget", answers) { spending(); scrollTo("The whole company"); press("Change budget: The whole company"); see("Monthly limit (dollars)") }

    @Test
    fun aFullWindowRequiresConfirmationAndClearsOnce() = openApp(answers) {
        spending()
        scrollTo("Subscriptions in full")
        press("Subscriptions in full")
        scrollTo("Clear this limit")
        press("Clear this limit")
        assertFalse(computer.params("usage.clear").isNotEmpty())
        press("Confirm clear")
        val cleared = sent("usage.clear")
        assertEquals("claude_code", cleared.word("adapter"))
        assertEquals("five_hour", cleared.word("label"))
    }

    @Test
    fun companyBudgetUsesExactMoney() = openApp(answers) {
        spending()
        scrollTo("The whole company")
        press("Change budget: The whole company")
        type("Monthly limit (dollars)", "24.5000001")
        press("Save budget")
        val patch = sent("budgets.set")
        assertEquals("245000001", patch.word("limit_e7"))
        assertEquals("company", patch.word("scope"))
        assertFalse("agent_id" in patch)
    }
}
