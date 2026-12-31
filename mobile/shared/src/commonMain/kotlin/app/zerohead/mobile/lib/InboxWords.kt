package app.zerohead.mobile.lib

import app.zerohead.mobile.model.InboxItem

/* What Inbox, tasks and chats say about states. */

private fun plain(word: String): String = capitalize(word.replace('_', ' '))

fun inboxKind(kind: String): String = when (kind) {
    "team_task" -> "Pick an agent"
    "failed_run" -> "Run failed"
    "routine_result" -> "Routine"
    "expired_account" -> "Account expired"
    "spend_anomaly" -> "Spend spike"
    "bot_file" -> "Agent file"
    "time_limit" -> "Ran out of time"
    else -> plain(kind)
}

fun taskStatus(status: String): String = if (status == "todo") "To do" else plain(status)

/** A bot's state. Null when there is nothing to say. */
fun botState(state: String): String? = when (state) {
    "needs" -> "Needs you"
    "idle" -> null
    "held" -> "On hold"
    else -> plain(state)
}

fun threadState(state: String): String = if (state == "needs") "Needs you" else plain(state)

/** One line under an Inbox item: what it is, who asked and when. */
fun inboxNote(item: InboxItem, agent: String?, now: Long): String = listOfNotNull(inboxKind(item.kind), agent, relativeTime(item.updatedAt ?: item.createdAt, now)).joinToString(" · ")

val inboxKinds = listOf("question", "action_needed", "decision", "review", "note", "approval", "team_task",
    "in_review", "failed_run", "routine_result", "routine_paused", "steps_stopped", "expired_account", "skill_proposal", "spend_anomaly", "run_limit", "bot_file", "time_limit")

private val inboxId = Regex("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b", RegexOption.IGNORE_CASE)
private val idCell = """(?:agent|task|run|company|team|routine|connector)?\s*(?:id[:=]?\s*)?`?[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}`?"""
private val redundantId = Regex("""(?:^\($idCell\) ?| ?(?<!\])\($idCell\))""", RegexOption.IGNORE_CASE)
private val firstId = Regex("""(?<!\])\($idCell,\s*""", RegexOption.IGNORE_CASE)
private val lastId = Regex(""",\s*$idCell\)""", RegexOption.IGNORE_CASE)
private val namedId = Regex("""(?<![\w/\\-])`?(${inboxId.pattern})`?(?![\w/\\-])""", RegexOption.IGNORE_CASE)
private val fence = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")
private val markdownSign = Regex("""://|[\\\[\]()*_`|~<>]""")

fun cleanInboxWords(text: String, names: Map<String, String>, fallback: Boolean = false): String {
    val normalized = names.mapKeys { it.key.lowercase() }
    var block: String? = null
    val result = text.split('\n').joinToString("\n") { line ->
        val mark = fence.matchEntire(line.removeSuffix("\r"))?.groupValues
        val open = block
        if (open != null) {
            if (mark != null && mark[1].startsWith(open) && mark[2].isBlank()) block = null
            return@joinToString line
        }
        if (mark != null && !(mark[1].startsWith('`') && '`' in mark[2])) {
            block = mark[1]
            return@joinToString line
        }
        // Keep addresses and Markdown destinations intact, including their query strings.
        if (!inboxId.containsMatchIn(line) || "://" in line || "](" in line) return@joinToString line
        val clean = line.replace(firstId, "(").replace(lastId, ")").replace(redundantId, "")
        namedId.replace(clean) { hit ->
            val name = normalized[hit.groupValues[1].lowercase()] ?: return@replace hit.value
            // Titles use plain text (fallback); bodies can be rendered as Markdown.
            if (fallback) name else markdownSign.replace(name) { "\\${it.value}" }
        }
    }
    return if (fallback && result.isBlank()) text else result
}

fun inboxMatches(query: String, title: String, body: String, who: String?): Boolean {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return true
    return inboxId.replace(listOfNotNull(title, who, body).joinToString(" "), " ")
        .replace(Regex("\\s+"), " ").trim().lowercase().contains(needle)
}

data class InboxPreview(val text: String, val more: Boolean)

private const val LABEL = "(?:tl\\s*;?\\s*dr|summary|status|update|result|overview|note|takeaway|details|context|background|recap|progress|fyi)"
private val onlyLabel = Regex("$LABEL\\s*[:–—-]?", RegexOption.IGNORE_CASE)
private val labelPrefix = Regex("^$LABEL(?:\\s*:\\s*|\\s+[–—-]\\s*)", RegexOption.IGNORE_CASE)
private val abbreviation = Regex("""\b(?:e\.g|i\.e|etc|vs)\.$""", RegexOption.IGNORE_CASE)

private fun previewLead(text: String, needs: Boolean): String {
    val limit = if (needs) 180 else 120
    var left = if (needs) 2 else 1
    var end = 0
    var last = 0
    var count = 0
    while (end < text.length && count < limit) {
        val c = text[end++]
        if (c.isHighSurrogate() && text.getOrNull(end)?.isLowSurrogate() == true) end++
        if (++count < 20 || c !in ".!?" || text.getOrNull(end)?.isWhitespace() == false) continue
        if (c == '.' && (text[end - 2] == '.' || abbreviation.containsMatchIn(text.take(end)))) continue
        last = end
        if (--left == 0) return text.take(end)
    }
    if (end == text.length) return text
    if (last > 0) return text.take(last)
    val cut = text.take(end).trimEnd()
    val space = cut.lastIndexOf(' ')
    return (if (space > cut.length * .6) cut.take(space) else cut).trimEnd(',', ':', ';', '.', '-', '–', '—') + "…"
}

fun inboxPreview(body: String, title: String, needs: Boolean): InboxPreview {
    if (body.isBlank() || body.trim().equals(title.trim(), ignoreCase = true)) return InboxPreview("", false)
    fun key(value: String) = value.trimEnd { it in ".!?:;…—–-" }.trim().lowercase()
    val heading = key(plainLine(title))
    val parts = mutableListOf<String>()
    var hasBody = false
    for (raw in body.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith("```") || line.startsWith("~~~")) {
            if (parts.isEmpty()) return InboxPreview(if (line.drop(3).startsWith("diff")) "Diff" else "Code snippet", true)
            break
        }
        val header = line.startsWith('#')
        if (hasBody && (header || (!needs && line.isEmpty()))) break
        var words = plainLine(line)
        if (words.isEmpty()) continue
        if (parts.isEmpty()) {
            if (onlyLabel.matches(words) && body.trim() != raw.trim()) continue
            words = words.replaceFirst(labelPrefix, "")
            if (heading.isNotEmpty()) {
                if (key(words) == heading || (header && key(words).startsWith("$heading — "))) continue
                if (words.startsWith("$heading:", ignoreCase = true)) words = words.drop(heading.length + 1).trim()
            }
        }
        parts += words
        if (!header) hasBody = true
        if (parts.size >= (if (needs) 6 else 4)) break
    }
    val preview = previewLead(parts.joinToString(" "), needs)
    return InboxPreview(preview, preview != body.trim() && (preview.isNotEmpty() || '\n' in body))
}
