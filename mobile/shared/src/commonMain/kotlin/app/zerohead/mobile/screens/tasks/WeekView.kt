package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.PastDue
import app.zerohead.mobile.lib.WeekDay
import app.zerohead.mobile.lib.WeekItem
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.dayAndTime
import app.zerohead.mobile.lib.here as phoneZone
import app.zerohead.mobile.lib.scheduleWords
import app.zerohead.mobile.lib.weekOf
import app.zerohead.mobile.lib.weekdayWords
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.QuietHead
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.trail
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.work.NewRoutineSheet
import app.zerohead.mobile.screens.work.RoutineOpenRow
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.RunRoutineNow
import app.zerohead.mobile.screens.work.rememberRoutines
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** The schedule, with its zone when that has another clock than this phone. */
internal fun regular(routine: Routine) = scheduleWords(routine.schedule) +
    if (routine.schedule.kind != "every_hours" && routine.timeZone != phoneZone.id) " (${routine.timeZone.replace('_', ' ')} time)" else ""

/** What the owner does with something regular: adds one, or has one done now. Kept while the week is on the screen. */
@Stable
private class WeekDoing(private val here: Here, private val routines: Live<List<Routine>>, val work: Work) {
    var creating by mutableStateOf(false)
    var asking by mutableStateOf<Routine?>(null)
    private var made by mutableStateOf<Pair<String, Task>?>(null)

    fun turn(routine: Routine) = work.run {
        if (routine.paused) here.api.projects.resume(routine.id) else here.api.projects.pause(routine.id)
        routines.refresh()
    }

    @Composable
    fun Said() {
        made?.let { (who, task) ->
            Row(Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Note("$who has it now, as task ${task.number}.", Modifier.weight(1f, fill = !Zh.desk))
                TextLink("Open") { here.go(TaskRoute(task.id)) }
            }
        }
        Trouble(work.error)
    }

    @Composable
    fun Sheets() {
        asking?.let { routine ->
            RunRoutineNow(here, routine, { asking = null }) {
                made = here.all.nameOf(routine.agentId) to it
                routines.refresh()
            }
        }
        if (creating) NewRoutineSheet(here, onClose = { creating = false }) {
            routines.refresh()
            here.go(RoutineRoute(it.id))
        }
    }
}

@Composable
private fun rememberWeekDoing(here: Here, routines: Live<List<Routine>>): WeekDoing {
    val work = rememberWork()
    return remember(here, routines, work) { WeekDoing(here, routines, work) }
}

private const val NOTHING_REGULAR = "Nothing is regular yet. Your team can do something by itself, such as a look at the news every morning."

private fun List<Routine>.soonestFirst() = sortedWith(compareBy({ it.paused }, { it.nextDueAt ?: Long.MAX_VALUE }))

/** Every week on a phone: what the team does by itself on each of the next seven days. */
@Composable
internal fun WeekView(here: Here) {
    val routines = rememberRoutines(here)
    val doing = rememberWeekDoing(here, routines)
    val now = here.all.now
    Screen(here.onBack) {
        item {
            Text("Every week", Modifier.semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp)) { OutlineButton("Add something regular", icon = Lucide.Plus) { doing.creating = true } }
            doing.Said()
        }
        live(routines, "Loading.") { list ->
            if (list.isEmpty()) item { Note(NOTHING_REGULAR, Modifier.padding(top = 14.dp)) }
            else {
                val week = weekOf(list, now)
                items(week, key = { it.date.toString() }) { Stop(here, it, today = it === week[0]) }
                item { Text("Next up", Modifier.padding(top = 24.dp, bottom = 4.dp).semantics { heading() }, Zh.type.slip) }
                items(list.soonestFirst(), key = { it.id }) { routine -> Next(here, routine, now, !doing.work.busy, { doing.asking = routine }) { doing.turn(routine) } }
            }
        }
    }
    doing.Sheets()
}

/** The same in a window, unfolded in the list of tasks: the days along the dotted line, beside each other where there is room. */
@Composable
internal fun DeskWeek(here: Here) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val routines = rememberRoutines(here)
    val doing = rememberWeekDoing(here, routines)
    val now = here.all.now
    val wide = maxWidth >= 740.dp
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        doing.Said()
        Loaded(routines, "Loading.") { list ->
            if (list.isEmpty()) Note(NOTHING_REGULAR, Modifier.padding(top = 4.dp, bottom = 6.dp))
            else {
                val week = weekOf(list, now)
                // Seven columns need room for a word in each.
                if (wide) Row(Modifier.height(IntrinsicSize.Max)) { for (day in week) DayColumn(here, day, today = day === week[0], Modifier.weight(1f)) }
                else for (day in week) Stop(here, day, today = day === week[0])
                QuietHead("Next up", Modifier.padding(top = 20.dp, bottom = 6.dp))
                for (routine in list.soonestFirst()) key(routine.id) {
                    RoutineOpenRow(here, routine, wide, acts = listOf(
                        Act("Do it now", Lucide.Play) { doing.asking = routine },
                        Act(if (routine.paused) "Resume" else "Pause", if (routine.paused) Lucide.Repeat else Lucide.Moon, enabled = !doing.work.busy) { doing.turn(routine) },
                    ))
                }
            }
            PlainButton("Add something regular", Modifier.wider(9.dp).padding(top = 6.dp), icon = Lucide.Plus) { doing.creating = true }
        }
        doing.Sheets()
    }
}

/** One of the seven beside each other, hanging on the line that goes through all of them. */
@Composable
private fun DayColumn(here: Here, day: WeekDay, today: Boolean, modifier: Modifier) {
    val line = Zh.colors.fieldLine
    val ring = if (today) 18.dp else 13.dp
    Column(
        modifier.fillMaxHeight().drawBehind {
            val y = 12.dp.toPx()
            trail(Path().apply { moveTo(ring.toPx(), y); lineTo(size.width, y) }, line, dotted = true)
        }.padding(end = 10.dp),
    ) {
        Box(Modifier.height(24.dp), Alignment.CenterStart) { DayRing(today, ring) }
        Column(Modifier.padding(top = 4.dp, bottom = 4.dp).semantics(mergeDescendants = true) { heading() }) {
            Text(dayName(day), style = Zh.type.cardTitle)
            val words = listOfNotNull("Today".takeIf { today }, "Nothing".takeIf { day.items.isEmpty() })
            if (words.isNotEmpty()) Text(words.joinToString(", "), style = Zh.type.small, color = Zh.colors.textMuted)
        }
        for (item in day.items) DueCard(here, item)
    }
}

private fun dayName(day: WeekDay) = "${weekdayWords.values.elementAt(day.date.dayOfWeek.ordinal)} ${day.date.day}"

/** A day on the line. Today's is larger and in the colour of the text. */
@Composable
private fun DayRing(today: Boolean, size: Dp) =
    Box(Modifier.size(size).background(Zh.colors.page, CircleShape).border(if (today) 3.dp else 2.5.dp, if (today) Zh.colors.text else Zh.colors.fieldLine, CircleShape))

@Composable
private fun DueCard(here: Here, item: WeekItem) {
    val routine = item.routine
    val who = here.all.nameOf(routine.agentId)
    val (time, note) = dueWords(item)
    Column(
        Modifier.fillMaxWidth().press { here.go(RoutineRoute(routine.id)) }
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(who, time, routine.title, note).joinToString(", ") }.padding(vertical = 6.dp, horizontal = 2.dp),
        // The face reaches a little over its own place.
        Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            AgentFace(routine.agentId, who, mood = dueMood(item), size = 30.dp)
            Text(time, Modifier.weight(1f), Zh.type.small, Zh.colors.textSecondary)
            if (item.past == PastDue.MADE) Icon(Lucide.Check, size = 15.dp)
        }
        Text(routine.title, style = Zh.type.button)
        if (note != null) Note(note, color = Zh.colors.textSecondary)
    }
}

private fun dueMood(item: WeekItem) = if (item.routine.paused) Mood.SLEEP else if (item.past == PastDue.MADE) Mood.DONE else Mood.IDLE

/** When, and what became of it. */
private fun dueWords(item: WeekItem): Pair<String, String?> = when (item.hours) {
    null -> clockTime(item.at, item.at)
    1 -> "Every hour"
    else -> "Every ${item.hours} h"
} to if (item.routine.paused) "Paused" else item.past?.words

/** A day where there is one column: a stop on the way through the week, dotted because it is only planned. */
@Composable
private fun Stop(here: Here, day: WeekDay, today: Boolean) {
    val line = Zh.colors.fieldLine
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = 10.dp.toPx()
            drawLine(line, Offset(x, if (today) 24.dp.toPx() else 0f), Offset(x, size.height), 2.5.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.1f, 8.dp.toPx())))
        },
    ) {
        Box(Modifier.width(38.dp).padding(top = if (today) 14.dp else 18.dp, start = if (today) 0.dp else 3.5.dp)) {
            DayRing(today, if (today) 20.dp else 13.dp)
        }
        Column(Modifier.weight(1f).padding(bottom = if (day.items.isEmpty()) 0.dp else 8.dp)) {
            FlowRow(Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(dayName(day), Modifier.padding(top = 11.dp), Zh.type.label)
                val words = listOfNotNull("Today".takeIf { today }, "Nothing".takeIf { day.items.isEmpty() })
                if (words.isNotEmpty()) Text(words.joinToString(", "), Modifier.padding(top = 11.dp), Zh.type.small, Zh.colors.textMuted)
            }
            for (item in day.items) Due(here, item)
        }
    }
}

@Composable
private fun Due(here: Here, item: WeekItem) {
    val routine = item.routine
    val who = here.all.nameOf(routine.agentId)
    val (time, note) = dueWords(item)
    Row(
        Modifier.fillMaxWidth().press { here.go(RoutineRoute(routine.id)) }.heightIn(min = 44.dp)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(who, time, routine.title, note).joinToString(", ") }.padding(vertical = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        AgentFace(routine.agentId, who, mood = dueMood(item), size = 34.dp)
        Column(Modifier.weight(1f)) {
            Text(routine.title, style = Zh.type.button)
            Text(listOfNotNull(time, note).joinToString(" · "), style = Zh.type.small, color = Zh.colors.textSecondary)
        }
    }
}

@Composable
private fun Next(here: Here, routine: Routine, now: Long, enabled: Boolean, runNow: () -> Unit, toggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp),
) {
    AgentFace(routine.agentId, here.all.nameOf(routine.agentId), mood = if (routine.paused) Mood.SLEEP else Mood.IDLE, size = 46.dp)
    Column(Modifier.weight(1f)) {
        Column(Modifier.fillMaxWidth().press { here.go(RoutineRoute(routine.id)) }.heightIn(min = Finger).semantics(mergeDescendants = true) {}, Arrangement.Center) {
            Text(routine.title, style = Zh.type.strong)
            val due = routine.nextDueAt
            Text(
                if (routine.paused) "Paused. ${regular(routine)}" else if (due == null) regular(routine) else "${dayAndTime(due, now)}. ${regular(routine)}",
                style = Zh.type.small, color = Zh.colors.textSecondary,
            )
        }
        Actions {
            OutlineButton("Do it now", Modifier.semantics { contentDescription = "Do it now: ${routine.title}" }, onClick = runNow)
            val word = if (routine.paused) "Resume" else "Pause"
            PlainButton(word, Modifier.semantics { contentDescription = "$word ${routine.title}" }, enabled = enabled, onClick = toggle)
        }
    }
}
