package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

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
            chosen?.writeText(text)
            chosen != null
        }
    },
)
