package app.zerohead.mobile.screens.work

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.OpenRow
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.dayAndTime
import app.zerohead.mobile.lib.visibleRoutines
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Inset
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.QuietHead
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TitleLine
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.regular
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** A routine in a window: who does it, when it comes, and at the end when it is next. Where the list is narrow that goes under the title too. */
@Composable
internal fun RoutineOpenRow(here: Here, routine: Routine, wide: Boolean, acts: List<Act>, on: Boolean = false, alone: Boolean = true) {
    val who = here.all.nameOf(routine.agentId)
    val due = routine.nextDueAt
    val next = if (routine.paused) "Paused" else if (due == null) "Not due" else dayAndTime(due, here.all.now)
    OpenRow(
        routine.title, AnnotatedString(listOfNotNull(next.takeUnless { wide }, who, regular(routine), routine.lastNote?.trimEnd('.')?.ifEmpty { null }?.let { "Last time: $it" }).joinToString(" · ")),
        { here.go(RoutineRoute(routine.id)) }, end = next.takeIf { wide }, acts = acts, on = on, alone = alone,
        face = { AgentFace(routine.agentId, who, mood = if (routine.paused) Mood.SLEEP else Mood.IDLE, size = 37.dp) },
    )
}

/** Routines in a window: those that come, then those that are paused. */
@Composable
internal fun DeskRoutines(here: Here, width: Dp) {
    val beside = here.standsBeside()
    val open = beside.idOf<RoutineRoute> { it.id }
    val work = rememberWork()
    var running by remember { mutableStateOf<Routine?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    var made by remember { mutableStateOf<Pair<String, Task>?>(null) }
    val routines = rememberRoutines(here)
    var creating by remember { mutableStateOf(false) }
    var show by rememberSaveable(here.company.id) { mutableStateOf("all") }
    var agent by rememberSaveable(here.company.id) { mutableStateOf("") }
    var order by rememberSaveable(here.company.id) { mutableStateOf("list") }
    var more by rememberSaveable(here.company.id) { mutableStateOf(false) }
    val narrowed = agent.isNotEmpty() || order != "list"
    val reset = { show = "all"; agent = ""; order = "list"; more = false }
    val some = !routines.value.isNullOrEmpty()

    Screen(here.onBack, wide = Wide.LIST) {
        item("head") {
            TitleLine("Routines", AnnotatedString("A routine gives an agent the same task on a schedule: one at a time, never more than one an hour.").takeIf { beside == null }) {
                if (some) {
                    Inset(listOf(Option("all", "All"), Option("active", "Active"), Option("paused", "Paused")), show, { show = it }, quiet = true)
                    IconButton(
                        Lucide.SlidersHorizontal, if (narrowed) "More filters (on)" else "More filters",
                        Modifier.background(if (more || narrowed) Zh.colors.current else Color.Transparent, ControlShape), color = Zh.colors.textSecondary,
                    ) { more = !more }
                }
                if (beside == null) MainButton("New routine", icon = Lucide.Plus) { creating = true } else IconButton(Lucide.Plus, "New routine", color = Zh.colors.textSecondary) { creating = true }
            }
            if (more && some) Actions(Modifier.padding(top = 10.dp)) {
                val ids = (routines.value.orEmpty().map { it.agentId } + agent).filter(String::isNotBlank).distinct()
                val each = Modifier.width(if (width >= 680.dp) 240.dp else 196.dp)
                Select("Filter by agent", listOf(Option("", "Any agent")) + ids.map { Option(it, here.all.nameOf(it)) }.sortedBy { it.label }, agent, { agent = it }, each)
                Select("Order routines", listOf(Option("list", "As listed"), Option("due", "Soonest due first")), order, { order = it }, each)
                if (narrowed) PlainButton("Reset", onClick = reset)
            }
            made?.let { (who, task) ->
                Row(Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Note("$who has it now, as task ${task.number}.")
                    TextLink("Open") { here.go(TaskRoute(task.id)) }
                }
            }
            Trouble(work.error)
        }
        live(routines, "Loading your routines.") { all ->
            val shown = visibleRoutines(all, show, agent, order)
            if (all.isEmpty()) item("none") { Note("Nothing runs on a schedule yet. New routine makes one, such as a morning check every weekday.", Modifier.padding(top = 18.dp)) }
            else if (shown.isEmpty()) item("none") {
                Note("No routines match these filters.", Modifier.padding(top = 18.dp))
                PlainButton("Show all routines", onClick = reset)
            }
            val (paused, active) = shown.partition { it.paused }
            for ((name, some) in listOf("Active" to active, "Paused" to paused)) if (some.isNotEmpty()) {
                item("group/$name") { QuietHead("$name, ${some.size}", Modifier.padding(top = 24.dp, bottom = 6.dp)) }
                items(some, key = { it.id }) { routine ->
                    RoutineOpenRow(here, routine, wide = width >= 680.dp, on = routine.id == open, alone = beside == null, acts = listOf(
                        Act("Run now", Lucide.Play) { running = routine },
                        Act(if (routine.paused) "Resume" else "Pause", if (routine.paused) Lucide.Repeat else Lucide.Moon, enabled = !work.busy) {
                            work.run {
                                if (routine.paused) here.api.projects.resume(routine.id) else here.api.projects.pause(routine.id)
                                routines.refresh()
                            }
                        },
                        Act("Delete", Lucide.Trash2) { deleting = routine },
                    ))
                }
            }
        }
    }
    if (creating) NewRoutineSheet(here, onClose = { creating = false }) {
        routines.refresh()
        here.go(RoutineRoute(it.id))
    }
    running?.let { routine ->
        RunRoutineNow(here, routine, { running = null }) {
            made = here.all.nameOf(routine.agentId) to it
            routines.refresh()
        }
    }
    deleting?.let { routine ->
        DeleteRoutine(here, routine, { deleting = null }) {
            routines.refresh()
            // What stands beside the list is this one.
            if (open == routine.id) here.back()
        }
    }
}
