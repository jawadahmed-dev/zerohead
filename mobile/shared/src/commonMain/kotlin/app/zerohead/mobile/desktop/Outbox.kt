package app.zerohead.mobile.desktop

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.words
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.LostError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The message an answer is about. */
@Serializable
internal data class Quoted(val seq: Long, val text: String)

/** A message of the owner on its way to the computer. */
@Serializable
internal data class Outgoing(
    /** Made once. The computer writes a message with the same key only once. */
    val key: String,
    /** The conversation, as `Here.key` names it. */
    val chat: String,
    val company: String,
    val task: String,
    val generation: Long,
    val body: String,
    val at: Long,
    /** The last entry when it was written: its own comes after this one. */
    val after: Long,
    val quote: Quoted? = null,
    val files: List<WaitingFile> = emptyList(),
    /** Its files on the computer. They belong to the message as its words do, so a repeat names the same. */
    val uploads: List<String>? = null,
    val state: OutState = OutState.SENDING,
    val error: String? = null,
    val seq: Long? = null,
    /** The computer said no, so nothing of it was written. */
    val refused: Boolean = false,
    /** It goes to a task, whose messages have no key. */
    val comment: Boolean = false,
    /** How many messages with the same words were in the task before this one. One more says that it arrived. */
    val same: Int = 0,
    /** The task is over, and goes on with this message. */
    val reopen: Boolean = false,
    /** It may be in the task already. */
    val tried: Boolean = false,
    /** The owner wants it sent once more when it did not arrive. */
    val again: Boolean = false,
)

@Serializable
internal enum class OutState {
    @SerialName("sending") SENDING, @SerialName("offline") OFFLINE, @SerialName("failed") FAILED, @SerialName("sent") SENT,
}

/** What the outbox needs of an open computer. */
internal interface OutPorts {
    val connected: Boolean

    /** Gives the place of the message in the chat, when the computer says it. */
    suspend fun send(message: Outgoing, uploads: List<String>): Long?

    suspend fun stage(message: Outgoing, file: PhoneFile, progress: (Int) -> Unit): String

    suspend fun unstage(message: Outgoing, upload: String)

    /** Whether a message to a task is in it. */
    suspend fun arrived(message: Outgoing): Boolean = false
}

/** How often a message is sent again by itself while the connection says that it is there. */
private const val TRIES = 3

private const val LOST = "zerohead did not answer. It may have arrived, and sending it again does not write it twice."
private const val MISSING = "This did not arrive. Send it again if you still want it."
private const val LEFT = "This may not have been sent. Sending it again does not write it twice."

/**
 * The owner's messages on their way to one computer, as `lib/botChats/outbox.ts` of the web app. A
 * message is on the screen from the press on and goes on when its chat is left. It keeps its key and
 * its files for its whole life, also after a restart, so none is written twice: the computer looks at
 * the key before anything else. What was on its way when the app ended waits for the owner's press.
 */
@Stable
internal class Outbox(
    private val settings: SettingsStore,
    private val place: String,
    private val waiting: WaitingFiles,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    var messages by mutableStateOf(restore())
        private set

    /** How much of the files of a message is on the computer, by its key. */
    var percent by mutableStateOf(emptyMap<String, Int>())
        private set
    private var ports: OutPorts? = null
    private val busy = mutableSetOf<String>()
    private val tries = mutableMapOf<String, Int>()
    private val uploading = mutableMapOf<String, Job>()

    /** The computer was opened, also again: what waited goes on over the new connection. */
    fun use(next: OutPorts) {
        ports = next
    }

    /** A message is on its way, and a restart now would leave open whether it arrived. */
    val sends: Boolean get() = messages.any { it.state == OutState.SENDING }

    fun of(chat: String): List<Outgoing> = messages.filter { it.chat == chat }

    fun add(message: Outgoing) {
        change(messages + message.copy(state = begin()))
        run(message.chat)
    }

    /** The connection is back. */
    fun resume() {
        if (messages.none { it.state == OutState.OFFLINE }) return
        tries.clear()
        change(messages.map { if (it.state == OutState.OFFLINE) it.copy(state = OutState.SENDING) else it })
        messages.map { it.chat }.distinct().forEach(::run)
    }

    fun sendAgain(key: String) {
        tries -= key
        val message = messages.firstOrNull { it.key == key && it.state == OutState.FAILED } ?: return
        patch(key) { it.copy(state = begin(), error = null, refused = false, again = true) }
        run(message.chat)
    }

    /** Takes one out to change it. Its files are the caller's then. */
    fun take(key: String): Outgoing? {
        val message = messages.firstOrNull { it.key == key && it.state == OutState.FAILED } ?: return null
        change(messages - message)
        message.uploads?.let { giveBack(message, it) }
        return message
    }

    /** Stops the files of a message that is on its way. */
    fun cancelUpload(key: String) {
        uploading[key]?.cancel()
    }

    /** What is among the [entries] of a chat now is no longer on its way. */
    fun settle(chat: String, generation: Long, entries: List<BotEntry>) {
        val taken = mutableSetOf<Long>()
        val here = of(chat).filter { message ->
            val found = entries.firstOrNull { it.seq !in taken && message.isIn(it) }
            found?.let { taken += it.seq }
            // One that is being sent is told by its own answer. A cleared chat shows none of the old ones.
            message.state != OutState.SENDING && (found != null || (message.state == OutState.SENT && message.generation != generation))
        }
        if (here.isEmpty()) return
        change(messages - here.toSet())
        for (message in here) forget(message.files)
    }

    /** The same for a task, whose messages have no number. */
    fun settle(chat: String, comments: List<TaskComment>) {
        val mine = comments.filter { it.author == "user" }
        val here = of(chat).filter { message ->
            message.state != OutState.SENDING && message.tried &&
                (mine.count { it.body.trim() == message.body.trim() } > message.same || message.seq != null && comments.any { it.createdAt == message.seq })
        }
        if (here.isEmpty()) return
        change(messages - here.toSet())
        for (message in here) forget(message.files)
    }

    private fun Outgoing.isIn(entry: BotEntry) =
        if (seq != null) entry.seq == seq else entry.kind == "owner" && entry.seq > after && entry.text.orEmpty().trim() == body.trim()

    private fun begin() = if (ports?.connected == true) OutState.SENDING else OutState.OFFLINE

    /** One after the other, so they arrive in the order they were written. */
    private fun run(chat: String) {
        if (!busy.add(chat)) return
        val _ = scope.launch {
            try {
                while (true) deliver(next(chat) ?: break)
            } finally {
                busy -= chat
            }
        }
    }

    private fun next(chat: String): Outgoing? {
        if (ports?.connected == true) return messages.firstOrNull { it.chat == chat && it.state == OutState.SENDING }
        change(messages.map { if (it.chat == chat && it.state == OutState.SENDING) it.copy(state = OutState.OFFLINE) else it })
        return null
    }

    private suspend fun deliver(message: Outgoing) {
        val to = ports ?: return
        val key = message.key
        var sent = false
        try {
            // A task writes the same words twice when they come twice, so it is looked at first.
            if (message.comment && message.tried) {
                if (to.arrived(message)) return done(message, null)
                if (!message.again) return patch(key) { it.copy(state = OutState.FAILED, error = MISSING) }
            }
            if (message.comment) patch(key) { it.copy(tried = true, again = false) }
            val known = message.uploads
            val seq = try {
                val uploads = known ?: bring(to, message)
                sent = true
                to.send(message, uploads)
            } catch (no: ApiError) {
                // Files wait on the computer for a quarter of an hour. It looks for the key before it
                // looks for them, so this no also says that the message never arrived.
                if (known.isNullOrEmpty() || message.files.isEmpty() || no.code != "invalid") throw no
                to.send(message, bring(to, message))
            }
            done(message, seq)
        } catch (stopped: UploadStopped) {
            no(key, "You cancelled the upload.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            if (problem is LostError || (problem is ApiError && problem.code == "internal")) {
                if (!sent && !message.tried || sent && problem is LostError && !problem.mayBeSaved) patch(key) { it.copy(tried = false) }
                lost(key)
            }
            else {
                messages.firstOrNull { it.key == key }?.uploads?.let { giveBack(message, it) }
                no(key, problem.words("It could not be sent."))
            }
        }
    }

    private fun done(message: Outgoing, seq: Long?) {
        tries -= message.key
        patch(message.key) { it.copy(state = OutState.SENT, seq = seq, error = null) }
        forget(message.files)
    }

    /** The answer never came. The message may be there, and its key finds out. */
    private fun lost(key: String) {
        val count = (tries[key] ?: 0) + 1
        tries[key] = count
        if (ports?.connected == true && count >= TRIES) patch(key) { it.copy(state = OutState.FAILED, error = LOST) }
    }

    private fun no(key: String, why: String) {
        tries -= key
        patch(key) { it.copy(state = OutState.FAILED, error = why, refused = true, uploads = null, tried = false) }
    }

    private class UploadStopped : Exception()

    /** Its files go to the computer, and are noted before the message is sent with them. */
    private suspend fun bring(to: OutPorts, message: Outgoing): List<String> {
        if (message.files.isEmpty()) return emptyList()
        val ids = mutableListOf<String>()
        val whole = message.files.sumOf { it.bytes }.coerceAtLeast(1)
        var before = 0L
        var problem: Exception? = null
        val job = scope.launch {
            try {
                for (file in message.files) {
                    val source = waiting.get(file) ?: error("${file.name} is not on this computer any more. Add it again.")
                    ids += to.stage(message, source) { part -> percent = percent + (message.key to ((before + file.bytes * part / 100) * 100 / whole).toInt()) }
                    before += file.bytes
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                problem = error
            }
        }
        uploading[message.key] = job
        try {
            job.join()
        } finally {
            uploading -= message.key
            percent = percent - message.key
        }
        val why = problem ?: if (job.isCancelled) UploadStopped() else null
        if (why != null) {
            giveBack(message, ids)
            throw why
        }
        patch(message.key) { it.copy(uploads = ids) }
        return ids
    }

    private fun giveBack(message: Outgoing, uploads: List<String>) {
        val to = ports ?: return
        if (uploads.isNotEmpty()) scope.launch { uploads.forEach { to.unstage(message, it) } }
    }

    /** Who wrote them signed out. One that the computer has already stays there. */
    fun forgetAll() {
        uploading.values.toList().forEach { it.cancel() }
        tries.clear()
        change(emptyList())
    }

    private fun forget(files: List<WaitingFile>) {
        if (files.isNotEmpty()) scope.launch { files.forEach { waiting.drop(it) } }
    }

    private fun patch(key: String, how: (Outgoing) -> Outgoing) = change(messages.map { if (it.key == key) how(it) else it })

    private fun change(next: List<Outgoing>) {
        if (next == messages) return
        messages = next
        val open = next.filter { it.state != OutState.SENT }
        settings.set(NAME + place, if (open.isEmpty()) null else json.encodeToString(open))
    }

    private fun restore(): List<Outgoing> = settings.get(NAME + place)?.let { runCatching { json.decodeFromString<List<Outgoing>>(it) }.getOrNull() }.orEmpty()
        // Never by itself: the owner may not want it any more. A reason he saw already stays.
        .map { it.copy(state = OutState.FAILED, error = it.error ?: LEFT, refused = false) }

    private companion object {
        const val NAME = "zerohead.outbox."
        val json = Json { ignoreUnknownKeys = true }
    }
}
