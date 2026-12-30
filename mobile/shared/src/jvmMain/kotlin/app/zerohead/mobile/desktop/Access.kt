package app.zerohead.mobile.desktop

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How to reach the zerohead that runs for this user (`<data dir>/access.json`, `plan/61-build-plan.md` §2). */
@Serializable
class Access(
    val version: Int,
    val url: String,
    val token: String,
    @SerialName("server_id") val serverId: String? = null,
    val pid: Long? = null,
    /** With this the server proves that it wrote the file. One from before that has none, and is told nothing. */
    @SerialName("proof_key") val proofKey: String? = null,
) {
    /** Where the socket is. Null when it is not on this computer, because the token goes nowhere else. */
    internal val socket: String?
        get() {
            val at = runCatching { URI(url) }.getOrNull() ?: return null
            val host = at.host?.trim('[', ']')?.lowercase()
            if (at.scheme != "http" || host !in setOf("127.0.0.1", "localhost", "::1") || at.port !in 1..65535 || at.userInfo != null) return null
            return "ws://${at.rawAuthority}/ws"
        }

    /**
     * Whether [proof] is what the server that wrote this file answers to [nonce]. Any program can take the
     * address of one that was killed, so nothing is sent there before this holds.
     */
    internal fun isProof(nonce: String, proof: String): Boolean {
        val key = proofKey?.takeIf { it.isNotBlank() } ?: return false
        val right = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.encodeToByteArray(), "HmacSHA256")) }.doFinal("zerohead-access-v1\n$url\n$nonce".encodeToByteArray())
        return MessageDigest.isEqual(right.toHexString().encodeToByteArray(), proof.encodeToByteArray())
    }

    // It holds the token, so it never says what is in it.
    override fun toString() = "Access($url)"

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when [text] is anything else, such as the words of a program that has no such command. */
        fun of(text: String): Access? {
            val from = text.indexOf('{')
            val to = text.lastIndexOf('}')
            if (from < 0 || to < from) return null
            return runCatching { json.decodeFromString<Access>(text.substring(from, to + 1)) }.getOrNull()?.takeIf { it.version == 1 && it.token.isNotBlank() }
        }
    }
}

/** Where an [Access] comes from. Null means that zerohead is not running there. */
internal fun interface AccessSource {
    suspend fun read(): Access?
}

/** The file in the data folder of this user. */
internal class FileAccess(private val folder: Path) : AccessSource {
    override suspend fun read(): Access? = withContext(Dispatchers.IO) {
        // It is small. Anything larger is not it.
        runCatching { folder.resolve("access.json").takeIf { Files.size(it) < 64 * 1024 }?.let { Access.of(Files.readString(it)) } }.getOrNull()
    }
}

/** The folder where zerohead keeps its data, by the same rule as `crates/cli`. */
internal fun dataFolder(env: (String) -> String? = System::getenv, os: Os = Os.now, home: Path = Path.of(System.getProperty("user.home"))): Path? {
    MacTrial.here?.let { it.checkFolders(); return it.data }
    env("ZEROHEAD_HOME")?.takeIf { it.isNotBlank() }?.let { return Path.of(it) }
    return when (os) {
        Os.WINDOWS -> env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it, "zerohead") }
        Os.MAC -> home.resolve("Library/Application Support/zerohead")
        Os.LINUX -> (env("XDG_DATA_HOME")?.takeIf { it.startsWith("/") }?.let(Path::of) ?: home.resolve(".local/share")).resolve("zerohead")
    }
}

enum class Os {
    WINDOWS, MAC, LINUX;

    companion object {
        val now: Os = System.getProperty("os.name").lowercase().let { if (it.startsWith("windows")) WINDOWS else if (it.startsWith("mac")) MAC else LINUX }
    }
}

/** Runs a program without a window and gives what it printed. Null when it is not there or takes too long. */
internal fun interface Programs {
    suspend fun run(command: List<String>): ByteArray?

    object Real : Programs {
        override suspend fun run(command: List<String>): ByteArray? = withContext(Dispatchers.IO) {
            val process = runCatching {
                ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).redirectInput(ProcessBuilder.Redirect.PIPE).start()
            }.getOrNull() ?: return@withContext null
            try {
                process.outputStream.close()
                withTimeoutOrNull(20.seconds) { runInterruptible { process.inputStream.readNBytes(256 * 1024).also { process.waitFor() } } }
            } catch (_: java.io.IOException) {
                null
            } finally {
                process.destroyForcibly()
            }
        }
    }
}

/** Only the portable package asks the program chosen by scripts/trial.sh. No login shell or PATH. */
internal class WslTrial private constructor(val distribution: String, private val program: String, private val home: String) {
    fun ask(args: List<String>) = listOf("wsl.exe", "-d", distribution, "-e", program, "--home", home) + args

    companion object {
        fun from(portable: Boolean, env: (String) -> String?): WslTrial? {
            if (!portable) return null
            fun path(name: String) = env(name)?.takeIf { value ->
                Regex("/[a-zA-Z0-9/._-]+").matches(value) && value.drop(1).split('/').none { it in listOf("", ".", "..") }
            }
            val name = env("ZEROHEAD_TRIAL_DISTRO")?.takeIf { it.isNotBlank() } ?: return null
            val program = path("ZEROHEAD_TRIAL_PROGRAM") ?: return null
            val home = path("ZEROHEAD_HOME") ?: return null
            if (program.endsWith("/.local/bin/zerohead") || home.endsWith("/.local/share/zerohead")) return null
            return WslTrial(name, program, home)
        }

        val here by lazy { from(DesktopProduct.portable, System::getenv) }
    }
}

/**
 * zerohead inside one Linux on Windows. Windows reaches its port as if it were its own, so only the
 * token has to be asked for, with the program that is in there.
 */
internal class WslAccess(private val distribution: String, private val programs: Programs, private val trial: WslTrial? = WslTrial.here) : AccessSource {
    private var asked: TimeSource.Monotonic.ValueTimeMark? = null

    override suspend fun read(): Access? {
        // Each question starts a program, so not more often than this.
        asked?.let { val since = it.elapsedNow(); if (since < PAUSE) delay(PAUSE - since) }
        asked = TimeSource.Monotonic.markNow()
        val command = trial?.ask(listOf("access", "--json")) ?: listOf("wsl.exe", "-d", distribution, "-e", "sh", "-lc", ASK)
        return programs.run(command)?.let { Access.of(it.decodeToString()) }?.takeIf {
            trial == null || (it.socket != null && URI(it.url).port != 4747)
        }
    }

    companion object {
        private val PAUSE = 3.seconds

        // No quotes and no dollar sign: both are read once more on the way through wsl.exe.
        private const val ASK = "zerohead access --json 2>/dev/null || ~/.local/bin/zerohead access --json 2>/dev/null"

        private const val VERSION = "zerohead --version 2>/dev/null || ~/.local/bin/zerohead --version 2>/dev/null"

        /** Which zerohead is in there. One from before accounts has no way to ask for the token. */
        suspend fun version(distribution: String, programs: Programs, trial: WslTrial? = WslTrial.here): String? =
            programs.run(trial?.ask(listOf("--version")) ?: listOf("wsl.exe", "-d", distribution, "-e", "sh", "-lc", VERSION))?.decodeToString()?.lines()?.map(String::trim)?.lastOrNull { it.startsWith("zerohead ") }?.substringAfter(' ')

        /** The names of the distributions, from `wsl.exe -l -q`, which writes UTF-16 unless it is told otherwise. */
        fun names(output: ByteArray): List<String> {
            val text = if (output.contains(0)) output.toString(Charsets.UTF_16LE) else output.decodeToString()
            return text.lines().map { line -> line.filterNot { it == '\u0000' || it == '\uFEFF' }.trim() }
                // Docker keeps two of its own, in which nobody installs anything.
                .filter { it.isNotEmpty() && !it.startsWith("docker-desktop") }.distinct()
        }

        suspend fun running(programs: Programs): List<String> = programs.run(listOf("wsl.exe", "-l", "-q", "--running"))?.let(::names).orEmpty()

        suspend fun all(programs: Programs): List<String> = programs.run(listOf("wsl.exe", "-l", "-q"))?.let(::names).orEmpty()
    }
}
