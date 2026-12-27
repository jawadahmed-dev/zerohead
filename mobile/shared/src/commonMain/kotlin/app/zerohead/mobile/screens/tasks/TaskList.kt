package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.TaskFilters
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.lib.taskCompletionBlocker
import app.zerohead.mobile.lib.taskDescendants
import app.zerohead.mobile.lib.taskPriorities
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.taskStatuses
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskCost
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.model.TaskTrackerLink
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Badge
import app.zerohead.mobile.parts.Chip
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Segmented
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.underlined
import app.zerohead.mobile.shell.Here
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal val statusOptions = taskStatuses.map { Option(it, taskStatus(it)) }
internal val priorityOptions = taskPriorities.map { Option(it, capitalize(it)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasksScreen(here: Here) {
    var filter by rememberSaveable { mutableStateOf("open") }
    var view by rememberSaveable { mutableStateOf("list") }
    var grouping by rememberSaveable { mutableStateOf("agent") }
    var more by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf("") }
    var owner by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf("") }
    var hierarchy by rememberSaveable { mutableStateOf("") }
    var completing by remember { mutableStateOf<String?>(null) }
    var addTodo by remember { mutableStateOf<String?>(null) }
    var todo by rememberSaveable { mutableStateOf("") }
    val work = rememberWork()
    val tasks = here.all.tasks.value.orEmpty()
    val ids = tasks.filter { it.kind == "work" }.map(Task::id)
    val links = rememberLive(here.computer, here.key("tracker-links/${ids.sorted().joinToString(",")}"), { it.name.startsWith("tracker.") }, ask = ids.isNotEmpty()) {
        here.api.tasks.trackerLinks(ids)
    }
    val approvals = here.all.approvals.value.orEmpty().mapNotNull { it.taskId }.toSet()
    val failed = here.all.unseenFailed.value.orEmpty().mapNotNull { it.taskId }.toSet()
    val needsAgent = here.all.inbox.value?.items.orEmpty().filter { it.kind == "team_task" && it.doneAt == null }.mapNotNull { it.taskId }.toSet()
    val waits = approvals + failed + needsAgent
    val costRows = rememberLive(here.computer, here.key("costs/by-task"), { it.name == "run.finished" }, ask = ids.isNotEmpty()) {
        here.api.tasks.costs()
    }
    val costs = costRows.value.orEmpty().associateBy { it.taskId }
    val runs = here.all.runs.value.orEmpty().groupBy { it.taskId }
    val running = runs.filterValues { list -> list.any { it.status == "running" } }.keys
    val filters = TaskFilters(status, owner, project, title, priority, hierarchy)
    val narrowed = tasks.filter(filters::matches)
    val shown = narrowed.filter {
        when (filter) {
            "open" -> it.open
            "waiting" -> it.id in waits
            "personal" -> it.kind == "personal" && it.open
            "finished" -> !it.open
            else -> true
        }
    }.sortedWith(compareBy<Task> { if (it.id in waits) 0 else if (it.id in running) 1 else 2 }
        .thenByDescending { it.updatedAt }.thenByDescending { it.number })
    val openCount = narrowed.count(Task::open)
    val waitCount = narrowed.count { it.id in waits }
    val runCount = narrowed.count { it.open && it.id in running }
    val zone = TimeZoneContext.System.currentTimeZone()
    val today = Instant.fromEpochMilliseconds(here.all.now).toLocalDateTime(zone).date
    val doneCount = narrowed.count { it.status == "done" && Instant.fromEpochMilliseconds(it.updatedAt).toLocalDateTime(zone).date == today }
    val activeFilters = filters != TaskFilters()
    fun refresh() = here.all.tasks.refresh()
    fun move(task: Task, to: String, include: Boolean? = null) {
        if (task.status == to || work.busy) return
        work.error = null
        if (to == "done") {
            val descendants = taskDescendants(tasks, task.id)
            val hasOpen = tasks.any { it.id in descendants && it.open }
            val blocked = taskCompletionBlocker(tasks, task, include ?: hasOpen)
            if (blocked != null) {
                val (target, blocker) = blocked
                work.error = "Task #${target.number} is blocked by #${blocker.number} “${blocker.title}”. Finish it first."
                return
            }
            if (include == null && hasOpen) {
                completing = task.id
                return
            }
        }
        work.run {
            here.api.tasks.setStatus(task.id, to, include)
            completing = null
            refresh()
        }
    }

    Screen(here.onBack, dock = {
        TaskDock(here, preferred = when {
            filter == "personal" -> Assignee.PERSONAL
            owner.isNotBlank() && owner != "unassigned" -> owner
            else -> null
        })
    }) {
        live(here.all.tasks, "Loading your tasks.") {
            item {
                val heading = when {
                    tasks.isEmpty() -> "No tasks yet."
                    narrowed.isEmpty() -> "Tasks"
                    waitCount > 0 -> "${capitalize(countWord(waitCount))} ${if (waitCount == 1) "task waits" else "tasks wait"} on you."
                    openCount > 0 -> "${capitalize(countWord(openCount))} ${if (openCount == 1) "task is" else "tasks are"} open."
                    else -> "Nothing is open."
                }
                val subtitle = when {
                    tasks.isEmpty() -> "Add a personal todo or give a task to an agent."
                    narrowed.isEmpty() -> null
                    openCount == 0 && waitCount == 0 -> if (narrowed.size == 1) "The one task is finished." else "All ${countWord(narrowed.size)} tasks are finished."
                    else -> listOfNotNull(
                        "${countWord(openCount)} open".takeIf { waitCount > 0 },
                        "${countWord(runCount)} running".takeIf { runCount > 0 },
                        "${countWord(doneCount)} finished today".takeIf { doneCount > 0 },
                    ).joinToString(", ").let { if (it.isEmpty()) "Nothing waits on you." else capitalize(it) + "." }
                }
                if (waitCount > 0) Say(underlined("", heading.substringBeforeLast(" wait"), heading.substringAfterLast(" wait").let { " wait$it" }), subtitle)
                else Say(heading, subtitle)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val choices = listOf("open" to "Open", "waiting" to "Waiting on you", "personal" to "My todos",
                            "finished" to "Finished", "all" to "All")
                        for ((choice, label) in choices) {
                            val count = when (choice) { "open" -> openCount; "waiting" -> waitCount; else -> null }
                            Chip(label, choice == filter, Modifier.widthIn(min = 44.dp), count = count, needsYou = choice == "waiting" && waitCount > 0) {
                                filter = choice
                            }
                        }
                    }
                    Segmented(listOf(Option("list", "List"), Option("board", "Board")), view, { view = it })
                    if (view == "list") Actions {
                        Chip("By agent", grouping == "agent") { grouping = "agent" }
                        Chip("All together", grouping == "flat") { grouping = "flat" }
                    }
                    Actions {
                        PlainButton(if (activeFilters) "More filters (on)" else "More filters") { more = !more }
                        PlainButton("Runs") { here.go(RunsRoute) }
                    }
                    if (more) {
                        Field("Title or #number") { Input(title, { title = it }, "Filter by title or number", placeholder = "Title or #42") }
                        Select("Status", listOf(Option("", "Any status")) + statusOptions, status, { status = it })
                        Select("Priority", listOf(Option("", "Any priority")) + priorityOptions, priority, { priority = it })
                        Select("Owner", listOf(Option("", "Any owner"), Option("personal", "Personal (Me)"), Option("unassigned", "Nobody yet")) +
                            here.all.agentList.map { Option(it.id, it.name) }, owner, { owner = it })
                        Select("Project", listOf(Option("", "Any project"), Option("none", "No project")) +
                            here.all.projects.value.orEmpty().map { Option(it.id, it.name) }, project, { project = it })
                        Select("Hierarchy", listOf(Option("", "All tasks"), Option("top", "Top-level only"),
                            Option("subtasks", "Subtasks only")), hierarchy, { hierarchy = it })
                        if (activeFilters) PlainButton("Clear filters") {
                            title = ""; status = ""; priority = ""; owner = ""; project = ""; hierarchy = ""
                        }
                    }
                    Trouble(work.error)
                }
            }
            if (shown.isEmpty() && tasks.isNotEmpty()) item {
                Note(if (narrowed.isEmpty() && activeFilters) "No task matches these filters." else when (filter) {
                    "open" -> "Nothing is open."
                    "waiting" -> "Nothing waits on you."
                    "personal" -> "No open personal todos."
                    "finished" -> "Nothing has finished yet."
                    else -> "There are no tasks."
                })
            }
            if (view == "board") {
                val columns = when {
                    status.isNotEmpty() -> listOf(status) + if (filter in listOf("open", "personal") && status !in listOf("done", "cancelled")) listOf("done") else emptyList()
                    filter == "finished" -> listOf("done", "cancelled")
                    filter == "all" || shown.any { it.status == "cancelled" } -> taskStatuses
                    else -> taskStatuses.dropLast(1)
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(columns, key = { it }) { status ->
                            val cards = shown.filter { it.status == status }
                            Column(Modifier.width(302.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Label("${taskStatus(status)} · ${cards.size}")
                                Hairline()
                                if (filter != "waiting" && status !in listOf("done", "cancelled")) {
                                    OutlineButton("+ Add todo", Modifier.fillMaxWidth()) { todo = ""; addTodo = status }
                                }
                                if (cards.isEmpty()) Note("No tasks here.")
                                for (task in cards) androidx.compose.runtime.key(task.id) {
                                    Raised {
                                        TaskListRow(here, task, task.id in approvals, task.id in failed, task.id in needsAgent,
                                            links.value?.get(task.id).orEmpty(), costs[task.id], !work.busy, { move(task, it) })
                                        MoveTask(task, !work.busy, { move(task, it) })
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (grouping == "flat") {
                items(shown, key = { it.id }) { task ->
                    TaskListRow(here, task, task.id in approvals, task.id in failed, task.id in needsAgent,
                        links.value?.get(task.id).orEmpty(), costs[task.id], !work.busy, { move(task, it) })
                }
            } else {
                val groups = shown.groupBy {
                    when {
                        owner.isEmpty() && it.id in waits -> "waiting"
                        it.kind == "personal" -> "personal"
                        else -> it.assigneeAgentId ?: it.askedAgentId ?: "unassigned"
                    }
                }
                val order = listOf("waiting") + here.all.inOrder.map { it.id } +
                    groups.keys.filter { it !in listOf("waiting", "unassigned", "personal") } + listOf("personal", "unassigned")
                for (group in order.distinct()) {
                    val members = groups[group] ?: continue
                    item(key = "group/$group") {
                        Label(when (group) {
                            "waiting" -> "Waiting on you"
                            "personal" -> "My todos"
                            "unassigned" -> "Unassigned"
                            else -> here.all.nameOf(group)
                        })
                    }
                    items(members, key = { it.id }) { task ->
                        TaskListRow(here, task, task.id in approvals, task.id in failed, task.id in needsAgent,
                            links.value?.get(task.id).orEmpty(), costs[task.id], !work.busy, { move(task, it) })
                    }
                }
            }
        }
    }
    addTodo?.let { selected ->
        Sheet("Add todo", { addTodo = null }, busy = work.busy, error = work.error,
            out = { PlainButton("Cancel") { addTodo = null } },
            main = {
                MainButton("Add", enabled = !work.busy && todo.isNotBlank()) {
                    work.run {
                        val selectedProject = project.takeUnless { it.isEmpty() || it == "none" }
                        here.api.tasks.create(NewTask(todo.trim(), personal = true, status = selected,
                            project = selectedProject, inheritProject = selectedProject == null))
                        addTodo = null
                        refresh()
                    }
                }
            },
        ) { Field("Todo title") { Input(todo, { todo = it }, "Todo title", enabled = !work.busy) } }
    }
    tasks.firstOrNull { it.id == completing }?.let { task ->
        CompleteTaskSheet(task, tasks, work.busy, work.error, { completing = null }) { move(task, "done", it) }
    }
}

@Composable
internal fun CompleteTaskSheet(task: Task, tasks: List<Task>, busy: Boolean, error: String?, close: () -> Unit, complete: (Boolean) -> Unit) {
    val descendants = taskDescendants(tasks, task.id)
    val count = tasks.count { it.id in descendants && it.open }
    Sheet("Mark as done?", close, "Task #${task.number} has $count open ${if (count == 1) "subtask" else "subtasks"}.",
        busy = busy, error = error, out = { PlainButton("Cancel", enabled = !busy, onClick = close) },
        main = {
            Column {
                OutlineButton("Complete this task only", enabled = !busy) { complete(false) }
                MainButton("Complete this task and open subtasks", enabled = !busy && count > 0) { complete(true) }
            }
        },
    ) { Note(task.title) }
}

@Composable
private fun TaskListRow(here: Here, task: Task, approval: Boolean, failed: Boolean, pick: Boolean, links: List<TaskTrackerLink>,
                        cost: TaskCost?, enabled: Boolean, move: (String) -> Unit) {
    val history = here.all.runs.value.orEmpty().filter { it.taskId == task.id }
    val running = history.firstOrNull { it.status == "running" }
    val who = task.assigneeAgentId?.let(here.all::nameOf)
    val person = task.kind == "personal"
    val title = when {
        person -> taskStatus(task.status)
        approval -> "Waiting on you"
        failed -> "Failed"
        pick && task.open -> "Pick an agent"
        task.status == "done" -> "Finished ${agoWords(task.updatedAt, here.all.now)}"
        !task.open -> taskStatus(task.status)
        running != null -> "Running, ${shortDuration(running.startedAt ?: running.createdAt, here.all.now).replaceFirstChar(Char::lowercase)}"
        history.any { it.status == "queued" } -> "Starting"
        history.firstOrNull()?.status == "failed" -> "Last run failed"
        task.status == "todo" && who != null -> "Next up"
        task.status in listOf("todo", "backlog") && task.assigneeTeamId != null -> "With its team"
        task.status in listOf("todo", "backlog") && who == null -> "Needs an agent"
        else -> taskStatus(task.status)
    }
    val tone = when {
        !person && (approval || failed || pick) -> Tone.YOU
        running != null && task.open -> Tone.ALIVE
        else -> Tone.NONE
    }
    val project = here.all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.name
    val team = here.all.teams.value.orEmpty().firstOrNull { it.id == task.assigneeTeamId }?.name
    val summary = "Task ${task.number}" + (if (task.priority == "medium") "" else ", ${task.priority} priority") +
        ". " + if (person) "You · Personal" else (who ?: team?.let { "Given to $it" } ?: "Nobody yet") + (project?.let { ", in $it" } ?: "") + "."
    val priced = cost?.costE7
    val price = if (priced != null) money(priced) + if (cost.unpriced) "+" else "" else "No price".takeIf { cost?.unpriced == true }
    Column(Modifier.padding(bottom = 6.dp)) {
        ListRow(task.title, summary, { here.go(TaskRoute(task.id)) }, noteLines = Int.MAX_VALUE, line = false,
            leading = if (person) null else ({
                AgentFace(task.assigneeAgentId, who ?: team ?: "?", ring = when (tone) {
                    Tone.YOU -> Ring.YOU
                    Tone.ALIVE -> Ring.WORKING
                    else -> null
                })
            }))
        if (person) Check(if (task.status == "done") "Reopen ${task.title}" else "Mark ${task.title} as done", task.status == "done",
            { move(if (it) "done" else "todo") }, enabled = enabled)
        Row(Modifier.padding(start = if (person) 2.dp else 40.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Dot(tone)
            Note(listOfNotNull(title, price).joinToString(" · "))
        }
        for (link in links) Badge("${trackerProvider(link.kind)} ${link.externalKey}")
        Hairline()
    }
}

@Composable
private fun MoveTask(task: Task, enabled: Boolean, move: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PlainButton("Move", Modifier.semantics { contentDescription = "Move ${task.title}" }, enabled = enabled) { open = true }
        if (open) Menu("Move ${task.title}", { open = false }) {
            for (status in taskStatuses.filterNot { it == task.status }) MenuItem(taskStatus(status), {
                open = false
                move(status)
            })
        }
    }
}
