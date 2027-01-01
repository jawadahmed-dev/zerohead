package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.AskLine
import app.zerohead.mobile.lib.Hold
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.Way
import app.zerohead.mobile.lib.askLine
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.over
import app.zerohead.mobile.lib.pointWords
import app.zerohead.mobile.lib.stopWords
import app.zerohead.mobile.model.AskAbove
import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.HandoffView
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.model.WaitRoot
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/* Why a bot does not answer and what bots asked each other. */

/** The button that gets it going again, or the way to where it is changed. */
@Composable
internal fun WayButton(here: Here, way: Way, agent: String, root: WaitRoot?, what: String, refresh: () -> Unit) {
    val work = rememberWork()
    PlainButton(way.word, Modifier.semantics { contentDescription = "${way.word}, $what" }, enabled = !work.busy) {
        when (way) {
            Way.CONTINUE -> if (root != null) work.run {
                here.api.inbox.continueRuns(root.id, root.revision)
                refresh()
            }
            Way.RESUME -> work.run {
                here.api.agents.update(agent, JsonObject(mapOf("status" to JsonPrimitive("active"))))
                here.all.agents.refresh()
                refresh()
            }
            Way.BUDGET, Way.SPENDING -> here.sections.open(Section.SPENDING)
            Way.TOOLS -> here.go(AgentToolsRoute)
            Way.OPENROUTER -> here.go(SettingsRoute("tools", "openrouter"))
            Way.RUN_LIMIT -> here.go(SettingsRoute("general", "concurrency"))
            Way.HANDOFFS -> here.go(SettingsRoute("company", "handoffs"))
        }
    }
    Trouble(work.error)
}

/** Why there is no answer yet, and what to press. */
@Composable
internal fun HoldLine(here: Here, hold: Hold, agent: String, root: WaitRoot?, refresh: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (hold.needsYou) Dot(Tone.YOU)
    Note(hold.words, Modifier.weight(1f, fill = false), Zh.colors.textSecondary)
    val way = hold.way?.takeIf { it != Way.CONTINUE || root != null }
    if (way != null) WayButton(here, way, agent, root, here.all.nameOf(agent), refresh)
}

/** What one bot asked several others in one reply, with who does what. */
@Composable
internal fun HandoffGroup(here: Here, asks: List<BotAsk>, bot: String, refresh: () -> Unit) =
    Parts("$bot asked ${asks.size} bots", asks.count { it.state == "done" }, asks.size) {
        for (ask in asks) key(ask.id) { HandoffCard(here, ask, bot, refresh, together = true, last = ask === asks.last()) }
        val wanted = asks.filter { it.reply != "none" && it.state != "refused" }
        if (wanted.size > 1 && wanted.any { !it.over }) Note("$bot gets the results together and answers once.", Modifier.padding(start = if (Zh.desk) 0.dp else 32.dp, top = 4.dp))
    }

@Composable
internal fun HandoffCard(here: Here, ask: BotAsk, bot: String, refresh: () -> Unit, together: Boolean = false, last: Boolean = true) {
    val desk = LocalDeskChat.current
    val beside = desk?.takeIf { it.fits }
    var open by rememberSaveable(ask.id) { mutableStateOf(false) }
    var stopping by rememberSaveable(ask.id) { mutableStateOf(false) }
    var more by remember(ask.id) { mutableStateOf(false) }
    val name = here.all.nameOf(ask.bot)
    val line = askLine(ask, bot, here.all::nameOf, here.all.now)
    val opener = remember(ask.id) { FocusRequester() }
    val show = { if (beside != null) beside.work = ask.id else open = true }
    // The focus comes back to the line that was pressed.
    var shown by remember(ask.id) { mutableStateOf(false) }
    LaunchedEffect(beside?.work) {
        val now = beside?.work == ask.id
        if (shown && !now && beside?.work == null) {
            val _ = runCatching { opener.requestFocus() }
        }
        shown = now
    }
    // One that is asked about has all of its words in the question.
    if (!together && ask.state == "asking" && ask.approvalId != null) return AskNeeds(here, ask, bot, refresh)
    val mood = when {
        ask.state == "working" -> null
        ask.state == "done" -> Mood.DONE
        line.tone == Tone.YOU -> Mood.NEEDS
        else -> Mood.IDLE
    }
    if (!Zh.desk) Column {
        if (!together) Text("$bot ${line.verb} $name", Modifier.padding(start = 4.dp, bottom = 2.dp), Zh.type.strong)
        Hang(if (ask.state == "done") Tone.DONE else line.tone, last) {
            Row(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.weight(1f).focusRequester(opener).press { show() }.heightIn(min = 44.dp).padding(vertical = 7.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "Open ${ask.what}, for $name. ${line.words}" },
                    Arrangement.spacedBy(10.dp),
                ) {
                    AgentFace(ask.bot, name, ring = Ring.WORKING.takeIf { ask.state == "working" }, mood = mood, size = 30.dp)
                    Column(Modifier.weight(1f).padding(top = 4.dp)) {
                        Text(ask.what, style = Zh.type.body.copy(fontWeight = FontWeight(500), lineHeight = 21.sp))
                        Note("$name. ${line.words}", color = if (line.tone == Tone.YOU) Zh.colors.light else Zh.colors.textSecondary)
                        line.more?.let { Note(it) }
                    }
                }
                if (line.stop) Box {
                    IconButton(Lucide.Ellipsis, "More for the work of $name") { more = true }
                    if (more) Menu("More for the work of $name", { more = false }) { MenuItem("Stop the work of $name", { more = false; stopping = true }) }
                }
            }
            line.way?.takeIf { it != Way.CONTINUE || ask.wait?.root != null }?.let { Box(Modifier.offset(x = (-9).dp)) { WayButton(here, it, ask.bot, ask.wait?.root, "for the work of $name", refresh) } }
        }
    } else if (together) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AgentFace(ask.bot, name, ring = Ring.WORKING.takeIf { ask.state == "working" }, mood = mood, size = 40.dp)
        Column(
            Modifier.weight(1f).focusRequester(opener).press { show() }.heightIn(min = 44.dp).semantics(mergeDescendants = true) { contentDescription = "Open ${ask.what}, for $name. ${line.words}" },
            Arrangement.Center,
        ) {
            Text(ask.what, style = Zh.type.button)
            Note("$name. ${line.words}")
            line.more?.let { Note(it) }
        }
        line.way?.takeIf { it != Way.CONTINUE || ask.wait?.root != null }?.let { WayButton(here, it, ask.bot, ask.wait?.root, "for the work of $name", refresh) }
        PartMark(ask.state, true)
        if (line.stop) Box {
            IconButton(Lucide.Ellipsis, "More for the work of $name") { more = true }
            if (more) Menu("More for the work of $name", { more = false }) { MenuItem("Stop the work of $name", { more = false; stopping = true }) }
        }
    } else Card(pad = 12.dp) {
        Text("$bot ${line.verb} $name", style = Zh.type.strong)
        Note(ask.what, color = Zh.colors.text)
        Said(line)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlainButton("Open", Modifier.focusRequester(opener).semantics { contentDescription = "Open what $bot asked $name" }) { show() }
            line.way?.takeIf { it != Way.CONTINUE || ask.wait?.root != null }?.let { WayButton(here, it, ask.bot, ask.wait?.root, "for the work of $name", refresh) }
            if (line.stop) PlainButton("Stop", Modifier.semantics { contentDescription = "Stop the work of $name" }) { stopping = true }
        }
    }
    AskNeeds(here, ask, bot, refresh)
    if (open) {
        val details = rememberAsked(here, ask.id)
        Sheet("What $bot asked $name", { open = false }, large = true, out = { PlainButton("Close") { open = false } }) {
            Loaded(details, "Loading the work…") { AskedWork(here, it, refresh, needs = false) { open = false } }
        }
    }
    if (stopping) StopAsked(here, ask, { stopping = false }, refresh)
}

@Composable
private fun Said(line: AskLine) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(line.tone)
        Note(line.words)
    }
    line.more?.let { Note(it) }
}

@Composable
private fun rememberAsked(here: Here, id: String) =
    rememberLive(here.computer, here.key("handoff/$id"), { it.name.startsWith("handoff") || it.name.startsWith("bot_chat.") }) { here.api.chats.handoff(id) }

/** What the owner is asked now: whether it may be sent, or what the bot needs in the work. It is the same request as in the Inbox. */
@Composable
private fun AskNeeds(here: Here, ask: BotAsk, bot: String, refresh: () -> Unit) {
    val name = here.all.nameOf(ask.bot)
    if (ask.state == "asking") {
        ask.approvalId?.let { ChatApproval(here, it, "$bot wants to ask $name", refresh) }
        return
    }
    val need = ask.needs?.takeIf { ask.state == "needs" } ?: return
    if (need.approvalId != null) return ChatApproval(here, need.approvalId, need.title.ifBlank { "$name asks for your approval" }, refresh)
    val item = here.all.inbox.value?.items?.firstOrNull { it.id == need.itemId }
    if (item?.doneAt == null) ChatQuestion(here, item ?: InboxItem(need.itemId, need.kind, need.title, agentId = ask.bot, createdAt = ask.sentAt), name, refresh)
}

/** Which bots stop with it is asked for when the question is opened, and not for every line. */
@Composable
private fun StopAsked(here: Here, ask: BotAsk, close: () -> Unit, refresh: () -> Unit) {
    val view = rememberAsked(here, ask.id).value
    ConfirmSheet("Stop the work of ${here.all.nameOf(ask.bot)}?", stopWords(view?.handoff ?: ask, view?.asked.orEmpty(), here.all::nameOf), "Stop the work", close, calm = true) {
        here.api.chats.stopHandoff(ask.id)
        close()
        refresh()
    }
}

/** The work beside its chat, in the place of the panel. It takes the focus, and Esc closes it. */
@Composable
internal fun AskedPane(here: Here, id: String, close: () -> Unit) {
    val details = rememberAsked(here, id)
    val out = remember(id) { FocusRequester() }
    LaunchedEffect(id) {
        withFrameNanos {}
        val _ = runCatching { out.requestFocus() }
    }
    Back { close() }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Work of another bot", Modifier.weight(1f).padding(start = 14.dp).semantics { heading() }, Zh.type.strong)
            IconButton(Lucide.X, "Close the work", Modifier.focusRequester(out), onClick = close)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Loaded(details, "Loading the work…") { AskedWork(here, it, { details.refresh() }, needs = true, close) }
        }
    }
}

/** Everything about one hand-off: the exact words that were sent, what was done, and the result in full. */
@Composable
private fun AskedWork(here: Here, view: HandoffView, refresh: () -> Unit, needs: Boolean, leave: () -> Unit) {
    val ask = view.handoff
    val nameOf = here.all::nameOf
    val asker = ask.askedBy.takeIf { it.isNotEmpty() }?.let(nameOf) ?: "The bot"
    val bot = nameOf(ask.bot)
    val now = here.all.now
    val line = askLine(ask, asker, nameOf, now)
    var stopping by rememberSaveable(ask.id) { mutableStateOf(false) }
    val sent = ask.state != "asking" && ask.state != "refused"
    fun go(route: Any) {
        leave()
        here.go(route)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$asker ${line.verb} $bot: ${ask.what}", style = Zh.type.cardTitle)
        Said(line)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            line.way?.takeIf { it != Way.CONTINUE || ask.wait?.root != null }?.let { WayButton(here, it, ask.bot, ask.wait?.root, "for the work of $bot", refresh) }
            if (line.stop) OutlineButton("Stop the work") { stopping = true }
            ask.task?.let { task -> PlainButton("Open the task") { go(TaskRoute(task.id)) } }
        }
        Label("What $asker ${if (sent) "sent" else "wants to send"}")
        Exact(view.brief)
        view.doneWhen?.takeIf { it.isNotBlank() }?.let {
            Note("It counts as done when:")
            Exact(it)
        }
        if (view.files.isNotEmpty()) Gallery(here, view.files)
        Note(
            when {
                sent -> (if (ask.sentAt > 0) "${capitalize(pointWords(ask.sentAt, now))}. " else "") + "$bot got ${if (view.files.isEmpty()) "these words" else "these words and files"} and nothing else from $asker."
                ask.state == "refused" -> "Nothing was sent to $bot."
                else -> "Nothing is sent to $bot before you say yes."
            },
        )
        if (needs && !ask.over) AskNeeds(here, ask, asker, refresh)
        if (sent) {
            Label(if (line.live) "What $bot did so far" else "What $bot did")
            if (view.runs.isEmpty()) Note("Nothing yet.")
            view.runs.forEachIndexed { at, run ->
                PlainButton("Open run ${at + 1} · ${run.status.replace('_', ' ')}") { go(RunRoute(run.id)) }
            }
            for (next in view.asked) Note("$bot asked ${nameOf(next.bot)}: ${next.what}. ${askLine(next, bot, nameOf, now).words}")
        }
        val result = view.result?.takeIf { it.isNotBlank() }
        if (result != null || ask.state == "done") {
            Label(if (ask.reply == "advice") "$bot’s advice" else "Result")
            if (result != null) MarkdownText(result) else Note(if (ask.reply == "none") "$asker wanted no answer." else "$bot wrote no result.")
        }
        if (view.above.isNotEmpty()) {
            Label("Who asked whom")
            for (step in view.above) {
                val task = step.task
                val words = aboveWords(step, nameOf)
                if (task == null) Note(words) else TextLink(words) {
                    leave()
                    if (task.kind == "chat") here.openChat(task.id, nameOf(step.bot)) else here.go(TaskRoute(task.id))
                }
            }
            Text("$asker ${line.verb} $bot", style = Zh.type.strong)
        }
    }
    if (stopping) StopAsked(here, ask, { stopping = false }, refresh)
}

private fun aboveWords(step: AskAbove, nameOf: (String) -> String): String {
    val bot = nameOf(step.bot)
    return when (step.by.kind) {
        "owner" -> "You asked $bot"
        "bot" -> "${step.by.agentId?.let(nameOf) ?: "Another bot"} asked $bot"
        "routine" -> "The routine “${step.by.title.orEmpty()}” gave $bot the work"
        "trigger" -> "The trigger “${step.by.title.orEmpty()}” gave $bot the work"
        else -> "$bot worked by itself"
    }
}
