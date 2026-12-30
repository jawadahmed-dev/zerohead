package app.zerohead.mobile.lib

import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/* Counts, names and times in words, as `web/src/lib/{agentsState,harness,format,whatHappened}.ts` say them. */

private val NUMBER_WORDS = listOf(
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
)

/** "three" up to twelve, then digits. */
fun countWord(n: Int): String = NUMBER_WORDS.getOrNull(n) ?: n.toString()

fun capitalize(text: String): String = text.replaceFirstChar(Char::titlecase)

/** "Ada", "Ada and Bo", "Ada, Bo and Cy". */
fun nameList(names: List<String>): String =
    if (names.size <= 1) names.firstOrNull().orEmpty() else names.dropLast(1).joinToString(", ") + " and " + names.last()

/** With a full stop unless it already ends a sentence. */
fun asSentence(text: String): String = text.trim().let { if (it.lastOrNull() in setOf('.', '!', '?', '…')) it else "$it." }

/** The day of this phone. Tests name another zone. */
val here: TimeZone get() = TimeZoneContext.System.currentTimeZone()

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

private fun at(ms: Long, zone: TimeZone) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)

private fun two(n: Int) = n.toString().padStart(2, '0')

/** "15:20", with the day in front when it is not today: "3 Dec 15:20". */
fun clockTime(ms: Long, now: Long, zone: TimeZone = here): String {
    val then = at(ms, zone)
    val time = "${two(then.hour)}:${two(then.minute)}"
    return if (then.date == at(now, zone).date) time else "${then.day} ${MONTHS[then.month.ordinal].take(3)} $time"
}

private val DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/** "9:41", "tomorrow, 9:41", "Monday, 10:02" within a week, then "12 December, 10:02". For a moment that is meant to be waited for. */
fun pointWords(ms: Long, now: Long, zone: TimeZone = here): String {
    val then = at(ms, zone)
    val today = at(now, zone).date
    val time = "${then.hour}:${two(then.minute)}"
    val away = then.date.toEpochDays() - today.toEpochDays()
    val day = when {
        away == 0L -> return time
        away == 1L -> "tomorrow"
        away == -1L -> "yesterday"
        away in -6L..6L -> DAYS[then.dayOfWeek.ordinal]
        else -> "${then.day} ${MONTHS[then.month.ordinal]}" + if (then.year == today.year) "" else " ${then.year}"
    }
    return "$day, $time"
}

/** The month of a budget, which begins and ends at 00:00 UTC. */
fun monthName(ms: Long): String = MONTHS[at(ms, TimeZone.UTC).month.ordinal]

/** The first moment of the UTC month that [ms] is in, or of one [offset] months later. */
fun utcMonthStart(ms: Long, offset: Int = 0): Long {
    val then = at(ms, TimeZone.UTC)
    val month = then.year * 12 + then.month.ordinal + offset
    return kotlinx.datetime.LocalDate(month.floorDiv(12), month.mod(12) + 1, 1).toEpochDays() * 86_400_000L
}

/** "12 December", as the day is in this zone. */
fun dayAndMonth(ms: Long, zone: TimeZone): String = at(ms, zone).let { "${it.day} ${MONTHS[it.month.ordinal]}" }

/** "1 January", of a UTC day. */
fun utcDay(ms: Long): String = dayAndMonth(ms, TimeZone.UTC)

private fun minutesFrom(from: Long, to: Long) = maxOf(0, (to - from) / 60_000)

/** "3 min", "1 h 5 min": how long something has gone on. */
fun shortDuration(from: Long, to: Long): String {
    val min = minutesFrom(from, to)
    return when {
        min < 1 -> "Just started"
        min < 60 -> "$min min"
        min % 60 == 0L -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }
}

/** "4 minutes ago", "1 hour ago", "3 days ago", for sentences. */
fun agoWords(ms: Long, now: Long): String {
    val min = minutesFrom(ms, now)
    fun plural(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    return when {
        min < 1 -> "just now"
        min < 60 -> plural(min, "minute")
        min < 24 * 60 -> plural(min / 60, "hour")
        else -> plural(min / (24 * 60), "day")
    }
}

/** "5m ago", for the lists of Settings and the computers (`formatRelativeTime`). */
fun relativeTime(ms: Long?, now: Long): String {
    if (ms == null || ms == 0L) return "Never"
    val seconds = kotlin.math.abs(now - ms) / 1000
    return when {
        seconds < 5 -> "just now"
        seconds < 60 -> "${seconds}s ago"
        seconds < 3600 -> "${seconds / 60}m ago"
        seconds < 86_400 -> "${seconds / 3600}h ago"
        seconds < 30 * 86_400 -> "${seconds / 86_400}d ago"
        else -> at(ms, here).let { "${it.day} ${MONTHS[it.month.ordinal].take(3)} ${it.year}" }
    }
}

val ADAPTER_LABELS = mapOf(
    "claude_code" to "Claude Code", "codex" to "Codex", "opencode" to "OpenCode", "cursor" to "Cursor", "pi" to "Pi",
    "antigravity" to "Antigravity", "http" to "HTTP", "process" to "Process",
    "acp_gemini" to "Gemini CLI", "acp_grok" to "Grok Build", "acp_copilot" to "GitHub Copilot", "acp_goose" to "goose",
    "acp_qwen" to "Qwen Code", "acp_kimi" to "Kimi Code", "acp_vibe" to "Mistral Vibe", OTHER_PROGRAM to "Another program",
)

fun adapterLabel(adapter: String): String = ADAPTER_LABELS[adapter] ?: adapter

/** The runner's "exited with code 1: <the last lines of its output>". */
private val FROM_OUTPUT = Regex("^(exited with code -?\\d+|killed by a signal|the agent exited before it finished): ([\\s\\S]+)$")

/** One line of why a run failed: the program's own first line, or else zerohead's sentence. */
fun errorFirst(error: String?): String {
    val clean = error?.trim().orEmpty()
    if (clean.isEmpty()) return ""
    val output = FROM_OUTPUT.find(clean) ?: return capitalize(asSentence(clean.replace(Regex("\\s+"), " ")))
    return output.groupValues[2].lines().firstOrNull { it.isNotBlank() }?.trim() ?: "${capitalize(output.groupValues[1])}."
}
