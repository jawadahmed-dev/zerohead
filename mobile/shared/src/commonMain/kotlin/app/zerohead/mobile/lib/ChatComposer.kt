package app.zerohead.mobile.lib

internal data class SlashToken(val start: Int, val end: Int, val query: String) {
    val inline get() = start != 0
}

private val slashAtCaret = Regex("(?:^|\\s)/([^/\\s]*)$")

internal fun slashToken(text: String, caret: Int): SlashToken? {
    val end = caret.coerceIn(0, text.length)
    val match = slashAtCaret.find(text.substring(0, end)) ?: return null
    val query = match.groupValues[1]
    val start = end - query.length - 1
    if (start == 0 && end < text.length && text.substring(end).firstOrNull()?.isWhitespace() == true) return null
    return SlashToken(start, end, query)
}

internal fun insertSlash(text: String, token: SlashToken, command: String): Pair<String, Int> {
    val before = text.substring(0, token.start)
    val after = text.substring(token.end).let { if (before.endsWith(' ') && it.startsWith(' ')) it.drop(1) else it }
    val prefix = "/$command "
    return (prefix + before + after) to (prefix.length + before.length)
}

internal fun insertDictation(text: String, start: Int, end: Int, transcript: String): Pair<String, Int> {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return text to maxOf(start, end).coerceIn(0, text.length)
    val before = text.substring(0, minOf(start, end).coerceIn(0, text.length))
    val after = text.substring(maxOf(start, end).coerceIn(0, text.length))
    fun space(left: String, right: String) = if (left.isNotEmpty() && right.isNotEmpty() &&
        !left.last().isWhitespace() && !right.first().isWhitespace() && left.last() !in "([{" && right.first() !in ".,!?;:)]}") " " else ""
    val lead = space(before, spoken)
    val tail = space(spoken, after)
    return (before + lead + spoken + tail + after) to (before.length + lead.length + spoken.length)
}
