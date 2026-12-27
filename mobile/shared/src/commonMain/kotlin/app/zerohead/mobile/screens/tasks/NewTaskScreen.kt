package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.data.words
import app.zerohead.mobile.lib.taskKind
import app.zerohead.mobile.lib.taskKinds
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.shared.Files
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Here

@Composable
fun NewTaskScreen(here: Here, firstTitle: String, firstAssignee: String, firstParent: String?, firstProject: String?) {
    val files = rememberFiles(here, "new-task-form/${firstParent.orEmpty()}")
    TaskCreateForm(here, firstTitle, firstAssignee, firstParent, firstProject, files, here::back) {
        here.replace(TaskRoute(it.id))
    }
}

@Composable
internal fun TaskCreateForm(
    here: Here,
    firstTitle: String,
    firstAssignee: String,
    firstParent: String?,
    firstProject: String?,
    files: Files,
    cancel: () -> Unit,
    created: (Task) -> Unit,
) {
    val work = rememberWork { it.words("Could not create task.") }
    var title by rememberSaveable { mutableStateOf(firstTitle) }
    var description by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf(firstAssignee.takeUnless { it == Assignee.PERSONAL }.orEmpty()) }
    var personal by rememberSaveable { mutableStateOf(firstAssignee == Assignee.PERSONAL) }
    var more by rememberSaveable { mutableStateOf(firstParent != null) }
    var status by rememberSaveable { mutableStateOf("todo") }
    var priority by rememberSaveable { mutableStateOf("medium") }
    var kind by rememberSaveable { mutableStateOf("work") }
    var project by rememberSaveable { mutableStateOf(firstProject) }
    var parent by rememberSaveable { mutableStateOf(firstParent.orEmpty()) }
    var blockers by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf<String?>(null) }
    var effort by rememberSaveable { mutableStateOf<String?>(null) }
    val agents = here.all.agentList
    val currentAgent = agents.firstOrNull { it.id == to }
    val projectId = project ?: currentAgent?.defaultProjectId?.takeIf { !personal && kind != "chat" }
    val adapter = currentAgent?.adapter ?: "claude_code"
    val allowsModel = !personal && kind != "chat" && adapter !in setOf("http", "process")
    val allTasks = here.all.tasks.value.orEmpty().filter { it.kind != "chat" }
    val selectedBlockers = blockers.split(',').filter(String::isNotBlank)
    val enabled = !work.busy
    Sheet(
        if (firstParent == null) "New task" else "New subtask",
        cancel,
        busy = work.busy,
        error = work.error,
        out = { PlainButton("Cancel", enabled = enabled, onClick = cancel) },
        main = {
            MainButton(if (work.busy) "Creating…" else "Create task", enabled = title.isNotBlank() && enabled && !files.busy) {
                work.run {
                    val target = Assignee.of(if (personal) Assignee.PERSONAL else to)
                    val new = NewTask(title.trim(), description, kind = kind, status = status, priority = priority, parent = parent.ifEmpty { null },
                        blockers = selectedBlockers, model = model.takeIf { allowsModel }, effort = effort.takeIf { allowsModel }, files = files.ids)
                    val made = here.api.tasks.create(target.give(new, projectId?.ifEmpty { null }, chosen = project != null))
                    files.clear()
                    here.all.tasks.refresh()
                    created(made)
                }
            }
        },
    ) {
        Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
            Field("Title", action = { DictateButton(here, enabled) { title = appendDictation(title, it) } }) {
                Input(title, { title = it }, "Title", placeholder = "Implement API health check", enabled = enabled)
            }
            Field("Description", action = { DictateButton(here, enabled) { description = appendDictation(description, it) } }) {
                Input(description, { description = it }, "Description", placeholder = "Context, acceptance criteria, links…", enabled = enabled, rows = 3)
            }
            Check("Personal todo (only for me — never runs an agent)", personal, { personal = it }, enabled = enabled)
            if (!personal) {
                PickRow("Assignee", Assignee.options(agents, here.all.teams.value.orEmpty()).filter { it.value != Assignee.PERSONAL },
                    to, { next ->
                        val nextAdapter = agents.firstOrNull { it.id == next }?.adapter
                        if (nextAdapter != currentAgent?.adapter) {
                            model = null
                            effort = null
                        }
                        to = next
                    }, enabled = enabled)
                if (currentAgent?.status == "paused") Note("${currentAgent.name} is paused and starts once you resume it.")
                else Note("Assigning an active agent wakes it up.")
            }
            AddFilesButton(files, enabled = enabled)
            PickedFiles(files)
            PlainButton(if (more) "Fewer options" else "More options") { more = !more }
            if (more) {
                PickRow("Status", statusOptions, status, { status = it }, enabled = enabled)
                PickRow("Priority", priorityOptions, priority, { priority = it }, enabled = enabled)
                if (!personal) PickRow("Kind", taskKinds.map { Option(it, taskKind(it)) }, kind, { kind = it }, enabled = enabled)
                val projects = here.all.projects.value.orEmpty()
                if (projects.isNotEmpty()) PickRow("Project", listOf(Option("", "No project")) + projects.map { Option(it.id, it.name) },
                    projectId.orEmpty(), { project = it }, enabled = enabled)
                if (allowsModel) {
                    ModelRow(here, "Model override", adapter, ModelChoice(model, effort), enabled) { model = it.model; effort = it.effort }
                    if (model != null || effort != null) PlainButton("Reset override to default", enabled = enabled) { model = null; effort = null }
                }
                if (allTasks.isNotEmpty()) {
                    PickRow("Parent task", listOf(Option("", "None")) + allTasks.map { Option(it.id, "#${it.number} ${it.title}") },
                        parent, { parent = it }, enabled = enabled)
                    Label("Blocked by")
                    for (task in allTasks) Check("#${task.number} ${task.title}", task.id in selectedBlockers, { checked ->
                        val next = if (checked) selectedBlockers + task.id else selectedBlockers - task.id
                        blockers = next.joinToString(",")
                    }, enabled = enabled)
                }
            }
        }
    }
}

internal fun appendDictation(existing: String, dictated: String): String =
    listOf(existing, dictated).filter(String::isNotBlank).joinToString(" ")
