package app.zerohead.mobile.screens.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.rememberUiBlocks
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.TwoParts
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.rememberDraft
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.asksForBrowser
import app.zerohead.mobile.lib.cleanInboxWords
import app.zerohead.mobile.lib.connectorsToSignIn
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
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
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
import app.zerohead.mobile.parts.Top
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.approvals.ApprovalBody
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.approvals.AskAnswers
import app.zerohead.mobile.screens.approvals.AskerFace
import app.zerohead.mobile.screens.approvals.PathFace
import app.zerohead.mobile.screens.approvals.PathName
import app.zerohead.mobile.screens.approvals.PathStep
import app.zerohead.mobile.screens.approvals.needs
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
import app.zerohead.mobile.shared.LocalInTaskCard
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

@Composable
fun InboxScreen(here: Here) = Room { InboxList(here, it) }

/** [width] is the room of a window. In one, what needs the owner is a card, and the rest is a row that opens beside the list. */
@Composable
private fun InboxList(here: Here, width: Dp) {
    val desk = Zh.desk
    val beside = here.standsBeside()
    val opened = beside.idOf<ItemRoute> { it.id } ?: beside.idOf<ApprovalRoute> { it.id }
    // Read as soon as it is opened, it stays where it was until another one is.
    var last by rememberSaveable { mutableStateOf("") }
    if (opened != null) SideEffect { last = opened }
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
    fun InboxItem.unread() = readAt == null && doneAt == null
    fun InboxItem.new() = toRead || desk && id == last && !needsYou && doneAt == null

    /** In a window: one line, which opens the whole item beside the list. */
    @Composable
    fun Line(item: InboxItem) {
        val said = inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now)
        val kindWord = said.substringBefore(" · ")
        val amber = Zh.colors.light
        val title = titleOf(here, item, names)
        val approval = byApproval[item.approvalId]
        val preview = if (isTrackerBody(item, approval)) approval?.let(::trackerWrite)?.let(::trackerWriteLine).orEmpty()
            else inboxPreview(cleanInboxWords(item.body, names), title, item.needsYou).text
        val target = targetLabel(here, item)
        DeskRow(
            AnnotatedString(title), { here.go(routeOf(item)) }, over = rich { if (item.needsYou) colored(kindWord, amber) else append(kindWord); append(said.removePrefix(kindWord)) },
            note = preview, noteLines = if (beside == null) 2 else 1,
            acts = listOfNotNull(
                target?.let { Act(it, Lucide.ExternalLink) { openInboxTarget(here, item) } },
                Act("Mark read", Lucide.Check, enabled = !work.busy) { work.run { here.api.inbox.markRead(item.id); all.refresh() } }.takeIf { item.unread() && item.kind != "run_limit" },
            ),
            on = opened != null && (opened == item.id || opened == item.approvalId), alone = beside == null,
            leading = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Unread(item.unread(), item.needsYou)
                    AgentFace(item.agentId, item.agentId?.let(here.all::nameOf) ?: "zerohead", size = 30.dp)
                }
            },
        )
    }

    Screen(wide = if (desk && beside == null && width >= TWO) Wide.LIST else Wide.WORDS) {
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
            val canMark = (inbox.unreadCount > 0 || available.any { it.unread() }) && !work.busy
            val markAll = { work.run { here.api.inbox.markAllRead(); all.refresh() } }
            if (desk) item {
                val box: @Composable (Modifier) -> Unit = { Input(search, { search = it }, "Search inbox items", it, placeholder = "Search inbox") }
                val kinds = listOf(Option("all", "All kinds")) + (inboxKinds + available.map { it.kind }).distinct().map { Option(it, inboxKind(it)) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (beside == null) Top("Inbox", subtitle) { if (!filtering) PlainButton("Mark all read", enabled = canMark, onClick = markAll) }
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Inbox", Modifier.weight(1f).semantics { heading() }, Zh.type.label)
                        IconButton(Lucide.Search, if (filtering) "Search and filter (on)" else "Search and filter") { filters = !filters }
                        IconButton(Lucide.Check, "Mark all read", enabled = canMark, onClick = markAll)
                    }
                    if (beside == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        box(Modifier.weight(1f, fill = false).widthIn(max = 320.dp))
                        Select("Kind", kinds, kind, { kind = it }, compact = true)
                        if (filtering) PlainButton("Reset filters") { search = ""; kind = "all" }
                    } else if (filters || filtering) {
                        box(Modifier)
                        Select("Kind", kinds, kind, { kind = it })
                        if (filtering) Note(subtitle)
                        PlainButton("Reset filters", enabled = filtering) { search = ""; kind = "all" }
                    }
                    Trouble(work.error)
                }
            } else item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Say("Inbox", subtitle)
                    Actions(Modifier.padding(bottom = 10.dp).offset(x = (-9).dp)) {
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
            if (!desk) {
                val first = shown.filter { it.needsYou }
                val then = shown.filter { it.new() }
                val earlier = shown.filter { !it.needsYou && !it.new() }
                val folded = earlier.isNotEmpty() && !earlierOpen && !filtering
                @Composable
                fun Step(item: InboxItem, at: Int, last: Boolean) = PathStep(at, last = last, node = { PathFace(item.agentId, item.agentId?.let(here.all::nameOf) ?: "zerohead", item.needsYou) }) {
                    InboxCard(here, item, byInbox[item.id].orEmpty(), byApproval[item.approvalId], names)
                }
                if (first.isNotEmpty()) item("inbox/needs") { PathName("Needs you", first.size, first = true) }
                itemsIndexed(first, { _, one -> one.id }) { at, one -> Step(one, at, then.isEmpty() && earlier.isEmpty() && at == first.lastIndex) }
                if (then.isNotEmpty()) item("inbox/read") { PathName("To read", first = first.isEmpty()) }
                itemsIndexed(then, { _, one -> one.id }) { at, one -> Step(one, at, earlier.isEmpty() && at == then.lastIndex) }
                if (earlier.isNotEmpty()) item("inbox/earlier") {
                    PathStep(first = first.isEmpty() && then.isEmpty(), last = folded) {
                        PlainButton("Earlier · ${earlier.size}", icon = if (folded) Lucide.ChevronRight else Lucide.ChevronDown) { earlierOpen = !earlierOpen }
                    }
                }
                if (!folded) itemsIndexed(earlier, { _, one -> one.id }) { at, one -> Step(one, at, at == earlier.lastIndex) }
                if (filtering && shown.isEmpty()) item { Note("No items match your search and kind filters.") }
                if (!filtering && needs == 0 && toRead == 0) item { Note("Nothing waiting for you right now.", Modifier.padding(top = 10.dp)) }
                return@live
            }
            val first = shown.filter { it.needsYou }
            val then = shown.filter { it.new() }
            if (beside == null && width >= TWO && first.isNotEmpty() && then.isNotEmpty()) item(key = "inbox/two") {
                TwoParts(one = {
                    Label("Needs you")
                    for (item in first) key(item.id) { InboxCard(here, item, byInbox[item.id].orEmpty(), byApproval[item.approvalId], names) }
                }) {
                    Label("To read")
                    for (item in then) key(item.id) { Line(item) }
                }
            } else for ((label, entries) in listOf("Needs you" to first, "To read" to then)) {
                if (entries.isNotEmpty()) item(key = "inbox/$label") { Label(label) }
                items(entries, { it.id }) { item ->
                    if (beside != null || !item.needsYou) Line(item)
                    else InboxCard(here, item, byInbox[item.id].orEmpty(), byApproval[item.approvalId], names)
                }
            }
            val earlier = shown.filter { !it.needsYou && !it.new() }
            if (earlier.isNotEmpty()) {
                item {
                    PlainButton("Earlier · ${earlier.size}", Modifier.padding(top = 16.dp),
                        icon = if (earlierOpen || filtering) Lucide.ChevronDown else Lucide.ChevronRight) { earlierOpen = !earlierOpen }
                }
                if (earlierOpen || filtering) items(earlier, { it.id }) { item -> Line(item) }
            }
            if (filtering && shown.isEmpty()) item { Note("No items match your search and kind filters.") }
            if (!filtering && needs == 0 && toRead == 0) item { Note("Nothing waiting for you right now.") }
        }
    }
}

/** From here on what needs the owner stands beside what is only to read. */
private val TWO = 900.dp

/** A request opens its own page while it waits, and anything else itself. */
private fun routeOf(item: InboxItem): Any = item.approvalId?.takeIf { item.needsYou }?.let(::ApprovalRoute) ?: ItemRoute(item.id)

/** Something new is before a row, or the room for it. */
@Composable
private fun Unread(on: Boolean, needsYou: Boolean) = Box(
    Modifier.size(7.dp).background(if (!on) Color.Transparent else if (needsYou) Zh.colors.light else Zh.colors.textSecondary, CircleShape)
        .then(if (on) Modifier.semantics { contentDescription = "Unread" } else Modifier),
)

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
    // On a phone only what needs him has its buttons in sight.
    val desk = Zh.desk
    val buttons = desk || item.needsYou
    var more by remember { mutableStateOf(false) }
    val markRead = { work.run { here.api.inbox.markRead(item.id); here.all.inbox.refresh() } }
    val target = {
        work.run {
            if (unread) { here.api.inbox.markRead(item.id); here.all.inbox.refresh() }
            openInboxTarget(here, item)
        }
    }
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(if (desk) 5.dp else 3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val said = inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now)
                val kind = said.substringBefore(" · ")
                val amber = Zh.colors.light
                Text(rich { if (item.needsYou) colored(kind, amber) else append(kind); append(said.removePrefix(kind)) },
                    Modifier.weight(1f), Zh.type.small, Zh.colors.textMuted)
                val readable = unread && item.kind != "run_limit"
                val to = targetLabel(here, item)
                if (buttons) {
                    if (readable && desk) PlainButton("Mark read", enabled = !work.busy, onClick = markRead)
                    else if (readable) IconButton(Lucide.Check, "Mark read", enabled = !work.busy, onClick = markRead)
                } else if (readable || hasDetails || to != null) Box {
                    IconButton(Lucide.Ellipsis, "More for $title") { more = true }
                    if (more) Menu("More for $title", { more = false }) {
                        if (to != null) MenuItem(to, { more = false; target() }, enabled = !work.busy)
                        if (hasDetails) MenuItem(if (open) "Hide details" else "Details", { more = false; expanded = !open })
                        if (readable) MenuItem("Mark read", { more = false; markRead() }, Lucide.Check, enabled = !work.busy)
                    }
                }
            }
            Text(title, Modifier.fillMaxWidth().press { here.go(routeOf(item)) }.heightIn(min = Finger).wrapContentHeight(), if (!desk && item.needsYou) Zh.type.slip else Zh.type.strong)
            when {
                approval?.ask != null && item.needsYou -> {
                    val bot = approvalActor(approval, here.all::nameOf)
                    ApprovalBody(here, approval, bot, null)
                    var result by remember(approval.id) { mutableStateOf<String?>(null) }
                    if (result == null) AskAnswers(here, approval, bot) { result = it; here.all.inbox.refresh() }
                    result?.let { Note(it) }
                }
                open && approval != null && (rawTracker || approval.handoff != null) -> {
                    ApprovalBody(here, approval, approvalActor(approval, here.all::nameOf), rememberExact(here, approval))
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
            if (buttons) Actions(if (desk) Modifier else Modifier.padding(top = 4.dp)) {
                if (hasDetails) PlainButton(if (open) "Hide details" else "Details") { expanded = !open }
                InboxTarget(here, item, !work.busy) { target() }
            }
            Trouble(work.error)
        }
    }
    if (!desk) Box(if (item.needsYou) Modifier.padding(bottom = 16.dp).needs().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp) else Modifier.padding(start = 2.dp, bottom = 12.dp)) {
        CompositionLocalProvider(LocalInTaskCard provides item.needsYou) { content() }
    } else if (item.needsYou) Raised(Modifier.padding(bottom = 8.dp)) { content() }
    else {
        Hairline()
        content()
    }
}

@Composable
fun InboxRow(here: Here, item: InboxItem) = ListRow(
    item.title, null,
    onClick = { here.go(routeOf(item)) },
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
    if (Zh.desk && item.doneAt == null && item.kind == "expired_account" && connectorsToSignIn(here.all.connectors.value.orEmpty()).any { it.id == item.connectorId }) {
        OutlineButton("Sign in", enabled = enabled) { here.go(ConnectorRoute(checkNotNull(item.connectorId))) }
    }
    targetLabel(here, item)?.let { PlainButton(it, enabled = enabled, onClick = open) }
    // An approval opens its own page, and one from a chat can also be answered there.
    val bot = if (Zh.desk && item.approvalId != null) here.all.chatOf(item.taskId) else null
    if (bot != null) PlainButton("Open chat", enabled = enabled) { here.openChat(checkNotNull(item.taskId), here.all.nameOf(bot.agentId)) }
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
    val draft = rememberDraft(here, "answer/${item.id}")
    var answer by draft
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
        draft.clear()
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
            if (Zh.desk) WriteBox(answer, { answer = it }, "Your answer", placeholder, "Send", busy = work.busy, actions = {
                DictateButton(here, !work.busy) { answer = appendDictation(answer, it) }
            }) { work.run { send(null, answer.trim()) } } else {
            Input(answer, { answer = it }, "Your answer", placeholder = placeholder, enabled = !work.busy, rows = 3)
            DictateButton(here, !work.busy) { answer = appendDictation(answer, it) }
            OutlineButton("Send", Modifier.fillMaxWidth(), enabled = answer.isNotBlank() && !work.busy) {
                work.run { send(null, answer.trim()) }
            }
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
internal fun MarkInboxTarget(here: Here, task: String? = null, run: String? = null, resultAt: Long? = null) {
    val unread = here.all.inbox.value?.items.orEmpty().any {
        !it.needsYou && it.readAt == null && it.doneAt == null &&
            (task != null && it.taskId == task || run != null && it.runId == run)
    }
    // A task result can count in a chat even when it made no Inbox item.
    val result = resultAt.takeIf { here.levels.hasTasksInChat }
    var sent by remember(here.company.id, task, run, result) { mutableStateOf(false) }
    LaunchedEffect(unread, result) {
        if ((unread || result != null) && !sent) {
            sent = true
            try {
                here.api.inbox.markTarget(task, run)
                here.all.inbox.refresh()
                if (result != null) here.all.bots.refresh()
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
            item {
                if (!Zh.desk) AskerFace(item.agentId, item.agentId?.let(here.all::nameOf).orEmpty(), item.needsYou)
                Say(title, inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now))
            }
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
