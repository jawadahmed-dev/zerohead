package app.zerohead.mobile.screens.data

import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.desktop.Desk
import app.zerohead.mobile.platform.SettingsStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/*
 * What is still in the folder after the companies were deleted. With other things in it, zerohead leaves
 * every name that anybody could have given (`crates/cli/src/delete_data.rs`), also when it is its own and
 * has private words in it. So the person has to look, and is told again after a restart of the app.
 */

@Serializable
internal data class LeftNote(val place: String, val home: String, val names: List<String>)

private const val NOTE = "zerohead.left_behind"

/** Null once the person has looked, or nothing is left. */
internal fun keepLeft(settings: SettingsStore, note: LeftNote?) = settings.set(NOTE, note?.let { WireJson.encodeToString(it) })

/** Shows it again while something of it is there and nobody said that they looked. */
internal suspend fun Desk.remindOfLeft() {
    val note = settings.get(NOTE)?.let { runCatching { WireJson.decodeFromString<LeftNote>(it) }.getOrNull() } ?: return
    // Nobody can say it now, as when a disk is not connected. Another start asks again.
    val names = data.computer.stillThere(note.home, note.names) ?: return
    if (names.isEmpty()) return keepLeft(settings, null)
    if (data.removal != null) return
    data.removal = Removal(note.place, bySystem = false, again = true).apply {
        data = true
        result = Removed(note.home, names)
        step = Removal.Step.DONE
    }
}

/** What a system puts into every folder that somebody opened. */
private val OF_THE_SYSTEM = setOf(".DS_Store", ".localized", ".directory", "Thumbs.db", "desktop.ini", "Desktop.ini")

/** What is worth looking at, with zerohead's own first: that is what a person does not expect. */
internal fun toLookAt(names: List<String>): List<String> = names.filter { it !in OF_THE_SYSTEM }.sortedBy { stayedWords(it) == null }

/** "chats: old conversations and their files", and only the name for what this app does not know. */
internal fun stayedLine(name: String): String = stayedWords(name)?.let { "$name: $it" } ?: name

/** What it is when it is zerohead's. A test holds this to the names in `contract/data-names.txt`. */
internal fun stayedWords(name: String): String? = when (name) {
    "chats" -> "old conversations and their files"
    "skills" -> "your own skills"
    "patches" -> "unfinished changes in tasks that came with a saved file"
    "updates" -> "copies from before an update, with chats and tasks of your companies"
    "tmp" -> "half-done work, such as recordings of what you said"
    "logs" -> "what zerohead wrote down about how it ran"
    "voice" -> "the programs that write down what you say"
    "browser" -> "notes about the browser of your agents"
    "app.json" -> "where this app is installed"
    else -> null
}
