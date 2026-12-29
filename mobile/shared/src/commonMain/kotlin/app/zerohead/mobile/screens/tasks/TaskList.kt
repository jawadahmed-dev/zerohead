package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.TaskFilters
import app.zerohead.mobile.lib.TaskNeed
import app.zerohead.mobile.lib.TaskState
import app.zerohead.mobile.lib.TaskStateFacts
import app.zerohead.mobile.lib.asSentence
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.groupByState
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.taskCompletionBlocker
import app.zerohead.mobile.lib.taskDescendants
import app.zerohead.mobile.lib.taskPriorities
import app.zerohead.mobile.lib.taskState
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.taskStatuses
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskCost
import app.zerohead.mobile.model.TaskTrackerLink
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Badge
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Chip
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Inset
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.LocalSides
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.SceneShape
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.StateWords
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

internal val statusOptions = taskStatuses.map { Option(it, taskStatus(it)) }
internal val priorityOptions = taskPriorities.map { Option(it, capitalize(it)) }

/** What each task is doing, in the words that every list and page says of it. */
@Composable
internal fun rememberTaskStates(here: Here): (Task) -> TaskState {
    val approvals = here.all.approvals.value.orEmpty().mapNotNull { it.taskId }.toSet()
    val failed = here.all.unseenFailed.value.orEmpty().filter { it.status == "failed" && it.seenAt == null }.mapNotNull { it.taskId }.toSet()
    val needsAgent = here.all.inbox.value?.items.orEmpty().filter { it.kind == "team_task" && it.doneAt == null }.mapNotNull { it.taskId }.toSet()
    val runs = here.all.runs.value.orEmpty().groupBy { it.taskId }
    val agents = here.all.agentList.associateBy { it.id }
    return { task ->
        taskState(task, TaskStateFacts(
            here.all.now, agents[task.assigneeAgentId], task.id in approvals, task.id in failed, runs[task.id].orEmpty(), task.id in needsAgent,
        ))
    }
}

@Composable
fun TasksScreen(here: Here) {
    if (!Zh.desk) return TasksPage(here, false)
    BoxWithConstraints { TasksPage(here, maxWidth >= 680.dp) }
}

/** [wide]: in a window, with room for the name and the filters in one line and a row's facts in columns. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TasksPage(here: Here, wide: Boolean) {
    val desk = Zh.desk
    var filter by rememberSaveable { mutableStateOf("open") }
    var view by rememberSaveable { mutableStateOf("list") }
    val grouping = here.phone.appearance.tasksGrouping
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
    val approvals = here.all.approvals.value.orEmpty().filter { it.taskId != null }.associateBy { it.taskId }
    val failed = here.all.unseenFailed.value.orEmpty().filter { it.status == "failed" && it.seenAt == null }.mapNotNull { it.taskId }.toSet()
    val needsAgent = here.all.inbox.value?.items.orEmpty().filter { it.kind == "team_task" && it.doneAt == null }.mapNotNull { it.taskId }.toSet()
    val waits = approvals.keys + failed + needsAgent
    val costRows = rememberLive(here.computer, here.key("costs/by-task"), { it.name == "run.finished" }, ask = ids.isNotEmpty()) {
        here.api.tasks.costs()
    }
    val costs = costRows.value.orEmpty().associateBy { it.taskId }
    val runs = here.all.runs.value.orEmpty().groupBy { it.taskId }
    val states = rememberTaskStates(here)
    fun state(task: Task) = states(task)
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
    val waitCount = narrowed.count { it.id in waits }
    val activeFilters = filters != TaskFilters()
    val filtersOpen = more || activeFilters || filter == "waiting" || filter == "all"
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

    @Composable
    fun Row(task: Task) = TaskListRow(here, task, state(task), approvals[task.id], runs[task.id].orEmpty(),
        links.value?.get(task.id).orEmpty(), costs[task.id], !work.busy, wide, { move(task, it) })

    @Composable
    fun Top() {
        val pages = listOf(Filter("open", "Now"), Filter("week", "Every week"), Filter("personal", "My todos"), Filter("finished", "Finished"))
        if (wide) return Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text("Tasks", Modifier.padding(end = 12.dp).semantics { heading() }, Zh.type.say)
            Box(Modifier.weight(1f)) { Filters(pages, filter, { filter = it }, over = 0.dp) }
            if (filter != "week") {
                PlainButton("More filters", icon = Lucide.SlidersHorizontal) { more = !more }
                Inset(listOf(Option("list", "", "List", icon = Lucide.List), Option("board", "", "Board", icon = Lucide.Columns3)), view, { view = it })
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Say("Tasks", modifier = Modifier.weight(1f))
            if (filter != "week") {
                IconButton(Lucide.SlidersHorizontal, if (activeFilters) "More filters (on)" else "More filters") { more = !more }
                Inset(listOf(Option("list", "", "List", icon = Lucide.List), Option("board", "", "Board", icon = Lucide.Columns3)), view, { view = it })
            }
        }
        Filters(pages, filter, { filter = it }, Modifier.padding(bottom = 6.dp))
    }

    @Composable
    fun FilterFields() {
        if (!filtersOpen) return
        val fields: List<@Composable (Modifier) -> Unit> = listOf(
            { Field("Title or #number", it) { Input(title, { title = it }, "Filter by title or number", placeholder = "Title or #42") } },
            { Select("Status", listOf(Option("", "Any status")) + statusOptions, status, { status = it }, it) },
            { Select("Priority", listOf(Option("", "Any priority")) + priorityOptions, priority, { priority = it }, it) },
            { Select("Owner", listOf(Option("", "Any owner"), Option("personal", "Personal (Me)"), Option("unassigned", "Nobody yet")) +
                here.all.agentList.map { Option(it.id, it.name) }, owner, { owner = it }, it) },
            { Select("Project", listOf(Option("", "Any project"), Option("none", "No project")) +
                here.all.projects.value.orEmpty().map { Option(it.id, it.name) }, project, { project = it }, it) },
            { Select("Hierarchy", listOf(Option("", "All tasks"), Option("top", "Top-level only"),
                Option("subtasks", "Subtasks only")), hierarchy, { hierarchy = it }, it) },
        )
        Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
            Actions {
                Chip("Waiting on you", filter == "waiting", count = waitCount, needsYou = waitCount > 0) { filter = "waiting" }
                Chip("All", filter == "all") { filter = "all" }
            }
            if (view == "list") Actions {
                for ((by, label) in listOf("state" to "By what it needs", "agent" to "By agent", "flat" to "All together")) {
                    Chip(label, grouping == by, role = Role.RadioButton) { here.phone.appearance.groupTasks(by) }
                }
            }
            if (wide) for (line in fields.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                for (field in line) field(Modifier.weight(1f))
            } else for (field in fields) field(Modifier)
            if (activeFilters) PlainButton("Clear filters") {
                title = ""; status = ""; priority = ""; owner = ""; project = ""; hierarchy = ""
            }
        }
    }

    @Composable
    fun Bottom() = TaskDock(here, preferred = when {
        filter == "personal" -> Assignee.PERSONAL
        owner.isNotBlank() && owner != "unassigned" -> owner
        else -> null
    }, skills = true)

    val columns = when {
        status.isNotEmpty() -> listOf(status) + if (filter in listOf("open", "personal") && status !in listOf("done", "cancelled")) listOf("done") else emptyList()
        filter == "finished" -> listOf("done", "cancelled")
        filter == "all" || shown.any { it.status == "cancelled" } -> taskStatuses
        else -> taskStatuses.dropLast(1)
    }

    if (filter == "week") return WeekView(here) { Top() }

    if (desk && view == "board") Column(Modifier.fillMaxSize().padding(top = 26.dp)) {
        CompositionLocalProvider(LocalSides provides if (wide) 36.dp else 20.dp) {
            Column(Modifier.weight(1f).padding(horizontal = LocalSides.current)) {
                Top()
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    FilterFields()
                    Trouble(work.error)
                }
                Loaded(here.all.tasks, "Loading your tasks.") {
                    DeskBoard(
                        columns, shown, !work.busy, canAdd = { filter != "waiting" && it !in listOf("done", "cancelled") },
                        empty = { if (it == "done" && filter in listOf("open", "personal")) "Drop here to finish a task." else "No tasks here." },
                        modifier = Modifier.weight(1f), onAdd = { todo = ""; addTodo = it }, move = { task, to -> move(task, to) },
                    ) { task -> BoardTask(here, task, state(task), links.value?.get(task.id).orEmpty(), !work.busy) { move(task, it) } }
                }
            }
            Bottom()
        }
    } else Screen(here.onBack, dock = { Bottom() }, wide = if (desk) Wide.LIST else Wide.WORDS) {
        live(here.all.tasks, "Loading your tasks.") {
            item {
                Top()
                if (tasks.isEmpty()) Note("No tasks yet. Add a personal todo or give a task to an agent.")
                FilterFields()
                Trouble(work.error)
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
                                        Row(task)
                                        MoveTask(task, !work.busy, { move(task, it) })
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (grouping == "flat" || (grouping == "state" && filter == "finished")) {
                items(shown, key = { it.id }) { Row(it) }
            } else if (grouping == "state") {
                for ((need, members) in groupByState(shown, { state(it) })) {
                    if (need == TaskNeed.WAITING) item(key = "group/$need") {
                        Column(Modifier.padding(top = 8.dp).fillMaxWidth().background(Zh.colors.raised, SceneShape).padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                GroupName(need.label)
                                NeedsDisc(members.size)
                            }
                            for (task in members) androidx.compose.runtime.key(task.id) { Row(task) }
                        }
                    } else {
                        item(key = "group/$need") { GroupName(need.label, Modifier.padding(top = 22.dp, bottom = 2.dp)) }
                        items(members, key = { it.id }) { Row(it) }
                    }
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
                        GroupName(when (group) {
                            "waiting" -> "Needs you"
                            "personal" -> "My todos"
                            "unassigned" -> "Unassigned"
                            else -> here.all.nameOf(group)
                        }, Modifier.padding(top = 22.dp, bottom = 2.dp))
                    }
                    items(members, key = { it.id }) { Row(it) }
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
internal fun GroupName(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, Zh.type.slip)

@Composable
private fun TaskListRow(here: Here, task: Task, state: TaskState, asked: Approval?, runs: List<Run>, links: List<TaskTrackerLink>,
                        cost: TaskCost?, enabled: Boolean, wide: Boolean, move: (String) -> Unit) {
    val who = task.assigneeAgentId?.let(here.all::nameOf)
    val person = task.kind == "personal"
    val project = here.all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.name
    val team = here.all.teams.value.orEmpty().firstOrNull { it.id == task.assigneeTeamId }?.name
    val going = runs.firstOrNull { it.status == "running" }
    val facts = "Task ${task.number}" + (if (task.priority == "high" || task.priority == "urgent") ", ${task.priority} priority" else "") +
        ". " + (if (person) "You · Personal" else (who ?: team?.let { "Given to $it" } ?: "Nobody yet")) + (project?.let { ", in $it" } ?: "") + "."
    // What matters now: the question that waits, else the step it is at.
    val line = when {
        person -> facts
        asked != null -> "${if (asked.agentId.isEmpty()) "You asked" else "${here.all.nameOf(asked.agentId)} asks"}: ${asSentence(asked.title)}"
        going != null -> RunLiveWords(here, going)
        else -> facts
    }
    val priced = cost?.costE7
    val price = if (priced != null) money(priced) + if (cost.unpriced) "+" else "" else "No price".takeIf { cost?.unpriced == true }
    Column {
        ListRow(task.title, line, { here.go(TaskRoute(task.id)) }, noteLines = if (wide) 1 else 3, line = false,
            leading = if (person) null else ({
                AgentFace(task.assigneeAgentId, who ?: team ?: "?", ring = when (state.tone) {
                    Tone.YOU -> Ring.YOU
                    Tone.ALIVE -> Ring.WORKING
                    else -> null
                }, size = if (wide) 44.dp else 32.dp)
            }), trailing = if (!wide) null else ({
                StateWords(state.tone, state.text, Modifier.width(210.dp))
                Text(price.orEmpty(), Modifier.width(72.dp), Zh.type.small, Zh.colors.textMuted, align = TextAlign.End, maxLines = 1)
            }), under = if (wide) null else ({ StateWords(state.tone, state.text, end = price) }))
        if (person) Check(if (task.status == "done") "Reopen ${task.title}" else "Mark ${task.title} as done", task.status == "done",
            { move(if (it) "done" else "todo") }, enabled = enabled)
        for (link in links) Badge("${trackerProvider(link.kind)} ${link.externalKey}")
    }
}

/** A card of the board in a window (`.board-link`): what it is, what it waits for, and whose it is. */
@Composable
private fun BoardTask(here: Here, task: Task, state: TaskState, links: List<TaskTrackerLink>, enabled: Boolean, move: (String) -> Unit) {
    val person = task.kind == "personal"
    val project = here.all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.name
    val who = task.assigneeAgentId?.let(here.all::nameOf) ?: here.all.teams.value.orEmpty().firstOrNull { it.id == task.assigneeTeamId }?.name
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().press(shape = CardShape) { here.go(TaskRoute(task.id)) }.semantics(mergeDescendants = true) {}.padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 4.dp), Arrangement.spacedBy(5.dp)) {
            Note(listOfNotNull("#${task.number}", "${capitalize(task.priority)} priority", project).joinToString(" · "))
            Text(task.title, style = Zh.type.body.copy(lineHeight = 20.sp, fontWeight = FontWeight(600)))
            if (state.tone != Tone.NONE) StateWords(state.tone, state.text)
        }
        for (link in links) Badge("${trackerProvider(link.kind)} ${link.externalKey}")
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 5.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (!person) AgentFace(task.assigneeAgentId, who ?: "?", ring = if (state.tone == Tone.YOU) Ring.YOU else if (state.tone == Tone.ALIVE) Ring.WORKING else null, size = 26.dp)
            Text(if (person) "You · Personal" else who ?: "Nobody yet", Modifier.weight(1f), Zh.type.small, Zh.colors.textSecondary, maxLines = 1)
            MoveTask(task, enabled, move)
        }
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
