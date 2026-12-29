package app.zerohead.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.desktop.AppUpdate
import app.zerohead.mobile.desktop.DesktopHelpers
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.UpdateAttempts
import app.zerohead.mobile.desktop.compareVersions
import app.zerohead.mobile.desktop.ownAppImage
import app.zerohead.mobile.desktop.versionNumbers
import java.awt.Desktop
import java.awt.EventQueue
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.concurrent.thread

/**
 * Has the app follow the zerohead it is used with. The work is done by a helper outside of the app
 * (`crates/update/desktop/main.rs`), which says in a line what it found and then waits for the app's end.
 */
internal class AppUpdates(private val platform: DesktopPlatform, private val quit: () -> Unit) {
    var notice by mutableStateOf<AppUpdate?>(null)
        private set
    private val attempts = UpdateAttempts(platform.settings)
    private val asked = mutableSetOf<String>()
    private var worker: Process? = null

    /** What the helper hears when the app ends. */
    @Volatile private var answer = QUIT
    private val installed = System.getProperty("jpackage.app-path")?.let(Path::of)
    private val helper = DesktopHelpers.find("zerohead-app-update")
    private val target = when (Os.now) {
        Os.WINDOWS -> installed?.parent
        Os.MAC -> installed?.parent?.parent?.parent
        Os.LINUX -> ownAppImage()
    }
    private val home = DesktopProduct.folder()
    private val works = DesktopProduct.shipping && installed != null

    /** Opens the download when a program of the app is gone, such as its updater. Null when it is complete. */
    val repair: (() -> Unit)? = if (works && DesktopHelpers.missing().isNotEmpty()) ({ download() }) else null

    init {
        clean()
    }

    /** Takes away what an earlier update left, and [all] of it when zerohead is removed. */
    private fun clean(all: Boolean = false) {
        if (!works || helper == null) return
        thread(isDaemon = !all, name = "clean desktop updates") {
            val _ = runCatching {
                ProcessBuilder(listOfNotNull(helper.toString(), "--clean", target?.toString(), "all".takeIf { all && target != null })).directory(home.toFile()).start().waitFor()
            }
        }
    }

    /** zerohead was removed, and the app goes next. */
    fun cancel() {
        answer = REMOVE
        if (worker?.isAlive != true) clean(all = true)
    }

    /** [service] is the zerohead that is open, and [oldest] the oldest one on this computer that this app is used with. */
    fun follow(service: String, automatic: Boolean, oldest: String): Boolean {
        if (!works || answer == REMOVE || versionNumbers(service) == null || versionNumbers(oldest) == null) return false
        if (notice is AppUpdate.Service) notice = null
        if (compareVersions(service, version()) < 0) {
            if (!automatic) notice = AppUpdate.Service(version())
            return automatic && asked.add(service)
        }
        if (compareVersions(oldest, version()) <= 0 || worker?.isAlive == true) return false
        val program = helper ?: return false
        if (!attempts.begin(oldest, System.currentTimeMillis())) {
            if (attempts.gaveUp(oldest)) byHand(oldest, AppUpdate.Why.FAILED)
            return false
        }
        // A private copy can finish after the bundle or AppImage mount goes away.
        val child = runCatching {
            val copy = home.resolve("${version()}-${program.fileName}")
            Files.copy(program, copy, StandardCopyOption.REPLACE_EXISTING)
            check(copy.toFile().setExecutable(true))
            ProcessBuilder(listOfNotNull(copy.toString(), oldest, target?.toString(), "last".takeIf { target != null && attempts.isLast(oldest) }))
                .directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return false
        worker = child
        thread(isDaemon = true, name = "desktop update") {
            val lines = child.inputStream.bufferedReader()
            var said = lines.readLine().orEmpty()
            val tried = said.startsWith("trying ")
            if (tried) {
                hear(child) { attempts.count(oldest, System.currentTimeMillis()) }
                said = lines.readLine().orEmpty()
            }
            hear(child) { heard(child, oldest, said.split(' '), tried) }
        }
        return false
    }

    private fun hear(child: Process, what: () -> Unit) = EventQueue.invokeLater { if (worker === child && answer != REMOVE) what() }

    /** The last line of the helper. None at all is a try that failed. */
    private fun heard(child: Process, wanted: String, said: List<String>, tried: Boolean) {
        val release = said.getOrNull(1)?.takeIf { versionNumbers(it) != null }
        when {
            // Nothing newer, or it could not be fetched now.
            said[0] == "nothing" -> Unit
            said[0] == "ready" && child.isAlive -> {
                attempts.takeBack(wanted)
                ready(child)
            }
            said[0] == "package" && release != null -> {
                if (attempts.offer(wanted, release)) notice = AppUpdate.Package(release, { download() }, { later(release) })
            }
            said[0] == "cannot" && release != null && said.getOrNull(2) in WHY -> {
                if (attempts.offer(wanted, release)) byHand(release, WHY.getValue(said[2]))
            }
            else -> {
                if (!tried) attempts.count(wanted, System.currentTimeMillis())
                if (attempts.gaveUp(wanted)) byHand(release ?: wanted, AppUpdate.Why.FAILED)
            }
        }
    }

    private fun ready(child: Process) {
        Runtime.getRuntime().addShutdownHook(Thread {
            if (child.isAlive) {
                val _ = runCatching {
                    child.outputStream.write(answer.toByteArray())
                    child.outputStream.flush()
                }
            }
        })
        notice = AppUpdate.Ready {
            if (child.isAlive && answer == QUIT && platform.saveBeforeRestart()) {
                answer = "restart\n"
                quit()
            }
        }
        child.onExit().thenRun { EventQueue.invokeLater { if (worker === child) notice = null } }
    }

    private fun byHand(version: String, why: AppUpdate.Why) {
        notice = AppUpdate.ByHand(version, why, { download() }, { later(version) })
    }

    private fun later(version: String) {
        attempts.later(version)
        notice = null
    }

    private fun download() {
        val file = when (Os.now) {
            Os.WINDOWS -> "windows"
            Os.MAC -> "macos"
            Os.LINUX -> if (target != null) "linux-appimage" else if (Files.exists(Path.of("/etc/debian_version"))) "linux-deb" else "linux-rpm"
        }
        val _ = runCatching { Desktop.getDesktop().browse(URI("https://zerohead.app/download/desktop/$file")) }
    }

    private companion object {
        const val QUIT = "quit\n"
        const val REMOVE = "remove\n"

        /** Why it can never work here, in the helper's words. */
        val WHY = mapOf("folder" to AppUpdate.Why.FOLDER, "disk" to AppUpdate.Why.DISK, "copy" to AppUpdate.Why.COPY)
    }
}
