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

internal fun workspaceRank(label: String, query: String): Double {
    val term = query.trim().lowercase()
    val target = label.lowercase()
    if (term.isEmpty()) return 1.0
    if (target == term) return 1000.0
    if (target.startsWith(term)) return maxOf(1.0, 800 - (target.length - term.length) * .01)
    val index = target.indexOf(term)
    if (index >= 0) return maxOf(1.0, 600 - index * 2.0 - target.length * .01)
    val words = term.split(Regex("\\s+"))
    if (words.size > 1 && words.all { it in target || workspaceAcronym(target, it) }) return maxOf(1.0, 450 - target.length * .01)
    if (words.size == 1 && term.length >= 2 && workspaceAcronym(target, term)) return maxOf(1.0, 250 - target.length * .01)
    return 0.0
}

private fun workspaceAcronym(target: String, word: String): Boolean {
    var previous = -2
    var start = 0
    word.forEach { letter ->
        val found = (start until target.length).firstOrNull { index ->
            target[index] == letter && (index == 0 || index == previous + 1 || target[index - 1].isWhitespace() || target[index - 1] in "/_#-")
        } ?: return false
        previous = found
        start = found + 1
    }
    return true
}

private val operatorQuestion = Regex(
    "^(why|what|what's|whats|who|who's|whos|how|which) (is|are|was|were|do|does|did|can|could|should|would|has|have|much|many|happened|failed|changed|blocked|paused|running|agents|tasks|routines|connectors|teams|projects)\\b",
)
private val operatorInstruction = Regex(
    "^(ask operator|explain|summarize|compare|diagnose|investigate|troubleshoot|recommend|suggest|(show|tell|give|help) me|" +
        "(spin up|draft|propose) (a|an|the|our|my)|inspect (our|my|the|company|agents|tasks|spend|routines|connectors|settings)|" +
        "plan (a|an|the|our|my|how|to)|(create|hire) (a|an)|set (the|a|our|my)|(raise|lower|update) (the|our|my)|" +
        "(list|resume) (all|every|the|our|my)|find (all|every|why|which|what)|check (why|what|how|if|whether|our|my|the)|pause (every|the|our|my))\\b",
)

internal fun asksOperator(text: String): Boolean {
    val words = text.trim().lowercase().split(Regex("\\s+"))
    if (words.first().startsWith('/')) return false
    if (words.size >= 2 && words.last().endsWith('?')) return true
    if (words.size < 4) return false
    val phrase = words.joinToString(" ")
    return operatorQuestion.containsMatchIn(phrase) || operatorInstruction.containsMatchIn(phrase)
}
