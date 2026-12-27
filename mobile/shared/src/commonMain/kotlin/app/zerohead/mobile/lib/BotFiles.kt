package app.zerohead.mobile.lib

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
