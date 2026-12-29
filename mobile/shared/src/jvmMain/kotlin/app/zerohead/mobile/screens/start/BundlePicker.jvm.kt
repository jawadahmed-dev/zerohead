package app.zerohead.mobile.screens.start

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.CompanyBundle
import app.zerohead.mobile.platform.chooseFiles
import java.awt.GraphicsEnvironment
import kotlin.io.encoding.Base64

@Composable
internal actual fun rememberBundlePicker(onPicked: (Result<CompanyBundle.Archive>) -> Unit): () -> Unit = {
    if (GraphicsEnvironment.isHeadless()) onPicked(Result.failure(IllegalStateException("The file picker is unavailable.")))
    else chooseFiles("Company bundle", listOf("gz", "tgz"), several = false).firstOrNull()?.let { file ->
        onPicked(runCatching {
            val bytes = file.inputStream().use { it.readNBytes(BUNDLE_MAX_BYTES + 1) }
            require(bytes.size <= BUNDLE_MAX_BYTES) { "The archive is larger than 1.4 MB." }
            CompanyBundle.Archive(file.name, Base64.Default.encode(bytes))
        })
    }
}
