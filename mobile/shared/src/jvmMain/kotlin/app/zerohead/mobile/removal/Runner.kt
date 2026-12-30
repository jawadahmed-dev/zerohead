package app.zerohead.mobile.removal

import app.zerohead.mobile.desktop.MacTrial

import app.zerohead.mobile.screens.data.RemoveFailed
import app.zerohead.mobile.screens.data.Removed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/** What a program said, and its exit code. */
internal class Said(val code: Int, val out: String)

/**
 * Runs zerohead's own program. Null when it could not be started, or took too long. A test gives
 * another one here: the real commands remove the service of whoever runs them.
 */
internal fun interface Runner {
    suspend fun run(command: List<String>, limit: Duration): Said?

    object Real : Runner {
        /** An AppImage's launcher sets these for the app alone. A program that starts others may not have them. */
        internal val ours = listOf("LD_LIBRARY_PATH", "ARGV0", "OWD")

        override suspend fun run(command: List<String>, limit: Duration): Said? = withContext(Dispatchers.IO) {
            val builder = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
            MacTrial.here?.prepare(builder)
            for (name in ours) builder.environment().remove(name)
            val process = try {
                builder.start()
            } catch (_: IOException) {
                return@withContext null
            }
            val _ = runCatching { process.outputStream.close() }
            val said = CompletableFuture.supplyAsync { process.inputStream.readNBytes(256 * 1024).decodeToString() }
            // One that takes too long is not cut short: it goes on, and only its answer is not waited for.
            if (!runInterruptible { process.waitFor(limit.inWholeMilliseconds, TimeUnit.MILLISECONDS) }) return@withContext null
            runCatching { said.get(5, TimeUnit.SECONDS) }.getOrNull()?.let { Said(process.exitValue(), it) }
        }
    }
}

@Serializable
internal class ServiceAnswer(val ok: Boolean, val error: String? = null, val home: String? = null, val left: List<String> = emptyList()) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** The last line is the answer (`crates/cli/src/app.rs`). Null for anything else. */
        fun of(said: Said): ServiceAnswer? =
            said.out.lineSequence().map(String::trim).lastOrNull(String::isNotEmpty)?.takeIf { it.startsWith("{") }?.let { runCatching { json.decodeFromString<ServiceAnswer>(it) }.getOrNull() }
    }
}

/** zerohead's program with these words, for this system or for one in Linux on Windows. */
internal class Service(private val program: List<String>, private val wsl: String?, private val runner: Runner) {
    /** Where the data is, as the program itself has it. */
    suspend fun home(limit: Duration): String? = runner.run(command("service", "status", "--json"), limit)?.let(ServiceAnswer::of)?.takeIf { it.ok }?.home

    /**
     * With [data] the companies too, and only those in [home], the folder that the person was shown: the
     * program refuses when its service uses another one. An older program does not know the word for it,
     * refuses the whole command and has removed nothing.
     */
    suspend fun uninstall(data: Boolean, home: String?, limit: Duration): Removed {
        val folder = home?.takeIf { wsl == null || PLAIN.matches(it) }
        if (data && home == null) throw RemoveFailed("zerohead did not say in which folder your companies are, so nothing was removed. Try again.")
        if (data && folder == null) throw RemoveFailed("The folder $home has a name that this app cannot pass on to Linux, so nothing was removed. Remove zerohead without deleting your companies, and then delete that folder yourself.")
        val words = listOfNotNull("service", "uninstall", "--from-app", "--delete-data".takeIf { data }, "--json") + folder?.let { listOf("--home", it) }.orEmpty()
        val said = runner.run(command(*words.toTypedArray()), limit)
            ?: throw RemoveFailed("zerohead did not say whether it was removed. Look whether it still runs, and try again.")
        val answer = ServiceAnswer.of(said)
        return when {
            answer?.ok == true && said.code == 0 -> Removed(answer.home, answer.left)
            answer?.error != null -> throw RemoveFailed(answer.error)
            data && said.code == USAGE -> throw RemoveFailed("This zerohead cannot delete your companies yet, so nothing was removed. Update it, or remove it without deleting them.")
            else -> throw RemoveFailed("zerohead could not be removed. Try again.")
        }
    }

    private fun command(vararg words: String): List<String> {
        if (wsl == null) return program + words
        val said = words.joinToString(" ")
        // No quotes and no dollar sign: both are read once more on the way through wsl.exe.
        return listOf("wsl.exe", "-d", wsl, "-e", "sh", "-lc", "command -v zerohead >/dev/null 2>&1 && exec zerohead $said; exec ~/.local/bin/zerohead $said")
    }

    companion object {
        /** What a program ends with that does not know a word of its command. */
        private const val USAGE = 2

        /** What a shell takes as it stands, without quotes. */
        private val PLAIN = Regex("""/[\w/.@+-]*""")

        /** The first of these that is there. */
        fun program(vararg places: Path?): Path? = places.firstOrNull { it != null && Files.isRegularFile(it) }
    }
}
