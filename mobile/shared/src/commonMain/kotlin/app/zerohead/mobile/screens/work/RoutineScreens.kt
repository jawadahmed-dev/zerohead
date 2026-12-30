package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.NextStep
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.Cell
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.OccasionSteps
import app.zerohead.mobile.shared.StepsField
import app.zerohead.mobile.shared.stepsHint
import app.zerohead.mobile.shared.stepsText
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.json.*

private val notifications = listOf(
    Option("each_time", "Each time", "Send a notification whenever the routine finishes, and put the result in your Inbox."),
    Option("only_when_needed", "Only when it needs me", "Notify only if the routine asks a question, fails, or pauses itself. Finished results still appear in Inbox."),
    Option("never", "Never", "No push notification; put the result in your Inbox only."),
)

@Composable
internal fun rememberRoutines(here: Here) = rememberLive(here.computer, here.key("routines"), ProjectChanges::routines) {
    here.api.projects.routines()
}

/** Asks, and then gives the routine's agent its task once. The words are the same everywhere it can be pressed. */
@Composable
internal fun RunRoutineNow(here: Here, routine: Routine, close: () -> Unit, made: (Task) -> Unit) {
    val who = here.all.nameOf(routine.agentId)
    ConfirmSheet(
        "Give $who this task now?",
        "It makes one task, \"${routine.title}\", and wakes $who once. Nothing is made while the last one is still open, or within an hour of it.",
        "Make the task", close,
    ) {
        val task = here.api.projects.run(routine.id)
        close()
        made(task)
    }
}

@Composable
internal fun DeleteRoutine(here: Here, routine: Routine, close: () -> Unit, done: () -> Unit) =
    ConfirmSheet("Delete \"${routine.title}\"?", "It makes no more tasks. The tasks it made stay.", "Delete", close, calm = true) {
        here.api.projects.deleteRoutine(routine.id)
        close()
        done()
    }

@Composable
fun RoutinesScreen(here: Here) = Room { RoutineList(here, it) }

@Composable
private fun RoutineList(here: Here, width: Dp) {
    val desk = Zh.desk
    val beside = here.standsBeside()
    val opened = beside.idOf<RoutineRoute> { it.id }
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
    val changed = show != "all" || agent.isNotEmpty() || order != "list"
    val reset = { show = "all"; agent = ""; order = "list"; more = false }
    val list = routines.value
    val count = list?.size ?: 0
    val paused = list?.count { it.paused } ?: 0
    val title = when {
        list == null -> "Routines"
        count == 0 -> "No routines yet."
        else -> "$count ${if (count == 1) "routine" else "routines"}${if (paused > 0) ", $paused paused" else ""}."
    }
    Screen(here.onBack, wide = if (desk) Wide.LIST else Wide.WORDS) {
        if (beside != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Routines", Modifier.weight(1f).semantics { heading() }, Zh.type.label)
                IconButton(Lucide.Plus, "New routine") { creating = true }
            }
        } else item {
            Top(title, "A routine gives an agent the same task on a schedule: one at a time, never more than one an hour.") {
                MainButton("New routine") { creating = true }
            }
        }
        if (desk) item {
            made?.let { (who, task) ->
                Row(Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Note("$who has it now, as task ${task.number}.")
                    TextLink("Open") { here.go(TaskRoute(task.id)) }
                }
            }
            Trouble(work.error)
        }
        live(routines, "Loading your routines.") { all ->
            if (all.isEmpty()) item {
                Note("Nothing runs on a schedule yet. New routine makes one, such as a morning check every weekday.")
            } else {
                item {
                    Actions(if (desk) Modifier.padding(top = 12.dp) else Modifier) {
                        listOf("all" to "All", "active" to "Active", "paused" to "Paused").forEach { (value, label) ->
                            Chip(label, show == value, Modifier.widthIn(min = Finger)) { show = value }
                        }
                        if (changed) PlainButton("Reset", onClick = reset)
                    }
                    MoreFilters(more, agent.isNotEmpty() || order != "list") { more = it }
                    if (more && desk && beside == null) Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                        val ids = (all.map { it.agentId } + agent).filter(String::isNotBlank).distinct()
                        Select("Filter by agent", listOf(Option("", "Any agent")) + ids.map { Option(it, here.all.nameOf(it)) }.sortedBy { it.label }, agent, { agent = it }, Modifier.width(240.dp))
                        Select("Order routines", listOf(Option("list", "As listed"), Option("due", "Soonest due first")), order, { order = it }, Modifier.width(240.dp))
                    } else if (more) {
                        val ids = (all.map { it.agentId } + agent).filter(String::isNotBlank).distinct()
                        Field("Agent") {
                            Select("Filter by agent", listOf(Option("", "Any agent")) + ids.map { Option(it, here.all.nameOf(it)) }.sortedBy { it.label }, agent, { agent = it })
                        }
                        Field("Order") {
                            Select("Order routines", listOf(Option("list", "As listed"), Option("due", "Soonest due first")), order, { order = it })
                        }
                    }
                    Hairline()
                }
                val shown = visibleRoutines(all, show, agent, order)
                if (shown.isEmpty()) item {
                    Note("No routines match these filters.")
                    PlainButton("Show all routines", onClick = reset)
                }
                items(shown, key = { it.id }) { routine ->
                    if (!desk) return@items RoutineRow(here, routine)
                    val columns = beside == null && width >= 760.dp
                    val who = here.all.nameOf(routine.agentId)
                    val next = nextWords(routine, here.all.now)
                    DeskRow(
                        AnnotatedString(routine.title), { here.go(RoutineRoute(routine.id)) },
                        note = if (columns) scheduleWords(routine.schedule) else listOfNotNull(scheduleWords(routine.schedule), next).joinToString(" · "),
                        noteLines = Int.MAX_VALUE,
                        acts = listOf(
                            Act("Run now", Lucide.Play) { running = routine },
                            Act(if (routine.paused) "Resume" else "Pause", if (routine.paused) Lucide.Repeat else Lucide.Moon, enabled = !work.busy) {
                                work.run {
                                    if (routine.paused) here.api.projects.resume(routine.id) else here.api.projects.pause(routine.id)
                                    routines.refresh()
                                }
                            },
                            Act("Delete", Lucide.Trash2) { deleting = routine },
                        ),
                        on = opened == routine.id, alone = beside == null,
                        leading = { AgentFace(routine.agentId, who, mood = if (routine.paused) Mood.SLEEP else Mood.IDLE, size = 32.dp) },
                        columns = if (!columns) null else ({
                            Text(who, Modifier.width(110.dp), Zh.type.small, Zh.colors.textSecondary, maxLines = 1)
                            Text(next, Modifier.width(170.dp), Zh.type.small, Zh.colors.textSecondary, maxLines = 2)
                            Text(routine.lastNote.orEmpty(), Modifier.width(if (width >= 1100.dp) 240.dp else 150.dp), Zh.type.small, Zh.colors.textMuted, maxLines = 2)
                        }),
                    )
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
            if (opened == routine.id) here.back()
        }
    }
}

@Composable
internal fun RoutineRow(here: Here, routine: Routine, includeAgent: Boolean = true) {
    val detail = if (includeAgent) routineLine(routine, here.all.nameOf(routine.agentId), here.all.now) else
        "${scheduleWords(routine.schedule)} (${routine.timeZone}) · ${nextWords(routine, here.all.now)}"
    ListRow(routine.title, listOfNotNull(detail, routine.lastNote).joinToString("\n"), { here.go(RoutineRoute(routine.id)) }, noteLines = Int.MAX_VALUE, line = false)
    Hairline()
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ScheduleField(draft: ScheduleDraft, set: (ScheduleDraft) -> Unit, enabled: Boolean, several: Boolean) {
    PickRow("When", listOf(Option("daily", "Every day"), Option("weekdays", "On the days I choose"), Option("every_hours", "Around the clock")),
        draft.kind, { set(draft.copy(kind = it)) }, enabled = enabled)
    if (draft.kind == "weekdays") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            weekdayWords.forEach { (day, label) ->
                Check(label, day in draft.days, {
                    set(draft.copy(days = if (it) draft.days + day else draft.days - day))
                }, enabled = enabled)
            }
        }
    }
    if (draft.kind == "every_hours") {
        Field("Every") { Input(draft.hours, { set(draft.copy(hours = it)) }, "Hours", enabled = enabled, options = KeyboardOptions(keyboardType = KeyboardType.Number)) }
        Note("hours, counting from when you save.")
        return
    }
    if (!several) {
        Field("At") { Input(draft.at, { set(draft.copy(at = it)) }, "Time", enabled = enabled) }
        return
    }
    PickRow("How often", listOf(Option("once", "Once a day"), Option("range", "Every few hours"), Option("choose", "At times I choose")),
        draft.mode, { mode ->
            val also = if (mode == "choose" && draft.mode == "range") draft.times().drop(1) else draft.also
            set(draft.copy(mode = mode, also = also))
        }, enabled = enabled)
    if (draft.mode == "range") {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("From", Modifier.weight(1f)) { Input(draft.at, { set(draft.copy(at = it)) }, "From", enabled = enabled) }
            Field("Until", Modifier.weight(1f)) { Input(draft.until, { set(draft.copy(until = it)) }, "Until", enabled = enabled) }
        }
        PickRow("Every", routineIntervals.map { Option(it, if (it == 1) "1 hour" else "$it hours") },
            draft.interval, { set(draft.copy(interval = it)) }, enabled = enabled)
    } else {
        Field("At") { Input(draft.at, { set(draft.copy(at = it)) }, "Time", enabled = enabled) }
        if (draft.mode == "choose") {
            draft.also.forEachIndexed { i, time ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Input(time, { set(draft.copy(also = draft.also.toMutableList().apply { this[i] = it })) },
                        "Time ${i + 2}", Modifier.weight(1f), placeholder = "HH:MM", enabled = enabled)
                    IconButton(Lucide.X, "Remove time ${i + 2}", enabled = enabled) {
                        set(draft.copy(also = draft.also.toMutableList().apply { removeAt(i) }))
                    }
                }
            }
            if (draft.also.size < 23) QuietButton("Add a time", enabled = enabled, icon = Lucide.Plus) {
                set(draft.copy(also = draft.also + ""))
            }
        }
    }
    val problem = draft.problem()
    if (problem == null) Note(draft.preview(), Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Zh.ink)
    else Trouble(problem)
}

@Composable
internal fun NewRoutineSheet(here: Here, agentId: String? = null, onClose: () -> Unit, onCreated: (Routine) -> Unit) {
    val work = rememberWork()
    val agents = here.all.agentList
    var title by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var agent by remember { mutableStateOf(agentId ?: agents.firstOrNull()?.id.orEmpty()) }
    var steps by remember { mutableStateOf(emptyList<NextStep>()) }
    var schedule by remember { mutableStateOf(ScheduleDraft()) }
    val settings = rememberLive(here.computer, here.key("instance-settings"), InstallChanges::settings, ask = here.levels.hasTimeZone) { here.computer.settings.limits() }
    var editedZone by remember { mutableStateOf<String?>(null) }
    val zone = editedZone ?: if (here.levels.hasTimeZone) settings.value?.timeZone else TimeZoneContext.System.currentTimeZone().id
    val zoneName = zone.orEmpty()
    var notify by remember { mutableStateOf("each_time") }
    var problem by remember { mutableStateOf<String?>(null) }
    Sheet(
        "New routine", onClose, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton("Create", enabled = !work.busy && agents.isNotEmpty() && zone != null) {
                problem = when {
                    title.isBlank() -> "Give the routine a title."
                    agent.isBlank() -> "Choose the agent it gives the task to."
                    else -> stepsProblem(steps, agent, agents) ?: schedule.problem() ?: if (zoneName.isBlank()) "Choose a time zone." else null
                }
                if (problem == null) work.run {
                    val made = here.api.projects.createRoutine(buildJsonObject {
                        put("title", title.trim()); put("instructions", instructions); put("agent_id", agent)
                        put("schedule", schedule.wire()); put("time_zone", zoneName.trim()); put("notify", notify)
                        if (steps.isNotEmpty()) put("steps", stepsWire(steps))
                    })
                    onClose()
                    onCreated(made)
                }
            }
        },
    ) {
        Field("Title", hint = "Each task is called this, with its date.", action = { DictateButton(here, !work.busy) { title += it } }) {
            Input(title, { title = it }, "Title", placeholder = "Morning inbox check", enabled = !work.busy)
        }
        Field("What to do", hint = "The description of each task it makes.", action = { DictateButton(here, !work.busy) { instructions += it } }) {
            Input(instructions, { instructions = it }, "What to do", rows = 3, enabled = !work.busy,
                placeholder = "Read new support email, answer what you can, and list the rest for me.")
        }
        if (agents.isEmpty()) Note("Make an agent first: a routine gives its tasks to one.")
        else PickRow("Agent", agents.map { Option(it.id, it.name) }, agent, { agent = it }, enabled = !work.busy)
        if (here.levels.hasSteps && agents.isNotEmpty()) Field("What follows", hint = stepsHint(steps)) {
            StepsField(here, steps, { steps = it }, !work.busy)
        }
        ScheduleField(schedule, { schedule = it; problem = null }, !work.busy, here.levels.hasRoutineTimes)
        Field("Time zone", hint = "Its times are in this zone, summer time included.") {
            if (zone == null) Loaded(settings, "Reading your time zone…") { }
            else Input(zoneName, { editedZone = it }, "Time zone", enabled = !work.busy)
        }
        PickRow("Tell me", notifications, notify, { notify = it }, hint = notifications.find { it.value == notify }?.note, enabled = !work.busy)
        Note("It makes one task when it is due, never a second while the last one is open, and never more than one an hour.")
    }
}

@Composable
fun RoutineScreen(here: Here, id: String) {
    val routines = rememberRoutines(here)
    val tasks = rememberLive(here.computer, here.key("routines/$id/tasks"), TaskChanges::list) { here.api.projects.routineTasks(id) }
    var changed by remember(here.api, id) { mutableStateOf<Routine?>(null) }
    val read = routines.value?.firstOrNull { it.id == id }
    LaunchedEffect(read) { if (read != null) changed = null }
    val routine = changed ?: read
    val work = rememberWork()
    var editor by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    Screen(here.onBack, "Routines") {
        if (routine == null) live(routines, "Loading this routine.") {
            item { Say("This routine is gone.", "It was deleted. Its tasks stay in Tasks.") }
        } else {
            val agentName = here.all.nameOf(routine.agentId)
            item {
                Top(routine.title, "${scheduleWords(routine.schedule)} · $agentName · ${nextWords(routine, here.all.now)}", gap = 12.dp) {
                    OutlineButton("Run now", enabled = !work.busy) { asking = "run" }
                    PlainButton(if (routine.paused) "Resume" else "Pause", enabled = !work.busy) {
                        notice = null
                        work.run {
                            changed = if (routine.paused) here.api.projects.resume(id) else here.api.projects.pause(id)
                            routines.refresh()
                        }
                    }
                    PlainButton("Delete", enabled = !work.busy) { asking = "delete" }
                }
                routine.lastNote?.let { Note(it + (routine.lastAt?.let { at -> " ${dueWords(at, routine.timeZone, here.all.now)}." } ?: ""), if (Zh.desk) Modifier.padding(top = 8.dp) else Modifier) }
                waitsForOwner(routine, tasks.value.orEmpty())?.let { (task, words) -> TextLink(words) { here.go(TaskRoute(task)) } }
                notice?.let { Alert(it, tone = AlertTone.SUCCESS) }
                Trouble(work.error)
                Label("What to do")
                EditRow("Instructions", routine.instructions.ifEmpty { "Nothing written. Each task has only its title." }, { editor = "instructions" })
                if (here.levels.hasSteps) {
                    Label("What follows")
                    EditRow("Steps", stepsText(here, routine.steps).ifEmpty { "Nothing. The task is all there is to it." }, { editor = "steps" })
                    routine.lastOccasion?.let { last ->
                        Note("Last time: ${last.title}", Modifier.padding(top = 12.dp))
                        OccasionSteps(here, last) { changed = null; routines.refresh() }
                    }
                }
                Label("Settings")
                Note("Press a line to change it.", if (Zh.desk) Modifier.padding(bottom = 8.dp) else Modifier)
                Hairline()
                for ((field, label, value) in listOf(
                    Triple("title", "Title", routine.title), Triple("agent_id", "Agent", agentName),
                    Triple("schedule", "When", scheduleWords(routine.schedule)), Triple("time_zone", "Time zone", routine.timeZone),
                    Triple("notify", "Tell me", notifications.find { it.value == routine.notify }?.label ?: routine.notify),
                )) {
                    EditRow(label, value, { editor = field })
                }
                Label("Tasks it made")
            }
            live(tasks, "Loading its tasks.") { made ->
                if (made.isEmpty()) item { Note("None yet.") }
                items(made, key = { it.id }) { task ->
                    if (Zh.desk) return@items DeskRow(AnnotatedString(task.title), { here.go(TaskRoute(task.id)) }, note = "Task ${task.number}",
                        columns = { Cell(taskStatus(task.status), 100.dp) })
                    ListRow(task.title, "Task ${task.number} · ${taskStatus(task.status)}", { here.go(TaskRoute(task.id)) }, noteLines = Int.MAX_VALUE, line = false)
                    Hairline()
                }
            }
        }
    }
    if (routine != null) {
        val agentName = here.all.nameOf(routine.agentId)
        editor?.let { field ->
            RoutineEditSheet(here, routine, field, { editor = null }) {
                changed = it
                routines.refresh()
            }
        }
        if (asking == "run") RunRoutineNow(here, routine, { asking = null }) {
            notice = "Made task ${it.number} for $agentName."
            tasks.refresh()
            routines.refresh()
        }
        if (asking == "delete") DeleteRoutine(here, routine, { asking = null }) {
            routines.refresh()
            here.back()
        }
    }
}

@Composable
private fun RoutineEditSheet(here: Here, routine: Routine, field: String, close: () -> Unit, saved: (Routine) -> Unit) {
    val (label, initial, hint) = when (field) {
        "instructions" -> Triple("What to do", routine.instructions, "The description of each task it makes.")
        "title" -> Triple("Title", routine.title, "Each task is called this, with its date.")
        "agent_id" -> Triple("Agent", routine.agentId, "Who gets each task it makes.")
        "steps" -> Triple("What follows", "", if (routine.lastOccasion?.state == "open" && routine.steps.isNotEmpty())
            "Each step gets its own task when the one before is done. Saving stops the steps that have not started yet." else "")
        "schedule" -> Triple("When", "", "It is next due at the first such time from now; missed times are not made up.")
        "time_zone" -> Triple("Time zone", routine.timeZone, "Its times are in this zone, summer time included.")
        else -> Triple("Tell me", routine.notify, "When to send a notification for this routine.")
    }
    var text by remember(field) { mutableStateOf(initial) }
    var schedule by remember(field) { mutableStateOf(routine.schedule.draft()) }
    var steps by remember(field) { mutableStateOf(routine.steps) }
    var problem by remember(field) { mutableStateOf<String?>(null) }
    val work = rememberWork()
    Sheet(label, close, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy) {
                problem = when {
                    field == "title" && text.isBlank() -> "Give the routine a title."
                    field == "time_zone" && text.isBlank() -> "Choose a time zone."
                    field == "schedule" -> schedule.problem()
                    field == "steps" -> stepsProblem(steps, routine.agentId, here.all.agentList)
                    else -> null
                }
                if (problem == null) {
                    val value = if (field == "instructions") text else text.trim()
                    val unchanged = if (field == "schedule") {
                        val original = routine.schedule.draft()
                        original.problem() == null && schedule.wire() == original.wire()
                    } else if (field == "steps") stepsWire(steps) == stepsWire(routine.steps)
                    else value == initial
                    if (unchanged) close() else work.run {
                        saved(here.api.projects.updateRoutine(routine.id, buildJsonObject {
                            put(field, when (field) { "schedule" -> schedule.wire(); "steps" -> stepsWire(steps); else -> JsonPrimitive(value) })
                        }))
                        close()
                    }
                }
            }
        },
    ) {
        when (field) {
            "steps" -> { StepsField(here, steps, { steps = it }, !work.busy); Note(hint.ifEmpty { stepsHint(steps) }) }
            "schedule" -> { ScheduleField(schedule, { schedule = it; problem = null }, !work.busy, here.levels.hasRoutineTimes); Note(hint) }
            "agent_id" -> {
                val agents = here.all.agentList.map { Option(it.id, it.name) }
                val options = if (agents.any { it.value == initial }) agents else listOf(Option(initial, here.all.nameOf(initial))) + agents
                PickRow(label, options, text, { text = it }, hint = hint, enabled = !work.busy)
            }
            "notify" -> PickRow(label, notifications, text, { text = it }, hint = notifications.find { it.value == text }?.note ?: hint, enabled = !work.busy)
            else -> Field(label, hint = hint) { Input(text, { text = it }, label, rows = if (field == "instructions") 6 else 1, enabled = !work.busy) }
        }
    }
}
