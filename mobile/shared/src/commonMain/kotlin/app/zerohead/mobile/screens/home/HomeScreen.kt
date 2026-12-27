package app.zerohead.mobile.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.BudgetLevel
import app.zerohead.mobile.lib.NEEDS_SHOWN
import app.zerohead.mobile.lib.Need
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.RunIs
import app.zerohead.mobile.lib.STEP_WORDS
import app.zerohead.mobile.lib.budgetStatus
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.finishedToday
import app.zerohead.mobile.lib.holdSentence
import app.zerohead.mobile.lib.homeSentence
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.remainingBudget
import app.zerohead.mobile.lib.runIs
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListCard
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Sub
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.bold
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.parts.underlined
import app.zerohead.mobile.screens.approvals.ApproveSheet
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.tasks.TaskDock
import app.zerohead.mobile.screens.tasks.RunLiveWords
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.work.ViewRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/**
 * Home: one sentence says the agents' state, then what needs the owner (three cards, then "Show all"),
 * what is running, this month's spend, what finished today, and the box that gives a task away.
 */
@Composable
fun HomeScreen(here: Here) {
    val all = here.all
    val now = all.now
    val result = all.result
    val updates = rememberLive(here.computer, "updates", InstallChanges::updates) { here.computer.install.updates() }
    val views = rememberLive(here.computer, here.key("views"), { false }) { here.api.views.list() }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // What the owner's last decision here did, said until he leaves Home.
    var decided by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<HomeSheet?>(null) }

    Screen(dock = { TaskDock(here, plans = true) }) {
        item(key = "say") {
            val sentence = result?.let { homeSentence(it, all::nameOf, now) }
            Say(
                if (sentence == null) AnnotatedString("One moment.") else underlined(sentence.before, sentence.underlined, sentence.after),
                when {
                    sentence == null -> "Looking at what your agents are doing."
                    all.agentList.isEmpty() -> "You have no agents yet. Add one, then give it a task."
                    else -> sentence.sub
                },
                Modifier.padding(bottom = 16.dp),
            ) {
                if (sentence != null && all.agentList.isEmpty()) TextLink("New agent") { here.go(NewAgentRoute) }
                for (line in listOfNotNull(holdSentence(updates.value), decided)) Sub(line, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (all.failed) {
                    Sub("Part of this could not be loaded, so it may be incomplete.")
                    TextLink("Try again", onClick = all::retry)
                }
            }
            Hairline()
        }
        updates.value?.takeIf { it.whatsNewUnseen && it.installedNotes.isNotEmpty() }?.let { status -> item(key = "new") { WhatsNew(here, status) } }
        if (result == null) return@Screen

        if (result.needs.isNotEmpty()) {
            item(key = "needs") {
                Label("Needs your attention")
                val shown = if (showAll) result.needs else result.needs.take(NEEDS_SHOWN)
                Slips(shown.size) { NeedCard(here, shown[it], it == 0) { opened -> sheet = opened } }
                if (result.needs.size > NEEDS_SHOWN) PlainButton(if (showAll) "Show fewer" else "Show all ${result.needs.size}") { showAll = !showAll }
            }
        }
        if (result.running.isNotEmpty()) {
            item(key = "running") {
                Label("Running now")
                ListCard {
                    result.running.forEachIndexed { at, run -> RunningRow(here, run, line = !Zh.look.alpine || at < result.running.lastIndex) }
                }
            }
        }
        item(key = "spend") { MonthlySpend(here) }

        // A run that is a card above is not said a second time below.
        val carded = result.needs.mapNotNull { need -> (need as? Need.FailedRun)?.run?.id ?: (need as? Need.ToApprove)?.approval?.runId }.toSet()
        val done = finishedToday(all.runs.value.orEmpty().filter { it.id !in carded }, now)
        if (done.isNotEmpty() || (result.needs.isEmpty() && result.running.isEmpty())) {
            item(key = "done") {
                Label("Finished today")
                if (done.isEmpty()) {
                    Hairline()
                    Text("Nothing has finished today.", Modifier.padding(horizontal = 2.dp, vertical = 11.dp), Zh.type.body.copy(fontSize = 13.5.sp), Zh.colors.textMuted)
                } else {
                    ListCard { done.forEachIndexed { at, run -> FinishedRow(here, run, line = !Zh.look.alpine || at < done.lastIndex) } }
                }
            }
        }
        views.value?.takeIf { it.isNotEmpty() }?.let { saved ->
            item(key = "views") {
                Label("Views")
                ListCard { saved.forEachIndexed { at, view -> ListRow(view.title, null, { here.go(ViewRoute(view.id)) }, line = !Zh.look.alpine || at < saved.lastIndex) } }
            }
        }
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

/** The cards one under the other: each a raised one in Classic, all in one box in Alpine. */
@Composable
private fun Slips(count: Int, card: @Composable (Int) -> Unit) {
    if (Zh.look.alpine) ListCard {
        repeat(count) {
            if (it > 0) Hairline()
            card(it)
        }
    } else Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(8.dp)) { repeat(count) { card(it) } }
}

/** What it is, why, and under them its button and another way (`.slip`). */
@Composable
internal fun Slip(say: AnnotatedString, meta: AnnotatedString, main: Boolean, action: String, more: (@Composable () -> Unit)?, onClick: () -> Unit) {
    val alpine = Zh.look.alpine
    Column(
        Modifier.fillMaxWidth().then(if (alpine) Modifier else Modifier.background(Zh.colors.raised, CardShape))
            .padding(start = if (alpine) 12.dp else 16.dp, end = if (alpine) 12.dp else 14.dp, top = 13.dp, bottom = 13.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(say, style = Zh.type.body.copy(fontSize = 15.sp, lineHeight = 21.sp))
            Text(meta, Modifier.padding(top = 2.dp), Zh.type.small.copy(lineHeight = 18.2.sp), Zh.colors.textSecondary)
        }
        Actions {
            if (main) MainButton(action, onClick = onClick) else OutlineButton(action, onClick = onClick)
            more?.invoke()
        }
    }
}

@Composable
private fun RunningRow(here: Here, run: Run, line: Boolean) {
    val all = here.all
    val task = all.task(run.taskId)
    // The computer says of a bot's newest run what kind of step it is at.
    val doing = all.bots.value?.bots?.firstOrNull { it.agentId == run.agentId }?.doing?.takeIf { it.runId == run.id }
    RunRow(
        here, run, line, Ring.WORKING, null,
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
private fun FinishedRow(here: Here, run: Run, line: Boolean) {
    val all = here.all
    val task: Task? = all.task(run.taskId)
    val ended = when (run.status) {
        "failed" -> "failed"
        "cancelled" -> "was stopped"
        "timed_out" -> "timed out"
        else -> null
    }
    val failed = run.status == "failed" || run.status == "timed_out"
    // An unknown price is said as nothing, never as $0.
    val cost = run.costE7?.let(::money) ?: run.estimatedCostE7?.let { "Estimated ${money(it)}" }
    RunRow(
        here, run, line, null, if (failed) Mood.FAILED else Mood.IDLE,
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
        if (failed) errorFirst(run.error) else if (ended != null) "" else run.resultText?.trim().orEmpty(), failed,
        listOfNotNull(cost, clockTime(run.finishedAt ?: run.updatedAt, all.now)).joinToString(" · "),
    )
}

/** A run as a line that opens its work: who and what, under it the step or the answer, and the time. */
@Composable
private fun RunRow(here: Here, run: Run, line: Boolean, ring: Ring?, mood: Mood?, title: AnnotatedString, under: String, failed: Boolean, time: String) {
    val alpine = Zh.look.alpine
    Row(
        Modifier.fillMaxWidth().press { here.openWork(run.id, run.taskId) }.heightIn(min = 60.dp)
            .padding(horizontal = if (alpine) 12.dp else 2.dp, vertical = if (alpine) 14.dp else 11.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        AgentFace(run.agentId, here.all.nameOf(run.agentId), Modifier.padding(top = 3.dp), ring, mood, size = 22.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Zh.type.body.copy(fontSize = 14.5.sp, lineHeight = 20.3.sp))
            if (under.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (failed) Icon(Lucide.AlertTriangle, Modifier.padding(top = 2.dp), 14.dp, Zh.colors.textSecondary)
                    Text(under, style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 18.9.sp), color = Zh.colors.textSecondary, maxLines = 3)
                }
            }
        }
        val style = if (alpine) Zh.type.code.copy(lineHeight = 20.sp) else Zh.type.small.copy(lineHeight = 20.sp)
        Text(time, Modifier.padding(top = 2.dp), style, Zh.colors.textMuted)
    }
    if (line) Hairline()
}

@Composable
private fun MonthlySpend(here: Here) {
    val totals = here.all.month ?: return
    val budget = here.all.budgets.value?.budgets?.firstOrNull { it.scope == "company" }
    if (budget == null && totals.countedE7 == 0L && !totals.hasUnpriced) return
    val colors = Zh.colors
    val style = Zh.type.body.copy(fontSize = 14.sp)
    Label("Monthly spend")
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(colors.raised).press(shape = CardShape) { here.go(SpendingRoute) }
            .border(1.dp, colors.line, CardShape).padding(18.dp),
        Arrangement.spacedBy(5.dp),
    ) {
        Text(if (totals.hasUnpriced && totals.countedE7 == 0L) "Unpriced" else money(totals.countedE7), style = Zh.type.figure)
        if (budget != null) {
            val status = budgetStatus(budget, totals.countedE7)
            Text("of ${money(budget.limitE7)} company budget", style = style, color = colors.textSecondary)
            BudgetBar(status.percent, "Company budget used", Modifier.padding(vertical = 8.dp))
            Text(
                if (status.blocksNewRuns) "New runs held" else if (status.level == BudgetLevel.OVER) "Limit reached" else remainingBudget(status.remainingE7),
                style = style, color = colors.textSecondary,
            )
        }
        if (totals.hasEstimated) Text("Includes estimates", style = style, color = colors.textSecondary)
        if (totals.hasUnpriced) Text("Unpriced usage excluded", style = style, color = colors.textSecondary)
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
