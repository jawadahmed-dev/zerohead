package app.zerohead.desktop

import app.zerohead.mobile.removal.RemoveCall
import java.awt.EventQueue
import java.awt.Frame
import java.awt.event.WindowEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the uninstaller of Windows reads: only 0 lets it take the app away. Runs on Linux, on a screen nobody sees. */
class RemoveTest {
    @Test
    fun theUninstallerIsToldThatNothingWasRemoved() {
        val folder = Files.createTempDirectory("remove")
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder("xvfb-run", "-a", java, "-cp", System.getProperty("java.class.path"), ClosedUnanswered::class.java.name)
            .apply { environment() += mapOf("ZEROHEAD_HOME" to "$folder/data", "ZEROHEAD_APP_HOME" to "$folder/app", "SKIKO_RENDER_API" to "SOFTWARE") }
            .inheritIO().start()
        assertTrue(process.waitFor(120, TimeUnit.SECONDS), "it still asks")
        assertTrue(process.exitValue() in listOf(RemoveCall.REMOVED, RemoveCall.KEPT), "the app did not start")
        assertEquals(RemoveCall.KEPT, process.exitValue(), "0 means that zerohead was removed, and the app is deleted next")
    }
}

/** `zerohead --remove` whose window is closed before anything was answered. The app ends the program it runs in. */
object ClosedUnanswered {
    @JvmStatic
    fun main(args: Array<String>) {
        thread(isDaemon = true) {
            while (true) {
                Thread.sleep(200)
                EventQueue.invokeLater { for (window in Frame.getFrames()) if (window.isShowing) window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) }
            }
        }
        app.zerohead.desktop.main(arrayOf(RemoveCall.ARGUMENT))
    }
}
