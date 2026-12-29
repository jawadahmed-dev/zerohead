package app.zerohead.mobile.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.media
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.lib.documentLabel
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.words
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.MEDIA_SELECTION_LIMIT
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.rememberPhoneFileViewer
import app.zerohead.mobile.platform.rememberPhonePicker
import app.zerohead.mobile.platform.thumbnail
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Ink
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Files picked for something that is not sent yet. */
@Stable
class Files internal constructor(private val api: ChatMediaApi) {
    internal val computer get() = api.computer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val picked = mutableStateListOf<PickedFile>()
    internal var locked by mutableStateOf(false)
    internal var error by mutableStateOf<String?>(null)
        private set
    private var disposed = false

    /** What `staged_upload_ids` takes: only files that are on the computer completely. */
    val ids: List<String> get() = picked.mapNotNull { it.upload }
    val busy: Boolean get() = picked.any { it.upload == null && it.error == null }
    val empty: Boolean get() = picked.isEmpty()
    val failed: Boolean get() = picked.any { it.error != null }

    /** After it was sent. */
    fun clear() {
        picked.clear()
        error = null
    }

    internal fun select(result: Result<PhoneFile>) {
        if (disposed) return
        result.fold(
            onSuccess = { file ->
                if (picked.size >= MEDIA_SELECTION_LIMIT) {
                    error = "Choose at most $MEDIA_SELECTION_LIMIT files at a time."
                    return
                }
                error = null
                val item = PickedFile(file)
                picked.add(item)
                retry(item)
            },
            onFailure = { error = it.words("The file could not be read.") },
        )
    }

    internal fun retry(item: PickedFile) {
        if (locked || item.job?.isActive == true || item.upload != null) return
        val source = item.source ?: return
        item.error = null
        item.progress = 0
        item.job = scope.launch {
            try {
                item.upload = api.stage(source) { item.progress = it }
                item.source = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                item.error = problem.words()
            }
        }
    }

    internal fun remove(item: PickedFile) {
        if (locked || !picked.remove(item)) return
        item.job?.cancel()
        item.upload?.let { id -> scope.launch { api.abortAttachment(id) } }
    }

    internal fun dispose() {
        disposed = true
        val items = picked.toList()
        picked.clear()
        scope.launch {
            items.forEach { it.job?.cancel() }
            items.forEach { it.upload?.let { id -> launch { api.abortAttachment(id) } } }
        }.invokeOnCompletion { scope.cancel() }
    }
}

@Stable
internal class PickedFile(file: PhoneFile) {
    val name = file.name
    var source: PhoneFile? = file
    val key = newKey()
    var job: Job? = null
    var upload by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0)
}

/** [key] names what is being written, so that a switch never shows another conversation's files. */
@Composable
fun rememberFiles(here: Here, key: String): Files {
    val files = remember(here.computer, here.company.id, key) { Files(ChatMediaApi(here.api)) }
    DisposableEffect(files) { onDispose(files::dispose) }
    app.zerohead.mobile.desktop.HoldRestart { !files.empty || files.busy || files.locked }
    return files
}

@Composable
fun AddFilesButton(files: Files, enabled: Boolean = true) {
    val picker = rememberPhonePicker(files::select) ?: return
    val documents = rememberLevels(files.computer).hasDocumentAttachments
    var open by remember(files) { mutableStateOf(false) }
    // A computer has one dialog for all of them.
    if (Zh.desk) return IconButton(Lucide.Paperclip, "Attach files", enabled = enabled) { picker.documents(documents) }
    Box {
        IconButton(Lucide.Paperclip, "Attach files", enabled = enabled) { open = true }
        if (open) Menu("Attach files", { open = false }) {
            MenuItem("Photos and videos", { open = false; picker.photos() }, Lucide.Images)
            MenuItem("Choose files", { open = false; picker.documents(documents) }, Lucide.Folder)
        }
    }
}

/** Adds files to a task that exists already. */
@Composable
fun AttachMedia(here: Here, task: String, onAdded: () -> Unit) {
    val documents = here.levels.hasDocumentAttachments
    val label = if (documents) "Attach files" else "Attach media"
    val desk = Zh.desk
    val work = rememberWork { it.words("The file could not be added.") }
    val api = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    var progress by remember { mutableStateOf(0) }
    val waiting = remember(task) { mutableStateListOf<PhoneFile>() }
    val picker = rememberPhonePicker { result -> result.fold({ waiting.add(it) }, { work.error = it.words("The file could not be read.") }) } ?: return
    var open by remember { mutableStateOf(false) }
    val next = waiting.firstOrNull()
    LaunchedEffect(next) {
        if (next == null) return@LaunchedEffect
        progress = 0
        work.error = null
        try {
            api.attach(next, task) { progress = it }
            onAdded()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            work.error = "${next.name}: ${problem.words("The file could not be added.")}"
        }
        waiting.remove(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            OutlineButton(label, icon = Lucide.Paperclip, enabled = next == null) { if (desk) picker.documents(documents) else open = true }
            if (open) Menu(label, { open = false }) {
                MenuItem("Photos and videos", { open = false; picker.photos() }, Lucide.Images)
                MenuItem("Choose files", { open = false; picker.documents(documents) }, Lucide.Folder)
            }
        }
        if (next != null) Note("Adding ${next.name}… $progress%")
        Trouble(work.error)
    }
}

@Composable
fun PickedFiles(files: Files) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (item in files.picked) androidx.compose.runtime.key(item.key) {
            Raised {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name)
                        if (item.upload == null && item.error == null) Note("Uploading… ${item.progress}%")
                        Trouble(item.error)
                        if (item.error != null) PlainButton("Retry upload", enabled = !files.locked) { files.retry(item) }
                    }
                    IconButton(Lucide.X, "Remove ${item.name}", enabled = !files.locked) { files.remove(item) }
                }
            }
        }
        Trouble(files.error)
    }
}

/** Files are read through the same company or old-chat scope they came from. */
@Composable
fun Gallery(here: Here, files: List<Attachment>, onDeleted: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (file in files) androidx.compose.runtime.key(here.company.id, file.id, file.chatId) {
            GalleryFile(here, file, onDeleted)
        }
    }
}

@Composable
private fun GalleryFile(here: Here, file: Attachment, onDeleted: (() -> Unit)?) {
    var deleting by remember { mutableStateOf(false) }
    val viewer = rememberPhoneFileViewer()
    val work = rememberWork()
    val api = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    val uri = LocalUriHandler.current
    val url = file.url?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var downloaded by remember { mutableStateOf<PhoneFile?>(null) }
    LaunchedEffect(api, file.id, viewer) {
        if (file.kind != "image" || viewer == null) return@LaunchedEffect
        try {
            val media = api.attachment(file)
            image = thumbnail(media)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The title remains and opening it can retry the read.
        }
    }
    val open = when {
        url != null -> ({ work.run { uri.openUri(url) } })
        viewer != null -> ({
            work.run {
                val media = downloaded ?: api.attachment(file).also { downloaded = it }
                viewer.view(media)
            }
        })
        else -> null
    }
    Ink(Zh.colors.text) {
        Raised {
            image?.let {
                Image(it, null, Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(bottom = 4.dp))
            }
            ListRow(file.title, file.caption, open?.takeUnless { work.busy }, line = false)
            if (file.kind == "document") Note(listOfNotNull(documentLabel(file.mimeType), file.bytes?.let(::attachmentBytes)).joinToString(" · "))
            Actions {
                if (viewer != null && url == null) PlainButton(if (Zh.desk) "Save a copy" else "Share file", enabled = !work.busy) {
                    work.run { viewer.share(downloaded ?: api.attachment(file).also { downloaded = it }) }
                }
                if (onDeleted != null) PlainButton("Delete", enabled = !work.busy) { deleting = true }
            }
            Trouble(work.error)
        }
    }
    if (deleting) ConfirmSheet("Delete ${file.title}?", "It is removed from this task for good.", "Delete", { deleting = false }, calm = true) {
        here.api.media.delete(file.id, null)
        deleting = false
        onDeleted?.invoke()
    }
}

internal fun attachmentBytes(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes + 512) / 1024} KB"
    else -> {
        val tenths = (bytes * 10 + 524_288) / 1_048_576
        "${tenths / 10}.${tenths % 10} MB"
    }
}
