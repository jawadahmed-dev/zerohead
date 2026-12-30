package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import app.zerohead.mobile.model.Task
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Instant

val weekdayWords = linkedMapOf("mon" to "Mon", "tue" to "Tue", "wed" to "Wed", "thu" to "Thu", "fri" to "Fri", "sat" to "Sat", "sun" to "Sun")
private val workDays = weekdayWords.keys.take(5)
private fun ordered(days: List<String>) = weekdayWords.keys.filter { it in days }

val routineIntervals = listOf(1, 2, 3, 4, 6, 8, 12)
private val clock = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private fun minutes(time: String) = time.takeIf(clock::matches)?.let { it.take(2).toInt() * 60 + it.takeLast(2).toInt() }
private fun hhmm(minutes: Int) = "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

private fun RoutineSchedule.spacing(): Int? {
    val points = times.map { minutes(it) ?: return null }
    val gap = points.zipWithNext { a, b -> b - a }.distinct().singleOrNull() ?: return null
    return (gap / 60).takeIf { gap > 0 && gap % 60 == 0 }
}

fun scheduleWords(schedule: RoutineSchedule): String {
    if (schedule.kind == "every_hours") return if (schedule.hours == 1) "Every hour" else "Every ${schedule.hours} hours"
    if (schedule.kind !in listOf("daily", "weekdays")) return schedule.kind
    val days = ordered(schedule.days)
    val words = when {
        schedule.kind == "daily" || days.size == 7 -> "day"
        days == workDays -> "weekday"
        days == listOf("sat", "sun") -> "Saturday and Sunday"
        else -> nameList(days.map { weekdayWords.getValue(it) })
    }
    val hours = schedule.spacing() ?: return "Every $words at ${schedule.times.joinToString(", ")}"
    val every = if (hours == 1) "Every hour" else "Every $hours hours"
    return "$every from ${schedule.at} to ${schedule.also.last()}" + if (words == "day") "" else ", every $words"
}

fun dueWords(at: Long, zone: String, now: Long): String {
    val zoneHere = runCatching { TimeZoneContext.System.get(zone) }.getOrNull()
    val date = Instant.fromEpochMilliseconds(at).toLocalDateTime(zoneHere ?: TimeZone.UTC)
    val day = if (at - now >= 6 * 86_400_000L) {
        "${date.day} ${date.month.name.take(3).lowercase().replaceFirstChar(Char::titlecase)}"
    } else weekdayWords.values.elementAt(date.dayOfWeek.ordinal)
    val time = "${date.hour.toString().padStart(2, '0')}:${date.minute.toString().padStart(2, '0')}"
    return "$day $time" + if (zoneHere == null) " UTC" else ""
}

fun nextWords(routine: Routine, now: Long): String = when {
    routine.paused -> "paused"
    routine.nextDueAt == null -> "not due"
    else -> "next ${dueWords(routine.nextDueAt, routine.timeZone, now)}"
}

/** While the last task it made waits for the owner in review: its ID, and that the routine waits for him. */
fun waitsForOwner(routine: Routine, tasks: List<Task>): Pair<String, String>? {
    val open = tasks.firstOrNull { it.id == routine.openTaskId } ?: return null
    if (routine.paused || open.status != "in_review") return null
    val zone = runCatching { TimeZoneContext.System.get(routine.timeZone) }.getOrDefault(TimeZone.UTC)
    return open.id to "Waits until you close the task of ${dayAndMonth(open.createdAt, zone)}."
}

fun routineLine(routine: Routine, agent: String, now: Long): String =
    "${scheduleWords(routine.schedule)} (${routine.timeZone}) · $agent · ${nextWords(routine, now)}"

fun visibleRoutines(list: List<Routine>, show: String, agent: String, order: String): List<Routine> {
    val filtered = list.filter { (show == "all" || (show == "paused") == it.paused) && (agent.isEmpty() || agent == it.agentId) }
    return if (order == "due") filtered.sortedBy { it.nextDueAt ?: Long.MAX_VALUE } else filtered
}

data class ScheduleDraft(
    val kind: String = "weekdays",
    val at: String = "09:00",
    val days: List<String> = workDays,
    val hours: String = "4",
    val mode: String = "once",
    val until: String = "18:00",
    val interval: Int = 2,
    val also: List<String> = emptyList(),
) {
    /** The range is just a way to fill the list. Never send its upper bound or interval. */
    fun times(): List<String> {
        if (mode == "choose") return listOf(at) + also
        if (mode != "range") return listOf(at)
        val from = minutes(at) ?: return emptyList()
        val end = minutes(until) ?: return emptyList()
        return (from..end step interval * 60).map(::hhmm)
    }

    fun preview(): String {
        val times = times()
        val count = times.size * if (kind == "daily") 7 else ordered(days).size
        return times.joinToString(", ") + " · $count ${if (count == 1) "run" else "runs"} a week"
    }

    fun wire() = buildJsonObject {
        put("kind", kind)
        if (kind == "every_hours") {
            put("hours", hours.trim().toInt())
        } else {
            put("at", at)
            val later = times().drop(1)
            if (later.isNotEmpty()) putJsonArray("also") { later.forEach { add(it) } }
            if (kind == "weekdays") putJsonArray("days") { ordered(days).forEach { add(it) } }
        }
    }

    fun problem(): String? = when {
        kind != "every_hours" && minutes(at) == null -> "\"$at\" is not a time like 09:00."
        kind == "weekdays" && days.isEmpty() -> "Choose at least one day."
        kind == "every_hours" && (!Regex("\\d+").matches(hours.trim()) || hours.trim().toIntOrNull() !in 1..24) ->
            "Every 1 to 24 hours, as a whole number."
        kind !in listOf("daily", "weekdays", "every_hours") -> "Choose how often it runs."
        kind == "every_hours" -> null
        mode == "range" && minutes(until) == null -> "Enter the end time like 18:00."
        mode == "range" && until <= at -> "Choose an end time after the start time."
        mode == "range" && interval !in routineIntervals -> "Choose how many hours apart."
        else -> timeProblem(times())
    }
}

internal fun timeProblem(times: List<String>): String? {
    if (times.size !in 1..24) return "Choose up to 24 times a day."
    val points = times.map { minutes(it) ?: return "Enter each time like 09:00." }
    if ((points + (points.first() + 1440)).zipWithNext().any { (a, b) -> b - a < 60 }) {
        return "Choose times in order, at least an hour apart, even across midnight."
    }
    return null
}

fun RoutineSchedule.draft(): ScheduleDraft {
    val gap = spacing()?.takeIf { it in routineIntervals }
    return ScheduleDraft(
        kind, at ?: "09:00", if (kind == "weekdays") ordered(days) else workDays, hours?.toString() ?: "4",
        mode = if (also.isEmpty()) "once" else if (gap != null) "range" else "choose",
        until = also.lastOrNull() ?: "18:00", interval = gap ?: 2, also = also,
    )
}
