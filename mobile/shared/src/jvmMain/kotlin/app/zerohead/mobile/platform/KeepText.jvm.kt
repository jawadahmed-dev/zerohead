package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** For this user only, where the system has such a thing. In a file that is there already the old words are replaced. */
internal fun writePrivate(file: Path, text: String) {
    val private = PosixFilePermissions.fromString("rw-------")
    if (Files.getFileStore(file.toAbsolutePath().parent).supportsFileAttributeView("posix")) {
        try {
            // Never readable by others, also not for a moment.
            Files.createFile(file, PosixFilePermissions.asFileAttribute(private))
        } catch (_: FileAlreadyExistsException) {
            Files.setPosixFilePermissions(file, private)
        }
    }
    Files.writeString(file, text)
}

/** What a test gives in place of the system's own dialog. */
internal var keepTextForTest: KeepText? = null

/** Goes on when the page is closed. A code that is still there when the app is quit within that time stays. */
private val clearing = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Puts [text] on [clipboard], and takes it off [after] that unless something else is on it by then. */
internal fun CoroutineScope.copyFor(after: Duration, clipboard: Clipboard, text: String): Job {
    clipboard.setContents(StringSelection(text), null)
    return launch {
        delay(after)
        // Another program can hold it for a moment.
        repeat(20) {
            val done = runCatching {
                val now = clipboard.getContents(null)?.takeIf { it.isDataFlavorSupported(DataFlavor.stringFlavor) }?.getTransferData(DataFlavor.stringFlavor)
                if (now == text) clipboard.setContents(StringSelection(""), null)
            }.isSuccess
            if (done) return@launch
            delay(500.milliseconds)
        }
    }
}

@Composable
actual fun rememberKeepText(): KeepText = keepTextForTest ?: KeepText(
    copy = { text -> val _ = clearing.copyFor(COPIED_FOR, Toolkit.getDefaultToolkit().systemClipboard, text) },
    save = { name, text ->
        withContext(Dispatchers.IO) {
            val dialog = FileDialog(null as Frame?, "Save the recovery code", FileDialog.SAVE).apply {
                file = name
                isVisible = true
            }
            val chosen = dialog.file?.let { File(dialog.directory, it) }
            chosen?.let { writePrivate(it.toPath(), text) }
            chosen != null
        }
    },
)
