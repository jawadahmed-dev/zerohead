package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.rememberRunLog
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.WithActs
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.RunStory
import app.zerohead.mobile.lib.TaskLink
import app.zerohead.mobile.lib.askedForBy
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.describeRun
import app.zerohead.mobile.lib.effortWord
import app.zerohead.mobile.lib.isOver
import app.zerohead.mobile.lib.modelName
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.roundTime
import app.zerohead.mobile.lib.spanWords
import app.zerohead.mobile.lib.taskLinks
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.RunLogEntry
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.model.TaskFile
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Fold
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.browser.BrowserNow
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.shared.AttachMedia
import app.zerohead.mobile.shared.OccasionSteps
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** How many of the newest runs are read for the files and pages they changed. */
private const val READ_RUNS = 5

/** What was read of a task for its conversation, for what stands beside it. */
internal class TaskFacts(val all: List<Task>, val runs: List<Run>, val comments: List<TaskComment>, val files: List<TaskFile>, val pending: List<Approval>)

/** Everything of a task that is not talk (`plan/63` §2). [editing]: its fields are open. */
@Composable
internal fun TaskAbout(here: Here, task: Task, facts: TaskFacts, edit: TaskEdit, editing: Boolean, onEditing: (Boolean) -> Unit, onFiles: () -> Unit, changed: () -> Unit) {
    val id = task.id
    val api = here.api
    val links = rememberLive(here.computer, here.key("tracker-links/$id"), { it.name.startsWith("tracker.") }, ask = task.kind == "work") { api.tasks.trackerLinks(listOf(id)) }
    val occasion = rememberLive(here.computer, here.key("steps/$id"), TaskChanges::steps, ask = here.levels.hasSteps) { api.tasks.steps(id) }
    val costs = rememberLive(here.computer, here.key("costs/by-task"), { it.name == "run.finished" }) { api.tasks.costs() }
    val asking = rememberWork()
    val assignee = here.all.agentList.firstOrNull { it.id == task.assigneeAgentId }
    val who = task.assigneeAgentId?.let(here.all::nameOf)
    val team = here.all.teams.value.orEmpty().firstOrNull { it.id == task.assigneeTeamId }

    val logs = mutableListOf<List<RunLogEntry>>()
    val stories = mutableListOf<RunStory>()
    for (run in facts.runs.take(READ_RUNS)) key(run.id) {
        val log = rememberRunLog(here, run.id).value.orEmpty()
        logs += log
        stories += describeRun(log, storyContext(here, run), live = !run.isOver, leaveApprovalOut = true)
    }

    val time = roundTime(facts.runs, here.all.now)
    val cost = costs.value?.firstOrNull { it.taskId == id }?.let { row ->
        row.costE7?.let { money(it) + if (row.unpriced) "+" else "" } ?: "Not known".takeIf { row.unpriced }
    }
    Facts(listOfNotNull(
        Fact("Task", "#${task.number}"),
        Fact("Who does it", who ?: team?.let { "Given to ${it.name}" } ?: "Nobody yet"),
        here.all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.let { Fact("Project", it.name) },
        Fact("Runs", facts.runs.size.toString()),
        Fact("Time", spanWords(0, time)).takeIf { time > 0 },
        cost?.let { Fact("Cost", it) },
        listOfNotNull(task.modelOverride?.let { modelName(it, assignee?.adapter.orEmpty()) }, task.effortOverride?.let(::effortWord)).joinToString(" · ")
            .takeIf(String::isNotEmpty)?.let { Fact("Override", it) },
        askedForBy(task)?.let { Fact("Asked for by", here.all.nameOf(it)) },
    ))
    askedForBy(task)?.let(here.all::known)?.takeIf { it.adapter !in setOf("http", "process") && it.deletedAt == null && it.archivedAt == null }?.let { asker ->
        TextLink("Open the chat with ${asker.name}") { asking.run { here.openChat(api.chats.open(asker.id).taskId, asker.name) } }
    }
    Trouble(asking.error)

    occasion.value?.occasion?.let { steps ->
        Label("Steps")
        OccasionSteps(here, steps, id) { occasion.refresh() }
    }
    BrowserNow(here, who)
    TaskRelations(here, task, facts.all)

    val written = taskLinks(facts.comments, logs, facts.runs, facts.files.mapNotNull { file ->
        file.attachment.url?.takeIf { file.attachment.kind == "link" }?.let { TaskLink(it, file.attachment.title, false, file.createdAt) }
    })
    var linksOpen by rememberSaveable(id) { mutableStateOf(true) }
    if (written.isNotEmpty()) WrittenLinks(written, linksOpen) { linksOpen = it }
    Listed("files", "changed", stories.flatMap { it.changed }.distinct()) { Exact(it) }
    val pages = here.all.pages.value.orEmpty()
    val page: @Composable (String) -> Unit = { path -> TextLink(pages.firstOrNull { it.path == path }?.title ?: path) { here.go(MemoryPageRoute(path)) } }
    Listed("memory pages", "read", stories.flatMap { it.pagesRead }.distinct(), page)
    Listed("memory pages", "written", stories.flatMap { it.pagesWritten }.distinct(), page)
    val handoff = "handoffs/task-${task.number}.md"
    if (pages.any { it.path == handoff }) TextLink("Handoff") { here.go(MemoryPageRoute(handoff)) }

    if (task.worktree != null) TaskWorktreePanel(here, task, changed)
    val tracked = links.value?.get(id).orEmpty()
    if (tracked.isNotEmpty()) TaskTrackers(here, tracked, facts.pending) { links.refresh(); changed() }
    Label("Files")
    AttachMedia(here, id, onFiles)
    Fold("Change the task", editing, onEditing, Modifier.padding(top = 14.dp)) { TaskEditor(here, task, facts.all, edit, changed) }
    if (facts.runs.isNotEmpty()) {
        var runsOpen by rememberSaveable(id) { mutableStateOf(false) }
        Fold("Runs · ${facts.runs.size}", runsOpen, { runsOpen = it }, Modifier.padding(top = 10.dp)) {
            for (run in facts.runs) ListRow(here.all.nameOf(run.agentId), "${taskStatus(run.status)} · ${clockTime(run.createdAt, here.all.now)}", { here.go(RunRoute(run.id)) })
        }
    }
}

/** "3 files changed", which opens them. */
@Composable
private fun Listed(many: String, what: String, all: List<String>, row: @Composable (String) -> Unit) {
    if (all.isEmpty()) return
    var open by rememberSaveable(many, what) { mutableStateOf(false) }
    Fold("${all.size} ${if (all.size == 1) many.removeSuffix("s") else many} $what", open, { open = it }, Modifier.padding(top = 10.dp)) {
        Column { for (one in all) row(one) }
    }
}

/** Every address the agents wrote on the task, a pull request first (`.task-links`). */
@Suppress("DEPRECATION")
@Composable
private fun WrittenLinks(links: List<TaskLink>, open: Boolean, onOpen: (Boolean) -> Unit) {
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    Fold("Links · ${links.size}", open, onOpen, Modifier.padding(top = 14.dp)) {
        for (link in links) WithActs(link.label, listOf(Act("Copy the address", Lucide.Copy) { clipboard.setText(AnnotatedString(link.url)) })) {
            ListRow(if (link.pullRequest) "Pull request ${link.label}" else link.label, null, { browser.openUri(link.url) }, line = false,
                leading = { Icon(if (link.pullRequest) Lucide.GitPullRequest else Lucide.Link2, size = 15.dp, color = Zh.colors.textMuted) })
        }
    }
}
