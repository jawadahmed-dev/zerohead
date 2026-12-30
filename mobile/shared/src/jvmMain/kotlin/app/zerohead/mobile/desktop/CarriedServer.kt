package app.zerohead.mobile.desktop

import app.zerohead.mobile.account.AccountProblem
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Runs a program and gives what it printed with its exit code. Null when it could not be started or took
 * too long. A test gives another one here: the real commands change the computer of whoever runs them.
 */
internal fun interface Commands {
    suspend fun run(command: List<String>, limit: Duration): Printed?

    /** Tells [line] each line as it comes, for as long as the program runs. The answer has what it said as its errors. */
    suspend fun follow(command: List<String>, line: (String) -> Unit): Printed? = run(command, Duration.INFINITE)?.also { it.out.lines().forEach(line) }

    class Printed(val code: Int, val out: String, val errors: String = "")

    object Real : Commands {
        /** An AppImage's launcher sets these for the app alone. A program that starts others may not have them. */
        private val ours = listOf("LD_LIBRARY_PATH", "ARGV0", "OWD")

        private fun start(command: List<String>, errors: ProcessBuilder.Redirect): Process? {
            val builder = ProcessBuilder(command).redirectError(errors)
            MacTrial.here?.prepare(builder)
            for (name in ours) builder.environment().remove(name)
            return try {
                builder.start().also { process -> val _ = runCatching { process.outputStream.close() } }
            } catch (_: IOException) {
                null
            }
        }

        override suspend fun follow(command: List<String>, line: (String) -> Unit): Printed? {
            val process = withContext(Dispatchers.IO) { start(command, ProcessBuilder.Redirect.PIPE) } ?: return null
            val lines = Channel<String>(Channel.UNLIMITED)
            // It can take hours, so neither holds a thread that others need.
            val _ = thread(isDaemon = true) {
                val _ = runCatching { process.inputStream.bufferedReader().forEachLine { val _ = lines.trySend(it) } }
                val _ = lines.close()
            }
            val errors = CompletableFuture<String>()
            val _ = thread(isDaemon = true) { val _ = errors.complete(runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("")) }
            try {
                for (one in lines) line(one)
                return Printed(process.onExit().await().exitValue(), "", errors.await())
            } finally {
                process.destroy()
            }
        }

        override suspend fun run(command: List<String>, limit: Duration): Printed? = withContext(Dispatchers.IO) {
            val process = start(command, ProcessBuilder.Redirect.DISCARD) ?: return@withContext null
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
    /** Of the program that was asked. */
    val version: String? = null,
    /** Whether the service runs. */
    val running: Boolean = false,
    /** What answers is this service's own process. */
    val ours: Boolean = false,
    /** The version that answers. */
    val answers: String? = null,
    val address: String? = null,
    val home: String? = null,
    /** In the usual folder. */
    val program: Program? = null,
    /** What the service runs. */
    val runs: Program? = null,
) {
    @Serializable
    class Program(val path: String, val version: String)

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
    private val programs: Programs = Programs.Real,
    private val browse: (String) -> Unit,
) : ServerSetUp {
    private suspend fun status() = if (DesktopProduct.portable && !DesktopProduct.macTrial) null else commands.run(listOf(program.toString(), "service", "status", "--json"), 30.seconds)?.let(ServiceStatus::of)

    override suspend fun look(): Already? {
        if (DesktopProduct.macTrial) return Already.Stopped(false).takeIf { status()?.service == "installed" }
        if (DesktopProduct.portable) return WslTrial.here?.let { inLinux(null, listOf(it.distribution)) }
        val said = status()?.takeIf { it.ok } ?: return null
        val mine = said.version ?: return null
        val old = said.answers?.takeIf { isOlder(it, mine) }
        // One that runs and does not answer yet can be the old one too.
        val runs = (said.runs ?: said.program).takeIf { said.service == "installed" }
        if (runs != null && said.running && (said.ours || said.answers == null)) {
            val version = old ?: runs.version.takeIf { isOlder(it, mine) } ?: return null
            return Already.Older(version, runs.path, said.home.orEmpty(), said.address.orEmpty())
        }
        if (said.answers == null && said.service == "installed" && !said.running) return Already.Stopped(older = runs?.let { isOlder(it.version, mine) } == true)
        // Windows reaches what runs in there at the same address.
        if (os == Os.WINDOWS) inLinux(said, WslAccess.all(programs))?.let { return it }
        return old?.let { Already.ByHand(it) }
    }

    private suspend fun inLinux(said: ServiceStatus?, names: List<String>): Already.InLinux? {
        for (name in names) {
            val version = WslAccess.version(name, programs) ?: continue
            return Already.InLinux(name, version, said?.version?.let { isOlder(version, it) } == true, said?.address?.takeIf { said.answers == version })
        }
        return null
    }

    /**
     * Its own program asks its own server, as every release since 0.2.0 does: it gets the signed release,
     * waits for the runs that are going, keeps a copy of the databases and goes back when the new one does not start.
     * A mode of "off" is about what it does by itself, and not about this.
     */
    override suspend fun update(older: Already.Older, said: (UpdateStep) -> Unit) {
        if (DesktopProduct.portable) throw SetUpFailed("The trial does not update itself.")
        said(UpdateStep.ASKING)
        var none = false
        val done = commands.follow(listOf(older.program) + (if (older.home.isEmpty()) emptyList() else listOf("--home", older.home)) + "update") { line ->
            when {
                line.startsWith("Downloading ") -> said(UpdateStep.GETTING)
                line.startsWith("Waiting for the runs") -> said(UpdateStep.WAITING)
                line.startsWith("Restarting zerohead") -> said(UpdateStep.STARTING)
                line.startsWith("Up to date") -> none = true
            }
        }
        val kept = "zerohead ${older.version} runs on as before, and nothing of yours was changed."
        val page = "you can also update it in your browser: open ${older.address}, then Settings, then Updates."
        if (none) throw SetUpFailed("$kept It found no newer version for this computer yet. Try again in an hour.")
        if (done?.code == 0) return
        val why = done?.errors.orEmpty().substringAfter("Error: ").lineSequence().first().trim()
        throw SetUpFailed(
            when {
                why.startsWith("Could not reach") -> "$kept It could not get the new version. Check your internet connection, then try again."
                "did not answer as" in why -> "The new zerohead was put in place and does not answer yet. This goes on by itself as soon as it does. If nothing happens within a few minutes, restart this computer."
                // Commands are for whoever types them.
                why.isEmpty() || why.any { it == '`' || it == '(' } -> "It could not be updated. $kept Try again. If that does not help, $page"
                else -> "It could not be updated: $why Try again. If that does not help, $page"
            },
        )
    }

    override fun browse(address: String) = browse.invoke(address)

    override suspend fun install(): SetUp {
        if (DesktopProduct.portable && !DesktopProduct.macTrial) throw SetUpFailed("Start the trial again from Linux.")
        MacTrial.here?.let { withContext(Dispatchers.IO) { it.sample() } }
        val printed = commands.run(listOf(program.toString(), "service", "install", "--from-app", "--json"), 3.minutes)
            ?: throw SetUpFailed("zerohead did not say whether it was set up. Try again.")
        val said = ServiceStatus.of(printed) ?: throw SetUpFailed("zerohead could not be set up. Try again, or install the app again.")
        if (said.service == "no_manager") throw SetUpFailed("This computer has nothing that keeps zerohead running in the background" + (said.reason?.let { ": $it" } ?: ".").let { if (it.endsWith(".")) it else "$it." })
        if (!said.ok || printed.code != 0) throw SetUpFailed(said.error ?: "zerohead could not be set up. Try again.")
        return SetUp(said.git?.found ?: true)
    }

    override suspend fun hasGit(): Boolean = status()?.git?.found == true

    override suspend fun isGone(): Boolean = status()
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
        fun find(): CarriedServer? = DesktopHelpers.find("zerohead")?.let { CarriedServer(it, Os.now, Commands.Real, browse = ::openInBrowser) }
    }
}

/** By its numbers. What is no version is not older than anything. */
internal fun isOlder(version: String, than: String): Boolean {
    fun numbers(text: String): List<Int>? = text.substringBefore('+').substringBefore('-').split('.').map { it.toIntOrNull() }.takeIf { null !in it }?.filterNotNull()
    val one = numbers(version) ?: return false
    val other = numbers(than) ?: return false
    for (at in 0..<maxOf(one.size, other.size)) {
        val step = one.getOrElse(at) { 0 }.compareTo(other.getOrElse(at) { 0 })
        if (step != 0) return step < 0
    }
    return false
}

/** Opens [address] in the person's own browser. Fails in words when there is none. */
internal fun openInBrowser(address: String) {
    val opened = runCatching { Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE) && Desktop.getDesktop().browse(URI(address)).let { true } }.getOrDefault(false)
    // Java knows only some of the desktops of Linux.
    if (!opened && (Os.now != Os.LINUX || runCatching { ProcessBuilder("xdg-open", address).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.isFailure)) {
        throw AccountProblem("This computer opened no browser.")
    }
}
