package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.rememberRunLog
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.OUT_OF_TIME_CONTINUING
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.RunStory
import app.zerohead.mobile.lib.StoryContext
import app.zerohead.mobile.lib.StoryWork
import app.zerohead.mobile.lib.adapterLabel
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.lib.describeRun
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.latestStep
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.plainLine
import app.zerohead.mobile.lib.rawLines
import app.zerohead.mobile.lib.runAnswer
import app.zerohead.mobile.lib.spanWords
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.fell
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.CenterLine
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.MoreFilters
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.StateWords
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.underlined
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.browser.BrowserNow
import app.zerohead.mobile.screens.inbox.InboxAnswer
import app.zerohead.mobile.screens.inbox.MarkInboxTarget
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shell.Here
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

internal fun storyContext(here: Here, run: Run): StoryContext {
    val task = here.all.task(run.taskId)
    return StoryContext(
        adapter = run.effectiveAdapter ?: here.all.agentList.firstOrNull { it.id == run.agentId }?.adapter,
        projectPath = here.all.projects.value?.firstOrNull { it.id == task?.projectId }?.path,
        connectors = here.all.connectors.value.orEmpty().associate { it.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') to it.name },
        pageTitles = here.all.pages.value.orEmpty().associate { it.path to it.title },
    )
}

@Composable
fun RunLiveWords(here: Here, run: Run, fallback: String = "Working"): String {
    val log = rememberRunLog(here, run.id)
    return if (log.value.isNullOrEmpty()) fallback else latestStep(log.value.orEmpty(), storyContext(here, run))
}

private val Run.going: Boolean get() = status == "queued" || status == "running"

private fun outcomeWord(run: Run, asked: Boolean) = if (asked) "Ended" else when (run.status) {
    "failed" -> "Failed"
    "timed_out" -> "Ran out of time"
    "cancelled" -> "Stopped"
    "succeeded" -> "Finished"
    else -> "Ended"
}

private fun runState(run: Run, now: Long, asked: Boolean): String {
    val duration = spanWords(run.startedAt ?: run.createdAt, run.finishedAt ?: now)
    return when (run.status) {
        "queued" -> "Starting"
        "running" -> "Running, $duration"
        "timed_out" if run.continues -> OUT_OF_TIME_CONTINUING
        else -> "${outcomeWord(run, asked)}, $duration"
    }
}

private fun logTime(ms: Long): String {
    val at = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZoneContext.System.currentTimeZone())
    return listOf(at.hour, at.minute, at.second).joinToString(":") { it.toString().padStart(2, '0') }
}

private fun runCost(run: Run): String? = run.costE7?.let(::money)
    ?: run.estimatedCostE7?.let { "Estimated ${money(it)}" }

private fun runTitle(here: Here, run: Run): String {
    val who = here.all.nameOf(run.agentId)
    return here.all.task(run.taskId)?.let { "$who on ${it.title}" }
        ?: if (run.purpose == "chat") "$who, in a chat" else if (run.taskId != null) "$who on a task" else "$who, with no task"
}

@Composable
fun RunsScreen(here: Here) {
    var scope by rememberSaveable { mutableStateOf("all") }
    var more by rememberSaveable { mutableStateOf(false) }
    var agent by rememberSaveable { mutableStateOf("") }
    var task by rememberSaveable { mutableStateOf("") }
    val filtered = agent.isNotEmpty() || task.isNotEmpty()
    val extra = rememberLive(here.computer, here.key("runs/filter/$agent/$task"), RunChanges::list, ask = filtered) {
        here.api.runs.list(task = task.ifEmpty { null }, limit = 100, agent = agent.ifEmpty { null })
    }
    val feed = if (filtered) extra else here.all.runs
    val approvals = here.all.approvals.value.orEmpty().associateBy { it.runId }
    Screen(here.onBack) {
        live(feed, "Loading your runs.") { runs ->
            val going = runs.count { it.going }
            val failed = runs.count { it.fell }
            val unseen = runs.count { it.status == "failed" && it.seenAt == null }
            val zone = TimeZoneContext.System.currentTimeZone()
            val today = Instant.fromEpochMilliseconds(here.all.now).toLocalDateTime(zone).date
            val finished = runs.count { run -> run.status == "succeeded" && run.id !in approvals &&
                run.finishedAt?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).date == today } == true }
            item {
                val goingWords = if (going == 0) "No run is going." else
                    "${capitalize(countWord(going))} ${if (going == 1) "run is" else "runs are"} going."
                val finishedWords = if (finished == 0) "Nothing has finished today." else "${capitalize(countWord(finished))} finished today."
                when {
                    runs.isEmpty() && filtered -> Say("No run matches these filters.", "Clear the filters to see every run.")
                    runs.isEmpty() -> Say("No runs yet.", "A run starts when an agent has a task, or when you press Run now.")
                    unseen > 0 -> Say(underlined("", "${capitalize(countWord(unseen))} ${if (unseen == 1) "run" else "runs"}", " failed."), "$goingWords $finishedWords")
                    else -> Say(goingWords, finishedWords)
                }
            }
            item {
                Filters(listOf(Filter("all", "All", runs.size), Filter("going", "Going", going), Filter("failed", "Failed", failed)), scope, { scope = it })
                MoreFilters(more, filtered) { more = it }
                if (more) {
                    Select("Agent", listOf(Option("", "Any agent")) + here.all.agentList.map { Option(it.id, it.name) }, agent, { agent = it })
                    Select("Task", listOf(Option("", "Any task")) + here.all.tasks.value.orEmpty().map { Option(it.id, it.title) }, task, { task = it })
                    if (filtered) PlainButton("Clear filters") { task = ""; agent = "" }
                }
            }
            val shown = runs.filter { when (scope) {
                "going" -> it.going
                "failed" -> it.fell
                else -> true
            } }
            if (shown.isEmpty() && runs.isNotEmpty()) item { Note(if (scope == "failed") "No run failed." else "No run is going.") }
            items(shown, key = { it.id }) { run ->
                val approval = approvals[run.id]
                val detail = when {
                    run.status == "running" -> RunLiveWords(here, run)
                    approval != null -> "Asked you to approve: ${approval.title}"
                    run.fell -> errorFirst(run.error)
                    run.status == "queued" -> "Waiting to start."
                    run.status == "succeeded" -> run.resultText?.let(::plainLine)
                    else -> null
                }
                val state = runState(run, here.all.now, approval != null)
                ListRow(runTitle(here, run), detail,
                    { here.go(RunRoute(run.id)) }, noteLines = 3,
                    under = {
                        StateWords(if (approval != null || run.fell) Tone.YOU else if (run.status == "running") Tone.ALIVE else Tone.NONE,
                            state, end = listOfNotNull(runCost(run), clockTime(run.startedAt ?: run.createdAt, here.all.now)).joinToString(" · "))
                    },
                    leading = { AgentFace(run.agentId, here.all.nameOf(run.agentId), ring = if (run.status == "running") Ring.WORKING else if (approval != null) Ring.YOU else null) })
            }
        }
    }
}

@Composable
fun RunScreen(here: Here, id: String, firstRaw: Boolean = false) {
    val run = rememberLive(here.computer, here.key("run/$id"), { RunChanges.one(it, id) }) { here.api.runs.get(id) }
    val log = rememberRunLog(here, id)
    val found = run.value
    val taskId = found?.taskId
    val attachments = rememberLive(here.computer, here.key("task-files/${taskId.orEmpty()}"), { it.name.startsWith("attachment.") }, ask = taskId != null) {
        here.api.tasks.attachments(checkNotNull(taskId))
    }
    var tab by rememberSaveable { mutableStateOf(if (firstRaw) "raw" else "words") }
    var technical by rememberSaveable { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }

    MarkInboxTarget(here, run = id)
    MarkFailedSeen(here, listOfNotNull(found)) { run.refresh() }
    Screen(here.onBack) {
        live(run, "Loading run…", "run") { value ->
            val task = here.all.task(value.taskId)
            val chat = here.all.chatOf(value.taskId)
            val name = here.all.nameOf(value.agentId)
            val started = value.startedAt ?: value.createdAt
            val ended = value.finishedAt ?: value.updatedAt
            val context = storyContext(here, value)
            val asked = here.all.approvals.value.orEmpty().firstOrNull { it.runId == id && it.status == "pending" }
            val story = describeRun(log.value.orEmpty(), context, value.going, leaveApprovalOut = asked != null)
            val raw = rawLines(log.value.orEmpty(), context, value.going)
            val state = outcomeWord(value, asked != null)
            item {
                Note(clockTime(started, here.all.now))
                Say(if (chat != null) "$name in its chat" else task?.let { "$name on ${it.title}" } ?: "$name’s run")
                CenterLine {
                    AgentFace(value.agentId, name, ring = if (value.status == "running") Ring.WORKING else if (asked != null) Ring.YOU else null)
                    Note(name)
                }
                Actions {
                    Note(when (value.status) {
                        "queued" -> "Waiting to start"
                        "running" -> spanWords(started, here.all.now)
                        else -> "$state ${clockTime(ended, here.all.now)}, after ${spanWords(started, ended)}"
                    })
                    value.inputTokens?.let { Note("$it tokens in, ${value.outputTokens ?: 0} out") }
                    runCost(value)?.let { Note(it) }
                    value.taskId?.let { taskId ->
                        TextLink(if (chat == null) "Open the task" else "Open the chat") {
                            if (chat == null) here.go(TaskRoute(taskId)) else here.openChat(taskId, here.all.nameOf(value.agentId))
                        }
                    }
                    if (value.status == "running") PlainButton("Stop") { stopping = true }
                }
            }
            item("browser") { BrowserNow(here, name) }
            val answer = runAnswer(value, story)
            val outOfTime = here.all.inbox.value?.items.orEmpty().firstOrNull { it.kind == "time_limit" && it.needsYou && it.runId == id }
            item {
                when {
                    asked != null -> {
                        Note("It ended by asking you to approve: ${asked.title}.")
                        TextLink("Open approval") { here.go(ApprovalRoute(asked.id)) }
                    }
                    value.status == "running" -> {
                        CenterLine {
                            Dot(Tone.ALIVE)
                            Note(story.pending?.text ?: story.lastStep ?: "Working.")
                        }
                    }
                    value.status == "queued" -> Note("$name is waiting to start.")
                    value.continues -> Note("The run ran out of time, continuing.")
                    outOfTime != null -> {
                        Note("The run ran out of time. What it did so far is kept. Continue lets it go on from there.")
                        InboxAnswer(here, outOfTime)
                    }
                    value.fell -> {
                        Note(if (value.status == "timed_out") "The run ran out of time." else "The run failed. ${errorFirst(story.error ?: value.error)}")
                        Note("It will not be retried automatically.")
                    }
                    value.status == "cancelled" -> Note("The run was stopped before it finished.")
                    value.status == "succeeded" && answer != null -> MarkdownText(answer)
                }
                Gallery(here, attachments.value.orEmpty().filter { it.runId == id && it.commentId == null }.map { it.attachment })
            }
            if (!value.going) item { RunFeedback(here, id, value.agentId, task?.title, answer) }
            item { Filters(listOf(Filter("words", "In words"), Filter("raw", "Raw log")), tab, { tab = it }) }
            live(log, "Loading the run log…") {
                if (tab == "raw") items(raw.lines, key = { it.seq }) { line ->
                    Note(listOfNotNull(logTime(line.at), line.name.takeIf(String::isNotBlank), line.outcome,
                        line.took?.let { "${it} ms" }).joinToString(" · "))
                    if (line.text.isNotBlank()) Exact(line.text)
                    line.result?.let { Exact(it) }
                } else {
                    item {
                        RunPassages(story, name, here.all.now, answer.takeIf { value.status == "succeeded" && asked == null })
                        if (!value.going) Note("$state after ${spanWords(started, ended)}.${runCost(value)?.let { " Cost $it." }.orEmpty()}")
                    }
                }
            }
            item {
                PlainButton("Technical details") { technical = !technical }
                if (technical) Facts(listOfNotNull(
                    Fact("Run", id.take(8)),
                    listOfNotNull(value.effectiveAdapter?.let(::adapterLabel), value.effectiveModel, value.effectiveEffort).joinToString(" ").takeIf(String::isNotBlank)?.let { Fact("Model", it) },
                    value.modelSource?.let { Fact("Model source", capitalize(it.replace('_', ' '))) },
                    (raw.session ?: value.sessionId)?.let { Fact("Session", it, long = true) },
                    listOfNotNull(raw.pid?.let { "pid $it" }, value.exitCode?.let { "exit $it" }).joinToString(", ").takeIf(String::isNotBlank)?.let { Fact("Process", it) },
                    value.worktreeBranch?.let { Fact("Worktree branch", it, long = true) },
                    value.fallbackReason?.let { Fact("Fallback", it, long = true) },
                    raw.windows.takeIf { it.isNotEmpty() }?.let { windows ->
                        Fact("Usage window", windows.joinToString("\n") { "${it.text("label")} ${it.text("used_pct")}% used" }, long = true)
                    },
                    Fact("Cost", "An estimate: the run ended without reporting its usage.").takeIf { value.costE7 == null && value.estimatedCostE7 != null },
                ))
            }
        }
    }
    if (stopping && found?.status == "running") {
        ConfirmSheet("Stop ${here.all.nameOf(found.agentId)}’s run?", "It ends now. What it changed so far stays.", "Stop the run", { stopping = false }, calm = true) {
            here.api.runs.cancel(id)
            stopping = false
            run.refresh()
        }
    }
}

@Composable
internal fun MarkFailedSeen(here: Here, runs: List<Run>, refresh: () -> Unit) {
    val unseen = runs.filter { it.status == "failed" && it.seenAt == null }.map { it.id }
    val sent = remember(here.company.id) { mutableSetOf<String>() }
    LaunchedEffect(here.company.id, unseen) {
        for (id in unseen) if (sent.add(id)) {
            try {
                here.api.runs.markSeen(id)
                refresh()
                here.all.unseenFailed.refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A read mark is never sent again automatically.
            }
        }
    }
}

@Composable
internal fun RunPassages(story: RunStory, name: String, now: Long, alreadyShown: String? = null) {
    Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        Note("$name started working.")
        StoryWorks(story.before)
        for (part in story.passages) {
            if (part.words != alreadyShown) {
                Note(clockTime(part.at, now))
                MarkdownText(part.words)
            }
            StoryWorks(part.work)
        }
    }
}

@Composable
private fun StoryWorks(works: List<StoryWork>) {
    for (work in works) androidx.compose.runtime.key(work.steps.firstOrNull()?.seq) {
        var open by rememberSaveable { mutableStateOf(false) }
        if (work.failed || work.steps.size == 1 && work.steps.first().unfinished) Note(work.text)
        else {
            PlainButton(work.text) { open = !open }
            if (open) for (step in work.steps) Note(step.text)
        }
    }
}
