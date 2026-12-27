package app.zerohead.mobile.platform

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.days

@Composable
internal actual fun rememberShareFile(): suspend (String, ByteArray) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { name, bytes ->
            val filename = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"), "_")
            require(filename.endsWith(".zerohead.tar.gz")) { "The company bundle has an invalid filename." }
            val file = withContext(Dispatchers.IO) {
                val root = File(context.cacheDir, "company-bundles").apply { mkdirs() }
                val expired = System.currentTimeMillis() - 1.days.inWholeMilliseconds
                root.listFiles()?.filter { it.lastModified() < expired }?.forEach { it.deleteRecursively() }
                val directory = java.nio.file.Files.createTempDirectory(root.toPath(), "share-").toFile()
                File(directory, filename).apply { writeBytes(bytes) }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.company_bundles", file)
            val intent = Intent(Intent.ACTION_SEND).setType("application/gzip")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, "Share company bundle"))
        }
    }
}

class CompanyBundleFileProvider : FileProvider()
