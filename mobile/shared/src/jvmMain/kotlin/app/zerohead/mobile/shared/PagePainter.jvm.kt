package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.zerohead.mobile.desktop.DesktopHelpers
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal actual fun pagePainter(): PagePainter? = remember {
    DesktopHelpers.find("zerohead-page")?.let { DesktopPainter(listOf(it.toAbsolutePath().toString())) }
}

internal class DesktopPainter(private val command: List<String>) : PagePainter {
    override suspend fun draw(source: ByteArray, size: PageSize): ByteArray? = withContext(Dispatchers.IO) {
        require(source.size in 1..524288)
        val process = ProcessBuilder(command).apply {
            environment().keys.retainAll(setOf("SystemRoot", "WINDIR", "LOCALAPPDATA", "USERPROFILE", "ProgramFiles(x86)",
                "TEMP", "TMP", "TMPDIR", "DISPLAY", "XAUTHORITY", "WAYLAND_DISPLAY", "XDG_RUNTIME_DIR"))
            redirectError(ProcessBuilder.Redirect.DISCARD)
        }.start()
        try {
            suspendCancellableCoroutine { answer ->
                answer.invokeOnCancellation {
                    // Closing stdin lets the supervisor clean up the profile. A broken
                    // program may never read the pipe, so also bound its lifetime here.
                    thread(isDaemon = true, name = "Stop page") {
                        if (!process.waitFor(350, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                    }
                    thread(isDaemon = true, name = "Close page") { val _ = runCatching { process.outputStream.close() } }
                }
                val header = "${size.width} ${size.pixels} ${size.text} ${if (size.dark) 1 else 0} ${if (size.printed) 1 else 0} ${source.size}\n"
                process.outputStream.write(header.encodeToByteArray())
                process.outputStream.write(source)
                process.outputStream.flush()
                val bytes = process.inputStream.readNBytes(MAX_PAGE_PNG + 1)
                answer.resume(bytes.takeIf { it.size in 1..MAX_PAGE_PNG && process.waitFor() == 0 })
            }
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.waitFor()
            process.inputStream.close()
            process.outputStream.close()
        }
    }
}
