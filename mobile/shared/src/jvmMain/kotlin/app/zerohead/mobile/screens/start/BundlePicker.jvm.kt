package app.zerohead.mobile.screens.start

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.CompanyBundle
import java.awt.GraphicsEnvironment
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.io.encoding.Base64

@Composable
internal actual fun rememberBundlePicker(onPicked: (Result<CompanyBundle.Archive>) -> Unit): () -> Unit = {
    if (GraphicsEnvironment.isHeadless()) {
        onPicked(Result.failure(IllegalStateException("The file picker is unavailable.")))
    } else {
        val picker = JFileChooser().apply { fileFilter = FileNameExtensionFilter("Company bundle", "gz", "tgz") }
        if (picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            onPicked(runCatching {
                val file = picker.selectedFile
                val bytes = file.inputStream().use { it.readNBytes(BUNDLE_MAX_BYTES + 1) }
                require(bytes.size <= BUNDLE_MAX_BYTES) { "The archive is larger than 1.4 MB." }
                CompanyBundle.Archive(file.name, Base64.Default.encode(bytes))
            })
        }
    }
}
