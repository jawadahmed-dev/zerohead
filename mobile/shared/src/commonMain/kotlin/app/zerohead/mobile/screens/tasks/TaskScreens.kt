package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.rememberRunLog
import app.zerohead.mobile.data.rememberUiBlocks
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.skills
import app.zerohead.mobile.data.words
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.WithActs
import app.zerohead.mobile.desktop.dropFiles
import app.zerohead.mobile.desktop.pasteFiles
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.RunStory
import app.zerohead.mobile.lib.TaskLink
import app.zerohead.mobile.lib.TaskRound
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.askedForBy
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.commentHint
import app.zerohead.mobile.lib.commentSent
import app.zerohead.mobile.lib.describeRun
import app.zerohead.mobile.lib.effortWord
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.modelName
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.needsFromYou
import app.zerohead.mobile.lib.requestAsk
import app.zerohead.mobile.lib.roundAnswer
import app.zerohead.mobile.lib.roundCost
import app.zerohead.mobile.lib.roundTime
import app.zerohead.mobile.lib.roundWords
import app.zerohead.mobile.lib.spanWords
import app.zerohead.mobile.lib.taskCompletionBlocker
import app.zerohead.mobile.lib.taskDescendants
import app.zerohead.mobile.lib.taskLinks
import app.zerohead.mobile.lib.taskRounds
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.RunLogEntry
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.fell
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.CenterLine
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fold
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.NeedsCard
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.StateLine
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.bold
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.approvals.ApproveSheet
import app.zerohead.mobile.screens.browser.BrowserNow
import app.zerohead.mobile.screens.chats.DropHint
import app.zerohead.mobile.screens.inbox.InboxAnswer
import app.zerohead.mobile.screens.inbox.InboxRow
import app.zerohead.mobile.screens.inbox.MarkInboxTarget
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.AttachMedia
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.OccasionSteps
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

@Composable
fun TaskScreen(here: Here, id: String) {
    val api = here.api
    val task = rememberLive(here.computer, here.key("task/$id"), { TaskChanges.one(it, id) }) { api.tasks.get(id) }
    val comments = rememberLive(here.computer, here.key("comments/$id"), TaskChanges::comments) { api.tasks.comments(id) }
    val runs = rememberLive(here.computer, here.key("runs/$id"), RunChanges::list) { api.runs.list(id) }
    val attachments = rememberLive(here.computer, here.key("task-files/$id"), { it.name.startsWith("attachment.") }) {
        api.tasks.attachments(id)
    }
    val blocks = rememberUiBlocks(here, id)
    val approvals = rememberLive(here.computer, here.key("approvals/all"), ApprovalChanges::list, ask = task.value?.kind == "work") {
        api.approvals.all()
    }
    val links = rememberLive(here.computer, here.key("tracker-links/$id"), { it.name.startsWith("tracker.") }, ask = task.value?.kind == "work") {
        api.tasks.trackerLinks(listOf(id))
    }
    val occasion = rememberLive(here.computer, here.key("steps/$id"), TaskChanges::steps, ask = here.levels.hasSteps && task.value?.kind in setOf("work", "routine_run")) {
        api.tasks.steps(id)
    }
    val costs = rememberLive(here.computer, here.key("costs/by-task"), { it.name == "run.finished" }, ask = task.value?.kind == "work") {
        api.tasks.costs()
    }
    val work = rememberWork()
    val changing = rememberWork()
    val files = rememberFiles(here, "task-comment/$id")
    val drafts = LocalDesk.current?.drafts
    var text by rememberSaveable { mutableStateOf(drafts?.get("task/$id").orEmpty()) }
    if (drafts != null) LaunchedEffect(text) { drafts.set("task/$id", text) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var stopping by remember { mutableStateOf<Run?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    var past by rememberSaveable { mutableStateOf(false) }
    var roundPick by rememberSaveable { mutableStateOf("") }
    var completion by rememberSaveable { mutableStateOf(false) }
    var approving by remember { mutableStateOf<Approval?>(null) }
    var panel by rememberSaveable { mutableStateOf("") }
    var linksOpen by rememberSaveable { mutableStateOf(true) }
    val shown = task.value
    val allTasks = here.all.tasks.value.orEmpty().let { list -> if (shown == null) list else list.filterNot { it.id == id } + shown }
    val assignee = here.all.agentList.firstOrNull { it.id == shown?.assigneeAgentId }
    val known = here.all.known(shown?.assigneeAgentId)
    val slash = rememberTaskSkills(here, text, assignee?.id, shown != null && shown.kind != "personal" && shown.kind != "chat", "tasks")
    var confirming by remember(id) { mutableStateOf<Pair<String, String>?>(null) }
    val who = shown?.assigneeAgentId?.let(here.all::nameOf)
    val runList = runs.value.orEmpty().sortedByDescending { it.createdAt }
    val going = runList.firstOrNull { it.status == "running" }
    val pending = here.all.approvals.value.orEmpty().filter { it.taskId == id && it.status == "pending" }
    val allApprovals = (approvals.value.orEmpty().filter { it.taskId == id } + pending).associateBy { it.id }.values.toList()
    val rounds = shown?.let { taskRounds(it, comments.value.orEmpty(), allApprovals, runList, here.all::nameOf) }.orEmpty()
    val selected = roundPick.toIntOrNull()?.takeIf { it in rounds.indices } ?: rounds.lastIndex
    val newest = selected == rounds.lastIndex
    val round = rounds.getOrNull(selected)
    val shownRuns = round?.runs.orEmpty()
    val lastRun = shownRuns.lastOrNull() ?: runList.firstOrNull().takeIf { newest }
    val readRuns = (shownRuns + listOfNotNull(lastRun, going)).distinctBy { it.id }
    val stories = mutableMapOf<String, RunStory>()
    val logs = mutableListOf<List<RunLogEntry>>()
    for (run in readRuns) {
        val log = rememberRunLog(here, run.id)
        log.value?.let(logs::add)
        stories[run.id] = describeRun(log.value.orEmpty(), storyContext(here, run),
            live = run.status == "running" || run.status == "queued", leaveApprovalOut = true)
    }
    val recentAnswer = round?.let { roundAnswer(it, stories, here.all::nameOf) }
    val answer = recentAnswer ?: if (newest) rounds.dropLast(1).asReversed().firstNotNullOfOrNull {
        roundAnswer(it, emptyMap(), here.all::nameOf)
    } else null
    val subtasks = allTasks.filter { it.parentTaskId == id && it.kind != "chat" }
    val blocked = shown?.status == "blocked" && subtasks.none { it.open } && shown.blockedBy.none {
        blocker -> allTasks.none { it.id == blocker } || allTasks.any { it.id == blocker && it.open }
    } && runList.none { it.status == "running" || it.status == "queued" }
    val asks = answer?.takeIf { newest && (shown?.status == "in_review" || blocked) }?.let { needsFromYou(it.text) }
    val relatedFiles = attachments.value.orEmpty()
    val relatedBlocks = blocks.value.orEmpty()
    MarkInboxTarget(here, task = id)
    MarkFailedSeen(here, runList) { runs.refresh() }

    LaunchedEffect(shown?.kind) {
        if (shown?.kind == "chat") {
            here.back()
            val actualAgent = shown.assigneeAgentId ?: here.all.chatOf(id)?.agentId
            if (actualAgent != null) here.openChat(id, here.all.nameOf(actualAgent))
        }
    }
    fun refresh() { task.refresh(); here.all.tasks.refresh() }
    fun complete(include: Boolean? = null) {
        if (shown == null || changing.busy || !shown.open) return
        val descendants = taskDescendants(allTasks, id)
        val nested = allTasks.any { it.id in descendants && it.open }
        if (include == null && nested) {
            completion = true
            return
        }
        val problem = taskCompletionBlocker(allTasks, shown, include == true)
        if (problem != null) {
            val (target, blocker) = problem
            changing.error = "Task #${target.number} is blocked by #${blocker.number} “${blocker.title}”. Finish it first."
            return
        }
        changing.run {
            api.tasks.setStatus(id, "done", include)
            completion = false
            refresh()
        }
    }
    var over by remember { mutableStateOf(false) }
    WithRounds(here, rounds, selected, here.all.now, { roundPick = it.toString() }, Modifier.dropFiles(shown != null && !work.busy, { over = it }, files::select)) { beside ->
    Screen(here.onBack, dock = if (shown == null || shown.kind == "chat") null else ({
        Dock {
            val reopen = shown.status == "done" && assignee != null && shown.kind != "personal"
            commentHint(shown, known)?.let { Note(it, Modifier.padding(vertical = 4.dp)) }
            notice?.let { Note(it) }
            Trouble(work.error)
            confirming?.let { (input, summary) ->
                Text(summary)
                Actions {
                    OutlineButton("Confirm", enabled = !work.busy) {
                        work.run {
                            notice = api.skills().execute(input, id, assignee?.id, confirm = true).text("notice")
                            confirming = null
                            text = ""
                        }
                    }
                    PlainButton("Cancel", enabled = !work.busy) { confirming = null }
                }
            }
            PickedFiles(files)
            TaskSkillMenu(slash, enabled = !work.busy, write = { text = it }) { text = it }
            WriteBox(text, { text = it; notice = null; confirming = null }, "Write to this task", if (assignee != null && shown.open) "Write to ${assignee.name} about this task" else "Write a comment on this task",
                "Send", Modifier.pasteFiles(!work.busy, files::select), busy = work.busy || files.busy, canSend = !slash.blocked, onCaret = { slash.pick.caret = it }, actions = {
                    AddFilesButton(files, enabled = !work.busy)
                    DictateButton(here, enabled = !work.busy) { text = appendDictation(text, it) }
                },
            ) {
                work.run {
                    val input = text.trim()
                    // A command that changes something is done here, and any other goes on as a comment.
                    if (shown.kind != "personal" && SLASH_COMMAND.containsMatchIn(input)) {
                        val said = api.skills().execute(input, id, assignee?.id)
                        when (said.text("kind")) {
                            "dispatch_ready" -> Unit
                            "confirm_required" -> return@run run { confirming = input to said.text("summary").orEmpty() }
                            else -> return@run run {
                                text = ""
                                notice = said.text("notice")
                                refresh()
                            }
                        }
                    }
                    api.tasks.comment(id, input, files.ids)
                    text = ""
                    files.clear()
                    comments.refresh()
                    attachments.refresh()
                    roundPick = ""
                    if (reopen) {
                        try {
                            api.tasks.setStatus(id, "todo")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (problem: Exception) {
                            error("Comment saved, but the task could not be reopened: ${problem.words()} Open Details to reopen it.")
                        }
                        refresh()
                    }
                    notice = commentSent(shown, known)
                }
            }
        }
    })) {
        live(task, "Loading task…", "task") { current ->
            val project = here.all.projects.value.orEmpty().firstOrNull { current.projectId == it.id }
            val team = here.all.teams.value.orEmpty().firstOrNull { current.assigneeTeamId == it.id }
            val time = roundTime(runList, here.all.now)
            val cost = costs.value?.firstOrNull { it.taskId == id }?.let { if (it.costE7 == null) "No price".takeIf { _ -> it.unpriced }
                else money(it.costE7) + if (it.unpriced) "+" else "" }
            val state = when {
                pending.isNotEmpty() -> "Waiting on you"
                going != null -> "${here.all.nameOf(going.agentId)} is working"
                current.kind != "personal" && current.status == "in_review" -> "In review, waiting on you"
                current.kind != "personal" && blocked -> "Blocked, waiting on you"
                else -> taskStatus(current.status)
            }
            item {
                Note("Task ${current.number}")
                Say(current.title)
                StateLine(if (going != null && pending.isEmpty()) Tone.ALIVE else if ("waiting on you" in state.lowercase()) Tone.YOU else Tone.NONE, state, listOfNotNull(if (current.kind == "personal") "You · Personal todo" else who ?: team?.let { "Given to ${it.name}" } ?: "Nobody yet",
                    "${runList.size} ${if (runList.size == 1) "run" else "runs"}".takeIf { runList.isNotEmpty() },
                    cost, spanWords(0, time).takeIf { time > 0 }, project?.name).joinToString(" · "))
                if (current.modelOverride != null || current.effortOverride != null) Note("Override: " + listOfNotNull(
                    current.modelOverride?.let { modelName(it, assignee?.adapter.orEmpty()) }, current.effortOverride?.let(::effortWord)).joinToString(" · "))
                askedForBy(current)?.let { by ->
                    Note("${here.all.nameOf(by)} asked ${who ?: "another agent"} for this.")
                    val asker = here.all.known(by)
                    if (asker != null && asker.adapter !in setOf("http", "process") && asker.deletedAt == null && asker.archivedAt == null) {
                        TextLink("Open the chat with ${asker.name}") { changing.run { here.openChat(api.chats.open(by).taskId, asker.name) } }
                    }
                }
                Actions(Modifier.padding(top = 10.dp)) {
                    if (going != null) PlainButton("Stop") { stopping = going }
                    if (current.open) OutlineButton("Mark as done", enabled = !changing.busy, icon = Lucide.Check) { complete() }
                    if (current.kind == "personal" && current.status == "done") OutlineButton("Reopen", enabled = !changing.busy) {
                        changing.run { api.tasks.setStatus(id, "todo"); refresh() }
                    }
                }
                Trouble(changing.error)
            }
            occasion.value?.occasion?.let { steps -> item("steps") { OccasionSteps(here, steps, id) { occasion.refresh() } } }
            if (current.kind != "personal") item("browser") { BrowserNow(here, who) }
            if (rounds.isNotEmpty() && (!beside || !newest)) item {
                if (!beside) Fold("History · ${rounds.size} ${if (rounds.size == 1) "round" else "rounds"}", past, { past = it }, Modifier.padding(top = 14.dp)) {
                    for (at in rounds.indices.reversed()) Choice("Round ${at + 1} · ${clockTime(rounds[at].at, here.all.now)}",
                        roundNote(here, rounds[at]), at == selected) {
                        roundPick = at.toString()
                        past = false
                    }
                }
                if (!newest) Actions {
                    Note("Round ${selected + 1} of ${rounds.size}")
                    TextLink("Back to the newest") { roundPick = "" }
                }
            }
            val outOfTime = here.all.inbox.value?.items.orEmpty().firstOrNull { it.kind == "time_limit" && it.needsYou && it.taskId == id }
            if (newest) item {
                if (pending.isNotEmpty() || asks != null || blocked && answer != null) NeedsCard("What ${pending.firstOrNull()?.let { approvalActor(it, here.all::nameOf) } ?: who ?: "the agent"} needs from you", Modifier.padding(top = 16.dp)) {
                    for (request in pending) {
                        val asker = approvalActor(request, here.all::nameOf)
                        Text(rich { bold(asker); append(" asks: ${request.title.trimEnd('.')}.") })
                        val ask = requestAsk(request)
                        Note(ask.reason)
                        ask.command?.let { Exact(it) }
                        if (ask.more > 0) Note("and ${ask.more} more in the details")
                        Actions {
                            if (request.ask == null) MainButton("Approve") { approving = request }
                            PlainButton("Look first") { here.go(ApprovalRoute(request.id)) }
                        }
                    }
                    asks?.question?.let { MarkdownText(it) }
                    asks?.asks?.forEach { MarkdownText("• $it") }
                }
                for (ask in here.all.inbox.value?.items.orEmpty().filter { it.taskId == id && it.needsYou && it.approvalId == null && it.kind != "time_limit" }) InboxRow(here, ask)
                if (going != null) {
                    val story = stories[going.id]
                    CenterLine {
                        Dot(Tone.ALIVE)
                        Note(story?.pending?.text ?: story?.lastStep ?: "Working.")
                    }
                } else if (lastRun?.continues == true) {
                    Note("The run ran out of time, continuing.")
                } else if (outOfTime != null) {
                    Note("The run ran out of time. What it did so far is kept. Continue lets it go on from there.")
                    InboxAnswer(here, outOfTime)
                } else if (lastRun?.fell == true) {
                    val stopped = checkNotNull(lastRun)
                    val lines = (stories[stopped.id]?.error ?: stopped.error).orEmpty().lines().filter(String::isNotBlank)
                    Note("The run ${if (stopped.status == "timed_out") "ran out of time" else "failed"}. ${errorFirst(lines.joinToString("\n"))}")
                    if (lines.size > 1) Exact(lines.takeLast(12).joinToString("\n"))
                    Note("It will not be retried automatically.${who?.let { " Write to $it below to have it try again." }.orEmpty()}")
                }
            }
            item {
                Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
                    if (round != null && (!newest || answer == null)) {
                        Note(listOfNotNull(round.asker?.let { "$it asked at" }, clockTime(round.at, here.all.now)).joinToString(" "))
                        MarkdownText(round.request)
                    }
                    if (answer != null) {
                        Note("${answer.by}${if (recentAnswer == null) "’s last answer," else " answered at"} ${clockTime(answer.at, here.all.now)}")
                        (asks?.rest ?: answer.text).takeIf(String::isNotBlank)?.let { MarkdownText(it) }
                    }
                    val selectedIds = shownRuns.map { it.id }
                    UiBlocks(here, relatedBlocks.filter { it.commentId == null && (it.runId in selectedIds || newest && it.runId !in runList.map(Run::id)) })
                    Gallery(here, relatedFiles.filter { it.commentId == null && (it.runId in selectedIds || newest && it.runId == null) }.map { it.attachment }) { attachments.refresh() }
                    if (newest && current.kind != "chat") AttachMedia(here, id) { attachments.refresh() }
                    round?.comments.orEmpty().filter { it.author == "system" }.forEach { Note(it.body) }
                }
            }
            if (shownRuns.isNotEmpty()) item {
                val names = shownRuns.map { here.all.nameOf(it.agentId) }.distinct().joinToString(", ")
                val took = roundTime(shownRuns, here.all.now).takeIf { it > 0 && shownRuns.none { run -> run.status == "running" } }
                PlainButton(listOfNotNull("What $names did", took?.let { spanWords(0, it) }, roundCost(shownRuns)).joinToString(" · ")) { history = !history }
                if (history) for (run in shownRuns) {
                    stories[run.id]?.let { RunPassages(it, here.all.nameOf(run.agentId), here.all.now, answer?.text) }
                    TextLink("Open run") { here.go(RunRoute(run.id)) }
                }
            }
            if (runList.isEmpty() && current.kind != "personal" && runs.settled) item { Note("No run has worked on this task yet.") }
            item {
                val changed = stories.values.flatMap { it.changed }.distinct()
                val pages = stories.values.flatMap { it.pagesRead }.distinct()
                val written = stories.values.flatMap { it.pagesWritten }.distinct()
                Actions {
                    lastRun?.let { TextLink("Show the raw log") { here.go(RunRoute(it.id, raw = true)) } }
                    if (changed.isNotEmpty()) PlainButton("${changed.size} ${if (changed.size == 1) "file" else "files"} changed") { panel = if (panel == "files") "" else "files" }
                    if (pages.isNotEmpty()) PlainButton("${pages.size} memory ${if (pages.size == 1) "page" else "pages"} read") { panel = if (panel == "read") "" else "read" }
                    val handoff = "handoffs/task-${current.number}.md"
                    if (here.all.pages.value.orEmpty().any { it.path == handoff }) TextLink("Handoff") { here.go(MemoryPageRoute(handoff)) }
                    if (written.isNotEmpty()) PlainButton("${written.size} memory ${if (written.size == 1) "page" else "pages"} written") { panel = if (panel == "written") "" else "written" }
                }
                when (panel) {
                    "files" -> for (path in changed) Exact(path)
                    "read", "written" -> for (path in if (panel == "read") pages else written) {
                        TextLink(here.all.pages.value.orEmpty().firstOrNull { it.path == path }?.title ?: path) { here.go(MemoryPageRoute(path)) }
                    }
                }
            }
            if (lastRun != null && lastRun.status !in setOf("running", "queued")) item {
                RunFeedback(here, lastRun.id, lastRun.agentId, current.title, answer?.text)
            }
            val written = taskLinks(comments.value.orEmpty(), logs, runList, relatedFiles.mapNotNull { file ->
                file.attachment.url?.takeIf { file.attachment.kind == "link" }?.let { TaskLink(it, file.attachment.title, false, file.createdAt) }
            })
            if (written.isNotEmpty()) item { WrittenLinks(written, linksOpen) { linksOpen = it } }
            item { TaskRelations(here, current, allTasks) }
            if (current.worktree != null) item { TaskWorktreePanel(here, current, { refresh() }) }
            val taskLinks = links.value?.get(id).orEmpty()
            if (taskLinks.isNotEmpty()) item { TaskTrackers(here, taskLinks, pending) { links.refresh(); refresh() } }
            item {
                PlainButton("Details") { editing = !editing }
                if (editing) TaskEditor(here, current, allTasks, { refresh() })
            }
            if (editing || comments.value.orEmpty().isNotEmpty()) {
                item { Label("Comments") }
                live(comments, "Loading comments…") { history ->
                    items(history, key = { "comment/${it.id}" }) { comment ->
                        Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                            Note("${actorWords(comment.author, here.all::nameOf)} · ${clockTime(comment.createdAt, here.all.now)}")
                            MarkdownText(comment.body)
                            Gallery(here, relatedFiles.filter { it.commentId == comment.id }.map { it.attachment })
                            UiBlocks(here, relatedBlocks.filter { it.commentId == comment.id })
                        }
                    }
                }
            }
            if (editing && runList.isNotEmpty()) {
                item { Label("Runs") }
                items(runList, key = { "run/${it.id}" }) { run ->
                    ListRow(here.all.nameOf(run.agentId), "${taskStatus(run.status)} · ${clockTime(run.createdAt, here.all.now)}", { here.go(RunRoute(run.id)) })
                }
            }
        }
    }
    if (over) DropHint()
    }
    stopping?.let { run ->
        ConfirmSheet("Stop ${here.all.nameOf(run.agentId)}’s run?", "It ends now. What it changed so far stays.", "Stop the run", { stopping = null }, calm = true) {
            api.runs.cancel(run.id)
            stopping = null
            runs.refresh()
        }
    }
    if (completion && shown != null) CompleteTaskSheet(shown, allTasks, changing.busy, changing.error, { completion = false }, { complete(it) })
    approving?.let { request ->
        ApproveSheet(here, request, onClose = { approving = null }) {
            notice = it
            approving = null
            approvals.refresh()
            refresh()
        }
    }
}

private val SLASH_COMMAND = Regex("^/[^/\\s]+(?:\\s|$)")

/** The first words of a round, and who worked on it, for how long and what it cost. */
private fun roundNote(here: Here, round: TaskRound): String {
    val words = round.request.replace(Regex("\\s+"), " ").trim().let { if (it.length > 120) it.take(119) + "…" else it }
    return listOf(words, roundWords(round, here.all::nameOf, here.all.now)).filter(String::isNotEmpty).joinToString("\n")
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

/**
 * In a wide window the rounds stand beside the task, newest first (`.task-side`), and [content] is
 * told so. Anywhere else it has them in its own list.
 */
@Composable
private fun WithRounds(here: Here, rounds: List<TaskRound>, selected: Int, now: Long, pick: (Int) -> Unit, modifier: Modifier, content: @Composable BoxScope.(beside: Boolean) -> Unit) {
    if (!Zh.desk) return Box(Modifier.fillMaxSize()) { content(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth < 960.dp || rounds.isEmpty()) return@BoxWithConstraints content(false)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { content(true) }
            Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 24.dp, top = 40.dp, bottom = 24.dp)) {
                Label("What happened", top = 0.dp)
                for (at in rounds.indices.reversed()) Choice(
                    "Round ${at + 1} · ${clockTime(rounds[at].at, now)}", roundNote(here, rounds[at]), at == selected,
                ) { pick(at) }
            }
        }
    }
}
