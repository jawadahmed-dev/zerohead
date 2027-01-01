package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.TaskFilters
import app.zerohead.mobile.lib.TaskNeed
import app.zerohead.mobile.lib.TaskState
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.groupByState
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.plainLine
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.taskStatuses
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskCost
import app.zerohead.mobile.model.TaskTrackerLink
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Badge
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Empty
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.FoldLine
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.quiet
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.work.rememberRoutines
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** Finished cards in a column of the board. The list has them all. */
private const val CARDS_OVER = 20

/** So many later tasks are not worth folding. */
private const val FEW = 2

private val hierarchies = listOf(Option("", "All tasks"), Option("top", "Top-level only"), Option("subtasks", "Subtasks only"))

/** One part of the list. [folds]: one line with its number until it is opened. */
private class Group(val name: String, val label: String, val tasks: List<Task>, val folds: Boolean = false)

/**
 * Tasks on a phone: what needs the owner, then what goes on, and the rest as one line each with its
 * number. Whose tasks, and how they stand, are two quiet controls beside the title.
 */
@Composable
internal fun PhoneTasks(here: Here) {
    val all = here.all
    var board by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf("") }
    var owner by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf("") }
    var hierarchy by rememberSaveable { mutableStateOf("") }
    /** The names of the groups that were opened. */
    var opened by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var addTodo by remember { mutableStateOf<String?>(null) }
    val grouping = here.phone.appearance.tasksGrouping
    val moves = rememberTaskMoves(here)
    val tasks = all.tasks.value.orEmpty()
    val links = rememberTrackerLinks(here, tasks)
    val costs = rememberTaskCosts(here, tasks)
    val routines = rememberRoutines(here)
    val states = rememberTaskStates(here)
    val runs = all.runs.value.orEmpty().groupBy { it.taskId }

    val filters = TaskFilters(status, owner, project, title, priority, hierarchy)
    val searched = filters.copy(owner = "") != TaskFilters()
    val shown = tasks.filter(filters::matches)
        .sortedWith(compareBy<Task> { when (states(it).tone) { Tone.YOU -> 0; Tone.ALIVE -> 1; else -> 2 } }.thenByDescending { it.updatedAt }.thenByDescending { it.number })
    val byNeed = groupByState(shown, states).toMap()
    val over = byNeed[TaskNeed.OVER].orEmpty()
    val open = when (grouping) {
        "flat" -> listOf(Group("flat", "", shown - over.toSet()))
        "agent" -> {
            val waiting = byNeed[TaskNeed.WAITING].orEmpty().takeIf { owner.isEmpty() }.orEmpty()
            val rest = (shown - over.toSet() - waiting.toSet()).groupBy { if (it.kind == "personal") "personal" else it.assigneeAgentId ?: it.askedAgentId ?: "unassigned" }
            val order = all.inOrder.map { it.id } + rest.keys.filter { it != "unassigned" && it != "personal" } + listOf("personal", "unassigned")
            listOf(Group(WAITING, "", waiting)) + order.distinct().mapNotNull { who ->
                rest[who]?.let { Group(who, when (who) { "personal" -> "My todos"; "unassigned" -> "Unassigned"; else -> all.nameOf(who) }, it) }
            }
        }
        else -> {
            // Folded only under something that matters more, and when that saves room.
            var calm = true
            (byNeed - TaskNeed.OVER).map { (need, members) ->
                val later = need == TaskNeed.PERSONAL || need == TaskNeed.NEXT
                Group(if (need == TaskNeed.WAITING) WAITING else need.name, if (need == TaskNeed.WORKING) "Working" else need.label, members, folds = later && !calm && members.size > FEW).also { if (!later) calm = false }
            }
        }
    }.filter { it.tasks.isNotEmpty() }
    val groups = open + listOfNotNull(Group(TaskNeed.OVER.name, TaskNeed.OVER.label, over, folds = true).takeIf { over.isNotEmpty() })

    @Composable
    fun Line(task: Task, modifier: Modifier = Modifier) =
        PhoneTaskRow(here, task, states(task), runs[task.id].orEmpty(), links[task.id].orEmpty(), costs[task.id], !moves.work.busy, modifier) { moves.move(task, it) }

    Screen(here.onBack, dock = { TodoDock(here) }, top = 4.dp) {
        item("head") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Tasks", Modifier.semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp), maxLines = 1)
                Box(Modifier.weight(1f), Alignment.CenterEnd) { Whose(here, owner) { owner = it } }
                HowShown(here, board, { board = it }, searched) { searching = true }
            }
            if (searched) Row(verticalAlignment = Alignment.CenterVertically) {
                Note(
                    "Only " + listOfNotNull(
                        title.trim().takeIf { it.isNotEmpty() }?.let { "“$it”" }, status.takeIf { it.isNotEmpty() }?.let(::taskStatus),
                        priority.takeIf { it.isNotEmpty() }?.let { "${capitalize(it)} priority" },
                        project.takeIf { it.isNotEmpty() }?.let { id -> if (id == "none") "No project" else all.projects.value.orEmpty().firstOrNull { it.id == id }?.name },
                        hierarchies.firstOrNull { it.value == hierarchy && hierarchy.isNotEmpty() }?.label,
                    ).joinToString(", "),
                    Modifier.weight(1f),
                )
                TextLink("Clear filters") { title = ""; status = ""; priority = ""; project = ""; hierarchy = "" }
            }
            Trouble(moves.work.error)
        }
        live(all.tasks, "Loading your tasks.") {
            if (tasks.isEmpty()) item("none") {
                Empty("No tasks yet", "A task is started in the chat with an agent: write what you want, or press the plus beside the box there. It is listed here while it goes on.", Lucide.ListChecks) {
                    OutlineButton("Open the chat") { here.openLead() }
                }
            } else if (shown.isEmpty()) item("none") { Note(if (searched) "No task matches these filters." else "No tasks here.", Modifier.padding(top = 14.dp)) }
            else if (open.isEmpty() && !board) item("none") { Note("Nothing is open.", Modifier.padding(top = 14.dp, bottom = 6.dp)) }

            if (board && tasks.isNotEmpty()) item("board") {
                val columns = if (status.isNotEmpty()) listOf(status) else if (shown.any { it.status == "cancelled" }) taskStatuses else taskStatuses - "cancelled"
                // It begins where there is something to see.
                val at = rememberLazyListState(columns.indexOfFirst { column -> shown.any { it.status == column } }.coerceAtLeast(0))
                LazyRow(Modifier.padding(top = 10.dp).wider(Sides), at, PaddingValues(horizontal = Sides), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(columns, key = { it }) { column ->
                        val cards = shown.filter { it.status == column }
                        val ended = column == "done" || column == "cancelled"
                        Column(Modifier.width(302.dp), Arrangement.spacedBy(8.dp)) {
                            Text("${taskStatus(column)}, ${cards.size}", Modifier.semantics { heading() }, Zh.type.label)
                            if (!ended) OutlineButton("Add todo", Modifier.fillMaxWidth(), icon = Lucide.Plus) { addTodo = column }
                            if (cards.isEmpty()) Note("No tasks here.")
                            for (task in if (ended) cards.take(CARDS_OVER) else cards) key(task.id) {
                                Raised {
                                    Line(task)
                                    MoveTask(task, !moves.work.busy) { moves.move(task, it) }
                                }
                            }
                            if (ended && cards.size > CARDS_OVER) Note("The list has ${cards.size - CARDS_OVER} more.")
                        }
                    }
                }
            } else for (group in groups) {
                // What was searched for is never hidden under a line.
                val unfolded = !group.folds || searched || group.name in opened.split(',')
                when {
                    group.name == WAITING -> item("group/$WAITING") {
                        val count = group.tasks.size
                        Row(Modifier.padding(top = 14.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Sun(count)
                            val words = if (count == 1) "Needs you" else "Need you"
                            Text(words, Modifier.semantics { heading(); contentDescription = "$words, $count" }, Zh.type.slip)
                        }
                    }
                    group.folds -> item("group/${group.name}") {
                        FoldLine("${group.label}, ${group.tasks.size}", unfolded, Modifier.padding(top = 10.dp)) {
                            opened = (if (unfolded) opened.split(',') - group.name else opened.split(',') + group.name).filter { it.isNotEmpty() }.joinToString(",")
                        }
                    }
                    group.label.isNotEmpty() -> item("group/${group.name}") {
                        Text("${group.label}, ${group.tasks.size}", Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() }, Zh.type.quiet, Zh.colors.textSecondary)
                    }
                }
                if (unfolded) items(group.tasks, key = { it.id }) { Line(it, moving()) }
            }
            item("week") {
                val many = routines.value?.size ?: 0
                FoldLine(if (many > 0) "Every week, $many" else "Every week", null, Modifier.padding(top = 10.dp)) { here.go(WeekRoute) }
            }
        }
    }

    if (searching) Sheet(
        "Search and filter", { searching = false },
        out = { PlainButton("Close") { searching = false } },
        more = if (!searched) null else ({ PlainButton("Clear filters") { title = ""; status = ""; priority = ""; project = ""; hierarchy = "" } }),
        main = { MainButton(if (shown.size == 1) "Show 1 task" else "Show ${shown.size} tasks") { searching = false } },
    ) {
        Field("Title or #number") { Input(title, { title = it }, "Filter by title or number", placeholder = "Title or #42") }
        PickRow("Status", listOf(Option("", "Any status")) + statusOptions, status, { status = it })
        PickRow("Priority", listOf(Option("", "Any priority")) + priorityOptions, priority, { priority = it })
        PickRow("Project", listOf(Option("", "Any project"), Option("none", "No project")) + all.projects.value.orEmpty().map { Option(it.id, it.name) }, project, { project = it })
        PickRow("Subtasks", hierarchies, hierarchy, { hierarchy = it })
    }
    addTodo?.let { AddTodoSheet(here, it, project) { addTodo = null } }
    moves.Asks()
}

private const val WAITING = "waiting"

/** The sun with its number, as large as the words beside it. They say the same. */
@Composable
private fun Sun(count: Int) = Box(Modifier.size(24.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).background(Zh.colors.needsDisc, CircleShape), Alignment.Center) {
    Text(
        if (count > 99) "99+" else "$count", Modifier.semantics { hideFromAccessibility() },
        Zh.type.small.copy(fontSize = if (count > 99) 10.sp else 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(700)), Zh.colors.needsDiscText, maxLines = 1,
    )
}

@Composable
private fun LazyItemScope.moving(): Modifier = if (Zh.still) Modifier else Modifier.animateItem()

@Composable
private fun Whose(here: Here, owner: String, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val word = when (owner) {
        "" -> "Everyone"
        "personal" -> "My todos"
        "unassigned" -> "Nobody yet"
        else -> here.all.nameOf(owner)
    }
    Box {
        Row(
            Modifier.press { open = true }.semantics { contentDescription = "Whose tasks: $word" }.heightIn(min = Finger).padding(horizontal = 8.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Text(word, Modifier.weight(1f, fill = false), Zh.type.quiet, Zh.colors.textSecondary, maxLines = 1)
            Icon(Lucide.ChevronDown, size = 16.dp, color = Zh.colors.textMuted)
        }
        if (open) Menu("Whose tasks", { open = false }) {
            @Composable
            fun Who(id: String, name: String, face: @Composable () -> Unit) = Row(
                Modifier.fillMaxWidth().press { open = false; choose(id) }.semantics { if (owner == id) selected = true }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp), Alignment.Center) { face() }
                Text(name, Modifier.weight(1f), Zh.type.body.copy(lineHeight = 20.sp, fontWeight = FontWeight(if (owner == id) 600 else 400)))
                Box(Modifier.width(15.dp)) { if (owner == id) Icon(Lucide.Check, size = 15.dp) }
            }
            Who("", "Everyone") { Icon(Lucide.Users, size = 19.dp, color = Zh.colors.textSecondary) }
            Who("personal", "My todos") { Icon(Lucide.User, size = 19.dp, color = Zh.colors.textSecondary) }
            for (agent in here.all.inOrder) Who(agent.id, agent.name) { AgentFace(agent.id, agent.name, mood = Mood.IDLE, size = 26.dp) }
            Who("unassigned", "Nobody yet") { Icon(Lucide.CircleDashed, size = 19.dp, color = Zh.colors.textSecondary) }
        }
    }
}

/** How the tasks stand, and the way to the search and to the week. */
@Composable
private fun HowShown(here: Here, board: Boolean, onBoard: (Boolean) -> Unit, searched: Boolean, search: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val appearance = here.phone.appearance
    Box {
        IconButton(
            Lucide.SlidersHorizontal, if (searched) "View and filters (on)" else "View and filters",
            Modifier.background(if (searched) Zh.colors.current else Color.Transparent, ControlShape), color = Zh.colors.textSecondary, size = 20.dp,
        ) { open = true }
        if (open) Menu("View and filters", { open = false }) {
            MenuItem("Search and filter", { open = false; search() }, Lucide.Search)
            MenuItem("Every week", { open = false; here.go(WeekRoute) }, Lucide.Repeat)
            MenuLine()
            MenuLabel("Show as")
            MenuItem("List", { open = false; onBoard(false) }, Lucide.List, current = !board, check = true)
            MenuItem("Board", { open = false; onBoard(true) }, Lucide.Columns3, current = board, check = true)
            if (!board) {
                MenuLine()
                MenuLabel("Group the list")
                for ((by, label) in listOf("state" to "By what it needs", "agent" to "By agent", "flat" to "All together")) {
                    MenuItem(label, { open = false; appearance.groupTasks(by) }, current = appearance.tasksGrouping == by, check = true)
                }
            }
        }
    }
}

/** "4 min", "3 h", "2 days": short enough for the end of a row. */
private fun shortSince(ms: Long, now: Long): String? {
    val min = maxOf(0, (now - ms) / 60_000)
    val days = min / (24 * 60)
    return when {
        ms == 0L -> null
        min < 1 -> "Now"
        min < 60 -> "$min min"
        days < 1 -> "${min / 60} h"
        else -> "$days ${if (days == 1L) "day" else "days"}"
    }
}

/** A task: its character acting out how it goes, the title, one line with what happens now, and for how long. */
@Composable
private fun PhoneTaskRow(
    here: Here, task: Task, state: TaskState, runs: List<Run>, links: List<TaskTrackerLink>, cost: TaskCost?, enabled: Boolean, modifier: Modifier, move: (String) -> Unit,
) {
    val all = here.all
    val person = task.kind == "personal"
    val who = task.assigneeAgentId?.let(all::nameOf)
    val team = all.teams.value.orEmpty().firstOrNull { it.id == task.assigneeTeamId }?.name
    val asked = all.approvals.value.orEmpty().firstOrNull { it.taskId == task.id && it.status == "pending" }
    val question = all.inbox.value?.items.orEmpty().firstOrNull { it.needsYou && it.taskId == task.id }
    val going = runs.firstOrNull { it.status == "running" }.takeIf { state.tone == Tone.ALIVE }
    val colors = Zh.colors

    val detail = when {
        state.failed -> errorFirst(runs.firstOrNull { it.status == "failed" }?.error)
        state.tone != Tone.YOU -> null
        asked != null -> asked.title
        question != null -> question.title
        task.status == "in_review" -> plainLine(runs.firstOrNull { it.status == "succeeded" }?.resultText.orEmpty())
        state.text == "Waiting on you" -> "a part of it asks"
        else -> null
    }?.trim()?.ifEmpty { null }
    val line: AnnotatedString = when {
        going != null -> AnnotatedString(RunLiveWords(here, going).removeSuffix("."))
        detail != null || state.tone == Tone.YOU -> rich {
            if (state.tone == Tone.YOU) colored(state.text, colors.light) else append(state.text)
            if (detail != null) append(": $detail")
        }
        else -> AnnotatedString(
            listOfNotNull(
                if (task.open) state.text else taskStatus(task.status),
                if (person) null else who ?: team?.let { "Given to $it" },
                all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.name,
                "${capitalize(task.priority)} priority".takeIf { task.priority == "high" || task.priority == "urgent" },
                // An unknown price is said, and never as nothing.
                cost?.costE7?.let { money(it) + if (cost.unpriced) "+" else "" } ?: "No price".takeIf { cost?.unpriced == true },
            ).joinToString(" · "),
        )
    }
    val since = shortSince(if (going != null) going.startedAt ?: going.createdAt else if (state.tone == Tone.YOU) asked?.createdAt ?: question?.createdAt ?: task.updatedAt else task.updatedAt, all.now)
    val large = largeLetters

    Row(modifier.fillMaxWidth().wider(10.dp)) {
        if (person) {
            val done = task.status == "done"
            Box(
                Modifier.padding(start = 6.dp, top = 3.dp).size(44.dp).clip(ControlShape).toggleable(done, enabled = enabled, role = Role.Checkbox) { move(if (it) "done" else "todo") }
                    .semantics { contentDescription = if (done) "Reopen ${task.title}" else "Mark ${task.title} as done" },
                Alignment.Center,
            ) {
                val shape = corner(7.dp)
                Box(Modifier.size(22.dp).background(if (done) colors.text else Color.Transparent, shape).border(2.dp, if (done) colors.text else colors.fieldLine, shape), Alignment.Center) {
                    if (done) Icon(Lucide.Check, size = 16.dp, color = colors.page)
                }
            }
        }
        Row(
            Modifier.weight(1f).press(shape = InputShape) { here.go(TaskRoute(task.id)) }
                .semantics { contentDescription = listOfNotNull(task.title, who ?: team ?: "You".takeIf { person }, line.text, since).joinToString(", ") }
                .heightIn(min = 56.dp).padding(start = if (person) 12.dp else 6.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            if (!person) Box(Modifier.width(44.dp).heightIn(min = 40.dp), Alignment.Center) {
                AgentFace(
                    task.assigneeAgentId, who ?: team ?: "?",
                    ring = when (state.tone) { Tone.YOU -> Ring.YOU; Tone.ALIVE -> Ring.WORKING; else -> null },
                    mood = if (state.failed) Mood.FAILED else if (!task.open && state.tone != Tone.YOU) Mood.IDLE else null, size = 37.dp,
                )
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    Text(task.title, Modifier.weight(1f), Zh.type.body.copy(fontSize = 15.5.sp, lineHeight = 20.sp, fontWeight = FontWeight(650)))
                    if (!large && since != null) Text(since, style = Zh.type.small.copy(lineHeight = 20.sp), color = colors.textMuted, maxLines = 1)
                }
                Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp)) {
                    if (going != null) Box(Modifier.heightIn(min = 20.dp), Alignment.Center) { Dot(Tone.ALIVE, size = 8.dp) }
                    Text(line, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = colors.textSecondary, maxLines = if (large) 4 else 2)
                }
                if (large && since != null) Text(since, style = Zh.type.small, color = colors.textMuted)
                if (links.isNotEmpty()) Actions(Modifier.padding(top = 5.dp)) { for (link in links) Badge("${trackerProvider(link.kind)} ${link.externalKey}") }
            }
        }
    }
}
