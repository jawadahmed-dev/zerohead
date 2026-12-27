package app.zerohead.mobile.lib

import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.OldChat
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal fun chatTitle(line: String): String {
    var end = 0
    repeat(200) {
        if (end == line.length) return line
        end += if (line[end].isHighSurrogate() && line.getOrNull(end + 1)?.isLowSurrogate() == true) 2 else 1
    }
    return line.take(end)
}

internal fun orderedBots(bots: List<BotRow>) = bots.sortedWith(compareBy<BotRow> {
    when {
        it.state == "archived" -> 3
        it.lead -> 0
        it.pinned -> 1
        else -> 2
    }
}.thenByDescending { it.lastAt ?: 0L })

internal fun orderedThreads(threads: List<BotThread>) = threads.sortedWith(compareBy<BotThread> {
    when (it.state) {
        "needs", "failed" -> 0
        "working" -> 1
        "waiting", "not_sent" -> 2
        "stopped" -> 3
        "done" -> 4
        else -> 5
    }
}.thenByDescending { it.lastAt })

internal fun threadWord(thread: BotThread) = if (thread.state == "done" && thread.unread > 0) "Done, new" else threadState(thread.state)

internal fun botLine(bot: BotRow): String {
    val preview = bot.preview?.let {
        when {
            it.text.isBlank() -> when (it.kind) {
                "owner" -> "You sent files"
                "reply" -> "Answered"
                "message" -> "Got a message"
                "brought" -> "You brought something over"
                "request" -> "Asks for your approval"
                "card" -> "Shows a card"
                "work" -> "Started work"
                "handoff" -> "Asked another bot"
                "result" -> "Got a result"
                "summary" -> "Older messages summarised"
                "reset" -> "Fresh start"
                "failure" -> "Could not answer"
                else -> null
            }
            it.kind == "owner" -> "You: ${it.text.trim()}"
            it.kind == "failure" -> "Could not answer: ${it.text.trim()}"
            else -> it.text.trim()
        }
    }
    val state = shownState(bot)
    return when (state) {
        "working", "needs", "held", "waiting" -> when (bot.doing?.kind) {
            "run" -> when {
                bot.doing.purpose == "summary" -> "Summing up older messages"
                bot.doing.purpose == "chat" || bot.doing.task?.kind == "chat" -> "Answering"
                else -> bot.doing.task?.title?.trim()?.ifBlank { null } ?: "Checking in"
            }
            "ask" -> bot.doing.title?.trim()?.takeIf { it.isNotEmpty() }?.let { "Waiting on you: $it" } ?: "Waiting on you"
            "waits" -> bot.doing.wait?.let { waitWords(it.why, bot.name) } ?: botState(state).orEmpty()
            else -> botState(state).orEmpty()
        }
        else -> listOfNotNull(botState(state) ?: if (bot.closed != null) "Read only" else null, preview)
            .joinToString(" · ").ifEmpty { "Say hello" }
    }
}

internal fun OldChat.availableIn(company: String) = companyId == null || companyId == company

internal fun chatSteps(lines: List<app.zerohead.mobile.model.ChatRunLog>): List<String> =
    lines.mapNotNull { line ->
        val event = line.event
        val type = (event["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (type != "tool_call") return@mapNotNull null
        val name = (event["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.lowercase().orEmpty()
        when {
            name in setOf("read", "read_file", "readfile") -> "Read a file"
            name in setOf("write", "edit", "apply_patch", "write_file", "replace") -> "Changed a file"
            name in setOf("grep", "glob", "search", "search_files") -> "Searched"
            name in setOf("bash", "shell", "command", "exec_command") -> "Ran a command"
            name.startsWith("browser_") -> "Used the browser"
            name.startsWith("memory_") -> "Used its memory"
            name.startsWith("mcp__") || name.startsWith("x_") -> "Used an app"
            name == "ask_bot" -> "Asked another bot"
            else -> "Used a tool"
        }
    }


internal fun chatDay(at: Long, now: Long): String {
    val zone = here
    val day = Instant.fromEpochMilliseconds(at).toLocalDateTime(zone).date
    val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
    return when (today.toEpochDays() - day.toEpochDays()) {
        0L -> "Today"
        1L -> "Yesterday"
        else -> "${day.day} ${day.month.name.lowercase().replaceFirstChar(Char::titlecase)}" +
            if (day.year == today.year) "" else " ${day.year}"
    }
}

/** Shared model choices use the catalog slug. OpenCode and provider-less Pi carry a routing prefix. */
internal fun chatModelForPicker(tool: String, model: String?, provider: String?): Pair<String, String?> = when {
    tool == "pi" && provider == "openrouter" -> "openrouter" to model
    tool == "opencode" || (tool == "pi" && provider.isNullOrBlank()) ->
        if (model?.startsWith("openrouter/") == true) "openrouter" to model.removePrefix("openrouter/") else tool to model
    else -> tool to model
}

internal fun chatModelFromPicker(tool: String, model: String?, provider: String?): String? =
    if (tool == "openrouter" && provider != "openrouter") model?.let { "openrouter/$it" } else model
