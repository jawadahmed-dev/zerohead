package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.OldChatChanges
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.oldChats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.lib.availableIn
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.lib.chatModelForPicker
import app.zerohead.mobile.lib.chatModelFromPicker
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.BotResultItem
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotSearchHit
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

@Composable
internal fun ChatDialogs(
    here: Here,
    chat: BotConversation,
    name: String,
    bot: BotRow?,
    dialog: String,
    close: () -> Unit,
    openWork: JsonObject?,
    actionSeq: Long?,
    taskResults: TaskResults?,
    refresh: () -> Unit,
    afterClear: () -> Unit,
    onHit: (BotSearchHit) -> Unit,
    onNotice: (String) -> Unit,
) {
    val api = here.api.chats
    val task = chat.taskId
    when (dialog) {
        "search" -> SearchChatSheet(here, chat, close, onHit)
        "results" -> ResultsSheet(here, chat.agentId, name, close, taskResults)
        "old-thread" -> ThreadFromOldSheet(here, chat.agentId, name, close)
        "model" -> ChatModelSheet(here, chat, name, bot, close, refresh, onNotice)
        "rename" -> EditChatWord("Rename thread", "Name", chat.title, close) {
            api.rename(task, it)
            refresh()
        }
        "fresh" -> {
            val key = rememberSaveable(task, chat.generation) { newKey() }
            ConfirmSheet("Start fresh with $name?", "$name forgets what was said here, and keeps its files and memory. What it does for this chat is stopped, and a question that is still open is closed. You keep the messages above a line.", "Start fresh", close, calm = true) {
                api.startFresh(task, chat.generation, key)
                refresh()
                close()
            }
        }
        "clear" -> ConfirmSheet("Delete the messages?", "This deletes the words and files in this chat for good. Its spending stays.",
            "Delete the messages", close, calm = true) {
            api.clear(task, chat.generation)
            afterClear()
            refresh()
            close()
        }
        "stop" -> ConfirmSheet("Stop $name?", "What it wrote and did so far stays.", "Stop", close, calm = true) {
            api.stop(task)
            refresh()
            close()
        }
        "archive" -> ArchiveAnyway(here, task, openWork, close) {
            refresh()
            here.back()
        }
        "delete" -> ConfirmSheet("Delete this thread?", "What was said in it is gone for good.", "Delete thread", close, calm = true) {
            api.delete(task)
            refresh()
            close()
            here.back()
        }
        "task" -> actionSeq?.let { seq ->
            val key = rememberSaveable(task, seq) { newKey() }
            ConfirmSheet("Turn into a task?", "Create a task from this message that nobody has yet.", "Make task", close) {
                val made = api.makeTask(task, seq, key)
                close()
                here.sections.open(app.zerohead.mobile.shell.Section.TASKS, TaskRoute(made))
            }
        }
    }
}

/** What still goes on in a thread: "1 message waiting for an answer and 2 questions for you". */
internal fun openWords(open: JsonObject?): String {
    fun count(name: String, one: String, more: String) = ((open?.get(name) as? JsonPrimitive)?.intOrNull ?: 0).takeIf { it > 0 }?.let { "$it ${if (it == 1) one else more}" }
    return nameList(
        listOfNotNull(
            count("running", "answer or piece of work going", "answers or pieces of work going"),
            count("waiting", "message waiting for an answer", "messages waiting for an answer"),
            count("asks", "question for you", "questions for you"),
        ),
    ).ifEmpty { "something open" }
}

/** The computer said that something still goes on in the thread. */
@Composable
internal fun ArchiveAnyway(here: Here, task: String, open: JsonObject?, close: () -> Unit, done: () -> Unit) = ConfirmSheet(
    "Archive this thread all the same?",
    "It still has ${openWords(open)}. All of that is stopped and closed first, without an answer. What was written is kept.",
    "Stop and archive", close, calm = true,
) {
    check((here.api.chats.archive(task, confirm = true) as JsonObject)["archived"] == JsonPrimitive(true)) { "The thread could not be archived." }
    close()
    done()
}

@Composable
internal fun EditChatWord(title: String, label: String, before: String, close: () -> Unit, save: suspend (String) -> Unit) {
    var word by rememberSaveable { mutableStateOf(before) }
    val work = rememberWork()
    Sheet(title, close, busy = work.busy, error = work.error, out = { PlainButton("Cancel", onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy && word.isNotBlank()) {
                work.run {
                    if (word.trim() != before) save(word.trim())
                    close()
                }
            }
        }) { Field(label) { Input(word, { word = it }, label, enabled = !work.busy) } }
}

@Composable
internal fun ThreadFromOldSheet(here: Here, agent: String, name: String, close: () -> Unit) {
    val source = rememberLive(here.computer, here.key("old-chats"), OldChatChanges::list) {
        here.computer.oldChats.list().filter { it.availableIn(here.company.id) }
    }
    val work = rememberWork()
    var search by rememberSaveable(agent) { mutableStateOf("") }
    var selected by rememberSaveable(agent) { mutableStateOf<String?>(null) }
    val keys = remember(agent) { mutableMapOf<String, String>() }
    val chosen = source.value.orEmpty().find { it.id == selected }
    Sheet("New thread from an old chat", close, busy = work.busy, error = work.error, out = { PlainButton("Cancel", onClick = close) },
        main = {
            MainButton("Start thread", enabled = chosen != null && !work.busy) {
                val row = chosen ?: return@MainButton
                work.run {
                    val thread = here.api.chats.createThread(agent, keys.getOrPut(row.id, ::newKey), "old_chat", oldChat = row.id)
                    here.all.bots.refresh()
                    close()
                    here.openChat(thread.taskId, name)
                }
            }
        }) {
        Note("$name starts with a short summary of the chat you choose. The old chat stays as it is.")
        Loaded(source, "Loading your old chats…") { chats ->
            if (chats.isEmpty()) Note("There is no old chat to start from.")
            else {
                Input(search, { search = it }, "Search", placeholder = "Search")
                val terms = search.split(Regex("\\s+")).filter { it.isNotBlank() }
                val rows = chats.filter { row -> terms.all { "${row.title} ${row.lastPreview.orEmpty()}".contains(it, ignoreCase = true) } }
                    .sortedByDescending { it.lastMessageAt }
                if (rows.isEmpty()) Note("No old chat has these words.")
                PickRow("Old chats", listOf(Option(null, "Choose an old chat")) + rows.take(50).map { Option(it.id, it.title) },
                    selected, { selected = it }, enabled = !work.busy)
                if (rows.size > 50) Note("These are the newest 50. Search for an older one.")
                if (chosen != null && chosen.companyId == null) Note("“${chosen.title}” belongs to no company. Its words will be shown to $name.")
            }
        }
    }
}

@Composable
private fun ChatModelSheet(
    here: Here, chat: BotConversation, name: String, bot: BotRow?, close: () -> Unit, refresh: () -> Unit, notice: (String) -> Unit,
) {
    val work = rememberWork()
    val api = here.api.chats
    val task = chat.taskId
    val tools = here.all.tools.value.orEmpty().filter { it.state == "connected" }
    val agent = here.all.agentList.firstOrNull { it.id == chat.agentId }
    val adapter = chat.adapterOverride ?: bot?.adapter?.takeIf { it.isNotBlank() } ?: agent?.adapter.orEmpty()
    val provider = if (adapter == "pi" && agent?.adapter == "pi") {
        ((agent.adapterConfig as? JsonObject)?.get("provider") as? JsonPrimitive)?.contentOrNull
    } else null
    val (pickerTool, shownModel) = chatModelForPicker(adapter, chat.model.model, provider)
    Sheet("How $name answers in this chat", close, busy = work.busy, error = work.error, out = { PlainButton("Close", onClick = close) }) {
        PickRow("Tool", listOf(Option("", "As $name is set")) + tools.map { Option(it.harness, it.label) },
            chat.adapterOverride.orEmpty(), { tool ->
                if (tool != chat.adapterOverride.orEmpty()) work.run {
                    val cleared = api.options(task) { put("adapter_override", tool.ifBlank { null }) }
                    if (cleared) notice("The old model was cleared because the tool changed.")
                    refresh()
                }
            }, enabled = !work.busy && chat.reply == null)
        ModelRow(here, "Model", pickerTool,
            ModelChoice(shownModel.takeIf { chat.model.modelFrom == "chat" }, chat.model.effort.takeIf { chat.model.effortFrom == "chat" }),
            !work.busy && chat.reply == null) {
            work.run { api.setModel(task, chatModelFromPicker(pickerTool, it.model, provider), it.effort); refresh() }
        }
        val own = chat.adapterOverride != null || chat.model.modelFrom == "chat" || chat.model.effortFrom == "chat"
        if (own) PlainButton("Use $name’s own tool and model", enabled = !work.busy && chat.reply == null) {
            work.run {
                if (chat.adapterOverride != null) api.options(task) { put("adapter_override", JsonNull) }
                api.setModel(task, null, null)
                refresh()
            }
        }
        Note("This counts from the next answer, and only here.")
    }
}

internal data class BringTarget(val task: String, val agent: String, val lastSeq: Long, val original: String, val result: String?)

@Composable
internal fun BringOverSheet(here: Here, bot: String, target: BringTarget, close: () -> Unit, done: (String) -> Unit) {
    val work = rememberWork()
    val key = rememberSaveable(target.task, target.lastSeq) { newKey() }
    var text by rememberSaveable(target.task, target.original) { mutableStateOf(target.original) }
    var memory by rememberSaveable { mutableStateOf(false) }
    var always by rememberSaveable { mutableStateOf(false) }
    val count = text.count { !it.isLowSurrogate() }
    Sheet("Bring this to the main chat?", close, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", onClick = close, enabled = !work.busy) },
        main = {
            MainButton("Bring over", enabled = !work.busy && text.isNotBlank() && count <= 2_000) {
                work.run {
                    val problem = here.api.chats.bring(target.task, text.trim(), key, target.lastSeq, memory, target.result)
                    val words = when {
                        problem != null -> "It is in the main chat, but not in memory.md: $problem"
                        memory -> "It is in the main chat and in memory.md."
                        else -> "It is in the main chat."
                    }
                    done(words)
                    if (always) here.api.chats.settings(target.agent) { put("threads_return", "always") }
                    close()
                }
            }
        }) {
        Field("Text", error = if (count > 2_000) "This has $count characters. Shorten it to 2,000, so ${count - 2_000} fewer." else null) {
            Input(text, { text = it }, "Text", placeholder = "Write what the main chat should know", rows = 4, enabled = !work.busy)
        }
        Check("Add to memory.md as well", memory, { memory = it }, enabled = !work.busy)
        if (target.result != null) Check("Always do this for threads $bot starts", always, { always = it },
            hint = "Only the final answer comes over, never the talk. One over 2,000 characters waits for you.", enabled = !work.busy)
        Note("Only this text goes over. " + if (target.result != null) "$bot waits for it and answers once."
            else "Nothing runs now. $bot reads it with your next message in the main chat.")
    }
}

@Composable
internal fun ThreadStart(here: Here, chat: BotConversation, bot: String, writable: Boolean, refresh: () -> Unit) {
    val start = chat.start ?: return
    val work = rememberWork()
    var editing by rememberSaveable(chat.taskId) { mutableStateOf(false) }
    var text by rememberSaveable(chat.taskId) { mutableStateOf(start.text.orEmpty()) }
    val words = start.text?.takeIf { it.isNotBlank() }
    val summary = start.summary
    val previous = if (start.sourceTaskId != null) "the main chat" else "the old chat"
    val at = start.upTo?.let { ", up to ${clockTime(it, here.all.now)}" }.orEmpty()
    val failed = summary?.state in setOf("failed", "stopped", "late")
    app.zerohead.mobile.parts.Card(pad = 14.dp) {
        Note(when {
            start.source == "none" -> "Starts without the earlier chat."
            start.source == "brief" -> "What $bot started this thread for"
            words != null -> "What this thread starts from"
            failed -> when (summary?.problem) {
                "tool_unsupported" -> "This bot’s tool can’t promise to use no tools while it sums up the chat."
                "hour_limit" -> "The bot used up its limit for this hour."
                "too_long" -> "The messages are too long for this bot’s tool."
                "empty" -> "The tool wrote nothing."
                "timed_out" -> "It took longer than ten minutes."
                "stopped" -> "It was stopped."
                else -> "The summary could not be written."
            }
            chat.state == "not_sent" -> "$bot starts with a short summary of $previous$at. It is written when you send your first message. " +
                "You see it with the answer, and a change counts from your next message."
            else -> "$bot is starting with a short summary of $previous$at."
        })
        words?.let { MarkdownText(it) }
        if (writable && failed && summary != null) PlainButton("Try again", enabled = !work.busy) {
            work.run { here.api.chats.retrySummary(chat.taskId, summary.id); refresh() }
        }
        if (writable && start.source !in setOf("none", "brief")) {
            if (words != null) PlainButton("Change what it starts from") { text = words; editing = true }
            PlainButton("Start without it", enabled = !work.busy) {
                work.run { here.api.chats.setStart(chat.taskId, "without"); refresh() }
            }
        }
        if (writable && start.canReturn) PlainButton("Use the earlier chat", enabled = !work.busy) {
            work.run { here.api.chats.setStart(chat.taskId, "with"); refresh() }
        }
        Trouble(work.error)
    }
    if (editing) Sheet("What $bot starts from", { editing = false }, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel") { editing = false } },
        main = {
            MainButton("Save", enabled = text.isNotBlank() && !work.busy) {
                work.run { here.api.chats.setStart(chat.taskId, "text", text.trim()); editing = false; refresh() }
            }
        }) { Input(text, { text = it }, "Text", rows = 4) }
}

@Composable
private fun SearchChatSheet(here: Here, chat: BotConversation, close: () -> Unit, open: (BotSearchHit) -> Unit) {
    var query by rememberSaveable(chat.taskId) { mutableStateOf("") }
    val search = query.trim()
    val hits = rememberLive(here.computer, here.key("search/${chat.taskId}/$search"), { BotChatChanges.one(it, chat.taskId) }, ask = search.isNotEmpty()) {
        delay(250)
        here.api.chats.search(search, chat.agentId)
    }
    val work = rememberWork()
    var tail by remember(search) { mutableStateOf<List<BotSearchHit>>(emptyList()) }
    var next by remember(search) { mutableStateOf<String?>(null) }
    var paged by remember(search) { mutableStateOf(false) }
    Sheet("Find in this chat", close, out = { PlainButton("Close", onClick = close) }) {
        Input(query, { query = it }, "Search in this chat", placeholder = "Search")
        if (search.isNotEmpty()) Loaded(hits, "Searching messages…") { page ->
            val matches = (page.hits + tail).filter { it.taskId == chat.taskId }.distinctBy { it.seq }
            if (matches.isEmpty()) Note("No messages found.")
            for (hit in matches) ListRow(hit.text, null, { open(hit) }, line = false)
            val cursor = if (paged) next else page.next
            if (cursor != null) PlainButton("Show more", enabled = !work.busy) {
                work.run {
                    val found = here.api.chats.search(search, chat.agentId, cursor)
                    tail = tail + found.hits
                    next = found.next
                    paged = true
                }
            }
            Trouble(work.error)
        }
    }
}

/** Results lists files, stars and finished work with a chat of origin. Ordinary tasks have no
 * such origin. Put the results this chat shows beside those rows, at the time of the answer. */
internal class TaskResults(chat: BotConversation, entries: List<BotEntry>, val jump: ((Long) -> Unit)?) {
    private val answers = entries.mapNotNull { entry ->
        val task = entry.task ?: return@mapNotNull null
        val card = entry.taskCard ?: return@mapNotNull null
        if (entry.kind != "result" || !card.newest || card.ended == null || card.givenAway) return@mapNotNull null
        BotResultItem("task_result", entry.at, task.title, chat.taskId, chat.title.takeUnless { chat.isMain }, entry.seq, task = task)
    }
    private val ids = answers.mapNotNull { it.task?.id }.toSet()

    fun with(rows: List<BotResultItem>) = (answers + rows.filterNot { it.kind == "work" && it.task?.id in ids }).sortedByDescending { it.at }
}

@Composable
internal fun ResultsSheet(here: Here, agent: String, name: String, close: () -> Unit, tasks: TaskResults? = null) {
    val results = rememberLive(here.computer, here.key("bot/$agent/results"), BotChatChanges::list) { here.api.chats.results(agent) }
    val work = rememberWork()
    var more by remember(agent) { mutableStateOf<List<BotResultItem>>(emptyList()) }
    var cursor by remember(agent) { mutableStateOf<String?>(null) }
    var paged by remember(agent) { mutableStateOf(false) }
    Sheet("Results of $name", close, out = { PlainButton("Close", onClick = close) }) {
        Loaded(results, "Loading results…") { page ->
            val listed = (page.items + more).distinct()
            val rows = tasks?.with(listed) ?: listed
            if (rows.isEmpty()) Note("Nothing yet. Files, finished work and the messages you star are listed here.")
            for ((kind, title) in listOf("file" to "Files", "work" to "Finished work", "star" to "Starred messages")) {
                val own = rows.filter { it.kind == kind || kind == "work" && it.kind == "task_result" }
                if (own.isNotEmpty()) Label(title, top = 14.dp)
                for (entry in own) ChatResult(here, entry, name, close, tasks?.jump)
            }
            val next = if (paged) cursor else page.next
            if (next != null) OutlineButton("Show more", enabled = !work.busy) {
                work.run {
                    val result = here.api.chats.results(agent, next)
                    more = more + result.items
                    cursor = result.next
                    paged = true
                }
            }
            Trouble(work.error)
        }
    }
}

@Composable
internal fun ChatResult(here: Here, item: BotResultItem, name: String, close: () -> Unit = {}, jump: ((Long) -> Unit)? = null) {
    val task = item.task?.takeIf { it.kind != "chat" }
    fun inChat() {
        close()
        here.go(ChatRoute(item.taskId, name, item.seq))
    }
    if (item.attachment != null) Gallery(here, listOf(item.attachment))
    else ListRow(item.title, listOfNotNull(item.thread?.let { "In the thread $it" }, clockTime(item.at, here.all.now)).joinToString(" · "), {
        if (item.kind == "task_result" && item.seq != null) {
            if (jump == null) inChat() else { close(); jump(item.seq) }
        } else if (task != null) {
            close()
            here.go(TaskRoute(task.id))
        } else inChat()
    }, line = false)
    // The file or the work is one place, and where it was said another.
    if ((item.attachment != null || task != null) && item.kind != "task_result" && item.seq != null) {
        PlainButton("Show in the chat", Modifier.semantics { contentDescription = "Show ${item.title} in the chat" }) { inChat() }
    }
}
