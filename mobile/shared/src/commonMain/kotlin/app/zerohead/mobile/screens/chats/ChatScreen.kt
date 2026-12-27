package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.waitWords
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.BotPage
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Sides
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.inbox.InboxRow
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.TopSurface
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

/** One conversation. The newest is at the bottom, and stays in view while the reader is there. */
@Composable
fun ChatScreen(here: Here, task: String, bot: String) {
    val api = here.api.chats
    val page = rememberLive(here.computer, here.key("chat/$task"), { BotChatChanges.one(it, task) }) { api.entries(task) }
    // Pages the reader went back to. The newest page keeps changing, these do not.
    var older by remember(task) { mutableStateOf<List<BotEntry>>(emptyList()) }
    var hasOlder by remember(task) { mutableStateOf<Boolean?>(null) }
    var text by rememberSaveable(task) { mutableStateOf("") }
    // Of the message in the box. It changes only when that one is through, so trying again after a
    // lost answer never sends it twice.
    var key by rememberSaveable(task) { mutableStateOf(newKey()) }
    var stopping by remember { mutableStateOf(false) }
    val sending = rememberWork()
    val loading = rememberWork()
    val list = rememberLazyListState()
    val now = page.value

    // The first entry of the list is the newest, so a place of 0 is the bottom.
    val newest = now?.entries?.lastOrNull()?.seq
    LaunchedEffect(newest) {
        if (newest == null) return@LaunchedEffect
        if (list.firstVisibleItemIndex <= 2) list.scrollToItem(0)
        val chat = page.value?.chat ?: return@LaunchedEffect
        if (chat.lastSeq > chat.lastReadSeq) {
            try {
                api.read(task, newest)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // It stays unread.
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopSurface {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                IconButton(Lucide.ArrowLeft, "Back", onClick = here::back)
                now?.chat?.agentId?.let { AgentFace(it, bot, ring = if (now.chat.reply != null) Ring.WORKING else null, size = 30.dp) }
                Column(Modifier.weight(1f)) {
                    Text(bot, Modifier.semantics { heading() }, Zh.type.strong, maxLines = 1)
                    if (now?.chat?.isMain == false) Text(now.chat.title, style = Zh.type.small, maxLines = 1)
                }
                if (now?.chat?.reply != null) IconButton(Lucide.Square, "Stop $bot") { stopping = true }
            }
            Hairline()
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(Sides, 16.dp), reverseLayout = true, verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
        ) {
            if (now == null) {
                live(page) {}
                return@LazyColumn
            }
            item(key = "now") { ChatNow(here, now, bot, page.error, sending) { seq -> sending.run { api.retry(task, seq); page.refresh() } } }
            val known = now.entries.map { it.seq }.toSet()
            val all = (older.filter { it.seq !in known } + now.entries).filter { it.kind != "taken_back" }.asReversed()
            items(all, { it.seq }) { Entry(here, task, it, bot) }
            val first = (older.firstOrNull() ?: now.entries.firstOrNull())?.seq
            if ((hasOlder ?: now.hasBefore) && first != null) {
                item(key = "older") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        PlainButton("Show older messages", enabled = !loading.busy) {
                            loading.run {
                                val before: BotPage = api.entries(task, first)
                                // The newest page moves on, so what it held is kept here too.
                                older = (before.entries + older + now.entries).associateBy { it.seq }.values.sortedBy { it.seq }
                                hasOlder = before.hasBefore
                            }
                        }
                        Trouble(loading.error)
                    }
                }
            }
        }
        Dock(Modifier.navigationBarsPadding()) {
            val closed = now?.chat?.closed
            if (closed != null) {
                Note(if (closed == "archived") "$bot is archived. You can read this chat, but not write in it." else "You can read this chat, but not write in it.")
            } else {
                WriteBox(text, { text = it }, "Message $bot", "Message $bot", "Send", enabled = now != null, busy = sending.busy) {
                    val generation = now?.chat?.generation ?: return@WriteBox
                    sending.run {
                        try {
                            api.send(task, generation, key, text.trim())
                            text = ""
                            key = newKey()
                            list.scrollToItem(0)
                        } finally {
                            page.refresh()
                        }
                    }
                }
            }
        }
    }
    if (stopping) {
        ConfirmSheet("Stop $bot?", "What it wrote and did so far stays.", "Stop", { stopping = false }, calm = true) {
            api.stop(task)
            stopping = false
            page.refresh()
        }
    }
}

/** What stands under the newest message: what the bot does now, or what it waits for. */
@Composable
private fun ChatNow(here: Here, page: BotPage, bot: String, error: String?, sending: Work, onRetry: (Long) -> Unit) {
    val chat = page.chat
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val wait = chat.wait
        when {
            chat.reply != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(Tone.ALIVE)
                Note("$bot is working on an answer.")
            }
            wait != null -> Note(waitWords(wait.why, bot))
        }
        for (ask in chat.asks.filter { it.needsYou }) InboxRow(here, ask)
        chat.retrySeq?.let { seq -> OutlineButton("Try again", enabled = !sending.busy) { onRetry(seq) } }
        Trouble(sending.error)
        Trouble(error)
    }
}

@Composable
private fun Entry(here: Here, task: String, entry: BotEntry, bot: String) {
    var whole by remember(entry.seq) { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val text = whole ?: entry.text
    val at = clockTime(entry.at, here.all.now)
    val body: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!text.isNullOrBlank()) MarkdownText(text)
            if (entry.more && whole == null) {
                PlainButton("Show all of it", enabled = !work.busy) { work.run { whole = here.api.chats.entryText(task, entry.seq) } }
                Trouble(work.error)
            }
            for (file in entry.attachments) Note("File: ${file.title}. Open it on the computer.")
        }
    }
    when (entry.kind) {
        "owner" -> Raised {
            Note("You · $at" + if (entry.waiting) " · not read yet" else "")
            body()
        }
        "reply", "message", "brought", "result" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Note("${if (entry.kind == "reply") bot else entryWords(entry.kind, bot)} · $at")
            body()
            if (text.isNullOrBlank() && entry.attachments.isEmpty()) Note("Finished without a message.")
        }
        "failure" -> Column {
            Note(if (entry.run?.status == "cancelled") "You stopped it · $at" else "It failed · $at")
            entry.run?.error?.takeIf { entry.run.status != "cancelled" }?.let { Note(errorFirst(it)) }
        }
        "request" -> ListRow("A request for you", at, entry.approvalId?.let { { here.go(ApprovalRoute(it)) } }, line = false)
        else -> Column {
            Note("${entryWords(entry.kind, bot)} · $at")
            body()
        }
    }
}

/** An entry this app has no drawing for still says what it is. */
private fun entryWords(kind: String, bot: String): String = when (kind) {
    "message" -> "Sent here by an agent"
    "brought" -> "Brought over from a thread"
    "result" -> "A result"
    "card" -> "$bot showed a card. Open it on the computer"
    "work" -> "$bot started work"
    "handoff" -> "$bot asked another bot"
    "summary" -> "Older messages were summarised up to here"
    "reset" -> "$bot started fresh here"
    else -> "zerohead"
}
