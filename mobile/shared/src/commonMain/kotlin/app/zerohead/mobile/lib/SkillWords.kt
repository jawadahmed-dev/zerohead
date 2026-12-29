package app.zerohead.mobile.lib

import app.zerohead.mobile.model.SkillArgument

/* The name a skill has behind the slash, and what it makes of the words after it: `web/src/components/skills/SlashFields.tsx`. */

private val taken = "model m effort thinking harness adapter new clear reset compact compress mode company cost usage stop cancel skills help".split(' ').toSet()
private val takenInOtherApps = "status inbox companies use pause resume pair note".split(' ').toSet()
private val slashName = Regex("[a-z0-9][a-z0-9_-]*")

/** Why the name cannot be saved, or null. */
fun slashProblem(name: String): String? = when {
    name.isEmpty() || slashName.matches(name) && name.length <= 48 -> null
    name.length > 48 -> "The command name can have 48 characters at most."
    else -> "Start the command name with a lowercase letter or digit, and use only lowercase letters, digits, underscores and hyphens."
}

/** What to know about a name that can be saved. */
fun slashNote(name: String, personal: Boolean, surfaces: Set<String>): String? = when {
    name in taken -> "/$name is reserved. Use the full name from the menu, or choose another name."
    !personal && name in takenInOtherApps && (surfaces.isEmpty() || "bridge" in surfaces) -> "/$name is reserved in Telegram, Slack and WhatsApp."
    else -> null
}

private val places = Regex("""\$(ARGUMENTS|[1-6])(?!\w)|\{\{([\w-]+)\}\}""")

/** The instructions as a run gets them, with [words] written after the command. */
fun skillPreview(body: String, words: String, arguments: List<SkillArgument>): String {
    val raw = words.trim()
    val given = mutableListOf<String>()
    var at = 0
    while (at < raw.length && given.size < 6) {
        while (at < raw.length && raw[at].isWhitespace()) at++
        val word = StringBuilder()
        var quote: Char? = null
        while (at < raw.length) {
            val c = raw[at++]
            if (c == quote) quote = null
            else if (quote == null && c.isWhitespace()) break
            else if (quote == null && word.isEmpty() && (c == '\'' || c == '"')) quote = c
            else word.append(c)
        }
        given += word.toString()
    }
    var used = false
    val filled = places.replace(body) { found ->
        val (key, name) = found.destructured
        val index = if (name.isEmpty()) (key.toIntOrNull() ?: 0) - 1 else arguments.indexOfFirst { it.name == name }
        if (name.isNotEmpty() && index < 0) found.value
        else {
            used = true
            if (key == "ARGUMENTS") raw
            else given.getOrNull(index) ?: arguments.getOrNull(index)?.default?.takeIf { name.isNotEmpty() }.orEmpty()
        }
    }
    return if (!used && raw.isNotEmpty()) "$filled\n\n## User request\n\n$raw" else filled
}
