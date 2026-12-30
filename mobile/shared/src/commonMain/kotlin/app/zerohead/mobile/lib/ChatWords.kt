package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotRun
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.OldChat
import app.zerohead.mobile.model.Team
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

/** A part of the Team tab. [title] is the name over it, or null for those who need none. [id] is the team's. */
internal class BotSection(val id: String, val title: String?, val bots: List<BotRow>)

/**
 * The Team tab: the lead and the pinned ones, those in no team, then each team under its name with the
 * teams it sits inside, as the web's sidebar has them. Everybody stands in the owner's order when the
 * computer keeps one ([arranged]), else by what was said last. One team alone needs no name over it.
 */
internal fun botSections(bots: List<BotRow>, agents: List<Agent>, teams: List<Team>, arranged: Boolean): List<BotSection> {
    val (archived, here) = orderedBots(bots).partition { it.state == "archived" }
    val (first, others) = here.partition { it.lead || it.pinned }
    val parts = agentsByTeam(agents, teams)
    val place = parts.flatMap { it.agents }.withIndex().associate { (at, agent) -> agent.id to at }
    val rest = if (arranged) others.sortedBy { place[it.agentId] ?: Int.MAX_VALUE } else others
    if (parts.count { it.team != null } < 2) return listOf(BotSection("", null, first + rest + archived))
    val teamOf = parts.flatMap { part -> part.agents.map { it.id to part.team } }.toMap()
    return (listOf(BotSection("", null, first + rest.filter { teamOf[it.agentId] == null })) +
        parts.mapNotNull { it.team }.map { team -> BotSection(team.id, teamPath(team, teams), rest.filter { teamOf[it.agentId] == team }) } +
        BotSection("archived", "Archived", archived)).filter { it.bots.isNotEmpty() }
}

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

/** A bot with more threads than this gets **N more**. */
private const val THREADS_SHOWN = 3

/** The first three and the one being read, or all of them when [open]. The second list is what closing hides. [threads] is in order. */
internal fun foldThreads(threads: List<BotThread>, open: Boolean, current: String?): Pair<List<BotThread>, List<BotThread>> {
    val hideable = threads.filterIndexed { at, thread -> at >= THREADS_SHOWN && thread.taskId != current }
    return (if (open) threads else threads - hideable.toSet()) to hideable
}

/** Whether a thread is in the list. An empty one is there while it is open or holds a draft, so a press on **New thread** that led to nothing leaves nothing behind. */
internal fun isListed(thread: BotThread, draft: Boolean, current: String?) =
    thread.state != "not_sent" || thread.titleSource == "owner" || thread.taskId == current || draft

/** "1 needs you · 2 working", or nothing. */
internal fun hiddenThreads(hidden: List<BotThread>): String {
    val needs = hidden.count { it.state == "needs" || it.state == "failed" }
    val working = hidden.count { it.state == "working" }
    return listOfNotNull("$needs ${if (needs == 1) "needs" else "need"} you".takeIf { needs > 0 }, "$working working".takeIf { working > 0 }).joinToString(" · ")
}

internal fun threadWord(thread: BotThread) = if (thread.state == "done" && thread.unread > 0) "Done, new" else threadState(thread.state)

internal fun botLine(bot: BotRow, now: Long): String {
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
            "waits" -> bot.doing.wait?.let { waitLine(it, now) } ?: botState(state).orEmpty()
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
        taskStep(name, event.text("summary").orEmpty())?.let { return@mapNotNull it }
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

/** "Claude Code · Opus 5.6", from the run that answered. */
internal fun runModel(run: BotRun): String = listOfNotNull(
    run.adapter?.let(::adapterLabel),
    run.model?.let { model -> fallbackModels(run.adapter.orEmpty()).firstOrNull { it.id == model }?.label ?: model },
).joinToString(" · ")

/** Why a reply failed, as the end of a sentence (`failureWords`). */
internal fun failureWords(run: BotRun): String {
    val said = errorFirst(run.error)
    return when {
        run.refusal == "prompt_too_long" -> "the message is too long for this bot’s tool. Shorten it or send it in parts."
        run.refusal == "tool_unsupported" && run.purpose == "summary" -> "this bot’s tool can’t do that."
        run.refusal == "tool_unsupported" ->
            (if (said.isEmpty()) "this tool can’t do that while it may only answer." else "${said.trimEnd('.', ' ')}.") +
                " Turn off Answer only, or choose another tool for this chat."
        run.endedByTime != null -> (run.endedByTime + 30_000).div(60_000).let { "it reached $it ${if (it == 1L) "minute" else "minutes"}, the most a reply may take." }
        saysSignedOut(run.adapter, run.error) -> "${adapterLabel(run.adapter.orEmpty())} is not signed in on your computer."
        said.isEmpty() -> run.adapter?.let { "${adapterLabel(it)} gave no reason." } ?: "no reason was given."
        else -> if (said.last() in ".!?") said else "$said."
    }
}

/** How a reply ended when it was not finished. Null for one that was. */
internal fun replyEnded(run: BotRun?): String? = when (run?.status) {
    null, "succeeded", "running", "queued" -> null
    "cancelled" -> "This reply was stopped."
    else -> "This reply failed: ${failureWords(run)}"
}
