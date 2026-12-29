package app.zerohead.mobile.desktop

import app.zerohead.mobile.account.AccountProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a program and gives what it printed with its exit code. Null when it could not be started or took
 * too long. A test gives another one here: the real commands change the computer of whoever runs them.
 */
internal fun interface Commands {
    suspend fun run(command: List<String>, limit: Duration): Printed?

    class Printed(val code: Int, val out: String)

    object Real : Commands {
        /** An AppImage's launcher sets these for the app alone. A program that starts others may not have them. */
        private val ours = listOf("LD_LIBRARY_PATH", "ARGV0", "OWD")

        override suspend fun run(command: List<String>, limit: Duration): Printed? = withContext(Dispatchers.IO) {
            val builder = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
            for (name in ours) builder.environment().remove(name)
            val process = try {
                builder.start()
            } catch (_: IOException) {
                return@withContext null
            }
            val _ = runCatching { process.outputStream.close() }
            val said = CompletableFuture.supplyAsync { process.inputStream.readNBytes(256 * 1024).decodeToString() }
            // An installation that takes too long is not cut short. Only its answer is not waited for.
            if (!runInterruptible { process.waitFor(limit.inWholeMilliseconds, TimeUnit.MILLISECONDS) }) return@withContext null
            runCatching { said.get(5, TimeUnit.SECONDS) }.getOrNull()?.let { Printed(process.exitValue(), it) }
        }
    }
}

/** What `zerohead service … --json` says in its last line (`plan/55-desktop-apps.md` §13). */
@Serializable
internal class ServiceStatus(
    val ok: Boolean,
    val error: String? = null,
    /** `installed`, `not_installed` or `no_manager`. */
    val service: String? = null,
    /** Why there is no manager. */
    val reason: String? = null,
    val git: Git? = null,
    /** The one in the usual folder. */
    val program: Program? = null,
    /** The version that answers at the address. */
    val answers: String? = null,
) {
    @Serializable
    class Program(val version: String? = null)

    @Serializable
    class Git(val found: Boolean = false)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        fun of(printed: Commands.Printed): ServiceStatus? =
            printed.out.lineSequence().map(String::trim).lastOrNull(String::isNotEmpty)?.takeIf { it.startsWith("{") }?.let { runCatching { json.decodeFromString<ServiceStatus>(it) }.getOrNull() }
    }
}

/** The zerohead that is packed with the app, and how this system gets Git. */
class CarriedServer internal constructor(
    private val program: Path,
    private val os: Os,
    private val commands: Commands,
    private val browse: (String) -> Unit,
) : ServerSetUp {
    override suspend fun install(): SetUp {
        val printed = commands.run(listOf(program.toString(), "service", "install", "--from-app", "--json"), 3.minutes)
            ?: throw SetUpFailed("zerohead did not say whether it was set up. Try again.")
        val said = ServiceStatus.of(printed) ?: throw SetUpFailed("zerohead could not be set up. Try again, or install the app again.")
        if (said.service == "no_manager") throw SetUpFailed("This computer has nothing that keeps zerohead running in the background" + (said.reason?.let { ": $it" } ?: ".").let { if (it.endsWith(".")) it else "$it." })
        if (!said.ok || printed.code != 0) throw SetUpFailed(said.error ?: "zerohead could not be set up. Try again.")
        return SetUp(said.git?.found ?: true)
    }

    override suspend fun hasGit(): Boolean = commands.run(listOf(program.toString(), "service", "status", "--json"), 30.seconds)?.let(ServiceStatus::of)?.git?.found == true

    override suspend fun isGone(): Boolean = commands.run(listOf(program.toString(), "service", "status", "--json"), 30.seconds)?.let(ServiceStatus::of)
        ?.let { it.ok && it.service == "not_installed" && it.program == null && it.answers == null } == true

    override val gitWords = "Install the package named “git” with your software app."

    /** Every Linux has another way, so there the page only names the package. */
    override val installGit: (suspend () -> String?)? = when (os) {
        Os.WINDOWS -> ::gitForWindows
        Os.MAC -> ::gitForMac
        Os.LINUX -> null
    }

    /** For this user only, so that Windows asks for no administrator. */
    private suspend fun gitForWindows(): String? {
        val done = commands.run(
            listOf("winget.exe", "install", "--id", "Git.Git", "--exact", "--source", "winget", "--scope", "user", "--silent", "--accept-package-agreements", "--accept-source-agreements", "--disable-interactivity"),
            15.minutes,
        )
        if (done?.code == 0) return null
        browse("https://git-scm.com/downloads/win")
        return "Windows could not install Git by itself. Git’s website is open in your browser. Install it from there. This page goes on by itself."
    }

    /** Apple's own installer, which asks the person itself. */
    private suspend fun gitForMac(): String {
        commands.run(listOf("/usr/bin/xcode-select", "--install"), 1.minutes)
        return "Apple’s installer is open. Press Install there. It takes some minutes, and this page goes on by itself."
    }

    companion object {
        /** Null in a run from source, where nothing is packed. */
        fun find(): CarriedServer? = DesktopHelpers.find("zerohead")?.let { CarriedServer(it, Os.now, Commands.Real, ::openInBrowser) }
    }
}

/** Opens [address] in the person's own browser. Fails in words when there is none. */
internal fun openInBrowser(address: String) {
    val opened = runCatching { Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE) && Desktop.getDesktop().browse(URI(address)).let { true } }.getOrDefault(false)
    // Java knows only some of the desktops of Linux.
    if (!opened && (Os.now != Os.LINUX || runCatching { ProcessBuilder("xdg-open", address).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.isFailure)) {
        throw AccountProblem("This computer opened no browser.")
    }
}
