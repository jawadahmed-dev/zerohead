package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.AgentBotFiles
import app.zerohead.mobile.model.InboxItem

/* An agent's own `soul.md` and `memory.md` in words, as `web/src/lib/botFiles.ts`. */

const val SOUL_FILE = "soul.md"
const val NOTES_FILE = "memory.md"

enum class FileQuestionKind { CHANGED, DELETED, UNUSABLE, SUGGESTED }

/** What the owner is asked about one of these files. */
data class FileQuestion(val path: String, val kind: FileQuestionKind)

/** An open `bot_file` item of the Inbox as the question it is. */
fun fileQuestion(item: InboxItem): FileQuestion? {
    val path = item.botFilePath
    if (item.kind != "bot_file" || item.doneAt != null || (path != SOUL_FILE && path != NOTES_FILE)) return null
    val title = item.title.lowercase()
    return FileQuestion(
        path,
        when {
            title.endsWith("were deleted outside zerohead") -> FileQuestionKind.DELETED
            title.endsWith("file cannot be read") -> FileQuestionKind.UNUSABLE
            " suggested a change to its " in title -> FileQuestionKind.SUGGESTED
            else -> FileQuestionKind.CHANGED
        },
    )
}

/** The end of a sentence that starts with the agent's name. */
fun questionWords(questions: List<FileQuestion>): String {
    val only = questions.singleOrNull()
    if (only == null) {
        val paths = questions.map { it.path }.distinct()
        return "'s ${paths.joinToString(" and ")} ${if (paths.size == 1) "waits" else "wait"} for you."
    }
    return when (only.kind) {
        FileQuestionKind.CHANGED -> "'s ${only.path} was changed outside zerohead."
        FileQuestionKind.DELETED -> "'s ${only.path} was deleted outside zerohead."
        FileQuestionKind.UNUSABLE -> "'s ${only.path} cannot be read."
        FileQuestionKind.SUGGESTED -> " suggests a change to its ${only.path}."
    }
}

/** What holds until the owner decides. */
fun untilDecided(name: String, questions: List<FileQuestion>): String =
    if (questions.all { it.kind == FileQuestionKind.SUGGESTED }) "Nothing changes until you say so."
    else "$name keeps using the text saved in zerohead until you decide."

/** The agent's line in the strip and on Team. */
fun fileLineWords(questions: List<FileQuestion>): String =
    questions.map { it.path }.distinct().singleOrNull()?.let { "$it waits for you" } ?: "Its files wait for you"

/** From here the owner is warned. Nothing is ever cut. */
private const val LONG_TEXT = 8_000

/** Said once on each screen that shows what only one agent reads. */
const val PRIVATE_FILES_WARNING =
    "This keeps things apart, but it is not a lock. Agents on one computer run as the same user, so one that can run commands could open another's folder. " +
        "Undo brings a page back. It cannot take back what another agent has already read."

/** What the owner is asked about an agent's files. */
fun fileQuestions(files: AgentBotFiles?): List<FileQuestion> = files?.files.orEmpty().flatMap { file ->
    val kind = when (file.state) {
        "changed" -> FileQuestionKind.CHANGED
        "deleted" -> FileQuestionKind.DELETED
        "unusable" -> FileQuestionKind.UNUSABLE
        else -> null
    }
    listOfNotNull(kind?.takeIf { file.reviewId != null }?.let { FileQuestion(file.path, it) }, file.proposal?.let { FileQuestion(file.path, FileQuestionKind.SUGGESTED) })
}

/** The computer also says which text is used, and that is said elsewhere. */
fun unusableWords(file: AgentBotFile): String = file.problem?.substringBefore(" The approved text")?.ifBlank { null } ?: "${file.path} cannot be read."

/** How the file on the computer compares with the text that is used. */
fun fileStateWords(file: AgentBotFile, name: String, archived: Boolean): String {
    val decide = if (archived) "Restore $name to decide about it." else "$name keeps using this text until you decide."
    return when (file.state) {
        "saved" -> "Saved on the computer."
        "waiting" -> if (archived) "Kept as it was when the agent was archived." else "Not in the file yet. zerohead tries again before the next run, and this text is used already."
        "changed" -> "The file was changed outside zerohead. $decide"
        "deleted" -> "The file was deleted outside zerohead. $decide"
        "unusable" -> "${unusableWords(file)} $decide"
        "too_large" -> "Over 256 KiB, so no file is written. The text is used as it is."
        "unavailable" -> "Its folder on the computer cannot be opened. This text is used all the same."
        else -> file.state
    }
}

/** Files beside it whose names only look the same. */
fun lookalikeWords(file: AgentBotFile): String? =
    if (file.lookalikes.isEmpty()) null else "There is also ${file.lookalikes.joinToString(" and ")} in the folder. Only ${file.path} is used."

/** The warning for a long text, or null. Characters are counted as the computer does, so an emoji is one. */
fun longWords(path: String, text: String): String? {
    val count = text.length - text.count { it.isLowSurrogate() }
    if (count <= LONG_TEXT) return null
    return "This has ${countTokens(count.toLong())} characters, which is long. " +
        if (path == SOUL_FILE) "All of it is in every run, so each run costs more. Nothing is cut." else "Only the first 4,000 are in every run. Nothing is cut."
}

private const val CONTEXT = 3

/** Texts with more between them than this are shown as one replaced by the other. */
private const val MAX_CELLS = 1_000_000

private fun linesOf(text: String) = if (text.isEmpty()) emptyList() else text.replace("\r\n", "\n").removeSuffix("\n").split('\n')

/** From [before] to [after], line by line, as a unified diff with a few lines around each change. */
fun textDiff(before: String, after: String): String {
    val a = linesOf(before)
    val b = linesOf(after)
    var start = 0
    while (start < a.size && start < b.size && a[start] == b[start]) start++
    var end = 0
    while (end < a.size - start && end < b.size - start && a[a.size - 1 - end] == b[b.size - 1 - end]) end++
    val lines = a.subList(0, start).map { " $it" } + between(a.subList(start, a.size - end), b.subList(start, b.size - end)) + a.subList(a.size - end, a.size).map { " $it" }
    val shown = BooleanArray(lines.size)
    for ((i, line) in lines.withIndex()) if (!line.startsWith(" ")) for (near in maxOf(0, i - CONTEXT)..minOf(lines.lastIndex, i + CONTEXT)) shown[near] = true
    return buildList {
        var skipped = true
        for ((i, line) in lines.withIndex()) {
            if (shown[i]) {
                if (skipped) add("@@")
                add(line)
            }
            skipped = !shown[i]
        }
    }.joinToString("\n")
}

private fun between(a: List<String>, b: List<String>): List<String> {
    if (a.size.toLong() * b.size > MAX_CELLS) return a.map { "-$it" } + b.map { "+$it" }
    // The longest run of lines both have, counted from the end.
    val common = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        common[i][j] = if (a[i] == b[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
    }
    return buildList {
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) when {
            i < a.size && j < b.size && a[i] == b[j] -> { add(" ${a[i]}"); i++; j++ }
            j >= b.size || i < a.size && common[i + 1][j] >= common[i][j + 1] -> add("-${a[i++]}")
            else -> add("+${b[j++]}")
        }
    }
}
