package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.CostRow

/* Exact money, as `web/src/lib/{money,governance}.ts`: whole units of $0.0000001, never a float. */

const val E7_PER_DOLLAR = 10_000_000L
private const val E7_PER_CENT = E7_PER_DOLLAR / 100
private const val MAX_DECIMALS = 7

/** The largest whole number the computer's own counting keeps exactly. */
private const val MAX_E7 = 9_007_199_254_740_991

/** Said beside a total, because the rounding below makes single costs add up to more than it. */
const val ROUNDED_UP = "Each cost is rounded up to the cent, so single tasks can add up to a little more than this total."

/**
 * "$12.50", "$1,234,567.90": rounded up to the next cent, so a cost is never shown as less than it
 * was. $0.0001 is "$0.01" and never "$0.00".
 */
fun money(e7: Long): String {
    val abs = if (e7 < 0) -e7 else e7
    val cents = (abs + E7_PER_CENT - 1) / E7_PER_CENT
    val whole = (cents / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return "${if (e7 < 0) "-" else ""}$$whole.${(cents % 100).toString().padStart(2, '0')}"
}

/** Costs round up, so what is left rounds down: never a cent more than there is. */
fun remainingBudget(e7: Long): String =
    if (e7 in 1 until E7_PER_CENT) "Less than $0.01 remaining" else "${money(e7 - e7 % E7_PER_CENT)} remaining"

/** What was typed as dollars, or what is wrong with it. */
sealed interface Dollars {
    data class Ok(val e7: Long) : Dollars
    data class Wrong(val why: String) : Dollars
}

/** Only a plain number: digits, and after a dot one to seven more. */
fun parseDollars(input: String): Dollars {
    val text = input.trim()
    if (text.isEmpty()) return Dollars.Wrong("Enter an amount in dollars, like 25 or 12.50.")
    if (text.startsWith("-")) return Dollars.Wrong("The amount cannot be negative.")
    if (!Regex("^[0-9]+(\\.[0-9]+)?$").matches(text)) {
        return Dollars.Wrong("Use only digits and one decimal point, like 25 or 12.50. Leave out $, commas and spaces.")
    }
    val fraction = text.substringAfter('.', "")
    if (fraction.length > MAX_DECIMALS) return Dollars.Wrong("Use at most $MAX_DECIMALS decimal places (the smallest unit is $0.0000001).")
    val whole = text.substringBefore('.').toLongOrNull()?.takeIf { it <= MAX_E7 / E7_PER_DOLLAR }
    val e7 = whole?.let { it * E7_PER_DOLLAR + fraction.padEnd(MAX_DECIMALS, '0').toLong() }
    return if (e7 == null || e7 > MAX_E7) Dollars.Wrong("That amount is too large.") else Dollars.Ok(e7)
}

/** "12.5", "25": the exact amount as text that can be changed and read again. */
fun plainDollars(e7: Long): String {
    if (e7 < 0) return ""
    val decimals = (e7 % E7_PER_DOLLAR).toString().padStart(MAX_DECIMALS, '0').trimEnd('0')
    return "${e7 / E7_PER_DOLLAR}" + if (decimals.isEmpty()) "" else ".$decimals"
}

/** What was spent. Usage with no known price is said, and never counted as nothing. */
class CostTotals(val pricedE7: Long, val estimatedE7: Long, val hasUnpriced: Boolean) {
    /** What budgets count. */
    val countedE7: Long get() = pricedE7 + estimatedE7
    val hasEstimated: Boolean get() = estimatedE7 > 0
}

fun totalCosts(rows: List<CostRow>) = CostTotals(
    rows.sumOf { it.costE7 }, rows.sumOf { it.estimatedCostE7 }, rows.any { it.unpricedInputTokens > 0 || it.unpricedOutputTokens > 0 },
)

enum class BudgetLevel { OK, WARNING, OVER }

class BudgetStatus(
    /** Rounded down, and above 100 when more was spent. */
    val percent: Int,
    val level: BudgetLevel,
    /** Under the limit, but what is held back for a run would pass it, so no run starts. */
    val blocksNewRuns: Boolean,
    val remainingE7: Long,
)

private fun wholePercent(spent: Long, limit: Long): Int {
    if (limit == 0L) return if (spent > 0) 100 else 0
    if (spent <= Long.MAX_VALUE / 100) return (spent * 100 / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    // Even when the total is too large to multiply, compare the remainder to
    // each whole percentage of the limit, rounded up to the next unit.
    val times = spent / limit
    if (times > Int.MAX_VALUE / 100) return Int.MAX_VALUE
    val rest = spent % limit
    val part = (99 downTo 0).first { p -> rest >= limit / 100 * p + (limit % 100 * p + 99) / 100 }
    return (times * 100 + part).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

fun budgetStatus(budget: Budget, spentE7: Long): BudgetStatus {
    val spent = maxOf(0, spentE7)
    val limit = maxOf(0, budget.limitE7)
    val percent = wholePercent(spent, limit)
    val over = spent >= limit
    val warned = percent >= budget.warnPercent
    return BudgetStatus(
        percent,
        if (over) BudgetLevel.OVER else if (warned) BudgetLevel.WARNING else BudgetLevel.OK,
        budget.hardStop && !over && budget.reservationE7 > limit - spent,
        if (over) 0 else limit - spent,
    )
}
