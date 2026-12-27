package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.OldChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.oldChats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.availableIn
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.model.ChatCard
import app.zerohead.mobile.model.OldChat
import app.zerohead.mobile.model.OldMessage
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
internal fun OldChatsScreen(here: Here) {
    val source = rememberLive(here.computer, here.key("old-chats"), OldChatChanges::list) {
        here.computer.oldChats.list().filter { it.availableIn(here.company.id) }
    }
    var query by rememberSaveable(here.company.id) { mutableStateOf("") }
    Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
        Screen(here.onBack, backTo = "Open Chats") {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Old chats", style = Zh.type.strong)
                    Note("These are your chats from before bots had their own. You can read them, delete them, or go on with a bot.")
                    Input(query, { query = it }, "Search old chats", placeholder = "Search old chats")
                }
            }
            live(source, "Loading old chats…") { chats ->
                val word = query.trim()
                val matches = chats.filter { chat ->
                    listOfNotNull(chat.title, chat.lastPreview, chat.companyName).any { it.contains(word, ignoreCase = true) }
                }
                if (matches.isEmpty()) item { Note("No matching chats.") }
                items(matches, { it.id }) { chat ->
                    ListRow(chat.title, listOfNotNull(chat.lastPreview ?: "Empty chat", if (chat.archivedAt != null) "Archived" else null,
                        chat.companyName ?: if (chat.companyId == null) "Independent" else here.company.name, clockTime(chat.lastMessageAt, here.all.now)).joinToString(" · "),
                        { here.go(OldChatRoute(chat.id)) }, noteLines = 3)
                }
            }
        }
    }
}

@Composable
internal fun OldChatScreen(here: Here, id: String) {
    val api = here.computer.oldChats
    val source = rememberLive(here.computer, here.key("old-chat/$id"), { OldChatChanges.one(it, id) }) {
        api.get(id).also { check(it.chat.availableIn(here.company.id)) { "Could not load this chat." } }
    }
    val current = source.value
    val attachments = rememberLive(here.computer, here.key("old-chat-files/$id"), { OldChatChanges.one(it, id) }, ask = current != null) { api.attachments(id) }
    val cards = rememberLive(here.computer, here.key("old-chat-cards/$id"), { OldChatChanges.one(it, id) }, ask = current != null) { api.cards(id) }
    var earlier by remember(here.computer, here.company.id, id) { mutableStateOf<List<OldMessage>>(emptyList()) }
    var more by remember(here.computer, here.company.id, id) { mutableStateOf<Boolean?>(null) }
    var dialog by rememberSaveable(here.company.id, id) { mutableStateOf("") }
    val work = rememberWork()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(Lucide.ArrowLeft, "Back to old chats", onClick = here::back)
                Text(current?.chat?.title ?: "Old chat", Modifier.weight(1f), Zh.type.strong)
            }
            if (current != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("Delete chat") { dialog = "delete" }
                MainButton("Continue with a bot") { dialog = "continue" }
            }
        }
        Hairline()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            reverseLayout = true, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top)) {
            live(source, "Loading messages…") { page ->
                val messages = (earlier + page.messages).distinctBy { it.id }
                if (messages.isEmpty()) item { Note("No messages in this chat.") }
                if (attachments.error != null || cards.error != null) item { Note("Some cards or attachments could not be loaded.") }
                items(messages.asReversed(), { it.id }) { message ->
                    val owner = message.role == "user"
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (owner) Alignment.End else Alignment.Start) {
                        ChatBubble(owner, Modifier.fillMaxWidth(0.9f)) {
                            MarkdownText(message.content)
                            Text(clockTime(message.createdAt, here.all.now), style = Zh.type.small)
                            message.model?.let { Text(it, style = Zh.type.small) }
                            if (message.status == "failed" || message.status == "cancelled") {
                                Text(message.error ?: if (message.status == "failed") "Reply failed." else "Stopped.")
                            }
                        }
                        for (card in cards.value.orEmpty().filter { it.turnId == message.id }) ChatUiBlock(card)
                        val files = attachments.value.orEmpty().filter { it.messageId == message.id }
                            .map { if (it.chatId == null) it.copy(chatId = id) else it }
                        if (files.isNotEmpty()) Gallery(here, files)
                    }
                }
                if ((more ?: page.hasMore) && messages.isNotEmpty()) item {
                    PlainButton("Show older messages", enabled = !work.busy) {
                        work.run {
                            val old = api.get(id, messages.first().id)
                            earlier = (old.messages + earlier).distinctBy { it.id }
                            more = old.hasMore
                        }
                    }
                    Trouble(work.error)
                }
            }
        }
    }
    val chat = current?.chat ?: return
    when (dialog) {
        "delete" -> ConfirmSheet("Delete this chat?", "This permanently deletes “${chat.title}” and its files.", "Delete chat",
            { dialog = "" }, calm = true) {
            api.delete(id)
            here.back()
        }
        "continue" -> ContinueOldChat(here, chat) { dialog = "" }
    }
}

@Composable
private fun ContinueOldChat(here: Here, chat: OldChat, close: () -> Unit) {
    val work = rememberWork()
    var choice by rememberSaveable(chat.id) { mutableStateOf("") }
    val keys = remember(chat.id) { mutableMapOf<String, String>() }
    val bots = here.all.bots.value?.bots.orEmpty().filter { it.closed == null && it.state != "archived" }
    val chosen = bots.firstOrNull { it.agentId == choice }
    Sheet("Continue with a bot", close, lead = chat.title, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Start thread", enabled = chosen != null && !work.busy) {
                val bot = chosen ?: return@MainButton
                work.run {
                    val thread = here.api.chats.createThread(bot.agentId, keys.getOrPut(bot.agentId, ::newKey), "old_chat", oldChat = chat.id)
                    close()
                    here.openChat(thread.taskId, bot.name)
                }
            }
        }) {
        when {
            here.all.bots.error != null -> OutlineButton("Try again", onClick = here.all.bots::refresh)
            here.all.bots.value == null -> Note("Loading bots…")
            bots.isEmpty() -> Note("There are no bots you can chat with in ${here.company.name}.")
            else -> {
                PickRow("Bot in ${here.company.name}", listOf(Option("", "Choose a bot")) + bots.map { Option(it.agentId, it.name) }, choice, { choice = it })
                Note((if (chat.companyId == null) "This chat was independent. " else "") +
                    "${chosen?.name ?: "The bot"} will see a summary of this chat in a new thread. Nothing runs until you send a message.")
            }
        }
    }
}

/** Temporary rendering for both transcript surfaces until the shared UI block renderer is integrated. */
@Composable
internal fun ChatUiBlock(card: ChatCard) {
    val title = (card.payload["title"] as? JsonPrimitive)?.contentOrNull ?: card.kind.replace('_', ' ').replaceFirstChar { it.titlecase() }
    ListRow(title, "Open it in zerohead on your computer", null, noteLines = 3, line = false)
}
