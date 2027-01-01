package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.field
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.startBeside
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.OutState
import app.zerohead.mobile.desktop.Outgoing
import app.zerohead.mobile.desktop.Quoted
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.dropFiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.botLine
import app.zerohead.mobile.lib.botMood
import app.zerohead.mobile.lib.chatDay
import app.zerohead.mobile.lib.drawnEntries
import app.zerohead.mobile.lib.holdOf
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.lib.orderedThreads
import app.zerohead.mobile.lib.shownState
import app.zerohead.mobile.lib.stillAtWork
import app.zerohead.mobile.lib.threadMood
import app.zerohead.mobile.lib.threadState
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.BotPage
import app.zerohead.mobile.model.BotWork
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PaneButtons
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.RoleTag
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberArriving
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.tasks.CreateTaskSheet
import app.zerohead.mobile.screens.tasks.rememberAttempt
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

@Composable
fun ChatScreen(here: Here, task: String, bot: String, at: Long? = null, autofocus: Boolean = false, create: Boolean = false) {
    val api = here.api.chats
    val scope = here.key("chat/$task")
    val livePage = rememberLive(here.computer, scope, { BotChatChanges.one(it, task) }) { api.entries(task) }
    val live = livePage.value
    val chat = live?.chat
    val row = here.all.bots.value?.bots?.firstOrNull { it.agentId == chat?.agentId }
    val name = row?.name ?: bot
    val list = rememberLazyListState()
    val work = rememberWork()
    val paging = rememberWork()
    val sending = rememberWork()
    val files = rememberFiles(here, task, draft = scope)
    val focus = remember { FocusRequester() }

    val desk = rememberDeskChat()
    val drafts = LocalDesk.current?.drafts
    val draft = rememberTextFieldState(drafts?.get(scope).orEmpty())
    if (drafts != null) LaunchedEffect(draft, scope) { snapshotFlow { draft.text.toString() }.collect { drafts.set(scope, it) } }
    var key by rememberSaveable(scope) { mutableStateOf(newKey()) }
    var lastSubmission by rememberSaveable(scope) { mutableStateOf<String?>(null) }
    var focusBox by remember(scope) { mutableStateOf(autofocus || desk != null) }
    val threadKeys = remember(scope) { mutableMapOf<Long?, String>() }
    var quote by rememberSaveable(scope) { mutableStateOf(drafts?.quote(scope)?.seq) }
    var quoteText by rememberSaveable(scope) { mutableStateOf(drafts?.quote(scope)?.text.orEmpty()) }
    if (drafts != null) LaunchedEffect(scope, quote, quoteText) { drafts.setQuote(scope, quote?.let { Quoted(it, quoteText) }) }
    val outbox = rememberOutbox(here)
    var dialog by rememberSaveable(scope) { mutableStateOf("") }
    var menu by rememberSaveable(scope) { mutableStateOf(false) }
    var notice by rememberSaveable(scope) { mutableStateOf<String?>(null) }
    var cleared by remember(scope) { mutableStateOf<Long?>(null) }
    var archivedWork by remember(scope) { mutableStateOf<JsonObject?>(null) }
    var kept by remember(scope) { mutableStateOf<List<BotEntry>>(emptyList()) }
    var center by remember(scope) { mutableStateOf<BotPage?>(null) }
    var older by remember(scope) { mutableStateOf<Boolean?>(null) }
    var firstOpen by rememberSaveable(scope) { mutableStateOf(true) }
    // Back can bring a different page, and the first layout still has the phone's bars. Keep a
    // sequence and its distance from the bottom of the list, not an index in yesterday's page.
    var anchor by rememberSaveable(scope) { mutableStateOf<Long?>(null) }
    var offset by rememberSaveable(scope) { mutableStateOf(0) }
    var jump by remember(scope) { mutableStateOf(if (firstOpen) at ?: api.place(task) else anchor) }
    var restore by remember(scope) { mutableStateOf(!firstOpen && anchor != null) }
    var through by rememberSaveable(scope) { mutableStateOf<Long?>(null) }
    var unreadAt by rememberSaveable(scope) { mutableStateOf<Long?>(null) }
    var bringing by remember(scope) { mutableStateOf<BringTarget?>(null) }
    var actionSeq by rememberSaveable(scope) { mutableStateOf<Long?>(null) }
    val atBottom by remember(list) { derivedStateOf { list.atNewest } }
    val reading = !atBottom || center != null
    val lastEntry = live?.entries?.lastOrNull()
    val newest = lastEntry?.seq
    val archive = chat?.archivedAt != null
    val writable = chat != null && !archive && chat.closed == null && row?.closed == null

    val giving = here.all.agentList.firstOrNull { it.id == chat?.agentId }
    var taskWords by rememberSaveable(scope) { mutableStateOf("") }
    val attempt = rememberAttempt(here, task)

    // A newest page that has a beginning replaces it completely, including after a remote clear.
    LaunchedEffect(live) {
        if (live == null) return@LaunchedEffect
        if (unreadAt == null) unreadAt = live.chat.lastReadSeq
        // A remote clear leaves a single reset marker in the new generation.
        if (center != null && !live.hasBefore && live.entries.all { it.kind == "reset" } && live.chat.generation != center?.chat?.generation) {
            center = null
            kept = emptyList()
            older = null
            api.keepPlace(task, null)
        } else if (center == null) {
            val first = live.entries.firstOrNull()?.seq
            kept = if (!live.hasBefore || first == null) live.entries else kept.filter { it.seq < first } + live.entries
        }
    }
    val page = center ?: live?.let { if (it.chat.generation == cleared) it.copy(entries = emptyList(), hasBefore = false) else it }
    val loaded = remember(kept, page) { (kept + page?.entries.orEmpty()).associateBy { it.seq } }
    // While reading back keep the page of the visible cards live too. One request for the window,
    // not one per card. A new answer replaces entries by sequence, never the list or its scroll state.
    var around by remember(scope) { mutableStateOf<Long?>(null) }
    val back = rememberLive(here.computer, "$scope/cards", { BotChatChanges.one(it, task) }, ask = around != null) {
        api.entries(task, around = around)
    }
    val firstLive = live?.entries?.firstOrNull()?.seq
    LaunchedEffect(loaded, firstLive, jump, back.value) {
        if (!here.levels.hasTasksInChat || firstLive == null || jump != null) return@LaunchedEffect
        snapshotFlow {
            if (list.isScrollInProgress) around else list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { row ->
                row.entrySeq()?.takeIf { it < firstLive && loaded[it]?.taskCard != null }
            }
        }.collect { seq ->
            if (seq == null || around == null) around = seq
            else if (around != seq && back.value?.entries?.none { it.seq == seq } == true) {
                around = seq
                back.refresh()
            }
        }
    }
    val entries = remember(loaded, live, back.value) {
        val old = back.value?.takeIf { it.chat.generation == chat?.generation }?.entries.orEmpty().associateBy { it.seq }
        val recent = live?.entries.orEmpty().associateBy { it.seq }
        var foldedFrom = Long.MAX_VALUE
        loaded.values.sortedByDescending { it.seq }.mapNotNull { original ->
            val one = recent[original.seq] ?: old[original.seq] ?: original
            if (one.seq >= foldedFrom || one.kind in UNSEEN) return@mapNotNull null
            foldedFrom = one.taskCard?.earlierFrom ?: Long.MAX_VALUE
            one
        }
    }

    val drawn = remember(entries) { drawnEntries(entries) }
    val cards = rememberTaskCards(here, entries)
    val taskResults = remember(chat, entries, cards != null) {
        if (chat == null || cards == null) null else TaskResults(chat, entries) { jump = it }
    }
    val arriving = rememberArriving(list, task, whole = jump != null)
    // The first ones stand at the bottom already. A short chat stands at the top, and comes as one.
    val filling = drawn.size > 12 && !arriving.has(drawn.size + 1)
    LaunchedEffect(arriving, page != null) { if (page != null && drawn.size <= 12) arriving.finish() }

    LaunchedEffect(jump, live?.chat?.taskId) {
        firstOpen = false
        val seq = jump ?: return@LaunchedEffect
        if (live == null) return@LaunchedEffect
        paging.run {
            val visible = drawn.indexOfFirst { it.holds(seq) }
            val index = if (visible >= 0) visible else {
                val target = api.entries(task, around = seq)
                kept = emptyList()
                center = target
                older = null
                drawnEntries(target.entries.asReversed().filter { it.kind !in UNSEEN }).indexOfFirst { it.holds(seq) }
            }
            if (index >= 0) {
                list.requestScrollToItem(index + 1, if (restore) offset else 0)
                withFrameNanos {}
                if (restore) list.scrollToItem(index + 1, offset)
            }
            restore = false
            jump = null
            dialog = ""
        }
    }

    LaunchedEffect(list, task, jump) {
        if (jump != null) return@LaunchedEffect
        snapshotFlow {
            if (atBottom && center == null) null else list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { row ->
                if (row.index < list.firstVisibleItemIndex) null else row.entrySeq()?.let { it to if (row.index == list.firstVisibleItemIndex) list.firstVisibleItemScrollOffset else 0 }
            }
        }.collect { place ->
            anchor = place?.first
            offset = place?.second ?: 0
            api.keepPlace(task, anchor)
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(newest, jump, chat?.generation, chat?.unread, chat?.lastReadSeq, lifecycle) {
        if (newest == null || chat == null || jump != null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow {
                val rows = list.layoutInfo.visibleItemsInfo
                when {
                    list.isScrollInProgress || rows.isEmpty() -> null
                    atBottom && center == null && rows.any { it.key == "now" } && (rows.any { it.entrySeq() == newest } || lastEntry.kind in UNSEEN) -> newest
                    else -> rows.firstNotNullOfOrNull { it.entrySeq() }
                }
            }.collect { seen ->
                if (seen == null) return@collect
                // A part that needs him can add to unread without a new entry in this chat.
                val part = seen == newest && chat.unread > 0 && chat.lastReadSeq == newest
                if (!part && seen <= maxOf(chat.lastReadSeq, through ?: 0)) return@collect
                try {
                    api.read(task, seen)
                    through = seen
                    here.all.bots.refresh()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // It stays unread until the next visible message.
                }
            }
        }
    }

    fun latest() {
        center = null
        around = null
        older = null
        kept = live?.entries.orEmpty()
        jump = null
        api.keepPlace(task, null)
        list.requestScrollToItem(0)
    }

    /** Enough at once that the scroll back does not stop at every page. */
    fun loadOlder(limit: Int? = null) {
        val first = entries.lastOrNull()?.seq ?: return
        if (paging.busy || !(older ?: page?.hasBefore ?: false)) return
        paging.run {
            val before = api.entries(task, first, limit = limit)
            kept = (before.entries + kept).distinctBy { it.seq }
            older = before.hasBefore
        }
    }

    fun newThread(from: Long? = null) {
        if (chat == null) return
        work.run {
            val thread = api.createThread(chat.agentId, threadKeys.getOrPut(from, ::newKey), if (from == null) "now" else "entry", from)
            threadKeys.remove(from)
            here.all.bots.refresh()
            here.go(ChatRoute(thread.taskId, name, focus = true))
        }
    }

    /** [words] go into the dialog, and what is in the box stays there until the task was made. */
    fun newTask(words: String = draft.text.toString()) {
        if (!writable || giving == null || sending.busy) return
        taskWords = words.trim().let { if (it == "/$TASK" || it.startsWith("/$TASK ")) it.drop(TASK.length + 1).trim() else it }
        dialog = "create"
    }

    fun send(body: String) {
        if (!writable || work.busy || files.busy || files.failed || sending.busy) return
        val message = body.trim()
        if (message.isEmpty() && files.empty) return
        if (message == "/clear" && files.empty) {
            draft.setTextAndPlaceCursorAtEnd("")
            dialog = "clear"
            return
        }
        if (message == "/$TASK" || message.startsWith("/$TASK ")) return newTask(message)
        if (message == "/thread" && files.empty && chat.isMain) {
            draft.setTextAndPlaceCursorAtEnd("")
            newThread()
            return
        }
        if (outbox != null && drafts != null) {
            outbox.add(Outgoing(newKey(), scope, here.company.id, task, chat.generation, message, here.all.now, chat.lastSeq, quote?.let { Quoted(it, quoteText) }, files.give()))
            draft.setTextAndPlaceCursorAtEnd("")
            drafts.set(scope, "")
            quote = null
            notice = null
            latest()
            return
        }
        val uploads = files.ids
        val fingerprint = listOf(chat.generation.toString(), quote.toString(), uploads.joinToString(","), message).joinToString("\n")
        if (lastSubmission != fingerprint) {
            key = newKey()
            lastSubmission = fingerprint
        }
        sending.run {
            files.locked = true
            try {
                api.send(task, chat.generation, key, message, quote, uploads)
                draft.setTextAndPlaceCursorAtEnd("")
                quote = null
                lastSubmission = null
                files.clear()
                latest()
            } finally {
                files.locked = false
                livePage.refresh()
            }
        }
    }

    fun refresh() {
        livePage.refresh()
        if (around != null) back.refresh()
        here.all.bots.refresh()
    }

    fun bring(target: String, seq: Long? = null, result: String? = null) {
        work.run {
            val source = if (target == task) live ?: api.entries(target) else api.entries(target)
            val selected = seq?.let { id -> source.entries.firstOrNull { it.seq == id } ?: api.entries(target, around = id).entries.firstOrNull { it.seq == id } }
                ?: source.entries.lastOrNull { it.kind == "reply" || it.kind == "result" }
            val words = when {
                selected == null -> ""
                selected.more -> api.entryText(target, selected.seq)
                else -> selected.text.orEmpty()
            }
            bringing = BringTarget(target, source.chat.agentId, source.chat.lastSeq, words, result)
        }
    }

    val sent = outbox?.of(scope).orEmpty()
    fun edit(message: Outgoing) {
        val back = outbox?.take(message.key) ?: return
        draft.setTextAndPlaceCursorAtEnd(listOf(back.body, draft.text.toString()).filter { it.isNotBlank() }.joinToString("\n\n"))
        if (quote == null && back.quote != null) {
            quote = back.quote.seq
            quoteText = back.quote.text
        }
        files.takeBack(back.files)
        focusBox = true
    }
    if (outbox != null) {
        LaunchedEffect(live, sent) { if (live != null) outbox.settle(scope, live.chat.generation, live.entries) }
        val gone = sent.count { it.state == OutState.SENT }
        LaunchedEffect(gone) { if (gone > 0) livePage.refresh() }
        RefusedComesBack(sent, scope, { draft.text.isBlank() && quote == null && files.empty }) {
            edit(it)
            notice = it.error
        }
    }

    ChatPresence(here, task, visible = dialog.isEmpty() && bringing == null)
    var over by remember { mutableStateOf(false) }
    val typing = desk == null && typingOnPhone
    val room = remember { HeadRoom() }
    val more: @Composable () -> Unit = {
        if (chat != null) Box {
            IconButton(Lucide.Ellipsis, "More for $name") { menu = true }
            if (menu) Menu("More for $name", { menu = false }) {
                fun choose(action: String) { menu = false; dialog = action }
                if (desk != null) MenuItem("Find in this chat", { menu = false; desk.find() }, Lucide.Search)
                else MenuItem("About $name", { menu = false; here.go(BotPanelRoute(chat.agentId, name, task)) }, Lucide.PanelRight, note = "Files, memory, routines and settings")
                MenuItem("Results", { choose("results") })
                if (writable) {
                    MenuItem("Tool and model", { choose("model") }, note = chat.model.model)
                    if (chat.reply == null) MenuItem(if (chat.answerOnly) "Turn off Answer only" else "Answer only", {
                        menu = false
                        work.run { api.options(task) { put("answer_only", !chat.answerOnly) }; refresh() }
                    })
                    if (chat.isMain && row != null) {
                        MenuItem(if (row.pinned) "Unpin" else "Pin", {
                            menu = false
                            work.run { api.settings(row.agentId) { put("pinned", !row.pinned) }; refresh() }
                        }, note = if (row.pinned) null else "Keeps it at the top of the list")
                        MenuItem(if (row.muted) "Unmute" else "Mute", {
                            menu = false
                            work.run { api.settings(row.agentId) { put("muted", !row.muted) }; refresh() }
                        }, note = if (row.muted) null else "You still hear when $name needs you")
                    }
                    if (chat.isMain) {
                        MenuItem("New thread", { menu = false; newThread() }, enabled = !work.busy)
                        MenuItem("New thread from an old chat", { choose("old-thread") })
                        MenuItem("Start fresh", { choose("fresh") })
                    } else {
                        MenuItem("Bring over", { menu = false; bring(task, result = chat.work?.id?.takeIf { chat.work.held }) })
                        MenuItem("Rename", { choose("rename") })
                        MenuItem("Archive thread", {
                            menu = false
                            work.run {
                                val result = api.archive(task)
                                if (result.field<Boolean>("archived")) { refresh(); here.back() }
                                else { archivedWork = result.field("open"); dialog = "archive" }
                            }
                        })
                    }
                    if (entries.isNotEmpty()) MenuItem("Delete the messages", { choose("clear") })
                }
                if (!chat.isMain && archive) {
                    if (chat.closed == null) MenuItem("Restore", { menu = false; work.run { api.restore(task); refresh() } })
                    MenuItem("Delete thread", { choose("delete") })
                }
                if (chat.reply != null) MenuItem("Stop $name", { choose("stop") }, Lucide.Square)
            }
        }
    }
    val answerOnly: @Composable (Dp) -> Unit = { sides ->
        if (chat?.answerOnly == true) Row(
            Modifier.fillMaxWidth().then(if (desk != null) Modifier.background(Zh.colors.hover) else Modifier).padding(horizontal = sides), verticalAlignment = Alignment.CenterVertically,
        ) {
            Note("Answer only. $name reads its memory and what you send here, and changes nothing.", Modifier.weight(1f))
            if (writable) PlainButton("Turn off", enabled = !work.busy && chat.reply == null) {
                work.run { api.options(task) { put("answer_only", false) }; refresh() }
            }
        }
    }
    // Scrolled at all it is one row, and reading back takes it away.
    val moved by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 } }
    val light = Zh.colors.light
    val head: (@Composable () -> Unit)? = if (desk != null) null else ({
        if (!reading) TalkHead(
            if (chat?.isMain == false) chat.title else name,
            rich {
                val main = chat?.isMain != false
                val state = if (chat?.isMain == false) threadState(chat.state) else row?.takeIf { shownState(it) in BUSY }?.let { botLine(it, here.all.now) }
                val needs = if (chat?.isMain == false) chat.state == "needs" || chat.state == "failed" else row?.let(::shownState) in setOf("needs", "held")
                val about = listOfNotNull("Answer only".takeIf { chat?.answerOnly == true }, if (main) row?.title?.trim()?.ifEmpty { null } else "With $name")
                append(about.joinToString(" · "))
                if (state != null) {
                    if (about.isNotEmpty()) append(" · ")
                    if (needs) colored(state, light) else append(state)
                }
            },
            typing || moved, room, here::back,
            { size -> chat?.let { AgentFace(it.agentId, name, mood = if (it.isMain) row?.let(::botMood) else threadMood(it.state), ring = if (it.reply != null) Ring.WORKING else null, size = size) } },
            chat?.let { "Open $name’s panel" }, { chat?.let { here.go(BotPanelRoute(it.agentId, name, task)) } },
        ) {
            if (chat != null) IconButton(Lucide.Search, "Find in this chat", color = Zh.colors.textSecondary, size = 19.dp) { dialog = "search" }
            more()
        }
    })
    if (desk != null) {
        ChatKeys(desk, { latest() }) { (writable && giving != null).also { if (it) newTask() } }
        OlderByItself(list, live != null && jump == null && !filling && paging.error == null && (older ?: page?.hasBefore ?: false)) { loadOlder(OLDER_AT_ONCE) }
        // The sidebar is the way to the others, so Esc does not leave a main chat. It drops a quote.
        Back(quote != null || chat?.isMain == true) { quote = null }
    }
    ChatFrame(here, desk, chat?.agentId, name, taskResults) { sides ->
    Column(Modifier.fillMaxSize().statusBarsPadding().dropFiles(writable && !sending.busy, { over = it }, files::select)) {
        if (desk != null) Column {
            Row(Modifier.fillMaxWidth().background(Zh.colors.page).padding(start = if (chat?.isMain != false) 20.dp else 6.dp, end = 6.dp, top = 7.dp, bottom = 7.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (chat?.isMain == false) IconButton(Lucide.ArrowLeft, "Back to $name", key = Shortcut.CLOSE) {
                    // Also from a link, where the main chat is not under it.
                    val main = row?.taskId
                    if (main == null || here.nav.previousBackStackEntry?.destination?.hasRoute<ChatRoute>() == true) here.back()
                    else here.startBeside(ChatRoute(main, name))
                }
                chat?.let { AgentFace(it.agentId, name, ring = if (it.reply != null) Ring.WORKING else null, size = 46.dp) }
                Column(Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(if (chat?.isMain == false) chat.title else name, style = Zh.type.strong, maxLines = 2)
                        if (chat?.isMain == true && !row?.title.isNullOrBlank()) RoleTag(row.title)
                    }
                    val state = if (chat?.isMain == false) threadState(chat.state) else row?.let { botLine(it, here.all.now) }
                    val details = listOfNotNull("Answer only".takeIf { chat?.answerOnly == true },
                        "With $name".takeIf { chat?.isMain == false }, state).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details, style = Zh.type.small, maxLines = 2, color = Zh.colors.textMuted)
                }
                if (writable) OutlineButton(chat.model.model?.ifBlank { null } ?: "Default model", Modifier.widthIn(max = 210.dp)) { dialog = "model" }
                if (writable) IconButton(Lucide.PencilOff, "Answer only", enabled = !work.busy && chat.reply == null,
                    color = if (chat.answerOnly) Zh.colors.water else Zh.colors.textMuted) {
                    work.run { api.options(task) { put("answer_only", !chat.answerOnly) }; refresh() }
                }
                if (chat != null) {
                    IconButton(Lucide.Search, "Find in this chat", key = Shortcut.FIND, onClick = desk::find)
                    if (writable && chat.isMain) IconButton(Lucide.MessageSquarePlus, "New thread", enabled = !work.busy) { newThread() }
                }
                more()
                chat?.let {
                    if (desk.fits) IconButton(Lucide.PanelRight, if (desk.panel) "Close $name’s panel" else "Open $name’s panel", key = Shortcut.PANEL, onClick = desk::turnPanel)
                    else IconButton(Lucide.PanelRight, "Open $name’s panel") { here.go(BotPanelRoute(it.agentId, name, task)) }
                }
                PaneButtons()
            }
            Hairline()
        }
        if (desk?.finding == true && chat != null) FindBar(here, chat, desk, sides) { jump = it }
        if (desk != null) answerOnly(sides)
        val news = (newest ?: 0) > maxOf(through ?: 0, chat?.lastReadSeq ?: 0) || (chat?.unread ?: 0) > 0
        TalkList(list, sides, reading, news, over, { latest() }, arriving, filling, head = head, room = if (desk != null) 0.dp else if (typing) room.low else room.tall) {
            if (page == null || chat == null) {
                live(livePage, "Loading the chat…") {}
                return@TalkList
            }
            item("now") {
                if (center != null && page.hasAfter) {
                    PlainButton("Show newer messages", enabled = !paging.busy) {
                        val last = page.entries.lastOrNull()?.seq ?: return@PlainButton
                        paging.run {
                            val newer = api.entries(task, after = last)
                            center = page.copy(entries = (page.entries + newer.entries).distinctBy { it.seq }, hasAfter = newer.hasAfter)
                        }
                    }
                }
                if (center == null) Column(verticalArrangement = Arrangement.spacedBy(if (desk != null) 6.dp else 12.dp)) {
                    val finished = remember(page.entries) { page.entries.filter { it.kind in setOf("reply", "failure") }.mapNotNull { it.run?.id }.toSet() }
                    ChatLiveWords(here, task, chat.generation, chat.reply?.id, finished)
                    if (desk == null && writable && row?.doing?.step == "browsing") BrowsingLine(name) { here.go(BrowserRoute(name)) }
                    when {
                        chat.reply != null -> WorkingLine("$name is working on an answer.", if (desk != null) ({ dialog = "stop" }) else null)
                        chat.wait != null -> HoldLine(here, holdOf(chat.wait, name, here.all.now), chat.agentId, chat.wait.root) { refresh() }
                        row?.state != "paused" -> stillAtWork(entries).takeIf { it.isNotEmpty() }?.let { StillWorking(here, it) { dialog = "stop" } }
                    }
                    val requests = entries.mapNotNull { it.approvalId }.toSet()
                    for (ask in chat.asks.filter { it.doneAt == null && it.approvalId !in requests }) {
                        ChatQuestion(here, ask, name, { refresh() })
                    }
                    chat.retrySeq?.let { seq ->
                        OutlineButton("Try again", enabled = !work.busy) { work.run { api.retry(task, seq); refresh() } }
                    }
                    // In a window the sidebar and the panel have them.
                    if (chat.isMain && desk == null) {
                        val knownWork = entries.flatMap { it.work }.mapNotNull { it.thread?.taskId }.toSet()
                        ChatWork(here, orderedThreads(row?.threads.orEmpty()).filter { it.taskId !in knownWork && it.state != "not_sent" }.map { thread ->
                            thread.work ?: BotWork(thread = app.zerohead.mobile.model.BotSourceChat(thread.taskId, thread.title),
                                state = thread.state, answer = if (thread.brought) "brought" else null)
                        }, name, { refresh() }, { target, seq, result -> bring(target, seq, result) })
                    }
                    if (outbox != null) for (message in sent) androidx.compose.runtime.key(message.key) {
                        SentMessage(message, outbox.percent[message.key], { outbox.cancelUpload(message.key) }, { outbox.sendAgain(message.key) }) { edit(message) }
                    }
                    Trouble(livePage.error)
                }
            }
            drawn.forEachIndexed { index, one ->
                val entry = one.entry
                item("entry/${entry.seq}") {
                    val now = here.all.now
                    val day = chatDay(entry.at, now)
                    val prior = drawn.getOrNull(index + 1)?.entry
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (prior == null || chatDay(prior.at, now) != day) {
                        DayLine(day)
                    }
                    val unread = unreadAt ?: chat.lastReadSeq
                    if (prior != null && prior.seq <= unread && entry.seq > unread) {
                        NewLine()
                    }
                    ChatEntry(here, chat, entry, one.group, name, writable, work, cards, { refresh() }, onJump = { jump = it },
                        onReply = {
                            quote = entry.seq
                            quoteText = entry.text?.take(200)?.takeIf { it.isNotBlank() } ?: entry.task?.title ?: "Your files"
                            latest()
                            focusBox = true
                        },
                        onThread = { newThread(entry.seq) },
                        onBring = { bring(task, entry.seq) },
                        onTakeBack = {
                            work.run {
                                val body = api.takeBack(task, entry.seq)
                                val text = listOf(body, draft.text).filter { it.isNotBlank() }.joinToString("\n\n")
                                draft.setTextAndPlaceCursorAtEnd(text)
                                latest()
                                focusBox = true
                                kept = kept.filter { it.seq != entry.seq }
                                lastSubmission = null
                                if (entry.attachments.isNotEmpty()) notice = "The files of this message are gone. Add them again to send them."
                                refresh()
                            }
                        },
                        onTask = { actionSeq = entry.seq; dialog = "task" },
                        bringWork = { target, seq, result -> bring(target, seq, result) })
                    }
                }
            }
            val first = entries.lastOrNull()?.seq ?: page.entries.firstOrNull()?.seq
            if ((older ?: page.hasBefore) && first != null) item("older") {
                PlainButton("Show older messages", enabled = !paging.busy) { loadOlder() }
                Trouble(paging.error)
            }
            if (page.entries.isEmpty() && chat.isMain) item("hello") {
                Note(if (chat.reply != null || chat.wait != null) "$name introduces itself first. You can write already."
                    else "Say hello to $name. Nothing runs until you write.")
            }
            if (!chat.isMain && chat.start != null) item("start") {
                ThreadStart(here, chat, name, writable, { refresh() })
            }
        }
        if (reading && desk == null) {
            LatestLine(sides, news) { latest() }
        } else if (archive || chat?.closed != null || row?.closed != null) {
            Note(if (archive) "This thread is archived." else "You can read this chat, but not write in it.",
                Modifier.navigationBarsPadding().padding(horizontal = sides, vertical = Sides))
        } else {
            if (desk == null) answerOnly(sides)
            val label = if (chat?.isMain == false) "Write in this thread" else "Message $name"
            if (chat?.isMain == false && writable && entries.any { it.kind == "reply" }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = sides), verticalAlignment = Alignment.CenterVertically) {
                    // One that failed or is too long waits for him all the same.
                    if (chat.returnsByItself && chat.work?.held != true) {
                        Note("The final answer goes to the main chat by itself.", Modifier.weight(1f))
                        PlainButton("Turn off", enabled = !work.busy) { work.run { api.settings(chat.agentId) { put("threads_return", "ask") }; refresh() } }
                    } else Note("This stays in the thread.", Modifier.weight(1f))
                    PlainButton("Bring over", enabled = !work.busy) { bring(task, result = chat.work?.id?.takeIf { chat.work.held }) }
                }
            }
            ChatComposer(here, chat, label, draft, files, focus,
                sending.busy || work.busy, quoteText.takeIf { quote != null }, { quote = null }, sides.takeIf { desk != null } ?: 12.dp, { newTask(it) }, { send(it) })
            LaunchedEffect(focusBox, chat?.taskId) {
                if (focusBox && chat != null) {
                    val _ = runCatching { focus.requestFocus() }
                    focusBox = false
                }
            }
        }
        if (work.error != null || sending.error != null || notice != null || paging.error != null) {
            Column(Modifier.padding(horizontal = sides, vertical = 4.dp)) {
                Trouble(work.error ?: sending.error ?: paging.error)
                notice?.let { Note(it) }
            }
        }
    }
    }
    if (chat == null) return
    val close = { dialog = "" }
    // From the first steps on Today, which send here for it.
    var asked by rememberSaveable(scope) { mutableStateOf(!create) }
    LaunchedEffect(writable, giving?.id) {
        if (asked || !writable || giving == null) return@LaunchedEffect
        asked = true
        newTask()
    }
    if (dialog == "create" && giving != null) CreateTaskSheet(here, giving, task, taskWords, files, attempt, close) { made ->
        close()
        draft.setTextAndPlaceCursorAtEnd("")
        drafts?.set(scope, "")
        quote = null
        // An older computer draws no card for it.
        notice = if (here.levels.hasTasksInChat) null else "Task #${made.number} given to $name. It is in Tasks."
        refresh()
        latest()
    }
    ChatDialogs(here, chat, name, row, dialog, close, archivedWork, actionSeq, taskResults, refresh = { refresh() },
        afterClear = {
            cleared = chat.generation
            kept = emptyList()
            center = null
            older = null
            through = null
            unreadAt = null
            api.keepPlace(task, null)
            list.requestScrollToItem(0)
        },
        onHit = { hit -> close(); if (hit.taskId == task) jump = hit.seq else here.go(ChatRoute(hit.taskId, name, hit.seq)) },
        onNotice = { notice = it })
    bringing?.let {
        BringOverSheet(here, name, it, { bringing = null }) { message ->
            notice = message
            refresh()
        }
    }
}

/** What a bot does or waits for at this moment, and not what it said last, which stands right under it. */
private val BUSY = setOf("working", "needs", "held", "waiting", "paused", "archived")

/** The way to the page that the bot uses now. */
@Composable
private fun BrowsingLine(name: String, onWatch: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Dot(Tone.ALIVE)
    Note("$name is using the browser", Modifier.weight(1f), Zh.colors.textSecondary)
    OutlineButton("Watch", Modifier.semantics { contentDescription = "Watch $name in the browser" }, icon = Lucide.Globe, onClick = onWatch)
}

/** Nobody answers now, and those it asked are still at work. */
@Composable
private fun StillWorking(here: Here, bots: List<String>, onStop: () -> Unit) = Row(
    if (Zh.desk) Modifier.fillMaxWidth().background(Zh.colors.hover, CardShape).padding(start = 10.dp, end = 4.dp) else Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    for (id in bots.take(3)) AgentFace(id, here.all.nameOf(id), ring = Ring.WORKING, size = 30.dp)
    Note("${nameList(bots.map(here.all::nameOf))} ${if (bots.size == 1) "is" else "are"} still working on this", Modifier.weight(1f), Zh.colors.textSecondary)
    PlainButton("Stop", onClick = onStop)
}
