package app.zerohead.mobile.lib

import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotEntry

/* What one bot asked others, as `web/src/lib/botChats/handoffs.ts` puts it in a chat. */

/** One entry as it is drawn. With [group] it stands for several, the oldest first. */
data class DrawnEntry(val entry: BotEntry, val group: List<BotEntry> = emptyList()) {
    /** This is where the message with [seq] is. */
    fun holds(seq: Long) = entry.seq == seq || group.any { it.seq == seq }
}

/** The ID without its try. */
private fun askOf(id: String) = id.substringBefore(':')

/**
 * What a bot asked several others in one reply is one entry, at the place of the last. The question
 * whether it may ask is left out where the line that says it was asked says it already. [entries] and
 * the answer are newest first.
 */
fun drawnEntries(entries: List<BotEntry>): List<DrawnEntry> {
    val lines = entries.mapNotNull { it.handoff }
    val approvals = lines.mapNotNull { it.approvalId }.toSet()
    val kept = if (lines.isEmpty()) entries else entries.filterNot { it.kind == "request" && it.approvalId != null && it.approvalId in approvals }
    val drawn = mutableListOf<DrawnEntry>()
    var at = 0
    while (at < kept.size) {
        val first = kept[at]
        val run = if (first.grouped) kept.drop(at).takeWhile { it.grouped } else listOf(first)
        drawn += DrawnEntry(first, if (run.size > 1) run.asReversed() else emptyList())
        at += run.size
    }
    return drawn
}

/** Without an ID it is from an older computer, which had no groups. */
private val BotEntry.grouped get() = kind == "handoff" && !handoff?.id.isNullOrEmpty()

private val askedOver = setOf("done", "failed", "stopped", "refused", "archived", "deleted")

val BotAsk.over: Boolean get() = state in askedOver

fun askedWords(ask: BotAsk, name: String): String = when (ask.state) {
    "asking" -> "Waiting for your yes"
    "waiting" -> "Waiting for its turn. It starts by itself."
    "needs" -> "Waiting on you"
    "review" -> "In review, waiting on you"
    "done" -> "Finished"
    "stopped" -> "You stopped this"
    "refused" -> "You said no, so $name was not asked"
    else -> capitalize(ask.state.replace('_', ' '))
}

/** The bots that are at work on what was asked of them, each once. */
fun stillAtWork(entries: List<BotEntry>): List<String> = entries.mapNotNull { it.handoff }.distinctBy { askOf(it.id) }.filter { it.state == "working" }.map { it.bot }.distinct()
