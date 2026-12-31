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
import java.awt.AWTEvent
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.Toolkit
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Has the app follow the zerohead it is used with. The work is done by a helper outside of the app
 * (`crates/update/desktop/main.rs`), which says in a line what it found and then waits for the app's end.
 */
internal class AppUpdates(private val platform: DesktopPlatform, private val shown: () -> Boolean, private val quit: () -> Unit) {
    var notice by mutableStateOf<AppUpdate?>(null)
        private set
    private val attempts = UpdateAttempts(platform.settings)
    private val asked = mutableSetOf<String>()
    @Volatile private var worker: Process? = null

    /** What the helper hears when the app ends. */
    @Volatile private var answer = QUIT

    /** The helper is done but for that. */
    @Volatile private var waits = false

    /** The version that is being tried now, which is counted already. */
    @Volatile private var trying: String? = null

    /** When a key or the mouse was last used in the app. */
    @Volatile private var touched = System.nanoTime()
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
        if (works) {
            Runtime.getRuntime().addShutdownHook(Thread {
                val child = worker ?: return@Thread
                if (!waits) {
                    if (child.isAlive && answer != REMOVE) cutShort()
                    stop(child)
                } else if (answer == QUIT) tell(child)
                // Only EOF, after all shutdown hooks, lets the helper replace the app.
            })
            Toolkit.getDefaultToolkit().addAWTEventListener({ touched = System.nanoTime() }, USED)
            thread(isDaemon = true, name = "clean desktop updates") { clean() }
            lastEnd()
        }
    }

    /** The app is closed while a version is tried. That is no fault of the version, and the next start goes on with it. */
    private fun cutShort() {
        val version = trying ?: return
        // The settings may be closed by now. They still take the change, and it is written here.
        val _ = runCatching { attempts.takeBack(version) }
        platform.saveBeforeRestart()
    }

    private fun tell(child: Process) {
        val _ = runCatching {
            child.outputStream.write(answer.toByteArray())
            child.outputStream.flush()
        }
    }

    /** Takes away what an earlier update left, and [all] of it when zerohead is removed. */
    private fun clean(all: Boolean = false) {
        if (!works || helper == null) return
        val _ = runCatching {
            val words = listOfNotNull(helper.toString(), "--clean", target?.toString(), "all".takeIf { all && target != null })
            ProcessBuilder(words).directory(home.toFile()).start().waitFor(5, TimeUnit.SECONDS)
        }
    }

    /** After the app has closed there is nobody to tell that the last step failed, so the helper leaves a note. */
    private fun lastEnd() {
        val note = home.resolve(NOTE)
        val version = runCatching { Files.readString(note).trim() }.getOrNull() ?: return
        val _ = runCatching { Files.deleteIfExists(note) }
        if (!attempts.notPlaced(version, version(), System.currentTimeMillis())) return
        if (attempts.gaveUp(version)) byHand(version, AppUpdate.Why.FAILED) else notice = AppUpdate.NotPlaced(version) { notice = null }
    }

    /** zerohead was removed, and the app goes next. Until then nothing of an update is left. */
    fun cancel() {
        answer = REMOVE
        val child = worker?.takeIf { it.isAlive }
        // No swap on removal: tell it now, before the person deletes the AppImage.
        if (waits && child != null && runCatching {
                child.outputStream.use { it.write(REMOVE.toByteArray()) }
            }.isSuccess) return
        if (child != null) stop(child)
        clean(all = true)
    }

    /** A helper still fetching has no shutdown answer to wait for. Leave the partial file for next time. */
    private fun stop(child: Process) {
        if (!child.isAlive) return
        val _ = runCatching {
            for (one in child.descendants().toList() + child.toHandle()) one.destroyForcibly()
            child.waitFor(5, TimeUnit.SECONDS)
        }
    }

    /** [service] is the zerohead that is open, and [oldest] the oldest one on this computer that this app is used with. */
    fun follow(service: String, automatic: Boolean, oldest: String, oldestName: String): Boolean {
        if (!works || answer == REMOVE || versionNumbers(service) == null || versionNumbers(oldest) == null) return false
        if (notice is AppUpdate.Service || notice is AppUpdate.HeldBack) notice = null
        if (compareVersions(service, version()) < 0) {
            if (!automatic) notice = AppUpdate.Service(version())
            return automatic && asked.add(service)
        }
        if (worker?.isAlive == true) return false
        if (compareVersions(oldest, version()) <= 0) {
            val held = compareVersions(service, version()) > 0 && oldestName.isNotEmpty()
            val about = "$oldestName $oldest"
            if (held && notice == null && platform.settings.get(TOLD) != about) notice = AppUpdate.HeldBack(oldestName, oldest) {
                platform.settings.set(TOLD, about)
                notice = null
            }
            return false
        }
        val program = helper ?: return false
        if (!attempts.begin(oldest, System.currentTimeMillis())) {
            if (attempts.gaveUp(oldest)) byHand(oldest, AppUpdate.Why.FAILED)
            return false
        }
        // A private copy can finish after the bundle or AppImage mount goes away.
        val child = runCatching {
            // The loader is only for the eye, and the update goes on without it.
            val _ = runCatching { DesktopHelpers.find("zerohead-page")?.let(::copied) }
            val copy = copied(program)
            ProcessBuilder(listOfNotNull(copy.toString(), oldest, target?.toString(), target?.let { attempts.before() }))
                .directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return false
        waits = false
        worker = child
        notice = AppUpdate.Preparing(oldest)
        thread(isDaemon = true, name = "desktop update") {
            val lines = child.inputStream.bufferedReader()
            var said = lines.readLine().orEmpty()
            val tried = if (said.startsWith("trying ")) said.removePrefix("trying ") else null
            if (tried != null) {
                hear(child) {
                    attempts.count(tried, System.currentTimeMillis())
                    trying = tried
                }
                said = lines.readLine().orEmpty()
            }
            hear(child) { heard(child, oldest, said.split(' '), tried) }
        }
        return false
    }

    private fun copied(program: Path): Path = home.resolve("${version()}-${program.fileName}").also {
        Files.copy(program, it, StandardCopyOption.REPLACE_EXISTING)
        check(it.toFile().setExecutable(true))
    }

    private fun hear(child: Process, what: () -> Unit) = EventQueue.invokeLater { if (worker === child && answer != REMOVE) what() }

    /** The last line of the helper, which [tried] a version or not. None at all is a try that failed. */
    private fun heard(child: Process, wanted: String, said: List<String>, tried: String?) {
        val release = said.getOrNull(1)?.takeIf { versionNumbers(it) != null }
        val why = said.getOrNull(2)
        trying = null
        if (notice is AppUpdate.Preparing) notice = null
        when {
            // Nothing newer, or it could not be fetched now.
            said[0] == "nothing" -> Unit
            said[0] == "ready" && child.isAlive -> {
                attempts.takeBack(tried ?: wanted)
                ready(child)
            }
            said[0] == "cannot" && release != null && why == "space" -> {
                if (tried != null) attempts.takeBack(tried)
                attempts.noRoom(System.currentTimeMillis())
                notice = AppUpdate.NoRoom(release) { notice = null }
            }
            // Given up before, for this zerohead or for an older one.
            said[0] == "cannot" && release != null && why == "tried" -> if (attempts.gaveUp(release)) byHand(release, AppUpdate.Why.FAILED)
            said[0] == "package" && release != null -> {
                if (attempts.offer(wanted, release)) notice = AppUpdate.Package(release, { download() }, { later(release) })
            }
            said[0] == "cannot" && release != null && why in WHY -> {
                if (attempts.offer(wanted, release)) byHand(release, WHY.getValue(said[2]))
            }
            else -> {
                val version = tried ?: release ?: wanted
                if (tried == null) attempts.count(version, System.currentTimeMillis())
                if (attempts.gaveUp(version)) byHand(version, AppUpdate.Why.FAILED) else notice = AppUpdate.Again(version)
            }
        }
    }

    private fun ready(child: Process) {
        waits = true
        notice = AppUpdate.Ready({ System.nanoTime() - touched > PAUSE }) {
            if (child.isAlive && answer == QUIT && platform.saveBeforeRestart()) {
                answer = if (shown()) RESTART else HIDDEN
                // Now, so that the loader is there before this window goes.
                tell(child)
                quit()
            }
        }
        child.onExit().thenRun {
            EventQueue.invokeLater {
                if (worker === child) {
                    waits = false
                    notice = null
                }
            }
        }
    }

    private fun byHand(version: String, why: AppUpdate.Why) {
        // Once the app is moved it follows by itself, so that version is not put aside for ever.
        notice = AppUpdate.ByHand(version, why, { download() }, { if (why == AppUpdate.Why.READ_ONLY) notice = null else later(version) })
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

    companion object {
        /** The window is drawn, so the loader of an update can go. */
        fun opened(folder: Path) {
            val _ = runCatching { Files.deleteIfExists(folder.resolve(LOADER)) }
        }

        // What the helper is told. It shows the loader for a restart, and none for an app in the tray.
        private const val QUIT = "quit\n"
        private const val RESTART = "restart\n"
        private const val HIDDEN = "hidden\n"
        private const val REMOVE = "remove\n"

        private const val USED = AWTEvent.KEY_EVENT_MASK or AWTEvent.INPUT_METHOD_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK

        /** So long without a key or the mouse, and the app may restart by itself. */
        private const val PAUSE = 5_000_000_000L

        /** Why it can never work here, in the helper's words. */
        private val WHY = mapOf("folder" to AppUpdate.Why.FOLDER, "readonly" to AppUpdate.Why.READ_ONLY, "disk" to AppUpdate.Why.DISK, "copy" to AppUpdate.Why.COPY)

        /** `FAILED` in the helper. */
        private const val NOTE = "app-update.failed"

        /** `LOADER` in the helper. */
        private const val LOADER = "app-update.loader"
        private const val TOLD = "zerohead.app_update_waits_told"
    }
}
