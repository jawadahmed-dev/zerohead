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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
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
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.desktop.Room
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
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.work.NewRoutineSheet
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.RunRoutineNow
import app.zerohead.mobile.screens.work.rememberRoutines
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** The schedule, with its zone when that has another clock than this phone. */
private fun regular(routine: Routine) = scheduleWords(routine.schedule) +
    if (routine.schedule.kind != "every_hours" && routine.timeZone != phoneZone.id) " (${routine.timeZone.replace('_', ' ')} time)" else ""

/** Tasks, Every week (`WeekView`): what the team does by itself on each of the next seven days. */
@Composable
internal fun WeekView(here: Here, top: @Composable () -> Unit) = Room { WeekPage(here, it, top) }

@Composable
private fun WeekPage(here: Here, width: Dp, top: @Composable () -> Unit) {
    val desk = Zh.desk
    val routines = rememberRoutines(here)
    val now = here.all.now
    var creating by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Routine?>(null) }
    var made by remember { mutableStateOf<Pair<String, Task>?>(null) }
    val work = rememberWork()
    Screen(here.onBack, wide = if (desk) Wide.LIST else Wide.WORDS) {
        item {
            val add: @Composable () -> Unit = { OutlineButton("Add something regular", icon = Lucide.Plus) { creating = true } }
            if (desk && width >= 760.dp) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) { top() }
                Box(Modifier.padding(bottom = 8.dp)) { add() }
            } else {
                top()
                Box(if (desk) Modifier else Modifier.padding(top = 10.dp, bottom = 6.dp)) { add() }
            }
            made?.let { (who, task) ->
                Row(Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Note("$who has it now, as task ${task.number}.", Modifier.weight(1f))
                    TextLink("Open") { here.go(TaskRoute(task.id)) }
                }
            }
            Trouble(work.error)
        }
        live(routines, "Loading.") { list ->
            if (list.isEmpty()) item { Note("Nothing is regular yet. Your team can do something by itself, such as a look at the news every morning.", Modifier.padding(top = 14.dp)) }
            else {
                val week = weekOf(list, now)
                // Seven columns need room for a word in each.
                if (desk) item(key = "week") {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        if (maxWidth < 740.dp) Column { for (day in week) Day(here, day, today = day === week[0]) }
                        else Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) { for (day in week) DayColumn(here, day, today = day === week[0], Modifier.weight(1f)) }
                    }
                } else items(week, key = { it.date.toString() }) { Stop(here, it, today = it === week[0]) }
                item { GroupName("Next up", Modifier.padding(top = 24.dp, bottom = 4.dp)) }
                items(list.sortedWith(compareBy({ it.paused }, { it.nextDueAt ?: Long.MAX_VALUE })), key = { it.id }) { routine ->
                    Next(here, routine, now, !work.busy, { asking = routine }) {
                        work.run {
                            if (routine.paused) here.api.projects.resume(routine.id) else here.api.projects.pause(routine.id)
                            routines.refresh()
                        }
                    }
                }
            }
        }
    }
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

/** One of the seven beside each other. Today stands out. */
@Composable
private fun DayColumn(here: Here, day: WeekDay, today: Boolean, modifier: Modifier) = Column(
    modifier.fillMaxHeight().heightIn(min = 280.dp).then(if (today) Modifier.shadow(if (Zh.look.printed) 0.dp else 6.dp, CardShape) else Modifier)
        .background(if (today) Zh.colors.raised else Zh.colors.hover, CardShape).padding(start = 6.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
) {
    Column(Modifier.padding(start = 6.dp, bottom = 8.dp).semantics(mergeDescendants = true) { heading() }) {
        Text("${weekdayWords.values.elementAt(day.date.dayOfWeek.ordinal)} ${day.date.day}", style = Zh.type.cardTitle)
        if (today) Text("Today", style = Zh.type.small, color = Zh.colors.textSecondary)
    }
    if (day.items.isEmpty()) Note("Nothing", Modifier.padding(start = 6.dp))
    for (item in day.items) DueCard(here, item)
}

@Composable
private fun DueCard(here: Here, item: WeekItem) {
    val routine = item.routine
    val who = here.all.nameOf(routine.agentId)
    val (time, note) = dueWords(item)
    Column(
        Modifier.fillMaxWidth().press { here.go(RoutineRoute(routine.id)) }
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(who, time, routine.title, note).joinToString(", ") }.padding(6.dp),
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

@Composable
private fun Day(here: Here, day: WeekDay, today: Boolean) = Row(
    Modifier.padding(top = 8.dp).fillMaxWidth().background(if (today) Zh.colors.raised else Zh.colors.hover, CardShape).padding(horizontal = 14.dp, vertical = 10.dp),
    Arrangement.spacedBy(10.dp),
) {
    Column(Modifier.widthIn(min = 60.dp).heightIn(min = 44.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.Center) {
        Text("${weekdayWords.values.elementAt(day.date.dayOfWeek.ordinal)} ${day.date.day}", style = Zh.type.cardTitle)
        if (today) Text("Today", style = Zh.type.small, color = Zh.colors.textSecondary)
    }
    Column(Modifier.weight(1f)) {
        if (day.items.isEmpty()) Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { Note("Nothing") }
        for (item in day.items) Due(here, item)
    }
}

@Composable
internal fun WeekTitle() = Text("Every week", Modifier.semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))

/** A day on a phone: a stop on the way through the week, dotted because it is only planned. */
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
            Box(Modifier.size(if (today) 20.dp else 13.dp).background(Zh.colors.page, CircleShape).border(if (today) 3.dp else 2.5.dp, if (today) Zh.colors.text else line, CircleShape))
        }
        Column(Modifier.weight(1f).padding(bottom = if (day.items.isEmpty()) 0.dp else 8.dp)) {
            FlowRow(Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text("${weekdayWords.values.elementAt(day.date.dayOfWeek.ordinal)} ${day.date.day}", Modifier.padding(top = 11.dp), Zh.type.label)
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
    val buttons: @Composable () -> Unit = {
        Actions {
            OutlineButton("Do it now", Modifier.semantics { contentDescription = "Do it now: ${routine.title}" }, onClick = runNow)
            val word = if (routine.paused) "Resume" else "Pause"
            PlainButton(word, Modifier.semantics { contentDescription = "$word ${routine.title}" }, enabled = enabled, onClick = toggle)
        }
    }
    Column(Modifier.weight(1f)) {
        Column(Modifier.fillMaxWidth().press { here.go(RoutineRoute(routine.id)) }.heightIn(min = Finger).semantics(mergeDescendants = true) {}, Arrangement.Center) {
            Text(routine.title, style = Zh.type.strong)
            val due = routine.nextDueAt
            Text(
                if (routine.paused) "Paused. ${regular(routine)}" else if (due == null) regular(routine) else "${dayAndTime(due, now)}. ${regular(routine)}",
                style = Zh.type.small, color = Zh.colors.textSecondary,
            )
        }
        if (!Zh.desk) buttons()
    }
    if (Zh.desk) Box(Modifier.align(Alignment.CenterVertically)) { buttons() }
}
