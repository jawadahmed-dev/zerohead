package app.zerohead.mobile.lib

private val nonNames = (
    "the this that these those today tomorrow yesterday monday tuesday wednesday thursday friday saturday sunday " +
        "january february march april may june july august september october november december please remember follow " +
        "check call email send schedule meeting note notes need make update review talk ask tell also next first last " +
        "after before when what where who why how yes no okay ok met contact"
    ).split(' ').toSet()

internal fun mentionedPeople(text: String): List<String> {
    val found = linkedMapOf<String, String>()
    val words = text.split(Regex("\\s+"))
    fun clean(word: String) = word.trim(',', '.', ';', ':', '!', '?', '(', ')', '[', ']', '"', '\'')
    fun name(word: String) = word.length > 1 && word.first().isUpperCase() &&
        word.drop(1).all { it.isLetter() || it == '\'' || it == '-' } &&
        word.any(Char::isLowerCase) && word.lowercase() !in nonNames
    var index = 0
    while (index < words.size && found.size < 64) {
        var query = clean(words[index])
        if (name(query)) {
            repeat(2) {
                val next = words.getOrNull(index + 1)?.let(::clean)
                if (next != null && name(next) && words[index].lastOrNull() !in listOf('.', ',', ';', ':', '!', '?')) {
                    query += " $next"
                    index++
                }
            }
        } else if (!(query.startsWith('@') && query.length > 1 || '@' in query && '.' in query.substringAfter('@'))) {
            index++
            continue
        }
        if (query.length <= 256) found[query.lowercase()] = query
        index++
    }
    return found.values.toList()
}

internal fun workspaceRank(label: String, query: String): Int {
    val text = label.lowercase()
    val term = query.trim().lowercase()
    if (term.isEmpty() || text == term) return 100
    if (text.startsWith(term)) return 90
    if (" $term" in text) return 70
    if (term in text) return 55
    if (term.any(Char::isWhitespace)) return 0
    var cursor = 0
    for (char in term) {
        val next = text.indexOf(char, cursor)
        if (next < 0) return 0
        cursor = next + 1
    }
    return 20
}
