package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.shyly
import app.zerohead.mobile.lib.TaskStates
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.taskCompletionBlocker
import app.zerohead.mobile.lib.taskDescendants
import app.zerohead.mobile.lib.taskPriorities
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.taskStatuses
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskCost
import app.zerohead.mobile.model.TaskTrackerLink
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

internal val statusOptions = taskStatuses.map { Option(it, taskStatus(it)) }
internal val priorityOptions = taskPriorities.map { Option(it, capitalize(it)) }

/** What each task is doing, in the words that every list and page says of it. */
@Composable
internal fun rememberTaskStates(here: Here): TaskStates = with(here.all) {
    remember(tasks.value, agentList, runs.value, unseenFailed.value, approvals.value, inbox.value, now) {
        TaskStates(tasks.value.orEmpty(), agentList, runs.value.orEmpty(), unseenFailed.value.orEmpty(), approvals.value.orEmpty(), inbox.value?.items.orEmpty(), now)
    }
}

@Composable
fun TasksScreen(here: Here) {
    if (Zh.desk) DeskTasks(here) else PhoneTasks(here)
}

/** The links to outside trackers, by task. */
@Composable
internal fun rememberTrackerLinks(here: Here, tasks: List<Task>): Map<String, List<TaskTrackerLink>> {
    val ids = tasks.filter { it.kind == "work" }.map(Task::id)
    return rememberLive(here.computer, here.key("tracker-links/${ids.sorted().joinToString(",")}"), { it.name.startsWith("tracker.") }, ask = ids.isNotEmpty()) {
        here.api.tasks.trackerLinks(ids)
    }.value.orEmpty()
}

/** What each task has cost, asked for once and never for a row. */
@Composable
internal fun rememberTaskCosts(here: Here, tasks: List<Task>): Map<String, TaskCost> =
    rememberLive(here.computer, here.key("costs/by-task"), { it.name == "run.finished" }, ask = tasks.any { it.kind == "work" }) { here.api.tasks.costs() }
        .value.orEmpty().associateBy { it.taskId }

/** Changes a task's status from a list. One with open parts asks about them first. */
@Stable
internal class TaskMoves(private val here: Here, val work: Work) {
    var completing by mutableStateOf<String?>(null)

    fun move(task: Task, to: String, include: Boolean? = null) {
        if (task.status == to || work.busy) return
        val tasks = here.all.tasks.value.orEmpty()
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
            here.all.tasks.refresh()
        }
    }

    @Composable
    fun Asks() {
        val tasks = here.all.tasks.value.orEmpty()
        tasks.firstOrNull { it.id == completing }?.let { task ->
            CompleteTaskSheet(task, tasks, work.busy, work.error, { completing = null }) { move(task, "done", it) }
        }
    }
}

@Composable
internal fun rememberTaskMoves(here: Here): TaskMoves = rememberWork().let { work -> remember(here, work) { TaskMoves(here, work) } }

/** A todo of his own with the [status] of the column it is added to. */
@Composable
internal fun AddTodoSheet(here: Here, status: String, project: String, close: () -> Unit) {
    val work = rememberWork()
    var todo by rememberSaveable { mutableStateOf("") }
    Sheet("Add todo", close, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", onClick = close) },
        main = {
            MainButton("Add", enabled = !work.busy && todo.isNotBlank()) {
                work.run {
                    val selectedProject = project.takeUnless { it.isEmpty() || it == "none" }
                    here.api.tasks.create(NewTask(todo.trim(), personal = true, status = status,
                        project = selectedProject, inheritProject = selectedProject == null))
                    here.all.tasks.refresh()
                    close()
                }
            }
        },
    ) { Field("Todo title") { Input(todo, { todo = it }, "Todo title", enabled = !work.busy) } }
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
internal fun MoveTask(task: Task, enabled: Boolean, shy: Boolean = false, move: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(if (shy) Modifier.shyly(open) else Modifier) {
        PlainButton("Move", Modifier.semantics { contentDescription = "Move ${task.title}" }, enabled = enabled) { open = true }
        if (open) Menu("Move ${task.title}", { open = false }) {
            for (status in taskStatuses.filterNot { it == task.status }) MenuItem(taskStatus(status), {
                open = false
                move(status)
            })
        }
    }
}
