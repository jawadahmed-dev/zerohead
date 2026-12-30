package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import app.zerohead.mobile.desktop.Os
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.SystemFlavorMap
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.ByteArrayInputStream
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

/** Copies a code for [time], also when the page is closed. */
internal class Copying(private val scope: CoroutineScope, private val time: Duration, private val clipboard: () -> Clipboard) {
    private var last: Copied? = null
    private var timer: Job? = null

    @Synchronized
    fun copy(text: String) {
        // The time counts from the newest press, also for the same text.
        timer?.cancel()
        try {
            val one = Copied(clipboard(), text)
            one.put()
            last = one
        } finally {
            last?.let { timer = scope.launch { it.clearAfter(time) } }
        }
    }

    @Synchronized
    fun clear() {
        timer?.cancel()
        val _ = last?.clear()
        last = null
    }
}

private val copying = Copying(CoroutineScope(SupervisorJob() + Dispatchers.IO), COPIED_FOR) { Toolkit.getDefaultToolkit().systemClipboard }

/** Takes a code that was copied off the clipboard, if it is still there. For when the app is quit before it goes by itself. */
fun clearCopied() = copying.clear()

/** Something secret on [clipboard]. */
internal class Copied(private val clipboard: Clipboard, private val text: String) {
    fun put() = clipboard.setContents(SecretText(text), null)

    /** False when another program holds the clipboard at the moment. What is on it by now that is not ours stays. */
    fun clear(): Boolean = runCatching {
        val now = clipboard.getContents(null)?.takeIf { it.isDataFlavorSupported(DataFlavor.stringFlavor) }?.getTransferData(DataFlavor.stringFlavor)
        if (now == text) clipboard.setContents(StringSelection(""), null)
    }.isSuccess

    suspend fun clearAfter(time: Duration) {
        delay(time)
        repeat(20) {
            if (clear()) return
            delay(500.milliseconds)
        }
    }
}

/**
 * Text that Windows keeps out of the history of its clipboard and out of the clipboard of the person's other
 * devices. It asks for that with formats of these names beside the text, which other systems do not know.
 */
internal class SecretText(private val text: String) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.stringFlavor) + MARKS
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
    override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
        DataFlavor.stringFlavor -> text
        // A number of four bytes, and 0 is no.
        in MARKS -> ByteArrayInputStream(ByteArray(4))
        else -> throw UnsupportedFlavorException(flavor)
    }

    internal companion object {
        val NAMES = listOf("ExcludeClipboardContentFromMonitorProcessing", "CanIncludeInClipboardHistory", "CanUploadToCloudClipboard")
        val MARKS: List<DataFlavor> = NAMES.map { name ->
            DataFlavor("application/x-zerohead-${name.lowercase()};class=java.io.InputStream").also { flavor ->
                (SystemFlavorMap.getDefaultFlavorMap() as? SystemFlavorMap)?.addUnencodedNativeForFlavor(flavor, name)
            }
        }
    }
}

@Composable
actual fun rememberKeepText(): KeepText = keepTextForTest ?: KeepText(
    copy = { text -> copying.copy(text) },
    copyIsKept = Os.now != Os.WINDOWS,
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
