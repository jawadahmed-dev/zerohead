@file:OptIn(ExperimentalComposeUiApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.input.pointer.PointerIcon
import app.zerohead.mobile.lib.MAX_MEDIA_BYTES
import app.zerohead.mobile.lib.MEDIA_SELECTION_LIMIT
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.platform.SystemViewer
import app.zerohead.mobile.platform.chooseFiles
import app.zerohead.mobile.platform.chooseTarget
import app.zerohead.mobile.screens.data.ThisComputer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Cursor
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** The [Desk] of a real window. */
fun desktopDesk(settings: SettingsStore, keys: Keys = Keys(Os.now == Os.MAC), system: DeskSystem = DeskSystem.None, computer: ThisComputer = ThisComputer.None, waiting: Path? = null): Desk =
    Desk(keys, ClipboardAndDrops, settings, PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)), system, computer, waiting?.let(::OnDisk) ?: InMemory())

/** One file as the picker, the clipboard or a drop names it. */
internal fun readFile(file: File): PhoneFile {
    require(file.isFile) { if (file.isDirectory) "${file.name} is a folder. Choose the files in it." else "${file.name} could not be read." }
    require(file.length() <= MAX_MEDIA_BYTES) { "Files must be 50 MiB or smaller." }
    val bytes = file.inputStream().use { it.readNBytes(MAX_MEDIA_BYTES + 1) }
    require(bytes.size <= MAX_MEDIA_BYTES) { "Files must be 50 MiB or smaller." }
    return PhoneFile(file.name, runCatching { Files.probeContentType(file.toPath()) }.getOrNull().orEmpty(), bytes)
}

internal suspend fun readFiles(files: List<File>): List<Result<PhoneFile>> = files.take(MEDIA_SELECTION_LIMIT).map { file ->
    try {
        Result.success(withContext(Dispatchers.IO) { readFile(file) })
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
}

/** A copied picture has no name and no kind, so it becomes a PNG. */
internal fun pictureFile(image: Image): PhoneFile {
    val drawn = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB).also {
        val pen = it.createGraphics()
        pen.drawImage(image, 0, 0, null)
        pen.dispose()
    }
    val out = ByteArrayOutputStream()
    check(ImageIO.write(drawn, "png", out)) { "The picture could not be read." }
    return PhoneFile("Pasted picture.png", "image/png", out.toByteArray())
}

@Suppress("UNCHECKED_CAST")
internal fun Transferable.files(): List<File> = (getTransferData(DataFlavor.javaFileListFlavor) as? List<File>).orEmpty()

internal fun Transferable.has(flavor: DataFlavor) = runCatching { isDataFlavorSupported(flavor) }.getOrDefault(false)

private object ClipboardAndDrops : DeskFiles {
    private val clipboard get() = Toolkit.getDefaultToolkit().systemClipboard

    // Another program can hold the clipboard for a moment, and then there is nothing to paste.
    private fun content(): Transferable? = runCatching { clipboard.getContents(null) }.getOrNull()

    override fun canPaste(): Boolean {
        val content = content() ?: return false
        // A table from a spreadsheet is text and a picture. The text is what is meant.
        return content.has(DataFlavor.javaFileListFlavor) || (content.has(DataFlavor.imageFlavor) && !content.has(DataFlavor.stringFlavor))
    }

    override suspend fun paste(): List<Result<PhoneFile>> {
        val content = content() ?: return emptyList()
        return try {
            if (content.has(DataFlavor.javaFileListFlavor)) readFiles(content.files())
            else {
                val image = content.getTransferData(DataFlavor.imageFlavor) as Image
                listOf(Result.success(withContext(Dispatchers.Default) { pictureFile(image) }))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            listOf(Result.failure(error))
        }
    }

    override fun canDrop(event: DragAndDropEvent): Boolean = event.awtTransferable.has(DataFlavor.javaFileListFlavor)

    override fun drop(event: DragAndDropEvent): suspend () -> List<Result<PhoneFile>> {
        // The names can only be read while the drop goes on, and the files whenever there is time.
        val files = runCatching { event.awtTransferable.files() }
        return { files.fold({ readFiles(it) }, { listOf(Result.failure(it)) }) }
    }

    override suspend fun keep(file: PhoneFile): Kept = withContext(Dispatchers.IO) {
        Given(SystemViewer.write(file), file.mime in listOf("image/png", "image/jpeg", "image/gif"))
    }

    override fun copiedText(): String? = runCatching { content()?.takeIf { it.has(DataFlavor.stringFlavor) }?.getTransferData(DataFlavor.stringFlavor) as? String }.getOrNull()

    override fun copy(file: Kept) = clipboard.setContents(file as Given, null)

    override fun drag(file: Kept) = DragAndDropTransferData(DragAndDropTransferable(file as Given), listOf(DragAndDropTransferAction.Copy))

    override val asks get() = !GraphicsEnvironment.isHeadless()

    override suspend fun folder(title: String, from: String?): String? = chooseFolder(title, from)

    override suspend fun file(title: String, endings: List<String>): String? = chooseFiles(title, endings, several = false).firstOrNull()?.path

    override suspend fun target(title: String, name: String): String? = chooseTarget(title, name)?.path
}

/** A file for another program, and a picture also as the picture itself, for a document or a chat that wants that. */
internal class Given(private val file: File, private val picture: Boolean) : Kept, Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = listOfNotNull(DataFlavor.javaFileListFlavor, DataFlavor.imageFlavor.takeIf { picture }).toTypedArray()

    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors

    override fun getTransferData(flavor: DataFlavor): Any = when {
        flavor == DataFlavor.javaFileListFlavor -> listOf(file)
        flavor == DataFlavor.imageFlavor && picture -> ImageIO.read(file) ?: throw UnsupportedFlavorException(flavor)
        else -> throw UnsupportedFlavorException(flavor)
    }
}
