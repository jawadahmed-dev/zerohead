package app.zerohead.mobile.lib

import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.UsageWindow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val DAY = 86_400_000L
private const val HOUR = 3_600_000L

fun spendingRange(period: String, now: Long): Pair<Long, Long> = when (period) {
    "last_month" -> utcMonthStart(now, -1) to utcMonthStart(now)
    "last_7_days" -> (now.floorDiv(DAY) * DAY).let { it - 6 * DAY to it + DAY }
    else -> utcMonthStart(now) to utcMonthStart(now, 1)
}

fun utcDate(millis: Long): String = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date.toString()

fun utcWords(millis: Long): String = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC)
    .toString().take(16).replace('T', ' ') + " UTC"

/** The time where the owner is, and in UTC as the subscriptions count it. */
fun resetWords(millis: Long, now: Long): String = "${pointWords(millis, now)} (${utcWords(millis)})"

fun countTokens(tokens: Long): String = tokens.toString().reversed().chunked(3).joinToString(",").reversed()

fun pricedCell(row: CostRow): String = if (row.costE7 == 0L &&
    (row.unpricedInputTokens > 0 || row.unpricedOutputTokens > 0 || row.estimatedCostE7 > 0)) "—" else money(row.costE7)

fun windowHoldEnd(window: UsageWindow): Long? = if (window.usedPercent < 100) null else
    minOf(window.resetsAt ?: window.observedAt + HOUR, window.observedAt + 8 * DAY)

fun windowLabel(label: String): String = when (label) {
    "five_hour" -> "Five-hour window"
    "seven_day" -> "Seven-day window"
    else -> label.replace('_', ' ')
}

fun cooldownReason(reason: String): String = when (reason) {
    "auth_expired" -> "Signed out"
    "quota_overloaded" -> "Rate-limited"
    "usage_window" -> "Usage window full"
    else -> reason.replace('_', ' ')
}
