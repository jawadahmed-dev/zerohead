package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Near
import app.zerohead.mobile.desktop.rememberDraft
import app.zerohead.mobile.desktop.shyly
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.adapterLabel
import app.zerohead.mobile.lib.askedWords
import app.zerohead.mobile.lib.asksForBrowser
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.over
import app.zerohead.mobile.lib.replyEnded
import app.zerohead.mobile.lib.runModel
import app.zerohead.mobile.lib.saysSignedOut
import app.zerohead.mobile.lib.threadState
import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.BotWork
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.approvals.ApprovalBody
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.approvals.ApproveSheet
import app.zerohead.mobile.screens.approvals.AskAnswers
import app.zerohead.mobile.screens.approvals.canApprove
import app.zerohead.mobile.screens.approvals.rememberExact
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.browser.rememberBrowser
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** What can be put on a reply, with the words a screen reader says. The same as in the web app. */
private val EMOJIS = listOf(
    "👍" to "Thumbs up", "❤️" to "Heart", "😂" to "Laughing", "🎉" to "Party", "🤔" to "Thinking", "👎" to "Thumbs down",
    "🙏" to "Thank you", "👏" to "Clapping", "🔥" to "Fire", "👀" to "Looking", "😮" to "Surprised", "😢" to "Sad",
)

@Composable
private fun EmojiMenu(bot: String, current: String?, onClose: () -> Unit, onReact: (String?) -> Unit) = Menu("Emojis", onClose, end = false) {
    for (row in EMOJIS.chunked(6)) Row {
        for ((emoji, name) in row) Box(
            Modifier.size(44.dp).press { onReact(emoji.takeUnless { it == current }) }
                .clearAndSetSemantics { contentDescription = if (emoji == current) "$name, chosen" else name; role = Role.Button },
            Alignment.Center,
        ) { Text(emoji, style = Zh.type.body.copy(fontSize = 20.sp)) }
    }
    Note("$bot sees it with your next message.")
}

@Suppress("DEPRECATION")
@Composable
internal fun ChatEntry(
    here: Here, chat: BotConversation, entry: BotEntry, group: List<BotEntry>, bot: String, writable: Boolean, work: Work,
    refresh: () -> Unit, onJump: (Long) -> Unit, onReply: () -> Unit, onThread: () -> Unit,
    onBring: () -> Unit, onTakeBack: () -> Unit, onTask: () -> Unit, bringWork: (String, Long?, String?) -> Unit,
) = Near {
    val api = here.api.chats
    val clipboard = LocalClipboardManager.current
    var whole by remember(entry.seq, entry.text) { mutableStateOf<String?>(null) }
    var open by rememberSaveable(entry.seq) { mutableStateOf(false) }
    var did by rememberSaveable(entry.seq) { mutableStateOf(false) }
    val run = entry.run
    var reacting by rememberSaveable(entry.seq) { mutableStateOf(false) }
    val canReact = rememberLevels(here.computer).hasReactions
    val react = { emoji: String? -> reacting = false; work.run { api.react(chat.taskId, entry.seq, emoji); refresh() } }
    val ended = replyEnded(run)
    // A tool that fails gives its reason as its answer too. It is said once, under the reply.
    val text = (whole ?: entry.text)?.takeUnless { ended != null && it.trim() == run?.error?.trim() }
    val at = clockTime(entry.at, here.all.now)
    val owner = entry.kind == "owner"
    val message = owner || entry.kind == "reply" || entry.kind == "failure" && run != null && !run.retried
    if (message || entry.kind in setOf("brought", "message", "result")) {
        if (ended == null || !text.isNullOrBlank() || entry.attachments.isNotEmpty()) Row(
            Modifier.fillMaxWidth(), if (owner) Arrangement.End else Arrangement.Start, Alignment.CenterVertically,
        ) {
            if (owner) Box(Modifier.shyly(open)) {
                IconButton(Lucide.Ellipsis, "More for your message") { open = true }
            }
            ChatBubble(owner, Modifier.weight(1f, fill = false).then(if (owner) Modifier else Modifier.fillMaxWidth(0.88f))) {
                entry.replyTo?.let { quote ->
                    Text("${if (quote.kind == "owner") "You" else bot}: ${quote.text}",
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).press { onJump(quote.seq) }.padding(vertical = 8.dp), Zh.type.small)
                }
                if (!message) Note(when (entry.kind) {
                    "brought" -> entry.source?.title?.let { "Brought over from $it" } ?: "Brought over from a thread"
                    "message" -> "Sent here by an agent"
                    else -> "A result"
                })
                if (text.isNullOrBlank() && entry.attachments.isEmpty()) Text("Finished without a message.")
                if (!text.isNullOrBlank()) {
                    if (owner) SelectionContainer { Text(text) } else MarkdownText(text)
                }
                if (entry.more && whole == null) PlainButton("Show the whole message", enabled = !work.busy) {
                    work.run { whole = api.entryText(chat.taskId, entry.seq) }
                }
                if (entry.attachments.isNotEmpty()) Gallery(here, entry.attachments)
                Text(listOfNotNull("Starred".takeIf { entry.starred }, at, "Not read yet".takeIf { entry.waiting }).joinToString(" · "),
                    Modifier.align(if (owner) Alignment.End else Alignment.Start), style = Zh.type.small)
            }
        }
        for (reaction in entry.reactions) {
            val mine = reaction.by == "owner"
            Text(
                reaction.emoji,
                Modifier.align(if (owner) Alignment.End else Alignment.Start)
                    .then(if (mine && canReact) Modifier.heightIn(min = 44.dp).press { react(null) } else Modifier)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics {
                        contentDescription = when {
                            !mine -> "$bot reacted with ${reaction.emoji}"
                            canReact -> "You reacted with ${reaction.emoji}. Remove it"
                            else -> "You reacted with ${reaction.emoji}"
                        }
                    },
            )
        }
        if (!owner && message) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (run != null) {
                    val seconds = if (run.startedAt != null && run.finishedAt != null) ((run.finishedAt - run.startedAt) / 1000).coerceAtLeast(0) else null
                    PlainButton("What $bot did" + (seconds?.let { " · $it s" } ?: ""), icon = if (did) Lucide.ChevronDown else Lucide.ChevronRight) { did = !did }
                }
                if (canReact && entry.kind == "reply" && ended == null) Box {
                    IconButton(Lucide.SmilePlus, "React to this reply") { reacting = true }
                    if (reacting) EmojiMenu(bot, entry.reactions.find { it.by == "owner" }?.emoji, { reacting = false }) { react(it) }
                }
                IconButton(Lucide.Ellipsis, "More for this reply") { open = true }
            }
            if (did) {
                run?.let(::runModel)?.takeIf(String::isNotEmpty)?.let { Note(it) }
                if (run != null) {
                    val log = rememberLive(here.computer, here.key("chat-run/${run.id}"), { false }) { here.api.chats.runLog(run.id) }
                    Loaded(log, "Loading the work…") { lines ->
                        val steps = app.zerohead.mobile.lib.chatSteps(lines)
                        if (steps.isEmpty() && entry.work.isEmpty()) Note("No work steps were recorded.")
                        for (step in steps) Note(step)
                    }
                }
                ChatWork(here, entry.work, bot, refresh, bringWork)
                run?.let { PlainButton("Open run") { here.go(RunRoute(it.id)) } }
            }
            if (ended != null) {
                Note(ended, color = Zh.colors.textSecondary)
                if (run?.status != "cancelled" && saysSignedOut(run?.adapter, run?.error)) {
                    PlainButton("Sign in to ${adapterLabel(run?.adapter.orEmpty())}") { here.go(AgentToolsRoute) }
                }
            }
        }
    } else when (entry.kind) {
        "failure" -> Note(
            if (run == null) text?.ifBlank { null } ?: "$bot could not answer."
            // The reply after it tells the rest.
            else "${runModel(run).ifEmpty { "The first model" }} failed, so another one was tried.",
        )
        "request" -> entry.approvalId?.let { ChatApproval(here, it, "A request for you", refresh) }
        "card" -> entry.card?.let { UiBlocks(here, listOf(it)) }
        "work", "handoff" -> if (entry.work.isEmpty() && entry.handoff == null) {
            Note(entry.task?.title ?: if (entry.kind == "work") "$bot started work" else "$bot asked another bot")
        }
        "summary" -> Note("Older messages were summarised up to here")
        "reset" -> Note("$bot started fresh here")
        else -> text?.let { Note(it) }
    }
    if (group.isNotEmpty()) HandoffGroup(here, group.mapNotNull { it.handoff }, bot, refresh)
    else entry.handoff?.let { HandoffCard(here, it, refresh) }
    if (!message) ChatWork(here, entry.work, bot, refresh, bringWork)
    if (entry.asWork && writable) OutlineButton("Continue as work", enabled = !work.busy) {
        work.run { api.continueAsWork(chat.taskId, entry.seq); refresh() }
    }
    if (open && message) Menu("Message", { open = false }) {
        fun choose(action: () -> Unit) { open = false; action() }
        if (writable) {
            MenuItem("Reply", { choose(onReply) }, Lucide.CornerDownLeft)
            if (chat.isMain) MenuItem("Start a thread here", { choose(onThread) }, Lucide.GitBranch)
            if (!chat.isMain && !text.isNullOrBlank()) MenuItem("Bring over", { choose(onBring) })
        }
        if (!text.isNullOrBlank()) {
            MenuItem("Copy", {
                open = false
                work.run { clipboard.setText(AnnotatedString(if (entry.more) api.entryText(chat.taskId, entry.seq) else text)) }
            }, Lucide.Copy)
            MenuItem("Turn into a task", { choose(onTask) }, Lucide.ListChecks)
        }
        MenuItem(if (entry.starred) "Remove star" else "Star", {
            open = false
            work.run { api.star(chat.taskId, entry.seq, !entry.starred); refresh() }
        }, Lucide.Star)
        if (entry.waiting && writable) MenuItem("Take back", { choose(onTakeBack) })
    }
}

/** Work that has several parts: how much of it is done, in words and as a bar, and a row for each (`.parts`). */
@Composable
private fun Parts(title: String, done: Int, of: Int, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(Zh.colors.raised, CardShape).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
            Beside {
                Text(title, style = Zh.type.strong)
                Note("$done of $of done", color = Zh.colors.textSecondary)
            }
            BudgetBar(done * 100 / of, "$done of $of done", Modifier.clearAndSetSemantics {})
        }
        content()
    }

/** Done has a check, and everything else its colour. The words beside it say the same. */
@Composable
private fun PartMark(state: String, together: Boolean) = Box(if (together) Modifier.size(16.dp) else Modifier, Alignment.Center) {
    if (together && state == "done") Icon(Lucide.Check, size = 16.dp, color = Zh.colors.done)
    else Dot(when (state) {
        "working" -> Tone.ALIVE
        "done" -> Tone.DONE
        "asking", "needs", "review", "failed" -> Tone.YOU
        else -> Tone.NONE
    })
}

/** What a bot started. Several are one card with one button a row, and the rest under ⋯. */
@Composable
internal fun ChatWork(here: Here, items: List<BotWork>, bot: String, refresh: () -> Unit, bring: (String, Long?, String?) -> Unit) {
    val shown = items.filter { it.thread != null || it.task != null }
    if (shown.size < 2) return shown.forEach { ChatWorkCard(here, it, bot, false, refresh, bring) }
    val going = shown.any { it.state in setOf("working", "waiting", "needs") }
    Parts(if (going) "$bot is on ${shown.size} things" else "What $bot did", shown.count { it.state == "done" }, shown.size) {
        for (item in shown) key(item.id ?: item.thread?.taskId ?: item.task?.id) { ChatWorkCard(here, item, bot, true, refresh, bring) }
    }
}

@Composable
private fun ChatWorkCard(here: Here, item: BotWork, bot: String, together: Boolean, refresh: () -> Unit, bring: (String, Long?, String?) -> Unit) {
    val title = item.thread?.title ?: item.task?.title ?: return
    val work = rememberWork()
    val api = here.api.chats
    var dialog by rememberSaveable(title) { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    val retryKey = rememberSaveable(title, item.id) { newKey() }
    val open = { if (item.thread != null) here.go(ChatRoute(item.thread.taskId, bot)) else item.task?.let { here.go(TaskRoute(it.id)) } ?: Unit }
    val canStop = item.id != null && item.state in setOf("working", "waiting")
    val canDismiss = item.id != null && item.held && item.state in setOf("done", "failed", "stopped")
    val main: @Composable () -> Unit = {
        if (item.id != null && item.canRetry) PlainButton("Retry", enabled = !work.busy) { work.run { api.retryWork(item.id, retryKey); refresh() } }
        if (item.thread != null && item.state == "done" && item.answer != "brought") PlainButton("Bring over", enabled = !work.busy) {
            bring(item.thread.taskId, null, item.id.takeIf { item.held })
        }
    }
    val box = if (together) Modifier else Modifier.background(Zh.colors.raised, CardShape).padding(horizontal = 14.dp, vertical = 6.dp)
    Column(Modifier.fillMaxWidth().then(box)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            PartMark(item.state, together)
            Column(
                (if (together) Modifier.press(onClick = open).semantics(mergeDescendants = true) { contentDescription = "Open $title" } else Modifier).weight(1f).heightIn(min = 44.dp),
                Arrangement.Center,
            ) {
                Text(title, style = if (together) Zh.type.button else Zh.type.body)
                Note(listOfNotNull(
                    threadState(item.state) + when {
                        item.answer == "brought" -> ". Brought over"
                        item.answer == "dismissed" -> ". Dismissed"
                        item.state == "done" && item.thread != null -> ". Nothing brought over yet"
                        else -> ""
                    },
                    money(item.cost).takeIf { item.cost > 0 },
                    "Some cost unknown".takeIf { item.unpriced },
                ).joinToString(" · "))
            }
            if (together) {
                main()
                if (canStop || canDismiss) Box {
                    IconButton(Lucide.Ellipsis, "More for $title") { more = true }
                    if (more) Menu("More for $title", { more = false }) {
                        if (canStop) MenuItem("Stop", { more = false; dialog = "stop" })
                        if (canDismiss) MenuItem("Dismiss", { more = false; dialog = "dismiss" }, note = "$bot stops waiting for it")
                    }
                }
            }
        }
        if (!together) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            main()
            if (canDismiss) PlainButton("Dismiss", enabled = !work.busy) { dialog = "dismiss" }
            if (canStop) PlainButton("Stop", enabled = !work.busy) { dialog = "stop" }
            PlainButton("Open", onClick = open)
        }
        Trouble(work.error)
    }
    val id = item.id ?: return
    if (dialog == "stop") ConfirmSheet("Stop this work?", title, "Stop", { dialog = "" }, calm = true) {
        api.stopWork(id)
        dialog = ""
        refresh()
    }
    if (dialog == "dismiss") ConfirmSheet("Dismiss this result?", title, "Dismiss", { dialog = "" }, calm = true) {
        api.dismissResult(id)
        dialog = ""
        refresh()
    }
}

@Composable
internal fun ChatQuestion(here: Here, ask: InboxItem, bot: String, refresh: () -> Unit) {
    val draft = rememberDraft(here, "answer/${ask.id}")
    var answer by draft
    var choice by rememberSaveable(ask.id) { mutableStateOf<String?>(null) }
    var settled by rememberSaveable(ask.id) { mutableStateOf(false) }
    val work = rememberWork()
    if (settled) return
    if (ask.approvalId != null) {
        ChatApproval(here, ask.approvalId, ask.title, refresh)
        return
    }
    Card(pad = 12.dp) {
        Text(ask.title, style = Zh.type.strong)
        if (ask.body.isNotBlank() && ask.body != ask.title) MarkdownText(ask.body)
        when {
            ask.kind in setOf("question", "action_needed") -> {
                if (asksForBrowser(ask, rememberBrowser(here, ask = ask.kind == "action_needed").value?.firstOrNull())) {
                    OutlineButton("Open browser takeover", enabled = !work.busy) { here.go(BrowserRoute(bot)) }
                }
                Input(answer, { answer = it }, "Your answer", placeholder = "Your answer", rows = 2, enabled = !work.busy)
                MainButton("Answer", enabled = !work.busy && answer.isNotBlank()) {
                    work.run {
                        here.api.inbox.answer(ask.id, null, answer.trim())
                        draft.clear()
                        settled = true
                        refresh()
                    }
                }
            }
            ask.kind == "decision" && ask.options.isNotEmpty() -> {
                for (option in ask.options) OutlineButton(option, enabled = !work.busy) { choice = option }
            }
            ask.kind == "run_limit" && ask.rootId != null && ask.rootRevision != null -> {
                Note("Continue lets $bot go on for a few more runs. Each run uses your subscription or budget.")
                OutlineButton("Continue") { choice = "Continue" }
            }
            else -> OutlineButton("Look first") { here.go(ItemRoute(ask.id)) }
        }
        Trouble(work.error)
    }
    choice?.let { selected ->
        ConfirmSheet(if (ask.kind == "run_limit") "Continue?" else "Answer “$selected”?", ask.title, selected, { choice = null }) {
            if (ask.kind == "run_limit" && ask.rootId != null && ask.rootRevision != null) here.api.inbox.continueRuns(ask.rootId, ask.rootRevision)
            else here.api.inbox.answer(ask.id, selected, null)
            settled = true
            choice = null
            refresh()
        }
    }
}

/** What one bot asked several others in one reply, with who does what. */
@Composable
private fun HandoffGroup(here: Here, asks: List<BotAsk>, bot: String, refresh: () -> Unit) =
    Parts("$bot asked ${asks.size} bots", asks.count { it.state == "done" }, asks.size) {
        for (ask in asks) key(ask.id) { HandoffCard(here, ask, refresh, together = true) }
        if (asks.count { it.state != "refused" } > 1 && asks.any { !it.over }) Note("$bot gets the results together and answers once.", Modifier.padding(top = 4.dp))
    }

@Composable
private fun HandoffCard(here: Here, ask: BotAsk, refresh: () -> Unit, together: Boolean = false) {
    var open by rememberSaveable(ask.id) { mutableStateOf(false) }
    var stopping by rememberSaveable(ask.id) { mutableStateOf(false) }
    var more by remember(ask.id) { mutableStateOf(false) }
    val name = here.all.nameOf(ask.bot)
    val canStop = ask.state in setOf("working", "waiting", "held", "needs", "review")
    if (together) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AgentFace(ask.bot, name, ring = Ring.WORKING.takeIf { ask.state == "working" }, mood = when (ask.state) {
            "working" -> null
            "done" -> Mood.DONE
            "asking", "needs", "review" -> Mood.NEEDS
            else -> Mood.IDLE
        }, size = 40.dp)
        Column(Modifier.weight(1f).press { open = true }.heightIn(min = 44.dp).semantics(mergeDescendants = true) {}, Arrangement.Center) {
            Text(ask.what, style = Zh.type.button)
            Note("$name. ${askedWords(ask, name)}")
        }
        PartMark(ask.state, true)
        if (canStop) Box {
            IconButton(Lucide.Ellipsis, "More for the work of $name") { more = true }
            if (more) Menu("More for the work of $name", { more = false }) { MenuItem("Stop the work of $name", { more = false; stopping = true }) }
        }
    } else Card(pad = 12.dp) {
        Text("Asked $name", style = Zh.type.strong)
        Note(ask.what)
        Note(askedWords(ask, name))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlainButton("Open") { open = true }
            if (canStop) PlainButton("Stop") { stopping = true }
        }
    }
    ask.approvalId?.takeIf { ask.state == "asking" }?.let { ChatApproval(here, it, "$name waits for your yes", refresh) }
    if (open) {
        val details = rememberLive(here.computer, here.key("handoff/${ask.id}"), { it.name.startsWith("handoff") || it.name.startsWith("bot_chat.") }) {
            here.api.chats.handoff(ask.id)
        }
        Sheet("Asked $name", { open = false }, out = { PlainButton("Close") { open = false } }) {
            Loaded(details, "Loading the work…") { view ->
                MarkdownText(view.brief)
                view.doneWhen?.let { Note("Done when"); MarkdownText(it) }
                if (view.files.isNotEmpty()) Gallery(here, view.files)
                view.result?.let { Note("Result"); MarkdownText(it) }
                for (run in view.runs) PlainButton("Open run · ${run.status}") { open = false; here.go(RunRoute(run.id)) }
                for (next in view.asked) Note("Asked ${here.all.nameOf(next.bot)} · ${next.what}")
            }
        }
    }
    if (stopping) ConfirmSheet("Stop this work?", ask.what, "Stop", { stopping = false }, calm = true) {
        here.api.chats.stopHandoff(ask.id)
        stopping = false
        refresh()
    }
}

@Composable
private fun ChatApproval(here: Here, id: String, fallback: String, refresh: () -> Unit) {
    val pending = here.all.approvals.value?.firstOrNull { it.id == id }
    val read = rememberLive(here.computer, here.key("approval/$id"), { ApprovalChanges.one(it, id) }, ask = pending == null) {
        here.api.approvals.get(id)
    }
    val request = pending ?: read.value
    var show by rememberSaveable(id) { mutableStateOf<Boolean?>(null) }
    var decided by rememberSaveable(id) { mutableStateOf<String?>(null) }
    Card(pad = 12.dp) {
        Text(request?.title?.ifBlank { fallback } ?: fallback, style = Zh.type.strong)
        if (request == null) {
            Loaded(read, "Loading…") {}
            PlainButton("Look first") { here.go(ApprovalRoute(id)) }
        } else if (decided != null || request.status != "pending") {
            Note(decided ?: if (request.status == "approved") "You approved this." else request.reason ?: "This was not approved.")
        } else {
            val exact = rememberExact(here, request)
            val bot = here.all.nameOf(request.agentId)
            ApprovalBody(here, request, bot, exact)
            if (request.ask != null) {
                AskAnswers(here, request, bot) { decided = it; refresh() }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canApprove(request, exact)) OutlineButton("Approve") { show = true }
                    OutlineButton("Reject") { show = false }
                    PlainButton("Look first") { here.go(ApprovalRoute(id)) }
                }
            }
        }
    }
    if (request != null) show?.let {
        ApproveSheet(here, request, it, { show = null }) { words ->
            show = null
            decided = words
            read.refresh()
            refresh()
        }
    }
}
