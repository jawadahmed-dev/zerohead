package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.data.words
import app.zerohead.mobile.lib.taskFrom
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.Files
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/**
 * A task that was sent and whose answer was lost. It belongs to the computer, so that neither closing the
 * dialog nor leaving the chat and coming back can make the same task twice.
 */
@Stable
internal class TaskAttempt {
    var key = newKey()
        private set
    var lost by mutableStateOf<NewTask?>(null)

    /** The computer said what became of it. */
    fun over() {
        key = newKey()
        lost = null
    }
}

/** The one of this chat, or of an agent without one. */
@Composable
internal fun rememberAttempt(here: Here, of: String): TaskAttempt =
    remember(here.computer, of) { here.computer.kept.getOrPut("new-task/$of") { TaskAttempt() } as TaskAttempt }

private const val LOST = "zerohead did not answer. Try again: that makes no second task."
private const val LOST_BEFORE = "zerohead did not answer. The task may be there already, so look in Tasks before you create it again."

/**
 * The one dialog that starts a task of an agent, from its [chat] (`plan/63` §3a). Only an agent that has
 * no chat has it on its own page, without one. [words] and [files] are what is in the chat's box, which
 * stays as it is until the task was made.
 */
@Composable
internal fun CreateTaskSheet(here: Here, agent: Agent, chat: String?, words: String, files: Files, attempt: TaskAttempt, cancel: () -> Unit, made: (Task) -> Unit) {
    val work = rememberWork { it.words("Could not create the task.") }
    val first = remember { attempt.lost?.let { it.title to it.description } ?: taskFrom(words) }
    var title by rememberSaveable { mutableStateOf(first.first) }
    var what by rememberSaveable { mutableStateOf(first.second) }
    var more by rememberSaveable { mutableStateOf(false) }
    var priority by rememberSaveable { mutableStateOf("medium") }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    var parent by rememberSaveable { mutableStateOf("") }
    var blockers by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf<String?>(null) }
    var effort by rememberSaveable { mutableStateOf<String?>(null) }
    // An older computer knows neither the chat nor the key.
    val keyed = chat != null && here.levels.hasTasksInChat
    val lost = attempt.lost
    val enabled = !work.busy && lost == null
    val allowsModel = agent.adapter !in setOf("http", "process")
    val open = here.all.tasks.value.orEmpty().filter { it.kind != "chat" && it.open }
    val waitsFor = blockers.split(',').filter(String::isNotBlank)

    suspend fun create(): Task {
        files.locked = true
        try {
            val new = lost ?: NewTask(
                title.trim(), what.trim(), agent = agent.id, project = project?.ifEmpty { null }, inheritProject = project == null, priority = priority,
                parent = parent.ifEmpty { null }, blockers = waitsFor, model = model.takeIf { allowsModel }, effort = effort.takeIf { allowsModel },
                files = files.bring(), chat = chat.takeIf { keyed }, key = attempt.key.takeIf { keyed },
            )
            try {
                return here.api.tasks.create(new).also { attempt.over() }
            } catch (gone: LostError) {
                if (!gone.mayBeSaved) throw gone
                if (keyed) attempt.lost = new
                error(if (keyed) LOST else LOST_BEFORE)
            } catch (no: ApiError) {
                // It broke in the middle, so nobody knows.
                if (keyed && no.code == "internal") attempt.lost = new
                else {
                    attempt.over()
                    files.unbring()
                }
                throw no
            }
        } finally {
            files.locked = false
        }
    }

    Sheet(
        "New task for ${agent.name}", cancel, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = cancel) },
        main = {
            MainButton(if (work.busy) "Creating…" else if (lost != null) "Try again" else "Create task",
                enabled = !work.busy && (lost != null || title.isNotBlank() && !files.busy && !files.failed)) {
                work.run {
                    val task = create()
                    files.sent()
                    here.all.tasks.refresh()
                    made(task)
                }
            }
        },
    ) {
        // In a window one writes at once. On a phone this would bring up the keyboard over the dialog.
        val field = remember { FocusRequester() }
        if (Zh.desk) LaunchedEffect(Unit) {
            withFrameNanos {}
            val _ = runCatching { field.requestFocus() }
        }
        Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                AgentFace(agent.id, agent.name, size = 40.dp)
                Note(if (agent.status == "paused") "${agent.name} is paused and starts once you resume it." else "${agent.name} starts on it by itself.")
            }
            if (lost != null && work.error == null) Note(LOST)
            Field("Title", action = { DictateButton(here, enabled) { title = appendDictation(title, it) } }) {
                Input(title, { title = it }, "Title", Modifier.focusRequester(field), placeholder = "Compare the prices of three suppliers", enabled = enabled)
            }
            Field("What to do", action = { DictateButton(here, enabled) { what = appendDictation(what, it) } }) {
                Input(what, { what = it }, "What to do", placeholder = "What it is for, what matters, and when it is done…", enabled = enabled, rows = 3)
            }
            AddFilesButton(files, enabled = enabled)
            PickedFiles(files)
            PlainButton(if (more) "Fewer options" else "More options") { more = !more }
            if (more) {
                PickRow("Priority", priorityOptions, priority, { priority = it }, enabled = enabled)
                val projects = here.all.projects.value.orEmpty()
                if (projects.isNotEmpty()) PickRow("Project", listOf(Option("", "No project")) + projects.map { Option(it.id, it.name) },
                    project ?: agent.defaultProjectId.orEmpty(), { project = it }, enabled = enabled)
                if (allowsModel) {
                    ModelRow(here, "Model for this task", agent.adapter, ModelChoice(model, effort), enabled) { model = it.model; effort = it.effort }
                    if (model != null || effort != null) PlainButton("Use the model of ${agent.name}", enabled = enabled) { model = null; effort = null }
                }
                if (open.isNotEmpty()) {
                    PickRow("Parent task", listOf(Option("", "None")) + open.map { Option(it.id, "#${it.number} ${it.title}") }, parent, { parent = it }, enabled = enabled)
                    Label("Waits for")
                    for (task in open) Check("#${task.number} ${task.title}", task.id in waitsFor, { checked ->
                        blockers = (if (checked) waitsFor + task.id else waitsFor - task.id).joinToString(",")
                    }, enabled = enabled)
                }
            }
        }
    }
}

internal fun appendDictation(existing: String, dictated: String): String =
    listOf(existing, dictated).filter(String::isNotBlank).joinToString(" ")
