package app.zerohead.mobile.screens.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.CHAT_PANEL
import app.zerohead.mobile.desktop.Desk
import app.zerohead.mobile.desktop.Edge
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPane
import app.zerohead.mobile.desktop.Pane
import app.zerohead.mobile.desktop.OnKey
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.rememberWidth
import app.zerohead.mobile.desktop.sideIn
import app.zerohead.mobile.desktop.sideOut
import app.zerohead.mobile.desktop.slidesIn
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.screens.tasks.TaskScreen
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** How wide the messages get: as much as is easy to read. */
private val COLUMN = 680.dp

/** A task opened here takes the agent panel's place. The chat keeps its list, draft and files. */
@Composable
internal fun ChatAndTask(here: Here, chat: String, content: @Composable (Here) -> Unit) {
    if (!Zh.desk) return content(here)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        var task by rememberSaveable(chat) { mutableStateOf<String?>(null) }
        val id = task
        val fits = maxWidth >= 900.dp
        val beside = remember(here) { here.withTask { task = it } }
        val kept = rememberSaveableStateHolder()
        Row(Modifier.fillMaxSize()) {
            if (fits || id == null) Box(Modifier.weight(1f).fillMaxHeight()) {
                kept.SaveableStateProvider(chat) { content(if (fits) beside else here) }
            }
            if (id != null) key(id) {
                val close = { task = null }
                Back { close() }
                if (fits) Box(Modifier.width(1.dp).fillMaxHeight().background(Zh.colors.line))
                Box(Modifier.weight(1f).fillMaxHeight().slidesIn(id)) {
                    CompositionLocalProvider(LocalPane provides Pane(false, null, true, close)) { TaskScreen(here, id) }
                }
            }
        }
    }
}

/** How many older messages one look back brings. The most the computer gives at once. */
internal const val OLDER_AT_ONCE = 200

/** What stands beside a chat in a window, and whether the owner looks for something in it. */
@Stable
internal class DeskChat(
    private val desk: Desk,
    /** What it is remembered under whether the panel is open. */
    private val kept: String,
    /** Beside a list it is closed until the owner opens it, and needs less room. */
    val beside: Boolean,
) {
    private var wanted by mutableStateOf(desk.settings.get(kept)?.let { it != "closed" } ?: !beside)

    /** There is room for it beside the messages. */
    var fits by mutableStateOf(false)

    /** So low a window that the head over the messages stays one row. */
    var low by mutableStateOf(false)
    val panel: Boolean get() = wanted && fits

    fun turnPanel() {
        wanted = !wanted
        desk.settings.set(kept, if (wanted == !beside) null else if (wanted) "open" else "closed")
    }

    /** Work one bot asked another for, in the place of the panel. */
    var work by mutableStateOf<String?>(null)

    var finding by mutableStateOf(false)

    /** Goes up when Find is pressed while it is open already. */
    var asked by mutableIntStateOf(0)

    fun find() {
        finding = true
        asked++
    }
}

/** The window of the chat a card is in. Null on a phone. */
internal val LocalDeskChat = compositionLocalOf<DeskChat?> { null }

@Composable
internal fun rememberDeskChat(kept: String = "zerohead.bot_panel", beside: Boolean = false): DeskChat? {
    val desk = LocalDesk.current ?: return null
    return remember(desk, kept, beside) { DeskChat(desk, if (beside) "${kept}_beside" else kept, beside) }
}

/**
 * On a phone only the [talk] with the usual sides. In a window its column stands in the middle, and
 * the [panel] beside it while it is [open] and there is room.
 */
@Composable
internal fun TalkFrame(desk: DeskChat?, open: Boolean, panel: @Composable () -> Unit, talk: @Composable (sides: Dp) -> Unit) {
    if (desk == null) return talk(Sides)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxWidth
        val width = rememberWidth(CHAT_PANEL)
        // Beside a list a third column would take the room of the words.
        val fits = room >= if (LocalPane.current?.whole != false) CHAT_PANEL.least + CHAT_PANEL.rest else if (desk.beside) 700.dp else 860.dp
        val low = maxHeight < 640.dp
        LaunchedEffect(fits, low) {
            desk.fits = fits
            desk.low = low
        }
        val beside = fits && open
        val left = if (beside) room - width.now(room) else room
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { CompositionLocalProvider(LocalDeskChat provides desk) { talk(maxOf(if (left < 520.dp) Sides else 28.dp, (left - COLUMN) / 2)) } }
            if (beside) Edge(CHAT_PANEL, width, room, wider = -1, line = true)
            AnimatedVisibility(beside, enter = sideIn, exit = sideOut) { Box(Modifier.width(width.now(room)).fillMaxHeight()) { panel() } }
        }
    }
}

/** A chat with the bot's panel, or with work one bot asked another for. */
@Composable
internal fun ChatFrame(here: Here, desk: DeskChat?, agent: String?, name: String, results: TaskResults?, chat: @Composable (sides: Dp) -> Unit) =
    TalkFrame(desk, agent != null && (desk?.panel == true || desk?.work != null), {
        val work = desk?.work
        if (work != null) AskedPane(here, work) { desk.work = null }
        else if (agent != null) BotPanel(here, agent, name, { desk?.turnPanel() }, results)
    }, chat)

/** Under the head, finds words in this chat (`Ctrl+F`): the newest first, and Enter goes on to the one before it. */
@Composable
internal fun FindBar(here: Here, chat: BotConversation, desk: DeskChat, sides: Dp, onHit: (Long) -> Unit) {
    val keys = LocalDesk.current?.keys ?: return
    var query by rememberSaveable(chat.taskId) { mutableStateOf("") }
    val search = query.trim()
    val hits = rememberLive(here.computer, here.key("find/${chat.taskId}/$search"), { BotChatChanges.one(it, chat.taskId) }, ask = search.isNotEmpty()) {
        delay(200)
        var page = here.api.chats.search(search, chat.agentId)
        val all = page.hits.toMutableList()
        // The computer looks through all of the bot's chats and gives them in pages.
        repeat(9) { page.next?.let { page = here.api.chats.search(search, chat.agentId, it); all += page.hits } }
        all.filter { it.taskId == chat.taskId }.map { it.seq }.distinct().sortedDescending()
    }
    val found = hits.value.orEmpty().takeIf { search.isNotEmpty() }.orEmpty()
    var at by remember(search) { mutableIntStateOf(0) }
    val hit by rememberUpdatedState(onHit)
    fun go(to: Int) {
        if (found.isEmpty()) return
        at = to.mod(found.size)
        hit(found[at])
    }
    LaunchedEffect(search, found.isNotEmpty()) { if (found.isNotEmpty()) hit(found[at.coerceIn(found.indices)]) }
    val field = remember { FocusRequester() }
    LaunchedEffect(desk.asked) {
        withFrameNanos {}
        val _ = runCatching { field.requestFocus() }
    }
    Back { desk.finding = false }
    Column(
        Modifier.fillMaxWidth().padding(start = sides, end = sides, top = 6.dp, bottom = 6.dp)
            .onPreviewKeyEvent {
                when {
                    keys.pressed(Shortcut.FIND_NEXT, it) -> true.also { go(at + 1) }
                    keys.pressed(Shortcut.FIND_BACK, it) -> true.also { go(at - 1) }
                    else -> false
                }
            },
    ) {
        Row(Modifier.heightIn(min = 40.dp), Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Input(query, { query = it }, "Find in this chat", Modifier.focusRequester(field), placeholder = "Find in this chat") }
            // As wide with any words, so that the field stays as it is while somebody types.
            Note(
                when {
                    search.isEmpty() -> ""
                    found.isNotEmpty() -> "${at + 1} of ${found.size}"
                    hits.settled -> if (hits.error == null) "Nothing found" else ""
                    else -> "Looking…"
                },
                Modifier.width(116.dp).padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, align = TextAlign.End,
            )
            IconButton(Lucide.ArrowUp, "The one before", enabled = found.size > 1, key = Shortcut.FIND_NEXT) { go(at + 1) }
            IconButton(Lucide.ArrowDown, "The one after", enabled = found.size > 1, key = Shortcut.FIND_BACK) { go(at - 1) }
            IconButton(Lucide.X, "Close") { desk.finding = false }
        }
        hits.error?.takeIf { search.isNotEmpty() && found.isEmpty() && hits.settled }?.let {
            Note(it, Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** Brings older messages while the owner still has some way to go to the first one that is there. */
@Composable
internal fun OlderByItself(list: LazyListState, on: Boolean, load: () -> Unit) {
    val now by rememberUpdatedState(load)
    if (on) LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.let { layout -> layout.totalItemsCount > 0 && (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) > layout.totalItemsCount - 12 } }
            .collect { if (it) now() }
    }
}

/** Over the messages while files are held there. */
@Composable
internal fun DropHint() = Box(Modifier.fillMaxSize().background(Zh.colors.page.copy(alpha = 0.82f)).padding(18.dp), Alignment.Center) {
    Column(Modifier.background(Zh.colors.raised, CardShape).border(2.dp, Zh.colors.text, CardShape).padding(horizontal = 26.dp, vertical = 18.dp)) {
        Text("Drop the files to add them", style = Zh.type.strong)
    }
}

/** The keys that belong to one chat. */
@Composable
internal fun ChatKeys(desk: DeskChat, latest: () -> Unit, task: () -> Boolean) {
    OnKey(Shortcut.NEW_TASK) { task() }
    OnKey(Shortcut.FIND) { true.also { desk.find() } }
    OnKey(Shortcut.PANEL) { desk.fits.also { if (it) desk.turnPanel() } }
    OnKey(Shortcut.LATEST) { true.also { latest() } }
}
