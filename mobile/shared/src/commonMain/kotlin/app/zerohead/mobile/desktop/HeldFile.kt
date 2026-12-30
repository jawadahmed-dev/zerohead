package app.zerohead.mobile.desktop

import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.words
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.platform.thumbnail
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One file of the company in the window: read once, and then ready to be shown, copied or dragged out. */
@Stable
internal class HeldFile(private val api: ChatMediaApi, private val files: DeskFiles?, val about: Attachment) {
    private val lock = Mutex()
    private var read: PhoneFile? = null

    /** Lies on this computer, so it can be dragged. */
    var kept by mutableStateOf<Kept?>(null)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun file(): PhoneFile = lock.withLock { read ?: api.attachment(about).also { read = it } }

    suspend fun keep(): Kept? = kept ?: files?.keep(file())?.also { kept = it }

    /** Shows it, and says in [problem] why it could not be read. [whole] keeps its bytes for what comes next. */
    suspend fun load(whole: Boolean) {
        problem = null
        try {
            val file = file()
            if (about.kind == "image") picture = thumbnail(file) ?: error("This picture is too large to show.")
            keep()
            if (!whole) lock.withLock { read = null }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            problem = error.words("This file could not be read.")
        }
    }
}

/** [shows] reads a picture at once. Everything else waits until it is asked for. */
@Composable
internal fun rememberHeld(here: Here, file: Attachment, shows: Boolean = file.kind == "image", whole: Boolean = false): HeldFile {
    val files = LocalDesk.current?.files
    val held = remember(here.computer, here.company.id, file.id) { HeldFile(ChatMediaApi(here.api), files, file) }
    LaunchedEffect(held, shows) { if (shows && held.picture == null) held.load(whole) }
    return held
}

/** Drags the file out of the window, into a folder or another program. */
@Composable
internal fun Modifier.dragOut(held: HeldFile): Modifier {
    val files = LocalDesk.current?.files ?: return this
    val kept = held.kept ?: return this
    // With a drawing of its own. Without one it draws what is inside from a copy, which does not
    // follow the hover colour and the line of the focus.
    return dragAndDropSource({
        val picture = held.picture ?: return@dragAndDropSource
        val scale = minOf(size.width / picture.width, size.height / picture.height, 1f)
        val room = IntSize((picture.width * scale).toInt(), (picture.height * scale).toInt())
        drawImage(picture, dstOffset = IntOffset((size.width.toInt() - room.width) / 2, (size.height.toInt() - room.height) / 2), dstSize = room, alpha = 0.7f)
    }) { _ -> files.drag(kept) } // With "_ ->", because Android has another one without.
}

/** Puts the file on the clipboard. */
@Composable
internal fun rememberCopy(): suspend (HeldFile) -> Unit {
    val files = LocalDesk.current?.files
    return remember(files) { { held -> held.keep()?.let { files?.copy(it) } } }
}
