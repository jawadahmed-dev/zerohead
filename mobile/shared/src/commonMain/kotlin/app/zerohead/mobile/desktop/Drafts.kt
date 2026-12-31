package app.zerohead.mobile.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.platform.SettingsStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A file of a message that is not sent yet. What is in it lies in [WaitingFiles]. */
@Serializable
internal data class WaitingFile(val id: String, val name: String, val mime: String, val bytes: Long)

/** Where the files of messages wait that were not sent, so that they are there after a restart. */
internal interface WaitingFiles {
    suspend fun put(file: PhoneFile): WaitingFile

    /** Null when it is gone. */
    suspend fun get(file: WaitingFile): PhoneFile?

    suspend fun drop(file: WaitingFile)

    /** All of them, for a sign-out. */
    suspend fun clear()
}

/** As long as the app runs. */
internal class InMemory : WaitingFiles {
    private val files = mutableMapOf<String, PhoneFile>()

    override suspend fun put(file: PhoneFile) = WaitingFile(newKey(), file.name, file.mime, file.bytes.size.toLong()).also { files[it.id] = file }
    override suspend fun get(file: WaitingFile) = files[file.id]
    override suspend fun drop(file: WaitingFile) {
        files -= file.id
    }
    override suspend fun clear() = files.clear()
}

/** What was written and not sent, by the chat or task it is in: words, a quote and files. It is still there after a restart. */
internal class Drafts(private val settings: SettingsStore) {
    /** Goes up when a draft comes or goes, and not with every letter. */
    private var changes by mutableIntStateOf(0)

    fun get(key: String): String = settings.get(TEXT + key).orEmpty()

    fun set(key: String, text: String) = write(key) { settings.set(TEXT + key, text.takeIf { it.isNotBlank() }) }

    /** A field of a form that has saved words. Empty when they were taken away, and null when nothing was changed. */
    fun changed(key: String): String? = settings.get(TEXT + key)

    fun setChanged(key: String, text: String?) = write(key) { settings.set(TEXT + key, text) }

    fun quote(key: String): Quoted? = read(QUOTE + key)

    fun setQuote(key: String, quote: Quoted?) = write(key) { settings.set(QUOTE + key, quote?.let { json.encodeToString(it) }) }

    fun files(key: String): List<WaitingFile> = read<List<WaitingFile>>(FILES + key).orEmpty()

    fun setFiles(key: String, files: List<WaitingFile>) = write(key) { settings.set(FILES + key, if (files.isEmpty()) null else json.encodeToString(files)) }

    /** Something waits here to be sent. State of Compose. */
    fun holds(key: String): Boolean {
        changes
        return there(key)
    }

    private fun there(key: String) = listOf(TEXT, QUOTE, FILES).any { settings.get(it + key) != null }

    private fun write(key: String, how: () -> Unit) {
        val before = there(key)
        how()
        if (there(key) != before) changes++
    }

    private inline fun <reified T> read(name: String): T? = settings.get(name)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        const val TEXT = "zerohead.draft."
        const val QUOTE = "zerohead.draft_quote."
        const val FILES = "zerohead.draft_files."
        val json = Json { ignoreUnknownKeys = true }
    }
}
