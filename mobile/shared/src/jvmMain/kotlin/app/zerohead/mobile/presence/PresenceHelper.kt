package app.zerohead.mobile.presence

import app.zerohead.mobile.platform.SigningRefused
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The program `zerohead-presence` (`crates/presence/README.md` has its protocol). It is started for one
 * call and ended after it, so nothing it unlocked stays in memory.
 *
 * [command] is the program and its arguments, or null when it is not there. No secret is ever in it.
 */
class PresenceHelper(
    private val command: List<String>?,
    /** For answers that need nobody. */
    private val quick: Duration = 20.seconds,
    /** For a password that is being checked, which takes about a second on a good computer. */
    private val checking: Duration = 2.minutes,
    /** For the system's own question. */
    private val person: Duration = 10.minutes,
) {
    constructor(program: Path?) : this(program?.let { listOf(it.toString()) })

    @Serializable
    internal class Answer(
        val id: Long? = null,
        val need: String? = null,
        val outcome: String? = null,
        val detail: String? = null,
        @SerialName("wait_seconds") val waitSeconds: Long? = null,
        val ways: List<String> = emptyList(),
        val key: Key? = null,
        @SerialName("public_key") val publicKey: String? = null,
        val signatures: List<String> = emptyList(),
    )

    @Serializable
    internal class Key(
        @SerialName("public_key") val publicKey: String? = null,
        val way: String? = null,
        val problem: String? = null,
    )

    /** Starts the program for [block] and ends it afterwards, also when the coroutine is cancelled. */
    internal suspend fun <T> use(block: suspend Talk.() -> T): T {
        val process = try {
            ProcessBuilder(command ?: throw missing()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) {
            throw missing()
        }
        try {
            return Talk(process).block()
        } finally {
            // Everything it had to write is written before it answers.
            process.destroyForcibly()
        }
    }

    internal inner class Talk(private val process: Process) {
        private var last = 0L

        /** Asks for [name]. [asksPerson]: the system puts its own question on the screen. */
        suspend fun request(name: String, asksPerson: Boolean, vararg fields: Pair<String, kotlinx.serialization.json.JsonElement?>): Answer {
            last++
            val all = mapOf("id" to JsonPrimitive(last), "command" to JsonPrimitive(name)) + fields.mapNotNull { (key, value) -> value?.let { key to it } }
            return exchange(JsonObject(all).toString().encodeToByteArray(), if (asksPerson) person else quick, asksPerson)
        }

        /** The line that follows when the program needs a password. [password] is wiped. */
        suspend fun password(password: ByteArray): Answer = try {
            exchange(password, checking, asksPerson = false)
        } finally {
            password.fill(0)
        }

        private suspend fun exchange(line: ByteArray, within: Duration, asksPerson: Boolean): Answer {
            val said = withTimeoutOrNull(within) {
                suspendCancellableCoroutine { waiting: CancellableContinuation<ByteArray?> ->
                    // Neither a pipe nor its reader can be interrupted. Ending the program ends both, and
                    // takes the system's question away.
                    waiting.invokeOnCancellation { process.destroyForcibly() }
                    Dispatchers.IO.asExecutor().execute {
                        waiting.resume(
                            try {
                                // Without a buffer in between, which would keep a password.
                                process.outputStream.run {
                                    write(line)
                                    write('\n'.code)
                                    flush()
                                }
                                readLine()
                            } catch (_: IOException) {
                                null
                            },
                        )
                    }
                } ?: ByteArray(0)
            } ?: throw if (asksPerson) SigningRefused.saidNo() else broken()
            val answer = try {
                json.decodeFromString<Answer>(said.decodeToString(throwOnInvalidSequence = true))
            } catch (_: IllegalArgumentException) {
                throw broken()
            } catch (_: CharacterCodingException) {
                throw broken()
            }
            if (answer.id != last || (answer.need == null) == (answer.outcome == null)) throw broken()
            return answer
        }

        private fun readLine(): ByteArray? {
            val line = ByteArrayOutputStream()
            while (line.size() <= MAX_ANSWER) {
                when (val byte = process.inputStream.read()) {
                    -1 -> return null
                    '\n'.code -> return line.toByteArray()
                    else -> line.write(byte)
                }
            }
            return null
        }
    }

    companion object {
        private const val MAX_ANSWER = 64 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        private fun missing() = SigningRefused.failed("A part of zerohead that asks whether it is you is missing. Install zerohead again.")

        internal fun broken() = SigningRefused.failed("zerohead could not check that it is you. Try again, and install zerohead again if it stays like this.")

        /** The program where the installers put it: in the app's folder of resources, or beside the app itself. */
        fun besideTheApp(): PresenceHelper {
            val name = if (System.getProperty("os.name").startsWith("Windows")) "zerohead-presence.exe" else "zerohead-presence"
            val app = ProcessHandle.current().info().command().orElse(null)?.let { Path.of(it).parent }
            val folders = listOfNotNull(System.getProperty("compose.application.resources.dir")?.let { Path.of(it) }, app)
            return PresenceHelper(folders.map { it.resolve(name) }.firstOrNull { Files.isRegularFile(it) })
        }
    }
}
