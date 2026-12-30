package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.blockersWords
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.openRouterModel
import app.zerohead.mobile.lib.subtasksWords
import app.zerohead.mobile.lib.taskDescendants
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.lib.unblockedBy
import app.zerohead.mobile.lib.unblocksWords
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskTrackerLink
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.StateWords
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.approvals.ApprovalsRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

@Composable
internal fun TaskRelations(here: Here, task: Task, all: List<Task>) {
    val parent = all.firstOrNull { it.id == task.parentTaskId }
    val children = all.filter { it.parentTaskId == task.id && it.kind != "chat" }
    val blockers = task.blockedBy.mapNotNull { id -> all.firstOrNull { it.id == id } }
    val gone = task.blockedBy.filter { id -> all.none { it.id == id } }
    val unblocks = unblockedBy(task, all)
    val teams = here.all.teams.value.orEmpty()
    val state = rememberTaskStates(here)
    fun rank(other: Task) = state(other).tone.let { if (it == Tone.YOU) 0 else if (it == Tone.ALIVE) 1 else if (other.open) 2 else 3 }
    for ((label, related) in listOf("Parent task" to listOfNotNull(parent), subtasksWords(children) to children, blockersWords(blockers, gone.size) to blockers, unblocksWords(unblocks.size) to unblocks)) {
        val missing = if (related === blockers) gone else emptyList()
        if (related.isNotEmpty() || missing.isNotEmpty()) {
            Label(label)
            for (other in related.sortedWith(compareBy({ rank(it) }, Task::number))) {
                val owner = other.assigneeAgentId?.let(here.all::nameOf) ?: teams.firstOrNull { it.id == other.assigneeTeamId }?.name
                val now = state(other)
                ListRow("#${other.number} ${other.title}", owner, { here.go(TaskRoute(other.id)) }, under = { StateWords(now.tone, now.text) })
            }
            for (id in missing) ListRow(id, "Unavailable", null)
        }
    }
}

/** A title and a description that are not saved. They outlive the panel they were changed in. */
@Stable
internal class TaskEdit(title: MutableState<String>, description: MutableState<String>, dirty: MutableState<Boolean>, add: MutableState<String>) {
    var title by title
    var description by description
    var dirty by dirty
    /** The blocker that is chosen and not added. */
    var add by add

    fun write(task: Task, title: String = if (dirty) this.title else task.title, description: String = if (dirty) this.description else task.description) {
        this.title = title
        this.description = description
        dirty = true
    }
}

@Composable
internal fun rememberTaskEdit(task: String): TaskEdit {
    val title = rememberSaveable(task) { mutableStateOf("") }
    val description = rememberSaveable(task) { mutableStateOf("") }
    val dirty = rememberSaveable(task) { mutableStateOf(false) }
    val add = rememberSaveable(task) { mutableStateOf("") }
    app.zerohead.mobile.desktop.HoldRestart { dirty.value || add.value.isNotBlank() }
    return remember(title, description, dirty, add) { TaskEdit(title, description, dirty, add) }
}

@Composable
internal fun TaskEditor(here: Here, current: Task, all: List<Task>, edit: TaskEdit, refresh: () -> Unit) {
    var task by remember(current) { mutableStateOf(current) }
    var delegate by rememberSaveable { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val personal = task.kind == "personal"
    val assignee = here.all.agentList.firstOrNull { it.id == task.assigneeAgentId }
    val owner = task.assigneeAgentId ?: task.assigneeTeamId?.let { "team:$it" }.orEmpty()
    val choices = Assignee.options(here.all.agentList, here.all.teams.value.orEmpty()).filter { it.value != Assignee.PERSONAL }
    val descendants = taskDescendants(all, task.id)
    val enabled = !work.busy
    fun patch(fields: JsonObjectBuilder.() -> Unit) = work.run {
        task = here.api.tasks.update(task.id, fields)
        refresh()
    }
    fun JsonObjectBuilder.assign(target: String) {
        val picked = Assignee.of(target)
        if (picked.team != null) put("assignee_team_id", picked.team)
        else put("assignee_agent_id", picked.agent)
    }
    fun dependsOn(start: Task, target: String): Boolean {
        val byId = all.associateBy { it.id }
        val queue = ArrayDeque(start.blockedBy)
        val seen = mutableSetOf(start.id)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id == target) return true
            if (seen.add(id)) queue.addAll(byId[id]?.blockedBy.orEmpty())
        }
        return false
    }
    Raised {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field("Title", action = { DictateButton(here, enabled) { edit.write(task, title = appendDictation(if (edit.dirty) edit.title else task.title, it)) } }) {
                Input(if (edit.dirty) edit.title else task.title, { edit.write(task, title = it) }, "Title", enabled = enabled)
            }
            Field("Description", action = { DictateButton(here, enabled) { edit.write(task, description = appendDictation(if (edit.dirty) edit.description else task.description, it)) } }) {
                Input(if (edit.dirty) edit.description else task.description, { edit.write(task, description = it) },
                    "Description", placeholder = "Add details, context or acceptance criteria…", enabled = enabled, rows = 5)
            }
            if (edit.dirty) Actions {
                MainButton("Save changes", enabled = enabled && edit.title.isNotBlank()) {
                    work.run {
                        task = here.api.tasks.update(task.id) { put("title", edit.title.trim()); put("description", edit.description) }
                        edit.dirty = false
                        refresh()
                    }
                }
                PlainButton("Discard", enabled = enabled) { edit.dirty = false }
            }
            Select("Status", statusOptions, task.status, { patch { put("status", it) } }, enabled = enabled)
            Select("Priority", priorityOptions, task.priority, { patch { put("priority", it) } }, enabled = enabled)
            if (personal) {
                Note("A personal todo never runs an agent.")
                val target = delegate
                if (target == null) PlainButton("Delegate to agent…", enabled = enabled) { delegate = "" }
                else {
                    Note("This turns your todo into company work. The assignee can read the details and comments and may start immediately.")
                    Select("Delegate to", listOf(Option("", "Choose an agent or team")) + choices.filter { it.value.isNotEmpty() },
                        target, { delegate = it }, enabled = enabled)
                    Actions {
                        OutlineButton("Confirm delegation", enabled = enabled && target.isNotBlank()) {
                            patch { put("kind", "work"); assign(target) }
                        }
                        PlainButton("Cancel", enabled = enabled) { delegate = null }
                    }
                }
            } else {
                val owners = if (owner.isNotEmpty() && choices.none { it.value == owner }) choices + Option(owner, here.all.nameOf(task.assigneeAgentId)) else choices
                Select("Assignee", owners, owner, { target ->
                    patch {
                        assign(target)
                        val nextAgent = here.all.agentList.firstOrNull { it.id == target }
                        // The same tool with another provider has other models too.
                        if (assignee?.adapter != nextAgent?.adapter || nextAgent?.adapter in setOf("http", "process") ||
                            (assignee?.let { openRouterModel(it) } == null) != (nextAgent?.let { openRouterModel(it) } == null)) {
                            if (task.modelOverride != null) put("model_override", null as String?)
                            if (task.effortOverride != null) put("effort_override", null as String?)
                        }
                    }
                }, enabled = enabled)
            }
            val projects = here.all.projects.value.orEmpty()
            Select("Project", listOf(Option("", "No project")) + projects.map { Option(it.id, it.name) },
                task.projectId.orEmpty(), { patch { put("project_id", it.ifEmpty { null }) } }, enabled = enabled)
            val parents = all.filter { it.id != task.id && it.id !in descendants && it.kind != "chat" }
            Select("Parent task", listOf(Option("", "None")) + parents.map { Option(it.id, "#${it.number} ${it.title}") },
                task.parentTaskId.orEmpty(), { patch { put("parent_task_id", it.ifEmpty { null }) } }, enabled = enabled)
            if (!personal) {
                Select("Workspace", listOf(Option("", "Follow the agent or project"), Option("in_place", "In place"), Option("worktree", "Worktree")),
                    task.workspaceMode.orEmpty(), { patch { put("workspace_mode", it.ifEmpty { null }) } }, enabled = enabled && task.worktree == null)
                val adapter = assignee?.adapter ?: "claude_code"
                if (adapter !in setOf("http", "process")) {
                    ModelRow(here, "Model override", adapter, ModelChoice(task.modelOverride, task.effortOverride), enabled) { next ->
                        patch { put("model_override", next.model); put("effort_override", next.effort) }
                    }
                    if (task.modelOverride != null || task.effortOverride != null) PlainButton("Reset override to default", enabled = enabled) {
                        patch { put("model_override", null as String?); put("effort_override", null as String?) }
                    }
                }
            }
            Label("Subtasks")
            for (child in all.filter { it.parentTaskId == task.id && it.kind != "chat" }) {
                ListRow(child.title, taskStatus(child.status), { here.go(TaskRoute(child.id)) })
            }
            OutlineButton("Add subtask", enabled = enabled) { here.go(NewTaskRoute(parent = task.id)) }
            Label("Blockers")
            if (task.blockedBy.isEmpty()) Note("No blockers. Agents cannot mark a task done while it has open blockers.")
            fun saveBlockers(ids: List<String>) = patch { put("blocked_by", JsonArray(ids.map(::JsonPrimitive))) }
            for (id in task.blockedBy) {
                val blocker = all.firstOrNull { it.id == id }
                if (blocker != null) TextLink("#${blocker.number} ${blocker.title}") { here.go(TaskRoute(id)) }
                OutlineButton("Remove blocker ${blocker?.title ?: id}", enabled = enabled) { saveBlockers(task.blockedBy - id) }
            }
            val options = all.filter { it.id != task.id && it.id !in task.blockedBy && it.kind != "chat" && !dependsOn(it, task.id) }
            if (options.isNotEmpty()) {
                Select("Add blocker task", listOf(Option("", "Add a blocker…")) + options.map { Option(it.id, "#${it.number} ${it.title}") }, edit.add, { edit.add = it }, enabled = enabled)
                OutlineButton("Add", enabled = enabled && edit.add.isNotBlank() && options.any { it.id == edit.add }) {
                    saveBlockers(task.blockedBy + edit.add)
                    edit.add = ""
                }
            }
            if (assignee != null && !personal) {
                OutlineButton(if (assignee.status == "paused") "${assignee.name} is paused" else "Run ${assignee.name} on this task",
                    enabled = enabled && assignee.status != "paused") {
                    work.run {
                        here.api.tasks.runNow(task.id, assignee.id)
                        statusNotice = "Wakeup queued for ${assignee.name}."
                    }
                }
            }
            statusNotice?.let { Note(it) }
            Trouble(work.error)
        }
    }
}

internal fun externalHttpUrl(raw: String?): String? = raw?.trim()?.takeIf { link ->
    (link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true)) &&
        link.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').let { it.isNotBlank() && '@' !in it } &&
        link.none { it.isWhitespace() || it.isISOControl() || it == '\\' }
}

@Composable
internal fun TaskTrackers(here: Here, links: List<TaskTrackerLink>, pending: List<Approval>, reload: () -> Unit) {
    val uri = LocalUriHandler.current
    val work = rememberWork()
    var notice by remember { mutableStateOf<String?>(null) }
    Label("External tracker")
    if (!here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
    for (link in links) Raised {
        val url = externalHttpUrl(link.externalUrl)
        val title = "${trackerProvider(link.kind)} · ${link.integrationName} · ${link.externalKey}"
        if (url == null) Label(title) else TextLink(title) { uri.openUri(url) }
        Note("External status: ${link.externalStatus.ifBlank { "Unknown" }}")
        Note(link.lastSyncedAt?.let { "Synced ${agoWords(it, here.all.now)}" } ?: "Not synced yet")
        Note(when (link.syncState) {
            "synced" -> "Synced"
            "pending_approval" -> "Waiting for approval"
            "error" -> "Sync error"
            else -> capitalize(link.syncState.replace('_', ' '))
        })
        if (link.syncState == "pending_approval") {
            val request = pending.firstOrNull {
                val tracker = trackerWrite(it)
                tracker?.integrationId == link.integrationId && tracker.externalId == link.externalId
            }
            TextLink("Review in Approvals") { here.go(request?.let { ApprovalRoute(it.id) } ?: ApprovalsRoute) }
        }
        link.lastError?.let { Trouble(it) }
        if (here.levels.hasRemoteSettings) OutlineButton("Sync now", enabled = !work.busy) {
            work.run {
                notice = null
                val report = here.api.tasks.syncTracker(link.integrationId)
                report.text("error")?.let { error(it) }
                notice = "Synced ${link.integrationName}."
                reload()
            }
        }
    }
    notice?.let { Note(it) }
    Trouble(work.error)
}
