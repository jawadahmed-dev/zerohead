package app.zerohead.mobile.data

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotLivePart
import app.zerohead.mobile.model.BotResultsPage
import app.zerohead.mobile.model.BotSearchPage
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.ChatSlash
import app.zerohead.mobile.model.HandoffView
import app.zerohead.mobile.model.ChatFilesView
import app.zerohead.mobile.model.ChatModelCatalog
import app.zerohead.mobile.model.ChatModelOption
import app.zerohead.mobile.model.ChatRunLog
import app.zerohead.mobile.model.ChatRoutine
import app.zerohead.mobile.model.OldChat
import app.zerohead.mobile.model.OldChatPage
import app.zerohead.mobile.model.BotList
import app.zerohead.mobile.model.BotPage
import app.zerohead.mobile.model.OldCard
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

val CompanyApi.chats get() = BotChatsApi(this)

class BotChatsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(agent: String? = null): BotList = company.read("bot_chats.list") {
        agent?.let { putJsonArray("agent_ids") { add(it) } }
    }.whole()

    /** The bot's main chat, made when there is none. It starts nothing. */
    suspend fun open(agent: String): BotConversation = company.change("bot_chats.open") { put("agent_id", agent) }.field("chat")

    fun place(task: String): Long? = company.computer.kept["${company.id}/chat-place/$task"] as? Long

    fun keepPlace(task: String, seq: Long?) {
        val key = "${company.id}/chat-place/$task"
        if (seq == null) company.computer.kept.remove(key) else company.computer.kept[key] = seq
    }

    suspend fun entries(task: String, before: Long? = null, around: Long? = null, after: Long? = null, limit: Int? = null): BotPage = company.read("bot_chats.entries") {
        put("task_id", task)
        before?.let { put("before_seq", it) }
        around?.let { put("around_seq", it) }
        after?.let { put("after_seq", it) }
        limit?.let { put("limit", it) }
    }.whole()

    /** All the words of an entry that is longer than a page carries. */
    suspend fun entryText(task: String, seq: Long): String {
        val text = StringBuilder()
        var offset: JsonElement = JsonNull
        do {
            val part = company.read("bot_chats.content") {
                put("task_id", task)
                put("seq", seq)
                if (offset != JsonNull) put("offset", offset)
            }
            text.append(part.field<String>("text"))
            offset = part.jsonObject["next_offset"] ?: JsonNull
        } while (offset != JsonNull)
        return text.toString()
    }

    /** [key] is made once for each message: the same one again sends nothing. Gives the place of the message in the chat. */
    suspend fun send(task: String, generation: Long, key: String, body: String, replyTo: Long? = null, uploads: List<String> = emptyList()): Long? {
        val sent = company.change("bot_chats.send") {
            put("task_id", task)
            put("generation", generation)
            put("key", key)
            put("body", body)
            replyTo?.let { put("reply_to_seq", it) }
            if (uploads.isNotEmpty()) putJsonArray("staged_upload_ids") { uploads.forEach { add(it) } }
        }
        return (((sent as? JsonObject)?.get("entry") as? JsonObject)?.get("seq") as? JsonPrimitive)?.longOrNull
    }

    suspend fun read(task: String, through: Long) {
        company.change("bot_chats.read") {
            put("task_id", task)
            put("through_seq", through)
        }
    }

    suspend fun stop(task: String) {
        company.change("bot_chats.stop") { put("task_id", task) }
    }

    suspend fun retry(task: String, seq: Long) {
        company.change("bot_chats.retry") {
            put("task_id", task)
            put("seq", seq)
            put("key", newKey())
        }
    }

    /** The server replaces this config as a whole. Its redacted secret markers keep stored values. */
    suspend fun botModel(agent: String, config: JsonObject, model: String?, effort: String?) {
        company.change("agents.update") {
            put("agent_id", agent)
            put("adapter_config", buildJsonObject {
                for ((field, value) in config) if (field !in setOf("model", "effort", "thinking")) put(field, value)
                model?.let { put("model", it) }
                effort?.let { put("effort", it) }
            })
        }
    }

    suspend fun createBot(name: String, what: String, tool: String, model: String?): Agent = company.change("agents.create") {
        val line = what.lineSequence().first().trim()
        val title = app.zerohead.mobile.lib.chatTitle(line)
        put("name", name)
        put("title", title)
        put("adapter", tool)
        put("introduce", true)
        model?.let { put("adapter_config", buildJsonObject { put("model", it) }) }
        if (title != what) put("instructions", what)
    }.field("agent")

    fun claimLooking(): Any = Any().also { company.computer.kept["chat-presence"] = it }

    fun ownPresence(claim: Any): Boolean = company.computer.kept["chat-presence"] === claim

    suspend fun looking(task: String? = null) {
        company.read("bot_chats.looking") {
            task?.let { put("task_id", it); put("live", true) }
        }
    }

    suspend fun live(task: String, run: String, offset: Long): BotLivePart = company.read("bot_chats.live") {
        put("task_id", task)
        put("run_id", run)
        put("offset", offset)
    }.whole()

    suspend fun search(query: String, agent: String? = null, cursor: String? = null): BotSearchPage = company.read("bot_chats.search") {
        put("query", query)
        agent?.let { put("agent_id", it) }
        cursor?.let { put("cursor", it) }
    }.whole()

    suspend fun results(agent: String, cursor: String? = null): BotResultsPage = company.read("bot_chats.results") {
        put("agent_id", agent)
        cursor?.let { put("cursor", it) }
    }.whole()

    suspend fun archived(agent: String): List<BotThread> = company.read("bot_chats.archived_threads") {
        put("agent_id", agent)
    }.field("threads")

    suspend fun settings(agent: String, values: JsonObjectBuilder.() -> Unit) {
        company.change("bot_chats.settings") { put("agent_id", agent); values() }
    }

    suspend fun createThread(
        agent: String, key: String, from: String, seq: Long? = null, oldChat: String? = null, title: String? = null,
    ): BotConversation = company.change("bot_chats.create_thread") {
        put("agent_id", agent)
        put("key", key)
        title?.let { put("title", it) }
        put("from", buildJsonObject {
            put("at", from)
            seq?.let { put("seq", it) }
            oldChat?.let { put("chat_id", it) }
        })
    }.field("chat")

    suspend fun options(task: String, values: JsonObjectBuilder.() -> Unit): Boolean =
        company.change("bot_chats.options") { put("task_id", task); values() }.field("model_cleared")

    suspend fun setModel(task: String, model: String?, effort: String?) {
        company.change("bot_chats.set_model") { put("task_id", task); put("model", model); put("effort", effort) }
    }

    suspend fun rename(task: String, title: String) { company.change("bot_chats.rename") { put("task_id", task); put("title", title) } }

    suspend fun startFresh(task: String, generation: Long, key: String) {
        company.change("bot_chats.start_fresh") { put("task_id", task); put("generation", generation); put("key", key) }
    }

    suspend fun clear(task: String, generation: Long) {
        company.change("bot_chats.clear") { put("task_id", task); put("generation", generation); put("confirm", true) }
    }

    suspend fun archive(task: String, confirm: Boolean = false) =
        company.change("bot_chats.archive") { put("task_id", task); if (confirm) put("confirm", true) }

    suspend fun restore(task: String) { company.change("bot_chats.restore") { put("task_id", task) } }
    suspend fun delete(task: String) { company.change("bot_chats.delete") { put("task_id", task) } }

    suspend fun star(task: String, seq: Long, starred: Boolean) {
        company.change("bot_chats.star") { put("task_id", task); put("seq", seq); put("starred", starred) }
    }

    /** The owner's emoji on a reply. Without one it is taken away. */
    suspend fun react(task: String, seq: Long, emoji: String?) {
        company.change("bot_chats.react") { put("task_id", task); put("seq", seq); if (emoji != null) put("emoji", emoji) }
    }

    suspend fun takeBack(task: String, seq: Long): String =
        company.change("bot_chats.take_back") { put("task_id", task); put("seq", seq) }.field("body")

    suspend fun makeTask(task: String, seq: Long, key: String): String =
        company.change("bot_chats.make_task") { put("task_id", task); put("seq", seq); put("key", key) }
            .field<app.zerohead.mobile.model.Task>("task").id

    suspend fun bring(task: String, text: String, key: String, lastSeq: Long, toMemory: Boolean, result: String?): String? =
        company.change("bot_chats.bring") { put("task_id", task);
            put("text", text)
            put("key", key)
            put("expected_last_seq", lastSeq)
            put("to_memory", toMemory)
            result?.let { put("result_id", it) }
        }.jsonObject["memory_problem"]?.takeUnless { it == JsonNull }?.whole<String>()

    suspend fun setStart(task: String, to: String, text: String? = null) {
        company.change("bot_chats.set_start") { put("task_id", task);
            put("start", buildJsonObject { put("to", to); text?.let { put("text", it) } })
        }
    }

    suspend fun retrySummary(task: String, summary: Long) {
        company.change("bot_chats.ask_summary") { put("task_id", task); put("summary_id", summary) }
    }

    suspend fun continueAsWork(task: String, seq: Long) {
        company.change("bot_chats.continue_as_work") { put("task_id", task); put("seq", seq) }
    }

    suspend fun stopWork(id: String) { company.change("bot_chats.stop_work") { put("work_id", id) } }
    suspend fun retryWork(id: String, key: String) {
        company.change("bot_chats.retry_work") { put("work_id", id); put("key", key) }
    }
    suspend fun dismissResult(id: String) { company.change("bot_chats.dismiss_result") { put("work_id", id) } }

    suspend fun commandModels(tool: String): List<ChatModelOption> {
        val catalog = company.computer.read("harness.models") { put("harness", tool) }
            .field<List<ChatModelCatalog>>("catalogs")
        val models = catalog.firstOrNull { it.harness == tool }?.models.orEmpty()
        if (tool != "pi" && tool != "opencode") return models
        val extra = try {
            company.computer.read("openrouter.models").field<List<ChatModelOption>>("models")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        return (models + extra).distinctBy { it.id }
    }

    suspend fun commands(agent: String): List<ChatSlash> = company.read("slash.catalog") {
        put("surface", "assistants")
        put("agent_id", agent)
    }.field("entries")

    suspend fun handoff(id: String): HandoffView = company.read("handoffs.get") { put("handoff_id", id) }.whole()
    suspend fun stopHandoff(id: String) { company.change("handoffs.stop") { put("handoff_id", id) } }

    suspend fun runLog(run: String): List<ChatRunLog> =
        company.read("runs.log") { put("run_id", run) }.field("entries")

    suspend fun routines(agent: String): List<ChatRoutine> =
        company.read("routines.list").field<List<ChatRoutine>>("routines").filter { it.agentId == agent }

    suspend fun files(agent: String): ChatFilesView = company.read("bot_files.get") { put("agent_id", agent) }.whole()

    suspend fun fileAccess(agent: String, revision: Long, read: Boolean) {
        company.change("bot_files.set_access") {
            put("agent_id", agent)
            put("expected_revision", revision)
            put("company_read", read)
        }
    }

    suspend fun resolveFile(agent: String, revision: Long, review: String, decision: String, hash: String?) {
        company.change("bot_files.resolve") {
            put("agent_id", agent)
            put("expected_revision", revision)
            put("review_id", review)
            put("decision", decision)
            hash?.let { put("observed_hash", it) }
        }
    }

}

object BotChatChanges {
    /** The list of bots, with what each one does. */
    fun list(event: ServerEvent) = event.name == "bot_chat.changed" || event.name == "run.started" ||
        event.name.startsWith("agent.") || InboxChanges.list(event)

    /** One conversation. A change without a task is about all of the bot's. */
    fun one(event: ServerEvent, task: String): Boolean {
        if (event.name != "bot_chat.changed") return false
        val changed = event.id("task_id")
        return changed == null || changed == task
    }
}

val Computer.oldChats get() = OldChatsApi(this)

class OldChatsApi internal constructor(private val computer: Computer) {
    suspend fun list(): List<OldChat> = computer.read("standalone_chat.list") {
        put("include_archived", true)
    }.field("chats")

    suspend fun get(chat: String, before: String? = null): OldChatPage = computer.read("standalone_chat.get") {
        put("chat_id", chat)
        put("limit", 100)
        before?.let { put("before_message_id", it) }
    }.whole()

    suspend fun attachments(chat: String): List<Attachment> = computer.read("standalone_chat.attachments") {
        put("chat_id", chat)
    }.field("attachments")

    suspend fun cards(chat: String): List<OldCard> = computer.read("standalone_chat.ui_blocks") {
        put("chat_id", chat)
    }.whole()

    suspend fun delete(chat: String) { computer.change("standalone_chat.delete") { put("chat_id", chat) } }
}

object OldChatChanges {
    fun list(event: ServerEvent) = event.name == "standalone_chat.updated" || event.name == "standalone_chat.deleted"
    fun one(event: ServerEvent, chat: String) = event.name.startsWith("standalone_chat.") &&
        event.name != "standalone_chat.delta" && (event.id("chat_id") ?: event.idOf("chat")) == chat
}
