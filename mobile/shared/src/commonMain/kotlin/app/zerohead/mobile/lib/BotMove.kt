package app.zerohead.mobile.lib

import app.zerohead.mobile.model.RoutineSchedule
import app.zerohead.mobile.model.SkillFrontmatter
import kotlinx.datetime.TimeZoneContext

internal const val MOVE_BOT = "Move from Grok Bot"
internal const val MOVE_REPLY_BYTES = 2 * 1024 * 1024
private const val PAGE_BYTES = 256 * 1024

internal val moveMessage = """
    I’m moving this bot to zerohead. Write down this bot’s actual setup so I can take it with me. Don’t change anything or run any work. Leave out passwords, private keys, sign-in details and other secrets. Don’t make up anything you can’t see.

    Reply in plain text with the markers below, each on its own line. Put the words below each marker. Leave a section blank if there’s nothing to put there. Keep the full instructions and useful memories. Repeat the whole skill block for each skill and the whole routine block for each routine. Finish with [[END BOT]].

    [[BOT]]
    [[NAME]]
    The bot’s name
    [[ROLE]]
    What it does, in a short phrase
    [[INSTRUCTIONS]]
    Its full instructions
    [[MEMORY]]
    What it remembers and uses in its work
    [[APPS]]
    The names of apps it uses, one per line
    [[SKILL]]
    The skill’s name
    [[DESCRIPTION]]
    One short line about the skill
    [[WHEN TO USE]]
    One short line about when to use it
    [[TEXT]]
    The full skill instructions
    [[ROUTINE]]
    The routine’s name
    [[SCHEDULE]]
    Use “Daily at 09:00”, “Mon, Wed, Fri at 09:00”, or “Every 4 hours” only if it matches exactly. For several times, list them in order: “Daily at 09:00, 15:00”. If none matches, describe the real schedule or what starts it. Don’t guess.
    [[TIME ZONE]]
    The zone name, such as Europe/London, or blank if none is set. If a zone is set but you can’t see it, write “Unknown”.
    [[TEXT]]
    The full routine instructions
    [[END BOT]]

    Leave out the example words and any empty skill or routine blocks. Send only the marked reply.
""".trimIndent()

internal class MoveReplyProblem(message: String) : IllegalArgumentException(message)

internal class MoveReply(val bots: List<MoveBot>, val extra: String)

internal class MoveBot(
    val name: String,
    val title: String,
    val instructions: String,
    val pages: List<MovePage>,
    val skills: List<MoveSkill>,
    val routines: List<MoveRoutine>,
    val apps: String,
    val leftOut: List<String>,
    val problem: String?,
)

internal class MovePage(val path: String, val label: String, val text: String)
internal class MoveSkill(val path: String, val fields: SkillFrontmatter, val text: String) {
    fun label() = "Skill: ${fields.name}"
}

internal class MoveRoutine(val title: String, val schedule: RoutineSchedule, val zone: String, val usesYourZone: Boolean, val text: String) {
    fun label() = "Routine: $title"
}

internal fun moveNameProblem(name: String): String? = when {
    name.isBlank() -> "Give this bot a name."
    name.any { it == '\n' || it == '\r' } -> "Put the name on one line."
    name.countChars() > 100 -> "A name can have up to 100 characters. Change it here."
    name.lineHasPrivateWords() || name.any(::hiddenControl) -> "The name looks like it contains a password, private key or hidden text. Change it here."
    else -> null
}

private fun String.countChars() = count { !it.isLowSurrogate() }
private fun String.firstChars(limit: Int): String {
    var count = 0
    forEachIndexed { index, char -> if (!char.isLowSurrogate() && ++count > limit) return substring(0, index) }
    return this
}

// Keep whitespace and punctuation in the actual text. Ignore wrappers only on marker lines.
private val marker = Regex("^\\[\\s*\\[\\s*([a-zA-Z\\s]+?)\\s*]\\s*]$")
private val spaces = Regex("\\s+")
private val fence = Regex("^(`{3,}|~{3,})(?:[a-zA-Z0-9_-]+)?$")
private val knownMarkers = setOf("BOT", "NAME", "ROLE", "INSTRUCTIONS", "MEMORY", "APPS", "SKILL", "DESCRIPTION", "WHEN TO USE", "ROUTINE", "SCHEDULE", "TIME ZONE", "TEXT", "END BOT")

private fun markerOf(line: String): String? = marker.matchEntire(line.trim().trim('*', '_', '`').trim().replace('\u00a0', ' '))
    ?.groupValues?.get(1)?.replace(spaces, " ")?.uppercase()

private class MoveSection(val marker: String, val line: Int, val text: String)

internal fun readMoveReply(reply: String, ownerZone: String?, severalTimes: Boolean): MoveReply {
    if (reply.length > MOVE_REPLY_BYTES || reply.encodeToByteArray().size > MOVE_REPLY_BYTES) {
        throw MoveReplyProblem("This reply is bigger than 2 MiB. Bring over fewer bots at a time.")
    }
    val sections = mutableListOf<MoveSection>()
    val bots = mutableListOf<MoveBot>()
    var field: String? = null
    var start = 0
    var opened = 0
    var text = StringBuilder()
    val extra = StringBuilder()
    fun close() { field?.let { sections += MoveSection(it, start, text.toString().trim()) } }
    reply.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').lineSequence().forEachIndexed { index, line ->
        val n = index + 1
        val mark = markerOf(line)
        if (line.lineHasPrivateWords()) {
            val place = field?.takeIf { it in knownMarkers }?.lowercase()?.let { " in $it" }.orEmpty()
            throw MoveReplyProblem("Line $n$place looks like it contains a password or private key. Remove it, then look again.")
        }
        if (line.any(::hiddenControl)) throw MoveReplyProblem("Line $n contains hidden marks. Remove them, then look again.")
        if (opened == 0 && fence.matches(line.trim())) {
            // A Markdown fence around a reply is not part of the bot's text.
        } else if (mark == "BOT") {
            if (opened != 0) throw MoveReplyProblem(missingEnd(opened))
            opened = n
        } else if (mark == "END BOT") {
            if (opened == 0) throw MoveReplyProblem("Line $n ends a bot without starting one. Copy the whole reply.")
            close()
            bots += botFrom(sections, opened, ownerZone, severalTimes)
            sections.clear()
            field = null
            opened = 0
        } else if (mark != null) {
            if (opened == 0) throw MoveReplyProblem("Line $n has a section marker outside a bot. Copy each reply from [[BOT]] through [[END BOT]].")
            if (mark !in knownMarkers) throw MoveReplyProblem("Line $n has a marker zerohead can’t read. Ask for the reply again.")
            close()
            field = mark
            start = n
            text = StringBuilder()
        } else if (opened != 0) {
            if (field != null) text.appendLine(line)
            else if (line.isNotBlank()) throw MoveReplyProblem("Line $n needs a section marker before it. Ask for the reply again.")
        } else extra.appendLine(line)
    }
    if (opened != 0) throw MoveReplyProblem(missingEnd(opened))
    if (bots.isEmpty()) throw MoveReplyProblem("There’s no marked bot in this reply. Copy from [[BOT]] through [[END BOT]].")
    return MoveReply(bots, extra.toString().trim())
}

private fun missingEnd(line: Int) = "The bot starting on line $line has no [[END BOT]]. Copy its whole reply."

private fun botFrom(sections: List<MoveSection>, start: Int, ownerZone: String?, severalTimes: Boolean): MoveBot {
    val head = listOf("NAME", "ROLE", "INSTRUCTIONS", "MEMORY", "APPS")
    if (sections.take(head.size).map { it.marker } != head) {
        throw MoveReplyProblem("The bot starting on line $start is missing a section, or its sections are out of order. Ask for the reply again.")
    }
    val (name, role, instructions, memory, apps) = sections.take(head.size).map { it.text }
    val title = role.lineSequence().first().firstChars(200).trimEnd().ifEmpty { "Imported agent" }
    val leftOut = mutableListOf<String>()
    val pages = mutableListOf<MovePage>()
    val skills = mutableListOf<MoveSkill>()
    val routines = mutableListOf<MoveRoutine>()
    val spareNotes = mutableListOf<String>()
    if (role.isEmpty()) leftOut += "There was no role in the reply. The title will be “Imported agent”."
    else if (role != title) {
        leftOut += "The title uses the start of the role. The full role is kept in a notes page."
        spareNotes += "Role\n$role"
    }
    val skillMarks = listOf("SKILL", "DESCRIPTION", "WHEN TO USE", "TEXT")
    val routineMarks = listOf("ROUTINE", "SCHEDULE", "TIME ZONE", "TEXT")
    var i = head.size
    while (i < sections.size) {
        val first = sections[i]
        val marks = when (first.marker) {
            "SKILL" -> skillMarks
            "ROUTINE" -> routineMarks
            else -> emptyList()
        }
        val entry = sections.subList(i, minOf(i + marks.size, sections.size))
        if (marks.isEmpty() || entry.map { it.marker } != marks) throw MoveReplyProblem(
            "The section on line ${first.line} is missing a marker, or its markers are out of order. Ask for the reply again.",
        )
        val (label, detail, whenOrZone, body) = entry.map { it.text }
        val kind = if (marks == skillMarks) "Skill" else "Routine"
        val named = "$kind on line ${first.line}"
        val problem = if (marks == skillMarks) {
            skillProblem(label, detail, whenOrZone, body) ?: run {
                val fields = SkillFrontmatter(label, detail.takeIf { it.isNotEmpty() }, whenOrZone.takeIf { it.isNotEmpty() })
                skills += MoveSkill("skills/moved-${skills.size + 1}.md", fields, body)
                null
            }
        } else {
            val schedule = moveSchedule(detail)
            val zone = whenOrZone.ifEmpty { ownerZone.orEmpty() }
            val reason = when {
                label.isBlank() || '\n' in label -> "it needs a title on one line"
                label.countChars() > 200 -> "its title is over 200 characters"
                body.countChars() > 10_000 -> "its instructions are over 10,000 characters"
                body.isBlank() -> "it has no instructions"
                schedule == null -> "its schedule can’t be copied exactly"
                !severalTimes && schedule.also.isNotEmpty() -> "this computer can only copy one time a day"
                zone.isBlank() -> "your time zone isn’t available"
                !isMoveZone(zone) -> "its time zone isn’t clear"
                else -> null
            }
            if (reason == null && schedule != null) routines += MoveRoutine(label, schedule, zone, whenOrZone.isEmpty(), body)
            reason
        }
        if (problem != null) {
            leftOut += "$named won’t be made because $problem. Its text is kept in a notes page."
            val labels = if (kind == "Skill") listOf("Name", "Description", "When to use", "Instructions")
                else listOf("Title", "Schedule", "Time zone", "Instructions")
            spareNotes += "$named\n" + labels.zip(entry.map { it.text }).joinToString("\n") { (key, value) -> "$key:\n$value" }
        }
        i += marks.size
    }
    if (memory.isNotEmpty()) {
        if (memory.countChars() <= 4_000) pages += MovePage("memory.md", "Agent notes", memory)
        else {
            val more = movePages(memory, "notes/moved-memory", "Memory from the move")
            pages += MovePage("memory.md", "Agent notes", "Memory from the move is in " + more.joinToString(", ") { it.path } + ".")
            pages += more
        }
    }
    pages += movePages(spareNotes.joinToString("\n\n"), "notes/moved-notes", "Other notes from the move")
    val problem = if (instructions.encodeToByteArray().size > PAGE_BYTES)
        "The instructions are bigger than 256 KiB. Shorten them in the reply before importing this bot." else null
    return MoveBot(name, title, instructions, pages, skills, routines, apps, leftOut, problem)
}

private fun skillProblem(name: String, description: String, whenToUse: String, body: String): String? {
    // The written page contains a header too. Allow for quotes and escaping even when the server can use less.
    val headerBytes = 128 + 2 * listOf(name, description, whenToUse).sumOf { it.encodeToByteArray().size }
    return when {
        name.isBlank() || '\n' in name -> "it needs a name on one line"
        name.countChars() > 80 -> "its name is over 80 characters"
        description.countChars() > 160 -> "its description is over 160 characters"
        whenToUse.countChars() > 200 -> "when to use it is over 200 characters"
        body.isBlank() -> "it has no instructions"
        body.encodeToByteArray().size + headerBytes > PAGE_BYTES -> "its text and headings are too big for one skill page (256 KiB)"
        else -> null
    }
}

private fun movePages(text: String, path: String, name: String): List<MovePage> {
    if (text.isEmpty()) return emptyList()
    val bytes = text.encodeToByteArray()
    if (bytes.size <= PAGE_BYTES) return listOf(MovePage("$path.md", name, text))
    val pages = mutableListOf<MovePage>()
    var start = 0
    while (start < bytes.size) {
        var end = minOf(start + PAGE_BYTES, bytes.size)
        while (end < bytes.size && (bytes[end].toInt() and 0xc0) == 0x80) end--
        val part = pages.size + 1
        pages += MovePage("$path-$part.md", "$name, part $part", bytes.decodeToString(start, end))
        start = end
    }
    return pages
}

private val intervalPattern = Regex("every ([0-9]{1,2}) hours?")
private val clockPattern = Regex("(.+?) at (.+)")
private fun moveSchedule(source: String): RoutineSchedule? {
    val value = source.trim().replace(spaces, " ").lowercase()
    if (value == "every hour") return RoutineSchedule("every_hours", hours = 1)
    intervalPattern.matchEntire(value)?.let {
        val hours = it.groupValues[1].toInt()
        return if (hours in 1..24) RoutineSchedule("every_hours", hours = hours) else null
    }
    val match = clockPattern.matchEntire(value) ?: return null
    val days = when (val named = match.groupValues[1]) {
        "daily", "every day" -> emptyList()
        "weekdays", "every weekday" -> weekdayWords.keys.take(5)
        else -> named.split(',').map { it.trim() }.takeIf { it.distinct().size == it.size && it.all(weekdayWords::containsKey) } ?: return null
    }
    val times = match.groupValues[2].split(',').map { it.trim() }
    if (timeProblem(times) != null) return null
    return RoutineSchedule(if (days.isEmpty()) "daily" else "weekdays", times.first(), weekdayWords.keys.filter { it in days }, also = times.drop(1))
}

private fun isMoveZone(name: String) = name == "UTC" || name == "GMT" ||
    '/' in name && TimeZoneContext.System.getOrNull(name) != null

private fun hiddenControl(c: Char) = c.isISOControl() && c != '\t' && c != '\n' || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069'

// Keep the recognizable shapes in engine templates.rs, plus named password/credential assignments.
private val keyShape = Regex("(?<![A-Za-z0-9_-])(?:sk-ant-[A-Za-z0-9_-]{10,}|sk-[A-Za-z0-9_-]{16,}|gh[psou]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{20,}|(?:xox[baprs]|xapp)-[A-Za-z0-9_-]{10,}|AIza[A-Za-z0-9_-]{20,}|AKIA[A-Z0-9]{16,}|zh[cd]_[A-Za-z0-9_-]{12,}|re_[A-Za-z0-9_]{20,}|xai-[A-Za-z0-9_-]{16,})")
private val secretField = Regex("(?:^|[^a-zA-Z0-9])(?:password|passphrase|passwd|api[ _-]?key|access[ _-]?token|secret[ _-]?key|client[ _-]?secret|private[ _-]?key)[`*_'\" ]*[:=]\\s*(.+)", RegexOption.IGNORE_CASE)
private val bearer = Regex("\\bBearer\\s+[a-zA-Z0-9._~+/-]{12,}", RegexOption.IGNORE_CASE)
// Start at the literal separator. Searching for an unbounded scheme before it can try a whole
// paragraph from every letter and stall on a long line that has no URL.
private val urlPassword = Regex("://[^\\s/@:]+:[^\\s/@]+@")
private fun String.lineHasPrivateWords(): Boolean =
    "-----BEGIN " in this && "PRIVATE KEY-----" in this || keyShape.containsMatchIn(this) ||
        bearer.containsMatchIn(this) || urlPassword.containsMatchIn(this) ||
        secretField.findAll(this).any { found ->
            found.groupValues[1].trim().trim('`', '*', '_', '\'', '"', '.', ',', ' ').lowercase() !in
                setOf("", "none", "unknown", "redacted", "[redacted]", "(redacted)", "[omitted]", "not included", "not shared", "not set")
        }
