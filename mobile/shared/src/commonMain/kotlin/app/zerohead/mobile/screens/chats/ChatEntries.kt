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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import app.zerohead.mobile.lib.asksForBrowser
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.over
import app.zerohead.mobile.lib.replyEnded
import app.zerohead.mobile.lib.runModel
import app.zerohead.mobile.lib.saysSignedOut
import app.zerohead.mobile.lib.threadState
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.character.AgentFace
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
import app.zerohead.mobile.parts.Selectable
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
import app.zerohead.mobile.screens.approvals.kindLine
import app.zerohead.mobile.screens.approvals.rememberExact
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.browser.rememberBrowser
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.LocalInTaskCard
import app.zerohead.mobile.shared.UiBlocks
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** What can be put on a reply, with the words a screen reader says. */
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

/** Its buttons are 44 dp high and its words are not, so it may stand a little nearer to what it is about. */
private fun Modifier.closer() = layout { measurable, constraints ->
    val it = measurable.measure(constraints)
    val up = 6.dp.roundToPx()
    layout(it.width, it.height - 2 * up) { it.place(0, -up) }
}

/** Entries that only keep their place, and are drawn by nothing. */
internal val UNSEEN = setOf("taken_back", "folded")

@Suppress("DEPRECATION")
@Composable
internal fun ChatEntry(
    here: Here, chat: BotConversation, entry: BotEntry, group: List<BotEntry>, bot: String, writable: Boolean, work: Work,
    cards: TaskCards?, refresh: () -> Unit, onJump: (Long) -> Unit, onReply: () -> Unit, onThread: () -> Unit,
    onBring: () -> Unit, onTakeBack: () -> Unit, onTask: () -> Unit, bringWork: (String, Long?, String?) -> Unit,
) = Near {
    if (cards != null && entry.task != null && entry.taskCard != null && (entry.kind == "work" || entry.kind == "result")) {
        CompositionLocalProvider(LocalInTaskCard provides Zh.desk) {
            ChatTask(here, cards, chat, entry, entry.task, entry.taskCard, writable, refresh, onReply)
        }
        return@Near
    }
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
    val desk = Zh.desk
    val at = clockTime(entry.at, here.all.now)
    val owner = entry.kind == "owner"
    val whenWords = listOfNotNull("Starred".takeIf { entry.starred }, at, "Not read yet".takeIf { entry.waiting }).joinToString(" · ")
    val message = owner || entry.kind == "reply" || entry.kind == "failure" && run != null && !run.retried
    if (message || entry.kind in setOf("brought", "message", "result")) {
        if (ended == null || !text.isNullOrBlank() || entry.attachments.isNotEmpty()) Row(
            Modifier.fillMaxWidth(), if (owner) Arrangement.End else Arrangement.Start, Alignment.CenterVertically,
        ) {
            if (owner) Box(Modifier.shyly(open)) {
                IconButton(Lucide.Ellipsis, "More for your message") { open = true }
            }
            ChatBubble(owner, Modifier.weight(1f, fill = false).then(if (owner) Modifier else Modifier.fillMaxWidth(if (desk) 0.88f else 1f))) {
                entry.replyTo?.let { quote ->
                    Text("${if (quote.kind == "owner") "You" else bot}: ${quote.text}",
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).press { onJump(quote.seq) }.padding(vertical = 8.dp), Zh.type.small)
                }
                if (!message) Note(when (entry.kind) {
                    "brought" -> entry.source?.title?.let { "Brought over from $it" } ?: "Brought over from a thread"
                    "message" -> "Sent here by an agent"
                    else -> entry.task?.takeIf { entry.taskCard != null }?.let { "The result of ${it.title}" }
                        ?: entry.fromAgentId?.let { "Result from ${here.all.nameOf(it)}" } ?: "A result"
                })
                if (text.isNullOrBlank() && entry.attachments.isEmpty()) Text(when (entry.taskCard?.ended) {
                    "failed" -> "It failed, and there is no result."
                    "stopped" -> "It was stopped, and there is no result."
                    else -> "Finished without a message."
                })
                if (!text.isNullOrBlank()) {
                    if (owner) Selectable { Text(text) } else MarkdownText(text)
                }
                if (entry.more && whole == null) PlainButton("Show the whole message", enabled = !work.busy) {
                    work.run { whole = api.entryText(chat.taskId, entry.seq) }
                }
                if (entry.attachments.isNotEmpty()) Gallery(here, entry.attachments)
                // On a phone the time of an answer is in the line under it.
                if (desk || owner || !message) Text(whenWords,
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
            Row(if (desk) Modifier else Modifier.padding(start = 4.dp).closer(), verticalAlignment = Alignment.CenterVertically) {
                if (!desk) Note(whenWords)
                if (run != null) {
                    val seconds = if (run.startedAt != null && run.finishedAt != null) ((run.finishedAt - run.startedAt) / 1000).coerceAtLeast(0) else null
                    PlainButton("What $bot did" + (seconds?.let { " · $it s" } ?: ""), if (desk) Modifier else Modifier.weight(1f, fill = false), icon = if (did) Lucide.ChevronDown else Lucide.ChevronRight) { did = !did }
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
                Note(ended, if (desk) Modifier else Modifier.padding(start = 4.dp), color = Zh.colors.textSecondary)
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
            val from = entry.fromAgentId
            val task = entry.task
            if (from != null && task != null) {
                ListRow("From ${here.all.nameOf(from)}: ${task.title}", note = null, onClick = { here.go(TaskRoute(task.id)) },
                    leading = { AgentFace(from, here.all.nameOf(from), size = 30.dp) })
            } else Note(task?.title ?: if (entry.kind == "work") "$bot started work" else "$bot asked another bot")
        }
        "summary" -> Note("Older messages were summarised up to here")
        "reset" -> Note("$bot started fresh here")
        else -> text?.let { Note(it) }
    }
    if (group.isNotEmpty()) HandoffGroup(here, group.mapNotNull { it.handoff }, bot, refresh)
    else entry.handoff?.let { HandoffCard(here, it, bot, refresh) }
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
internal fun Parts(title: String, done: Int, of: Int, content: @Composable ColumnScope.() -> Unit) =
    if (!Zh.desk) Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 4.dp, bottom = 2.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.Bottom) {
            Text(title, Modifier.weight(1f), Zh.type.strong)
            Note("$done of $of done", color = Zh.colors.textSecondary)
        }
        content()
    } else Column(Modifier.fillMaxWidth().background(Zh.colors.raised, CardShape).padding(horizontal = 14.dp, vertical = 12.dp)) {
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
internal fun PartMark(state: String, together: Boolean) = Box(if (together) Modifier.size(16.dp) else Modifier, Alignment.Center) {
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
    if (shown.size < 2) return shown.forEach { ChatWorkCard(here, it, bot, false, refresh, bring, last = true) }
    val going = shown.any { it.state in setOf("working", "waiting", "needs") }
    val heading = if (shown.any { it.agentId != null }) "Work $bot started" else if (going) "$bot is on ${shown.size} things" else "What $bot did"
    Parts(heading, shown.count { it.state == "done" }, shown.size) {
        for (item in shown) key(item.id ?: item.thread?.taskId ?: item.task?.id) { ChatWorkCard(here, item, bot, true, refresh, bring, item === shown.last()) }
    }
}

@Composable
private fun ChatWorkCard(here: Here, item: BotWork, bot: String, together: Boolean, refresh: () -> Unit, bring: (String, Long?, String?) -> Unit, last: Boolean) {
    val title = item.thread?.title ?: item.task?.title ?: return
    val work = rememberWork()
    val api = here.api.chats
    var dialog by rememberSaveable(title) { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    val retryKey = rememberSaveable(title, item.id) { newKey() }
    val open = { if (item.thread != null) here.go(ChatRoute(item.thread.taskId, bot)) else item.task?.let { here.go(TaskRoute(it.id)) } ?: Unit }
    val canStop = item.id != null && item.state in setOf("working", "waiting", "needs")
    val canDismiss = item.id != null && item.held && item.state in setOf("done", "failed", "stopped")
    val main: @Composable () -> Unit = {
        if (item.id != null && item.canRetry) PlainButton("Retry", enabled = !work.busy) { work.run { api.retryWork(item.id, retryKey); refresh() } }
        if (item.thread != null && item.state == "done" && item.answer != "brought") PlainButton("Bring over", enabled = !work.busy) {
            bring(item.thread.taskId, null, item.id.takeIf { item.held })
        }
    }
    val canBring = item.thread != null && item.state == "done" && item.answer != "brought"
    val box = if (together) Modifier else Modifier.background(Zh.colors.raised, CardShape).padding(horizontal = 14.dp, vertical = 6.dp)
    if (!Zh.desk) Hang(workTone(item.state), last) {
        WorkLine(
            title, item.agentId, here.all.nameOf(item.agentId), item.state,
            listOfNotNull(
                when {
                    item.answer == "brought" -> "Brought over"
                    item.answer == "dismissed" -> "Dismissed"
                    canBring -> "Not brought over yet"
                    else -> null
                },
                money(item.cost).takeIf { item.cost > 0 },
                "Some cost unknown".takeIf { item.unpriced },
            ).joinToString(" · "), open,
        ) {
            if (canBring || canStop || canDismiss) Box {
                IconButton(Lucide.Ellipsis, "More for $title") { more = true }
                if (more) Menu("More for $title", { more = false }) {
                    if (canBring) MenuItem("Bring over", { more = false; bring(checkNotNull(item.thread).taskId, null, item.id.takeIf { item.held }) }, enabled = !work.busy, note = "Puts its answer into this chat")
                    if (canStop) MenuItem("Stop", { more = false; dialog = "stop" })
                    if (canDismiss) MenuItem("Dismiss", { more = false; dialog = "dismiss" }, note = "$bot stops waiting for it")
                }
            }
        }
        if (item.id != null && item.canRetry) PlainButton("Retry", Modifier.offset(x = (-9).dp), enabled = !work.busy) { work.run { api.retryWork(item.id, retryKey); refresh() } }
        Trouble(work.error)
    } else Column(Modifier.fillMaxWidth().then(box)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val agent = item.agentId
            if (agent != null) AgentFace(agent, here.all.nameOf(agent), size = 30.dp) else PartMark(item.state, together)
            Column(
                (if (together) Modifier.press(onClick = open).semantics(mergeDescendants = true) { contentDescription = "Open $title" } else Modifier).weight(1f).heightIn(min = 44.dp),
                Arrangement.Center,
            ) {
                Text(if (agent == null) title else "${here.all.nameOf(agent)}: $title", style = if (together) Zh.type.button else Zh.type.body)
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

/** On a phone: what it is, and its state as a word at the end, which goes under it in large letters. */
@Composable
private fun WorkLine(title: String, agent: String?, name: String, state: String, more: String, open: () -> Unit, acts: @Composable () -> Unit) = Row(Modifier.fillMaxWidth()) {
    val word: @Composable (Modifier) -> Unit = { at ->
        Text(threadState(state), at, Zh.type.small.copy(lineHeight = 21.sp), when (workTone(state)) { Tone.DONE -> Zh.colors.done; Tone.YOU -> Zh.colors.light; else -> Zh.colors.textSecondary })
    }
    Row(
        Modifier.weight(1f).press(onClick = open).semantics(mergeDescendants = true) { contentDescription = "Open $title" }.heightIn(min = 44.dp).padding(vertical = 7.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        if (agent != null) AgentFace(agent, name, mood = when (state) { "working" -> null; "needs" -> Mood.NEEDS; "failed" -> Mood.FAILED; "done" -> Mood.DONE; else -> Mood.IDLE }, ring = Ring.WORKING.takeIf { state == "working" }, size = 30.dp)
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            Text(if (agent == null) title else "$name: $title", style = Zh.type.body.copy(fontWeight = FontWeight(500), lineHeight = 21.sp))
            if (largeLetters) word(Modifier)
            if (more.isNotEmpty()) Note(more)
        }
        if (!largeLetters) word(Modifier.padding(top = 4.dp, end = 2.dp))
    }
    acts()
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
    RequestCard {
        Text(ask.title, style = if (Zh.desk) Zh.type.strong else Zh.type.slip)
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

@Composable
internal fun ChatApproval(here: Here, id: String, fallback: String, refresh: () -> Unit) {
    val pending = here.all.approvals.value?.firstOrNull { it.id == id }
    val read = rememberLive(here.computer, here.key("approval/$id"), { ApprovalChanges.one(it, id) }, ask = pending == null) {
        here.api.approvals.get(id)
    }
    val request = pending ?: read.value
    var show by rememberSaveable(id) { mutableStateOf<Boolean?>(null) }
    var decided by rememberSaveable(id) { mutableStateOf<String?>(null) }
    // Who wants to ask whom says more than the title that was made for it.
    val title = request?.takeIf { it.ask == null }?.title?.ifBlank { null } ?: fallback
    val answered = decided ?: request?.takeIf { it.status != "pending" }?.let { if (it.status == "approved") "You approved this." else it.reason ?: "This was not approved." }
    // Nothing is asked any more, so it is a line of the conversation again.
    if (!Zh.desk && answered != null) return Column(Modifier.padding(horizontal = 4.dp)) {
        Text(title, style = Zh.type.strong)
        Note(answered, color = Zh.colors.textSecondary)
    }
    RequestCard {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = if (Zh.desk) Zh.type.strong else Zh.type.slip)
            if (!Zh.desk && request != null) Note(kindLine(request, here.all.nameOf(request.agentId)), color = Zh.colors.textSecondary)
        }
        if (request == null) {
            Loaded(read, "Loading…") {}
            PlainButton("Look first") { here.go(ApprovalRoute(id)) }
        } else if (answered != null) {
            Note(answered)
        } else {
            val exact = rememberExact(here, request)
            val bot = here.all.nameOf(request.agentId)
            ApprovalBody(here, request, bot, exact)
            if (request.ask != null) {
                AskAnswers(here, request, bot) { decided = it; refresh() }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Several can wait in one chat, and a screen has one main button.
                    val first = !Zh.desk && here.all.approvals.value?.firstOrNull { it.status == "pending" && it.taskId == request.taskId }?.id == id
                    if (canApprove(request, exact)) { if (first) MainButton("Approve") { show = true } else OutlineButton("Approve") { show = true } }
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
