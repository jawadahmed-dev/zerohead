package app.zerohead.mobile.data

import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotList
import app.zerohead.mobile.model.BotPage
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

val CompanyApi.chats get() = BotChatsApi(this)

class BotChatsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): BotList = company.read("bot_chats.list").whole()

    /** The bot's main chat, made when there is none. It starts nothing. */
    suspend fun open(agent: String): BotConversation = company.change("bot_chats.open") { put("agent_id", agent) }.field("chat")

    suspend fun entries(task: String, before: Long? = null): BotPage = company.read("bot_chats.entries") {
        put("task_id", task)
        before?.let { put("before_seq", it) }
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

    /** [key] is made once for each message: the same one again sends nothing. */
    suspend fun send(task: String, generation: Long, key: String, body: String) {
        company.change("bot_chats.send") {
            put("task_id", task)
            put("generation", generation)
            put("key", key)
            put("body", body)
        }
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
