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

fun scheduleWords(schedule: RoutineSchedule): String = when (schedule.kind) {
    "daily" -> "Every day at ${schedule.at}"
    "weekdays" -> {
        val days = ordered(schedule.days)
        val words = when {
            days.size == 7 -> "day"
            days == workDays -> "weekday"
            days == listOf("sat", "sun") -> "Saturday and Sunday"
            else -> nameList(days.map { weekdayWords.getValue(it) })
        }
        "Every $words at ${schedule.at}"
    }
    "every_hours" -> if (schedule.hours == 1) "Every hour" else "Every ${schedule.hours} hours"
    else -> schedule.kind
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
) {
    fun wire() = buildJsonObject {
        put("kind", kind)
        if (kind == "every_hours") {
            put("hours", hours.trim().toInt())
        } else {
            put("at", at)
            if (kind == "weekdays") putJsonArray("days") { ordered(days).forEach { add(it) } }
        }
    }

    fun problem(): String? = when {
        kind != "every_hours" && !Regex("([01]\\d|2[0-3]):[0-5]\\d").matches(at) -> "\"$at\" is not a time like 09:00."
        kind == "weekdays" && days.isEmpty() -> "Choose at least one day."
        kind == "every_hours" && (!Regex("\\d+").matches(hours.trim()) || hours.trim().toIntOrNull() !in 1..24) ->
            "Every 1 to 24 hours, as a whole number."
        kind !in listOf("daily", "weekdays", "every_hours") -> "Choose how often it runs."
        else -> null
    }
}

fun RoutineSchedule.draft() = ScheduleDraft(kind, at ?: "09:00", if (kind == "weekdays") ordered(days) else workDays, hours?.toString() ?: "4")
