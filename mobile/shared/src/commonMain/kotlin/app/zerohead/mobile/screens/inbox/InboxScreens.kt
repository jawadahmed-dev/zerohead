package app.zerohead.mobile.screens.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.rememberUiBlocks
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.asksForBrowser
import app.zerohead.mobile.lib.cleanInboxWords
import app.zerohead.mobile.lib.inboxKind
import app.zerohead.mobile.lib.inboxKinds
import app.zerohead.mobile.lib.inboxMatches
import app.zerohead.mobile.lib.inboxNote
import app.zerohead.mobile.lib.inboxPreview
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.lib.trackerWriteLine
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.model.toRead
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.approvals.ApprovalBody
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.approvals.AskAnswers
import app.zerohead.mobile.screens.approvals.rememberExact
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.browser.rememberBrowser
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.memory.MemoryProposalsRoute
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.tasks.RunFeedback
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.appendDictation
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

@Composable
fun InboxScreen(here: Here) {
    var search by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("all") }
    var filters by rememberSaveable { mutableStateOf(false) }
    var earlierOpen by rememberSaveable { mutableStateOf(false) }
    val work = rememberWork()
    val all = here.all.inbox
    val interesting = all.value?.items.orEmpty()
    val blocks = rememberUiBlocks(here, ask = interesting.any { it.taskId != null || it.runId != null })
    val approvals = rememberLive(here.computer, here.key("approvals/all"), ApprovalChanges::list,
        ask = interesting.any { it.approvalId != null }) { here.api.approvals.all() }
    val byApproval = (approvals.value.orEmpty() + here.all.approvals.value.orEmpty()).associateBy { it.id }
    val byInbox = blocks.value.orEmpty().groupBy { it.inboxItemId }
    val names = here.all.agentList.associate { it.id to it.name }
    val filtering = search.isNotBlank() || kind != "all"
    Screen {
        live(all, "Loading your Inbox.") { inbox ->
            val available = inbox.items.filter { it.kind != "run_limit" || it.doneAt == null }
            val shown = available.filter { item ->
                val who = item.agentId?.let(here.all::nameOf)
                (kind == "all" || kind == item.kind) && inboxMatches(search,
                    titleOf(here, item, names),
                    if (item.kind == "approval") "" else cleanInboxWords(item.body, names), who)
            }
            val needs = available.count { it.needsYou }
            val toRead = available.count { it.toRead }
            val subtitle = if (filtering) "Showing ${shown.size} of ${available.size} items." else listOfNotNull(
                "$needs ${if (needs == 1) "needs" else "need"} you".takeIf { needs > 0 }, "$toRead to read".takeIf { toRead > 0 },
            ).joinToString(", ").ifEmpty { "You are all caught up" } + "."
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Say("Inbox", subtitle)
                    Actions {
                        PlainButton(if (filtering) "Search and filter (on)" else "Search and filter", icon = Lucide.Search) { filters = !filters }
                        if (!filtering) PlainButton("Mark all read", enabled = (inbox.unreadCount > 0 || available.any { it.readAt == null && it.doneAt == null }) && !work.busy) {
                            work.run { here.api.inbox.markAllRead(); all.refresh() }
                        }
                    }
                    if (filters) {
                        Field("Search") { Input(search, { search = it }, "Search inbox items", placeholder = "Search inbox") }
                        val kinds = (inboxKinds + available.map { it.kind }).distinct()
                        Field("Kind") {
                            Select("Kind", listOf(Option("all", "All kinds")) + kinds.map { Option(it, inboxKind(it)) }, kind, { kind = it })
                        }
                        PlainButton("Reset filters", enabled = filtering) { search = ""; kind = "all" }
                    }
                    Trouble(work.error)
                }
            }
            for ((label, entries) in listOf("Needs you" to shown.filter { it.needsYou }, "To read" to shown.filter { it.toRead })) {
                if (entries.isNotEmpty()) item(key = "inbox/$label") { Label(label) }
                items(entries, { it.id }) { item ->
                    InboxCard(here, item, byInbox[item.id].orEmpty(), byApproval[item.approvalId], names)
                }
            }
            val earlier = shown.filter { !it.needsYou && !it.toRead }
            if (earlier.isNotEmpty()) {
                item { PlainButton("Earlier · ${earlier.size}") { earlierOpen = !earlierOpen } }
                if (earlierOpen || filtering) items(earlier, { it.id }) { item ->
                    InboxCard(here, item, byInbox[item.id].orEmpty(), byApproval[item.approvalId], names)
                }
            }
            if (filtering && shown.isEmpty()) item { Note("No items match your search and kind filters.") }
            if (!filtering && needs == 0 && toRead == 0) item { Note("Nothing waiting for you right now.") }
        }
    }
}

/** The computer calls every failed run "Run failed", as its kind says already. The task's name says more. */
private fun titleOf(here: Here, item: InboxItem, names: Map<String, String>): String =
    item.taskId?.takeIf { item.kind == "failed_run" }?.let(here.all::task)?.title ?: cleanInboxWords(item.title, names, fallback = true)

private fun isTrackerBody(item: InboxItem, approval: Approval?): Boolean =
    approval?.kind == "tracker_write" || approval == null && item.approvalId != null &&
        item.body.trimStart().startsWith("{") && ("external_key" in item.body || "integration_id" in item.body)

@Composable
private fun InboxCard(here: Here, item: InboxItem, blocks: List<UiBlock>, approval: Approval?, names: Map<String, String>) {
    val activeDecision = blocks.any { it.kind == "decision_card" && it.status == "active" }
    var expanded by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = expanded ?: activeDecision
    val work = rememberWork()
    val title = titleOf(here, item, names)
    val body = cleanInboxWords(item.body, names)
    val tracker = approval?.let(::trackerWrite)
    val rawTracker = isTrackerBody(item, approval)
    val preview = inboxPreview(body, title, item.needsYou)
    val hasDetails = preview.more || blocks.isNotEmpty() || item.runId != null || rawTracker || approval?.handoff != null || item.proposalId != null
    val unread = item.readAt == null && item.doneAt == null
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val said = inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now)
                val kind = said.substringBefore(" · ")
                val amber = Zh.colors.light
                Text(rich { if (item.needsYou) colored(kind, amber) else append(kind); append(said.removePrefix(kind)) },
                    Modifier.weight(1f), Zh.type.small, Zh.colors.textMuted)
                if (unread && item.kind != "run_limit") PlainButton("Mark read", enabled = !work.busy) {
                    work.run { here.api.inbox.markRead(item.id); here.all.inbox.refresh() }
                }
            }
            Text(title, Modifier.fillMaxWidth().press { here.go(item.approvalId?.takeIf { item.needsYou }?.let(::ApprovalRoute) ?: ItemRoute(item.id)) }.heightIn(min = 44.dp).wrapContentHeight(), Zh.type.strong)
            when {
                approval?.ask != null && item.needsYou -> {
                    val bot = approvalActor(approval, here.all::nameOf)
                    ApprovalBody(approval, bot, here.all.task(approval.taskId), here.all.now, null)
                    var result by remember(approval.id) { mutableStateOf<String?>(null) }
                    if (result == null) AskAnswers(here, approval, bot) { result = it; here.all.inbox.refresh() }
                    result?.let { Note(it) }
                }
                open && approval != null && (rawTracker || approval.handoff != null) -> {
                    ApprovalBody(approval, approvalActor(approval, here.all::nameOf), here.all.task(item.taskId), here.all.now, rememberExact(here, approval))
                }
                tracker != null -> Note(trackerWriteLine(tracker))
                rawTracker -> Note("Open the approval to review details.")
                open && body.isNotBlank() && body != title -> MarkdownText(body)
                preview.text.isNotBlank() -> Note(preview.text)
            }
            if (open) {
                UiBlocks(here, blocks)
                if (item.kind != "skill_proposal") item.runId?.let { RunFeedback(here, it, item.agentId, title, body, item.id) }
            }
            if (!activeDecision) InboxAnswer(here, item)
            if (open && item.needsYou && item.proposalId != null) InboxProposal(here, item)
            Actions {
                if (hasDetails) PlainButton(if (open) "Hide details" else "Details") { expanded = !open }
                InboxTarget(here, item, !work.busy) {
                    work.run {
                        if (unread) { here.api.inbox.markRead(item.id); here.all.inbox.refresh() }
                        openInboxTarget(here, item)
                    }
                }
            }
            Trouble(work.error)
        }
    }
    if (item.needsYou) Raised(Modifier.padding(bottom = 8.dp)) { content() }
    else {
        Hairline()
        content()
    }
}

@Composable
fun InboxRow(here: Here, item: InboxItem) = ListRow(
    item.title, null,
    onClick = { here.go(item.approvalId?.takeIf { item.needsYou }?.let(::ApprovalRoute) ?: ItemRoute(item.id)) },
    line = false,
    leading = if (item.needsYou) ({ Dot(Tone.YOU) }) else null,
)

private fun targetLabel(here: Here, item: InboxItem): String? = when {
    item.approvalId != null -> "Open approval"
    item.proposalId != null -> "Review in Proposals"
    item.taskId != null -> if (here.all.chatOf(item.taskId) != null) "Open chat" else "Open task"
    item.runId != null -> "Open run"
    item.routineId != null -> "Open routine"
    item.connectorId != null -> "Open connector"
    item.kind == "bot_file" && item.agentId != null -> "Look at it"
    item.kind == "spend_anomaly" -> "Open spending"
    else -> null
}

@Composable
private fun InboxTarget(here: Here, item: InboxItem, enabled: Boolean, open: () -> Unit) {
    val browser = rememberBrowser(here, ask = item.kind == "action_needed" && item.needsYou).value?.firstOrNull()
    if (item.needsYou && asksForBrowser(item, browser)) OutlineButton("Open browser takeover", enabled = enabled) {
        here.go(BrowserRoute(item.agentId?.let(here.all::nameOf)))
    }
    targetLabel(here, item)?.let { PlainButton(it, enabled = enabled, onClick = open) }
}

private fun openInboxTarget(here: Here, item: InboxItem) {
    when {
        item.approvalId != null -> here.go(ApprovalRoute(item.approvalId))
        item.proposalId != null -> here.go(MemoryProposalsRoute(here.all.proposalAgent(item.proposalId)))
        item.taskId != null -> {
            val bot = here.all.chatOf(item.taskId)
            if (bot != null) here.openChat(item.taskId, here.all.nameOf(bot.agentId)) else here.go(TaskRoute(item.taskId))
        }
        item.runId != null -> here.go(RunRoute(item.runId))
        item.routineId != null -> here.go(RoutineRoute(item.routineId))
        item.connectorId != null -> here.go(ConnectorRoute(item.connectorId))
        item.kind == "bot_file" && item.agentId != null -> here.go(ItemRoute(item.id))
        item.kind == "spend_anomaly" -> here.go(SpendingRoute)
    }
}

@Composable
internal fun InboxAnswer(here: Here, item: InboxItem, after: () -> Unit = {}) {
    if (!item.needsYou) return
    val work = rememberWork()
    var answer by rememberSaveable { mutableStateOf("") }
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    if (done) {
        Note(when (item.kind) {
            "run_limit" -> "Allowed 12 more runs."
            "time_limit" -> "It goes on from where it was."
            else -> "This is settled."
        })
        return
    }
    suspend fun send(option: String?, body: String?) {
        here.api.inbox.answer(item.id, option, body)
        answer = ""
        done = true
        here.all.inbox.refresh()
        after()
    }
    when (item.kind) {
        "decision" -> Actions {
            for (option in item.options) OutlineButton(option, enabled = !work.busy) { choice = option }
        }
        "question", "action_needed" -> {
            val placeholder = if (item.kind == "action_needed") "Confirm what you did or reply…" else "Write your answer…"
            Input(answer, { answer = it }, "Your answer", placeholder = placeholder, enabled = !work.busy, rows = 3)
            DictateButton(here, !work.busy) { answer = appendDictation(answer, it) }
            OutlineButton("Send", Modifier.fillMaxWidth(), enabled = answer.isNotBlank() && !work.busy) {
                work.run { send(null, answer.trim()) }
            }
        }
        "run_limit" -> {
            val root = item.rootId
            val revision = item.rootRevision
            MainButton(if (work.busy) "Continuing…" else "Continue", enabled = root != null && revision != null && !work.busy) {
                work.run {
                    if (root != null && revision != null) here.api.inbox.continueRuns(root, revision)
                    done = true
                    here.all.inbox.refresh()
                }
            }
        }
        "time_limit" -> MainButton(if (work.busy) "Continuing…" else "Continue", enabled = item.runId != null && !work.busy) {
            work.run {
                item.runId?.let { here.api.runs.goOn(it) }
                done = true
                here.all.inbox.refresh()
                after()
            }
        }
    }
    Trouble(work.error)
    choice?.let { picked ->
        ConfirmSheet("Answer “$picked”?", item.title, "Answer", { choice = null }) {
            send(picked, null)
            choice = null
        }
    }
}

@Composable
private fun InboxProposal(here: Here, item: InboxItem) {
    val id = item.proposalId ?: return
    val work = rememberWork()
    val agent = item.agentId
    val inCompany = here.all.proposals.value.orEmpty().firstOrNull { it.id == id }
    val mine = rememberLive(here.computer, here.key("memory/proposals/inbox/${agent.orEmpty()}"), MemoryChanges::proposals,
        ask = agent != null && inCompany == null && here.all.proposals.settled) { here.api.memory(checkNotNull(agent)).proposals() }
    val proposal = inCompany ?: mine.value.orEmpty().firstOrNull { it.id == id }
    var settled by remember(id) { mutableStateOf<String?>(null) }
    if (proposal == null) {
        Note("Open Proposals to review the skill.")
        return
    }
    Label(proposal.path)
    Exact(proposal.content)
    val scope = agent.takeIf { inCompany == null }
    if (settled == null) Actions {
        OutlineButton("Approve", enabled = !work.busy) {
            work.run {
                here.api.inbox.decideProposal(id, scope, approve = true)
                settled = "Approved."
                here.all.inbox.refresh()
                here.all.proposals.refresh()
                mine.refresh()
            }
        }
        PlainButton("Reject", enabled = !work.busy) {
            work.run {
                here.api.inbox.decideProposal(id, scope, approve = false)
                settled = "Rejected."
                here.all.inbox.refresh()
                here.all.proposals.refresh()
                mine.refresh()
            }
        }
    }
    settled?.let { Note(it) }
    Trouble(work.error)
}

@Composable
internal fun MarkInboxTarget(here: Here, task: String? = null, run: String? = null) {
    val unread = here.all.inbox.value?.items.orEmpty().any {
        !it.needsYou && it.readAt == null && it.doneAt == null &&
            (task != null && it.taskId == task || run != null && it.runId == run)
    }
    var sent by remember(here.company.id, task, run) { mutableStateOf(false) }
    LaunchedEffect(unread) {
        if (unread && !sent) {
            sent = true
            try {
                here.api.inbox.markTarget(task, run)
                here.all.inbox.refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A read mark is never retried automatically.
            }
        }
    }
}

@Composable
fun ItemScreen(here: Here, id: String) {
    val inbox = here.all.inbox
    val item = inbox.value?.items?.firstOrNull { it.id == id }
    val blocks = rememberUiBlocks(here, ask = item?.taskId != null || item?.runId != null)
    val work = rememberWork()
    LaunchedEffect(item?.id) {
        if (item?.toRead == true) {
            try {
                here.api.inbox.markRead(item.id)
                inbox.refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // This item stays unread if the computer cannot record it.
            }
        }
    }
    Screen(here.onBack) {
        if (item == null) {
            live(inbox) { item { Note("This is not in the Inbox any more.") } }
        } else {
            val names = here.all.agentList.associate { it.id to it.name }
            val title = titleOf(here, item, names)
            val body = cleanInboxWords(item.body, names)
            val shown = blocks.value.orEmpty().filter { it.inboxItemId == id }
            item { Say(title, inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now)) }
            item {
                Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                    if (!isTrackerBody(item, null) && body.isNotBlank() && body != title) MarkdownText(body)
                    UiBlocks(here, shown)
                    if (item.needsYou && item.proposalId != null) InboxProposal(here, item)
                    if (item.needsYou && item.kind == "bot_file") InboxBotFile(here, item)
                    if (shown.none { it.kind == "decision_card" && it.status == "active" }) InboxAnswer(here, item, here::back)
                    item.runId?.takeUnless { item.kind == "skill_proposal" }?.let { RunFeedback(here, it, item.agentId, title, body, item.id) }
                    if (item.kind != "bot_file") InboxTarget(here, item, !work.busy) { openInboxTarget(here, item) }
                }
            }
        }
    }
}
