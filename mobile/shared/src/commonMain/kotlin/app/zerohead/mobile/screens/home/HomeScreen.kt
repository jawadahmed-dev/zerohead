package app.zerohead.mobile.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.views
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.NEEDS_SHOWN
import app.zerohead.mobile.lib.Need
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.RunIs
import app.zerohead.mobile.lib.STEP_WORDS
import app.zerohead.mobile.lib.agentId
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.finishedToday
import app.zerohead.mobile.lib.holdSentence
import app.zerohead.mobile.lib.homeSentence
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.plainLine
import app.zerohead.mobile.lib.runIs
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.model.fell
import app.zerohead.mobile.model.toRead
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListCard
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.SceneShape
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.bold
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.parts.underlined
import app.zerohead.mobile.screens.approvals.ApproveSheet
import app.zerohead.mobile.screens.tasks.RunLiveWords
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.work.ViewRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh

/**
 * Today: the team in its landscape under one sentence that says the state, then what needs the owner
 * (the first in full, at most three, then "Show all"), what goes on and what finished. New work starts
 * in a chat or with New task, so there is no box for it here.
 */
@Composable
fun HomeScreen(here: Here) {
    val all = here.all
    val now = all.now
    val result = all.result
    here.phone.platform.trialNumbers?.let { numbers ->
        if (result != null && !all.failed) LaunchedEffect(numbers) { withFrameNanos { numbers.ready() } }
    }
    val updates = rememberLive(here.computer, "updates", InstallChanges::updates) { here.computer.install.updates() }
    val views = rememberLive(here.computer, here.key("views"), { false }) { here.api.views.list() }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // What the owner's last decision here did, said until he leaves Today.
    var decided by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<HomeSheet?>(null) }
    val toRead = all.inbox.value?.items.orEmpty().count { it.toRead }

    val desk = Zh.desk
    val list = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // In a window the scene is a picture on the page, and its two lists stand beside each other.
    val sides = if (!desk) 0.dp else maxOf(20.dp, (maxWidth - 1240.dp) / 2)
    val two = desk && maxWidth - sides * 2 >= 700.dp
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = sides, end = sides, top = if (desk) 16.dp else 0.dp, bottom = 24.dp)) {
        fun part(key: String, content: @Composable ColumnScope.() -> Unit) = item(key) { Column(Modifier.padding(horizontal = if (desk) 0.dp else 12.dp), content = content) }

        item(key = "say") {
            val sentence = result?.let { homeSentence(it, all::nameOf, now) }
            Scene(
                result?.needs.orEmpty().isNotEmpty(), all.inOrder, all.lines,
                onAgent = { agent -> all.bots.value?.bots?.firstOrNull { it.agentId == agent.id }?.taskId?.let { here.openChat(it, agent.name) } ?: here.go(AgentRoute(agent.id)) },
                onMore = { here.sections.open(Section.TEAM) },
            ) {
                val colors = Zh.colors
                @Composable
                fun line(text: String, modifier: Modifier = Modifier) = Text(text, modifier.fillMaxWidth(0.76f).padding(top = 6.dp), Zh.type.body, colors.text)
                Text(sentence?.let { it.before + it.underlined + it.after } ?: "One moment.", Modifier.semantics { heading() }, Zh.type.say)
                line(
                    when {
                        sentence == null -> "Looking at what your agents are doing."
                        all.agentList.isEmpty() -> "You have no agents yet. Add one, then give it a task in its chat."
                        else -> sentence.sub
                    },
                )
                if (sentence != null && all.agentList.isEmpty()) TextLink("New agent", style = Zh.type.button) { here.go(NewAgentRoute) }
                for (said in listOfNotNull(holdSentence(updates.value), decided)) line(said, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (all.failed) {
                    line("Part of this could not be loaded, so it may be incomplete.")
                    TextLink("Try again", style = Zh.type.button, onClick = all::retry)
                }
            }
        }
        updates.value?.takeIf { it.whatsNewUnseen && it.installedNotes.isNotEmpty() }?.let { status -> part("new") { WhatsNew(here, status) } }
        if (result == null) return@LazyColumn

        if (result.needs.isNotEmpty()) {
            part("needs") {
                val shown = if (showAll) result.needs else result.needs.take(NEEDS_SHOWN)
                shown.forEachIndexed { at, need ->
                    if (at == 0) Box(Modifier.padding(top = 14.dp).fillMaxWidth().background(Zh.colors.raised, SceneShape).padding(16.dp)) { NeedCard(here, need, true) { sheet = it } }
                    else Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 18.dp), Arrangement.spacedBy(12.dp)) {
                        val who = need.agentId
                        if (who != null) AgentFace(who, all.nameOf(who), ring = Ring.YOU, size = 42.dp)
                        else Box(Modifier.size(42.dp), Alignment.Center) { Box(Modifier.size(12.dp).background(Zh.colors.needsDisc, CircleShape)) }
                        Box(Modifier.weight(1f)) { NeedCard(here, need, false) { sheet = it } }
                    }
                }
                if (result.needs.size > NEEDS_SHOWN) PlainButton(if (showAll) "Show fewer" else "Show all ${result.needs.size}", Modifier.padding(top = 8.dp)) { showAll = !showAll }
            }
        }
        val running: @Composable ColumnScope.() -> Unit = {
            Label("Working now")
            for (run in result.running) RunningRow(here, run)
        }

        // A run that is a card above is not said a second time below.
        val carded = result.needs.mapNotNull { need -> (need as? Need.FailedRun)?.run?.id ?: (need as? Need.ToApprove)?.approval?.runId }.toSet()
        val done = finishedToday(all.runs.value.orEmpty().filter { it.id !in carded }, now)
        val finished: @Composable ColumnScope.() -> Unit = {
            Label("Finished today")
            if (done.isEmpty()) Note("Nothing has finished today.", Modifier.padding(vertical = 8.dp))
            for (run in done) FinishedRow(here, run)
        }
        if (two && result.running.isNotEmpty() && done.isNotEmpty()) part("work") {
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                Column(Modifier.weight(1f), content = running)
                Column(Modifier.weight(1f), content = finished)
            }
        } else {
            if (result.running.isNotEmpty()) part("running", running)
            if (done.isNotEmpty() || (result.needs.isEmpty() && result.running.isEmpty())) part("done", finished)
        }
        if (toRead > 0) part("read") { TextLink("$toRead ${if (toRead == 1) "update" else "updates"} to read", style = Zh.type.button) { here.sections.open(Section.INBOX) } }
        views.value?.takeIf { it.isNotEmpty() }?.let { saved ->
            part("views") {
                Label("Views")
                ListCard { saved.forEachIndexed { at, view -> ListRow(view.title, null, { here.go(ViewRoute(view.id)) }, line = at < saved.lastIndex) } }
            }
        }
    }

    if (desk) Bar(list)
    }

    val close = { sheet = null }
    when (val open = sheet) {
        is HomeSheet.Approve -> ApproveSheet(here, open.approval, onClose = close) {
            decided = it
            close()
        }
        is HomeSheet.Acknowledge -> AcknowledgeSheet(here, open.fault, close)
        is HomeSheet.RaiseBudget -> BudgetSheet(here, open, close)
        null -> Unit
    }
}

/** What it is, why, all of it when it is the [first] one, and under them its button and another way (`.slip`). */
@Composable
internal fun Slip(say: AnnotatedString, meta: AnnotatedString, first: Boolean, action: String, more: (@Composable () -> Unit)?, preview: String = "", onClick: () -> Unit) =
    SlipWords(say, meta) {
        if (first && preview.isNotEmpty()) Box(Modifier.fillMaxWidth().background(Zh.colors.page, InputShape).heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            MarkdownText(preview)
        }
        if (first) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            MainButton(action, if (Zh.desk) Modifier else Modifier.weight(1f), onClick = onClick)
            more?.invoke()
        } else Actions {
            OutlineButton(action, onClick = onClick)
            more?.invoke()
        }
    }

@Composable
internal fun SlipWords(say: AnnotatedString, meta: AnnotatedString, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(say, style = Zh.type.slip)
        Text(meta, Modifier.padding(top = 4.dp), Zh.type.body.copy(fontSize = 14.sp, lineHeight = 20.sp), Zh.colors.textSecondary)
    }
    content()
}

@Composable
private fun RunningRow(here: Here, run: Run) {
    val all = here.all
    val task = all.task(run.taskId)
    // The computer says of a bot's newest run what kind of step it is at.
    val doing = all.bots.value?.bots?.firstOrNull { it.agentId == run.agentId }?.doing?.takeIf { it.runId == run.id }
    RunRow(
        here, run, Ring.WORKING, null,
        rich {
            bold(all.nameOf(run.agentId))
            append(
                when (runIs(run, task)) {
                    RunIs.TALK -> " is answering"
                    RunIs.SUMMARY -> " is summing up older messages"
                    RunIs.WORK -> " is working" + task?.let { " on ${it.title}" }.orEmpty()
                },
            )
        },
        RunLiveWords(here, run, STEP_WORDS[doing?.step] ?: "Working"), false, shortDuration(run.startedAt ?: run.createdAt, all.now),
    )
}

@Composable
private fun FinishedRow(here: Here, run: Run) {
    val all = here.all
    val task: Task? = all.task(run.taskId)
    val ended = when (run.status) {
        "failed" -> "failed"
        "cancelled" -> "was stopped"
        "timed_out" -> if (run.continues) "ran out of time, continuing" else "ran out of time"
        else -> null
    }
    val failed = run.fell
    // An unknown price is said as nothing, never as $0.
    val cost = run.costE7?.let(::money) ?: run.estimatedCostE7?.let { "Estimated ${money(it)}" }
    RunRow(
        here, run, null, if (failed) Mood.FAILED else Mood.IDLE,
        rich {
            bold(all.nameOf(run.agentId))
            append(
                when {
                    ended != null -> "'s run${task?.let { " on ${it.title}" }.orEmpty()} $ended"
                    task != null -> " finished ${task.title}"
                    runIs(run, null) == RunIs.SUMMARY -> " summed up older messages"
                    runIs(run, null) == RunIs.TALK -> " answered in its chat"
                    else -> " finished a run"
                },
            )
        },
        if (failed) errorFirst(run.error) else if (ended != null) "" else plainLine(run.resultText.orEmpty()), failed,
        listOfNotNull(cost, clockTime(run.finishedAt ?: run.updatedAt, all.now)).joinToString(" · "),
    )
}

/** A run as a line that opens its work: who and what, under it the step or the answer, and the time. */
@Composable
private fun RunRow(here: Here, run: Run, ring: Ring?, mood: Mood?, title: AnnotatedString, under: String, failed: Boolean, time: String) {
    Row(
        Modifier.fillMaxWidth().press(shape = InputShape) { here.openWork(run.id, run.taskId) }.heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 9.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        AgentFace(run.agentId, here.all.nameOf(run.agentId), Modifier.padding(top = 1.dp), ring, mood, size = 38.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Zh.type.body.copy(lineHeight = 21.sp))
            if (under.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (failed) Icon(Lucide.AlertTriangle, Modifier.padding(top = 2.dp), 14.dp, Zh.colors.textSecondary)
                    Text(under, style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 18.9.sp), color = Zh.colors.textSecondary, maxLines = 2)
                }
            }
        }
        Text(time, Modifier.padding(top = 2.dp), Zh.type.small.copy(lineHeight = 20.sp), Zh.colors.textMuted)
    }
}

/** Once after an update. Putting it away is only for this phone, until the app is opened again. */
@Composable
private fun WhatsNew(here: Here, status: UpdateStatus) {
    var open by rememberSaveable { mutableStateOf(false) }
    val gone = here.phone.newsPutAway
    if (gone == status.running) return
    val colors = Zh.colors
    Column(Modifier.padding(top = 18.dp).fillMaxWidth().clip(CardShape).background(colors.hover).border(1.dp, colors.line, CardShape)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Updated to ${status.running}", Modifier.weight(1f), Zh.type.body.copy(fontSize = 13.5.sp))
            PlainButton("What's new", Modifier.semantics { contentDescription = "What's new, ${if (open) "open" else "closed"}" }, icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
            IconButton(Lucide.X, "Dismiss what's new for ${status.running}") { here.phone.newsPutAway = status.running }
        }
        if (open) {
            Hairline()
            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (entry in status.installedNotes) {
                        Column {
                            Note(listOfNotNull(entry.version, entry.date).joinToString(" · "))
                            MarkdownText(entry.notes)
                        }
                    }
                }
            }
        }
    }
}
