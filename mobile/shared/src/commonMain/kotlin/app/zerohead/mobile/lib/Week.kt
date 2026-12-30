package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/*
 * A port of `web/src/lib/week.ts`: the regular work of the next days. A routine is worked out in its
 * own time zone, as the computer does it, and shown on the days and at the times of this phone.
 */

private const val HOUR = 3_600_000L

private fun moment(ms: Long, zone: TimeZone) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)

/**
 * When a clock schedule is due from [from] until before [to]. In the hour that is skipped in spring it
 * is one hour later, and in the one that comes twice in autumn it is the first.
 */
fun dueBetween(schedule: RoutineSchedule, zone: String, from: Long, to: Long): List<Long> {
    val there = runCatching { TimeZoneContext.System.get(zone) }.getOrNull() ?: TimeZone.UTC
    val times = schedule.times.map { runCatching { LocalTime.parse(it) }.getOrNull() ?: return emptyList() }
    val days = if (schedule.kind == "weekdays") schedule.days else weekdayWords.keys.toList()
    val last = moment(to, there).date
    // As in next_due, keep the first if a clock change puts two times less than an hour apart.
    var previous: Long? = null
    val first = moment(from, there).date.plus(-1, DateTimeUnit.DAY)
    return generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= last }
        .filter { weekdayWords.keys.elementAt(it.dayOfWeek.ordinal) in days }
        .flatMap { date -> times.map { LocalDateTime(date, it).toInstant(there, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds() }.sorted() }
        .filter { at ->
            if (previous?.let { at - it < HOUR } == true) false else { previous = at; true }
        }
        .filter { it in from until to }.toList()
}

/** What became of a time that passed today. */
enum class PastDue(val words: String) { MADE("Done"), OPEN("Not finished yet"), SKIPPED("Left out this time") }

/** [at] is when it is due. For one that comes every few [hours], the first of that day. */
data class WeekItem(val routine: Routine, val at: Long, val hours: Int? = null, val past: PastDue? = null)

data class WeekDay(val date: LocalDate, val items: List<WeekItem>)

/** How late the computer may still make the task of a due time. */
private const val LATE = 16 * 60_000L

/**
 * Seven days from today. Of what was due earlier today only that is shown of which the computer kept
 * a record, because a time that passed says nothing about what was done.
 */
fun weekOf(routines: List<Routine>, now: Long, zone: TimeZone = here): List<WeekDay> {
    val today = moment(now, zone).date
    return List(7) { i ->
        val date = today.plus(i, DateTimeUnit.DAY)
        val start = date.atStartOfDayIn(zone).toEpochMilliseconds()
        val end = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        val items = routines.flatMap { routine ->
            if (routine.schedule.kind == "every_hours") listOfNotNull(everyFewHours(routine, start, end))
            else dueBetween(routine.schedule, routine.timeZone, start, end).mapNotNull { at ->
                if (at >= now) WeekItem(routine, at) else pastOf(routine, at)?.let { WeekItem(routine, at, past = it) }
            }
        }
        WeekDay(date, items.sortedWith(compareBy({ it.at }, { it.routine.title })))
    }
}

private fun everyFewHours(routine: Routine, start: Long, end: Long): WeekItem? {
    val hours = routine.schedule.hours?.takeIf { it > 0 } ?: return null
    // While it is paused nobody knows when it would go on.
    val next = routine.nextDueAt?.takeIf { !routine.paused && it < end } ?: return null
    val step = hours * HOUR
    val at = if (next >= start) next else next + (start - next + step - 1) / step * step
    return if (at < end) WeekItem(routine, at, hours) else null
}

private fun pastOf(routine: Routine, at: Long): PastDue? {
    val last = routine.lastAt
    if (last == null || last < at || last > at + LATE || routine.lastOutcome == null) return null
    return if (routine.lastOutcome != "created") PastDue.SKIPPED else if (routine.openTaskId != null) PastDue.OPEN else PastDue.MADE
}

/** "Today at 16:00", "Tomorrow at 08:30", "Friday at 09:00", "12 January at 09:00", on this phone. */
fun dayAndTime(at: Long, now: Long, zone: TimeZone = here): String {
    val then = moment(at, zone)
    val day = when (moment(now, zone).date.daysUntil(then.date)) {
        0 -> "Today"
        1 -> "Tomorrow"
        in 2..6 -> then.dayOfWeek.name.lowercase().replaceFirstChar(Char::titlecase)
        else -> "${then.day} ${then.month.name.lowercase().replaceFirstChar(Char::titlecase)}"
    }
    return "$day at ${clockTime(at, at, zone)}"
}
