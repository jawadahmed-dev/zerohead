package app.zerohead.mobile.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path

/** What the shared code needs of the one window. `main` sets it, and in a test it stays as it is. */
object DesktopWindow {
    /** The system's own dialogs stand over this. */
    var frame: Frame? = null
        private set

    private var nativeHandle: () -> Long = { 0 }

    fun show(frame: Frame, handle: () -> Long) {
        this.frame = frame
        nativeHandle = handle
    }

    /**
     * What the system knows the window by, for a helper that shows something over it: the HWND on
     * Windows, the NSView on a Mac and the X11 window on Linux. 0 while there is no window.
     */
    fun handle(): Long = nativeHandle()

    /** The owner asked the system for less motion. */
    var still by mutableStateOf(java.lang.Boolean.getBoolean("zerohead.still"))

    /** Asks the system. Java does not know it, so only a Linux desktop with GNOME's setting answers. */
    suspend fun askForStillness() {
        if (Os.now != Os.LINUX) return
        val said = Programs.Real.run(listOf("gsettings", "get", "org.gnome.desktop.interface", "enable-animations"))?.decodeToString()?.trim()
        if (said == "false") still = true
    }
}

/** Programs that are packed beside the app (`desktopApp/helpers/README.md`). */
object DesktopHelpers {
    /** Null when it is not there, as in a run from source without it. On Windows the name has no `.exe`. */
    fun find(name: String): Path? {
        val folder = System.getProperty("compose.application.resources.dir")?.let(Path::of) ?: return null
        return folder.resolve(if (Os.now == Os.WINDOWS) "$name.exe" else name).takeIf(Files::isRegularFile)
    }

    /** Those that the app cannot do without and are not there: zerohead itself, the approval key and the updater. A virus scanner can take one away. */
    fun missing(): List<String> = listOf("zerohead", "zerohead-presence", "zerohead-app-update").filter { find(it) == null }
}
