package app.zerohead.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.zerohead.mobile.desktop.DesktopApp
import app.zerohead.mobile.desktop.DesktopHelpers
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.DesktopWindow
import app.zerohead.mobile.desktop.LocalFinder
import app.zerohead.mobile.desktop.desktopDesk
import java.awt.EventQueue
import java.nio.file.Files
import java.nio.file.Path
import javax.net.ssl.SSLContext
import javax.sound.sampled.AudioSystem
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/**
 * Whether what was packed is complete: a Java with too few parts only fails where one is missing. It
 * keeps a choice and a key, needs TLS and sound, and draws its window. Run it with `ZEROHEAD_HOME`
 * and `ZEROHEAD_APP_HOME` set to empty folders, so that it touches nobody's own.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun check(folder: Path, offscreen: Boolean): Int = try {
    check(System.getenv("ZEROHEAD_APP_HOME") != null) { "Set ZEROHEAD_APP_HOME and ZEROHEAD_HOME to empty folders." }
    thread(isDaemon = true) {
        Thread.sleep(90_000)
        println("check failed: it took longer than 90 seconds")
        exitProcess(1)
    }
    DesktopPlatform(folder, version()).use { it.settings.set("check", "kept") }
    val platform = DesktopPlatform(folder, version())
    check(platform.settings.get("check") == "kept") { "A choice was not kept." }
    runBlocking {
        platform.secrets.set("check", "secret")
        check(platform.secrets.get("check") == "secret") { "A secret was not kept." }
        val key = platform.deviceKeys.loadOrCreate().publicKey
        check(platform.deviceKeys.loadOrCreate().publicKey.contentEquals(key)) { "The key was not kept." }
    }
    // Without its updater the app would never be updated again, and without the others it cannot set up zerohead or sign.
    if (DesktopProduct.shipping) DesktopHelpers.missing().let { check(it.isEmpty()) { "These programs are missing: $it" } }
    SSLContext.getDefault()
    AudioSystem.getMixerInfo()
    var handle = 0L
    var frames = 0
    val desk = desktopDesk(platform.settings)
    val state = DesktopState(LocalFinder(), platform.settings)
    if (offscreen) {
        // No native window, focus request, tray or taskbar entry while an update is tried. On the window's
        // thread all the same: the app may ask for it, and then no update would ever pass.
        EventQueue.invokeAndWait {
            val scene = androidx.compose.ui.ImageComposeScene(960, 640, layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr) {
                DesktopApp(platform, desk, state)
            }
            try {
                repeat(60) {
                    scene.render(System.nanoTime()).close()
                    frames++
                }
            } finally {
                scene.close()
            }
        }
    } else application(exitProcessOnExit = false) {
        // Do not search for a service: on Windows that would start WSL at quit.
        Window(::exitApplication, title = "zerohead") {
            DesktopApp(platform, desk, state)
            LaunchedEffect(Unit) {
                DesktopWindow.show(window) { window.windowHandle }
                repeat(60) { withFrameNanos { frames++ } }
                handle = DesktopWindow.handle()
                exitApplication()
            }
        }
    }
    platform.close()
    check(frames == 60) { "The window was not drawn." }
    Files.writeString(folder.parent.resolve("ready"), version())
    println("check passed: version ${version()}, java ${System.getProperty("java.version")}, window ${if (handle != 0L) "with" else "without"} a handle, ${Files.list(folder).use { it.count() }} files kept")
    0
} catch (error: Throwable) {
    println("check failed: $error")
    error.printStackTrace()
    1
}
