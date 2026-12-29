package app.zerohead.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.zerohead.mobile.desktop.DesktopApp
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.DesktopWindow
import app.zerohead.mobile.desktop.Keys
import app.zerohead.mobile.desktop.LocalFinder
import app.zerohead.mobile.desktop.NoAccountYet
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.desktopDesk
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Frame
import kotlin.system.exitProcess

/** With `--check` it proves that what was packed is complete, says so and ends (`Check.kt`). */
fun main(args: Array<String>) {
    // What the system calls the window, before the first one is made.
    System.setProperty("apple.awt.application.name", DesktopProduct.NAME)
    val folder = DesktopProduct.folder()
    if ("--check" in args) exitProcess(check(folder))
    val only = OneWindow.take(folder) ?: return
    val platform = DesktopPlatform(folder, version())
    Runtime.getRuntime().addShutdownHook(Thread(platform::close))
    val desk = desktopDesk(platform.settings)
    val state = DesktopState(LocalFinder(), platform.settings)
    // Another package puts the sign-in here. It is the only line that changes.
    val gate = NoAccountYet
    val icon = BitmapPainter(Image.makeFromEncoded(checkNotNull(Keys::class.java.getResource("/icon.png")).readBytes()).toComposeImageBitmap())

    application {
        val place = remember { readPlace(platform.settings) }
        var called by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            only.listen { called++ }
            DesktopWindow.askForStillness()
        }
        Window(::exitApplication, place, title = "zerohead", icon = icon, onKeyEvent = desk.keys::after) {
            LaunchedEffect(window) {
                window.minimumSize = Dimension(LEAST_WIDTH, LEAST_HEIGHT)
                DesktopWindow.show(window) { window.windowHandle }
            }
            LaunchedEffect(place) { snapshotFlow { Triple(place.placement, place.position, place.size) }.collect { keepPlace(platform.settings, place) } }
            LaunchedEffect(called) { if (called > 0) window.toTheFront() }
            if (Os.now == Os.MAC) MacMenu(desk.keys)
            DesktopApp(platform, desk, state, gate)
        }
    }
    only.close()
}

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
