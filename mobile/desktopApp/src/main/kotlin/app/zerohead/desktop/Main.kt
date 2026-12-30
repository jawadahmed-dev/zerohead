package app.zerohead.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.zerohead.mobile.desktop.CarriedServer
import app.zerohead.mobile.desktop.DesktopApp
import app.zerohead.mobile.desktop.DesktopBackground
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.DesktopWindow
import app.zerohead.mobile.desktop.Keys
import app.zerohead.mobile.desktop.LocalFinder
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.SignedIn
import app.zerohead.mobile.desktop.desktopDesk
import app.zerohead.mobile.desktop.finished
import app.zerohead.mobile.desktop.quitOrAsk
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.clearCopied
import app.zerohead.mobile.removal.AppRecord
import app.zerohead.mobile.removal.DesktopComputer
import app.zerohead.mobile.removal.RemoveCall
import app.zerohead.mobile.screens.data.askToRemove
import app.zerohead.mobile.screens.data.ThisComputer
import app.zerohead.mobile.shell.placeOf
import java.awt.Desktop
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Frame
import java.io.File
import java.nio.file.Path
import java.nio.file.Files
import kotlin.system.exitProcess
import org.jetbrains.skia.Image

/**
 * A place in the app, from `zerohead-trial://tasks/<id>` or `--open /tasks/<id>`. It only shows
 * something: no link does anything by itself, and one to nowhere only brings the window forward.
 */
internal fun linkOf(args: List<String>): String? {
    val scheme = "${DesktopProduct.SCHEME}://"
    val said = if ("--open" in args) args.getOrNull(args.indexOf("--open") + 1) else args.firstOrNull { it.startsWith(scheme, ignoreCase = true) }?.drop(scheme.length)?.let { "/$it" }
    return said?.takeIf { it.startsWith("/") }?.let(::placeOf)
}

/**
 * With `--hidden` it starts in the tray, as at login. With `--check` it proves that what was packed is
 * complete, says so and ends (`Check.kt`). With `--remove` it asks whether to remove zerohead, and its
 * exit code says whether that was done (`RemoveCall`).
 */
fun main(args: Array<String>) {
    // What the system calls the window, before the first one is made.
    System.setProperty("apple.awt.application.name", DesktopProduct.NAME)
    writeHeld()
    val trial = DesktopProduct.portable && !DesktopProduct.macTrial
    if (trial && (System.getenv("ZEROHEAD_APP_HOME").isNullOrBlank() || System.getenv("ZEROHEAD_HOME").isNullOrBlank() || RemoveCall.ARGUMENT in args)) exitProcess(1)
    val folder = if (DesktopProduct.macTrial && "--check" in args) {
        Files.createDirectories(Path.of(checkNotNull(System.getenv("ZEROHEAD_APP_HOME")), "check"))
    } else DesktopProduct.folder()
    if ("--check" in args) exitProcess(check(folder, "--offscreen" in args))
    val removes = RemoveCall.ARGUMENT in args
    if (!removes && startedElsewhere(args)) return
    if (removes) RemoveCall.clear(folder)
    val link = if (removes) RemoveCall.WORD else linkOf(args.toList())
    val only = OneWindow.take(folder, link) ?: if (removes) exitProcess(RemoveCall.wait(folder)) else return
    val platform = DesktopPlatform(folder, version())
    Runtime.getRuntime().addShutdownHook(Thread(platform::close))
    var shown by mutableStateOf(false)
    var called by mutableIntStateOf(0)
    var over by mutableStateOf(false)
    val system = SystemDesk({ shown = true; called++ }, { over = true }, platform)
    val computer = if (trial) ThisComputer.None else DesktopComputer(platform) { over = true }
    val desk = desktopDesk(platform.settings, system = system, computer = computer, waiting = platform.waiting)
    if (!DesktopProduct.portable) AppRecord.atStart(platform.settings)
    var removed = false
    system.leads = { desk.leads() }
    fun leave() {
        // For the uninstaller there is only its own question, and leaving means "Keep it".
        if (removes) over = true else desk.quitOrAsk({ shown = true; called++ }) { over = true }
    }
    system.leave = { leave() }
    // At login the window stays away, unless there is no icon to open it with.
    shown = "--hidden" !in args || !system.stays
    fun ask() = desk.askToRemove {
        removed = it
        // After a yes it is said at the very end, when nothing of the app runs any more.
        if (!it) RemoveCall.answer(folder, false)
        if (!it && removes) over = true
    }
    fun open(link: String?) {
        if (link == RemoveCall.WORD) EventQueue.invokeLater(::ask) else if (link != null) desk.pressed.value = Pressed(link)
        system.open()
    }
    if (removes) ask() else if (link != null) desk.pressed.value = Pressed(link)
    val state = DesktopState(LocalFinder(), platform.settings)
    val gate = SignedIn(platform, state, CarriedServer.find(), onSetUp = { if (!DesktopProduct.portable) AppRecord.setUpHere(platform.settings) })
    val icon = BitmapPainter(Image.makeFromEncoded(checkNotNull(Keys::class.java.getResource("/icon.png")).readBytes()).toComposeImageBitmap())

    // Without this it ends the process by itself, with "removed" as its answer, and nothing below is ever done.
    application(exitProcessOnExit = false) {
        val place = remember { readPlace(platform.settings) }
        DesktopBackground(desk, state, gate)
        LaunchedEffect(over) { if (over) exitApplication() }
        LaunchedEffect(place) { snapshotFlow { shown && !place.isMinimized }.collect { desk.seen.set(it) } }
        LaunchedEffect(Unit) {
            only.listen(::open)
            if (Os.now == Os.MAC) {
                Desktop.getDesktop().setOpenURIHandler { event -> open(linkOf(listOf(event.uri.toString()))) }
                // Cmd+Q, and signing out of the Mac.
                Desktop.getDesktop().setQuitHandler { _, answer ->
                    if (desk.finished) answer.performQuit() else {
                        answer.cancelQuit()
                        leave()
                    }
                }
            }
            DesktopWindow.askForStillness()
        }
        fun close() {
            if (removes || !system.stays) return leave()
            shown = false
            if (platform.settings.get(TOLD) == null) {
                platform.settings.set(TOLD, "yes")
                system.alert("zerohead is still here", "It stays in the ${if (Os.now == Os.MAC) "menu bar" else "tray"}, so it can tell you when something needs you. Quit it from there.", system::open)
            }
        }
        Window(::close, place, visible = shown, title = DesktopProduct.NAME, icon = icon, onKeyEvent = desk.keys::after) {
            LaunchedEffect(window) {
                window.minimumSize = Dimension(LEAST_WIDTH, LEAST_HEIGHT)
                DesktopWindow.show(window) { window.windowHandle }
                if (trial) Files.writeString(folder.resolve("window.pid"), ProcessHandle.current().pid().toString())
                window.watchDrawing { desk.slow = it }
            }
            LaunchedEffect(place) { snapshotFlow { Triple(place.placement, place.position, place.size) }.collect { keepPlace(platform.settings, place) } }
            LaunchedEffect(called) { if (called > 0) window.toTheFront() }
            if (Os.now == Os.MAC) MacMenu(desk.keys)
            DesktopApp(platform, desk, state, gate)
        }
    }
    clearCopied()
    system.close()
    if (removed) RemoveCall.answer(folder, true)
    only.close()
    platform.close()
    exitProcess(if (!removes) 0 else if (removed) RemoveCall.REMOVED else RemoveCall.KEPT)
}

/**
 * Windows lets a program stand in the folder it was opened from, and whatever that program opens stands there
 * too. A browser would hold the app's own folder in this way, and no update could be put in place while it is
 * open. So the app starts once more from the person's folder. The shortcuts do that by themselves.
 */
private fun startedElsewhere(args: Array<String>): Boolean {
    val program = System.getProperty("jpackage.app-path")?.let(Path::of) ?: return false
    if (Os.now != Os.WINDOWS || !Path.of("").toAbsolutePath().startsWith(program.parent)) return false
    return runCatching { ProcessBuilder(listOf(program.toString()) + args).directory(File(System.getProperty("user.home"))).start() }.isSuccess
}

private const val TOLD = "zerohead.tray_told"

internal fun version(): String = System.getProperty("zerohead.version") ?: "0.0.0"

private fun Frame.toTheFront() {
    if (extendedState and Frame.ICONIFIED != 0) extendedState = extendedState and Frame.ICONIFIED.inv()
    isVisible = true
    toFront()
    requestFocus()
}

/** The keys stand in the words and not as the menu's own, or both would answer one press. */
@androidx.compose.runtime.Composable
private fun FrameWindowScope.MacMenu(keys: Keys) {
    LaunchedEffect(keys) {
        Desktop.getDesktop().takeIf { it.isSupported(Desktop.Action.APP_PREFERENCES) }?.setPreferencesHandler { keys.does(Shortcut.SETTINGS) }
    }
    MenuBar {
        Menu("Go") {
            for (one in listOf(Shortcut.SEARCH, Shortcut.CAPTURE, Shortcut.NEW_TASK, Shortcut.KEYS)) Item("${one.label}   ${keys.words(one)}") { keys.does(one) }
        }
    }
}
