package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.openInBrowser
import app.zerohead.mobile.desktop.privateFile
import app.zerohead.mobile.desktop.privateFolder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal actual fun PageView(html: String, modifier: Modifier) = Unit

internal fun clearPageCopies(home: Path) {
    val dir = home.resolve("pages")
    if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return
    Files.newDirectoryStream(dir, "*.html").use { files ->
        for (file in files) if (Files.isRegularFile(file, NOFOLLOW_LINKS) &&
            Regex("[a-f0-9-]{36}\\.html").matches(file.fileName.toString())) Files.deleteIfExists(file)
    }
}

internal fun pageCopy(home: Path, html: String): Path {
    val dir = home.resolve("pages")
    require(!Files.isSymbolicLink(dir) && (!Files.exists(dir, NOFOLLOW_LINKS) || Files.isDirectory(dir, NOFOLLOW_LINKS)))
    val path = privateFolder(dir).resolve("${UUID.randomUUID()}.html")
    privateFile(path, html)
    return path
}

internal actual suspend fun browsePage(html: String) = withContext(Dispatchers.IO) {
    try {
        val copy = pageCopy(DesktopProduct.folder(), html)
        openInBrowser(copy.toUri().toASCIIString())
    } catch (_: Exception) {
        error("Could not open this page in your browser.")
    }
}
