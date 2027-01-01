package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.fell
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/* Today on a phone is one path through the days: what is planned, now, and what was done. */

/** What ended on one day, newest first. */
class FeedDay(val date: LocalDate, val title: String, val runs: List<Run>)

private fun dayOf(ms: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date

private fun LocalDate.weekday() = dayOfWeek.name.lowercase().replaceFirstChar(Char::titlecase)

private fun LocalDate.inMonth() = "$day ${month.name.lowercase().replaceFirstChar(Char::titlecase)}"

/** "Friday". */
fun weekdayOf(ms: Long, zone: TimeZone = here): String = dayOf(ms, zone).weekday()

/**
 * Work that ended, by day. One task is told once a day, by its last run. An answer in a chat is told
 * in that chat, so here only one that failed is. [carded] are shown as something that needs the owner.
 */
fun feedDays(runs: List<Run>, carded: Set<String>, task: (String?) -> Task?, now: Long, zone: TimeZone = here): List<FeedDay> {
    val today = dayOf(now, zone)
    return runs.filter { run ->
        run.finishedAt != null && run.status != "running" && run.status != "queued" && run.id !in carded &&
            (runIs(run, task(run.taskId)) == RunIs.WORK || runIs(run, task(run.taskId)) == RunIs.TALK && run.fell)
    }.sortedByDescending { it.finishedAt }.groupBy { dayOf(it.finishedAt!!, zone) }.map { (date, those) ->
        val title = when (today.toEpochDays() - date.toEpochDays()) {
            0L -> "Earlier today"
            1L -> "Yesterday"
            in 2L..6L -> date.weekday()
            else -> date.inMonth() + if (date.year == today.year) "" else " ${date.year}"
        }
        FeedDay(date, title, those.distinctBy { it.taskId ?: it.id })
    }
}

/** A routine at its next time. [at] is said as on a clock for today, and as a day after that. */
class Planned(val routine: Routine, val at: String, val today: Boolean)

/** The furthest first, because the path comes down from there. */
fun planned(routines: List<Routine>, now: Long, zone: TimeZone = here, most: Int = 6): List<Planned> {
    val today = dayOf(now, zone)
    return routines.filter { !it.paused && (it.nextDueAt ?: 0) > now }.sortedBy { it.nextDueAt }.take(most).map { routine ->
        val date = dayOf(routine.nextDueAt!!, zone)
        val away = date.toEpochDays() - today.toEpochDays()
        val words = if (away == 0L) clockTime(routine.nextDueAt, now, zone) else if (away < 7) date.weekday().take(3) else "${date.day} ${date.inMonth().substringAfter(' ').take(3)}"
        Planned(routine, words, away == 0L)
    }.asReversed()
}
