package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.inbox.InboxRow
import app.zerohead.mobile.shell.Here

@Composable
fun TasksScreen(here: Here) = Screen {
    item { Say("Tasks") }
    live(here.all.tasks) { all ->
        // The owner's own todos are nobody's work, and are marked as his.
        val open = all.filter { it.open }.sortedByDescending { it.updatedAt }
        val done = all.filter { !it.open }.sortedByDescending { it.updatedAt }.take(30)
        if (all.isEmpty()) item { Note("No tasks yet.", Modifier.padding(top = 16.dp)) }
        for ((name, some) in listOf("Open" to open, "Finished" to done)) {
            if (some.isEmpty()) continue
            item(key = name) { Label(name) }
            items(some, { it.id }) { task ->
                val who = if (task.kind == "personal") "Yours" else task.assigneeAgentId?.let(here.all::nameOf) ?: "Unassigned"
                ListRow(
                    task.title, listOf(taskStatus(task.status), who, clockTime(task.updatedAt, here.all.now)).joinToString(" · "),
                    onClick = { here.go(TaskRoute(task.id)) },
                )
            }
        }
    }
}

/** One task: where it stands, what was said, and a box to answer. */
@Composable
fun TaskScreen(here: Here, id: String) {
    val api = here.api
    val task = rememberLive(here.computer, here.key("task/$id"), { TaskChanges.one(it, id) }) { api.tasks.get(id) }
    val comments = rememberLive(here.computer, here.key("comments/$id"), TaskChanges::comments) { api.tasks.comments(id) }
    val runs = rememberLive(here.computer, here.key("runs/$id"), RunChanges::list) { api.runs.list(id) }
    val work = rememberWork()
    var text by rememberSaveable { mutableStateOf("") }
    var stopping by remember { mutableStateOf(false) }
    val now = task.value
    val agent = now?.assigneeAgentId?.let(here.all::nameOf)

    // A chat is a task too, and has a screen of its own.
    LaunchedEffect(now?.kind) {
        if (now?.kind == "chat") {
            here.back()
            here.openChat(id, agent ?: "Chat")
        }
    }
    val going = runs.value?.firstOrNull { it.status == "running" }
    val last = runs.value?.maxByOrNull { it.createdAt }

    Screen(
        here.onBack,
        dock = if (now == null) null else ({
            Dock {
                if (agent != null && now.open && now.kind != "personal") Note("Sending wakes $agent, which starts a run.", Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                Trouble(work.error, Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                WriteBox(text, { text = it }, "Write to this task", "Write to this task", "Send", busy = work.busy) {
                    work.run {
                        api.tasks.comment(id, text.trim())
                        text = ""
                        comments.refresh()
                    }
                }
            }
        }),
    ) {
        live(task) { shown ->
            item { Say(shown.title, listOfNotNull("Task ${shown.number}", taskStatus(shown.status), agent).joinToString(" · ")) }
            item {
                Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
                    if (going != null) {
                        Raised {
                            ListRow(
                                "${agent ?: "An agent"} is working", shortDuration(going.startedAt ?: going.createdAt, here.all.now), null, line = false,
                                leading = { Dot(Tone.ALIVE) },
                            )
                            OutlineButton("Stop") { stopping = true }
                        }
                    } else if (last?.status == "failed" || last?.status == "timed_out") {
                        Raised { ListRow("The last run failed", errorFirst(last.error).ifEmpty { "It gave no reason." }, null, noteLines = Int.MAX_VALUE, line = false) }
                    }
                    for (ask in here.all.inbox.value?.items.orEmpty().filter { it.taskId == id && it.needsYou }) InboxRow(here, ask)
                    if (shown.description.isNotBlank()) MarkdownText(shown.description)
                }
            }
            comments.value?.let { all ->
                if (all.isNotEmpty()) item { Label("What was said") }
                items(all, { it.id }) { comment ->
                    Column(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(4.dp)) {
                        val who = when {
                            comment.author == "user" -> "You"
                            comment.author.startsWith("agent:") -> here.all.nameOf(comment.author.removePrefix("agent:"))
                            else -> "zerohead"
                        }
                        Note("$who · ${clockTime(comment.createdAt, here.all.now)}")
                        MarkdownText(comment.body)
                    }
                    Hairline()
                }
            }
            comments.error?.let { item { Trouble(it) } }
            // A run's own last words, when it said them there and not as a comment.
            last?.resultText?.takeIf { going == null && last.status == "succeeded" && it.isNotBlank() }?.let { result ->
                item {
                    Label("The latest answer")
                    MarkdownText(result)
                }
            }
            if (shown.open) {
                item {
                    OutlineButton("Mark as done", Modifier.padding(top = 20.dp).fillMaxWidth(), !work.busy) {
                        work.run {
                            api.tasks.setStatus(id, "done")
                            task.refresh()
                        }
                    }
                }
            }
        }
    }
    if (stopping && going != null) {
        ConfirmSheet("Stop this run?", "What it did so far stays.", "Stop", { stopping = false }, calm = true) {
            api.runs.cancel(going.id)
            stopping = false
            runs.refresh()
        }
    }
}

@Composable
fun NewTaskScreen(here: Here, firstTitle: String, firstAssignee: String) {
    val work = rememberWork()
    var title by rememberSaveable { mutableStateOf(firstTitle) }
    var description by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf(firstAssignee) }
    val agents = here.all.agentList
    Screen(here.onBack) {
        item { Say("New task") }
        item {
            Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(14.dp)) {
                Field("Title") { Input(title, { title = it }, "Title", enabled = !work.busy) }
                Field("Description") { Input(description, { description = it }, "Description", enabled = !work.busy, rows = 4) }
            }
            Label("Who does it?")
        }
        item { Choice("Unassigned", null, to == "") { to = "" } }
        item { Choice("Me (Personal todo)", null, to == Assignee.PERSONAL) { to = Assignee.PERSONAL } }
        items(agents, { it.id }) { one -> Choice(one.name, one.title, to == one.id) { to = one.id } }
        item {
            Column(Modifier.padding(top = 20.dp), Arrangement.spacedBy(10.dp)) {
                agents.firstOrNull { it.id == to }?.let {
                    Note(if (it.status == "paused") "${it.name} is paused and starts once you resume it." else "${it.name} starts right away.")
                }
                Trouble(work.error)
                MainButton(if (work.busy) "Creating…" else "Create task", Modifier.fillMaxWidth(), title.isNotBlank() && !work.busy) {
                    work.run {
                        val made = here.api.tasks.create(Assignee.of(to).give(NewTask(title.trim(), description.trim())))
                        here.replace(TaskRoute(made.id))
                    }
                }
            }
        }
    }
}
