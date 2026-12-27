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
        see("needs you")
        press("More")
        press("Spending")
        see("Company, this month")
    }

    @Test fun budgets() = everyLook("spending-budgets", answers) { spending() }
    @Test fun costs() = everyLook("spending-costs", answers) { spending(); press("Costs"); see("Priced total") }
    @Test fun usage() = everyLook("spending-usage", answers) { spending(); press("Usage"); see("Five-hour window") }
    @Test fun budgetEditor() = everyLook("spending-company-budget", answers) { spending(); scrollTo("Change budget"); press("Change budget"); see("Monthly limit (dollars)") }

    @Test
    fun aFullWindowRequiresConfirmationAndClearsOnce() = openApp(answers) {
        spending()
        press("Usage")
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
        scrollTo("Change budget")
        press("Change budget")
        type("Monthly limit (dollars)", "24.5000001")
        press("Save budget")
        val patch = sent("budgets.set")
        assertEquals("245000001", patch.word("limit_e7"))
        assertEquals("company", patch.word("scope"))
        assertFalse("agent_id" in patch)
    }
}
