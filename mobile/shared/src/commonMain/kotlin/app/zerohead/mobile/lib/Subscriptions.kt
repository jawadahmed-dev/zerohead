package app.zerohead.mobile.lib

import app.zerohead.mobile.model.UsageWindow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.floor
import kotlin.time.Instant

/* A port of `windowsLeft` in `web/src/lib/governance.ts`. */

/** [left] is a whole percent, never more than what is there. */
data class WindowLeft(val left: Int, val until: String)

data class SubscriptionLeft(val adapter: String, val name: String, val windows: List<WindowLeft>)

/** "14:00", or the day when it is further away. */
private fun untilWords(ms: Long, now: Long, zone: TimeZone): String =
    if (ms - now < 20 * 3_600_000L) clockTime(ms, ms, zone)
    else Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).dayOfWeek.name.lowercase().replaceFirstChar(Char::titlecase)

/** Every window of each subscription that is still running, the one that ends first in front. After its time nobody knows. */
fun windowsLeft(windows: List<UsageWindow>, now: Long, zone: TimeZone = here): List<SubscriptionLeft> =
    windows.filter { (it.resetsAt ?: 0) > now }.groupBy { it.adapter }.toList().sortedBy { it.first }.map { (adapter, list) ->
        // The subscription's name, and not the program's.
        val name = when (adapter) {
            "claude_code" -> "Claude"
            "codex" -> "ChatGPT"
            else -> adapterLabel(adapter)
        }
        SubscriptionLeft(adapter, name, list.sortedBy { it.resetsAt }.map { WindowLeft(floor(100 - it.usedPercent).toInt().coerceIn(0, 100), untilWords(it.resetsAt!!, now, zone)) })
    }
