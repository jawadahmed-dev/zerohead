package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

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

@Composable
actual fun rememberKeepText(): KeepText = keepTextForTest ?: KeepText(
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
