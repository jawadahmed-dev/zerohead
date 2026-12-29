package app.zerohead.mobile.screens.work

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.zerohead.mobile.data.forGallery
import app.zerohead.mobile.data.media
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.HeldFile
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.MoreButton
import app.zerohead.mobile.desktop.OverTheDesk
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.WithActs
import app.zerohead.mobile.desktop.dragOut
import app.zerohead.mobile.desktop.rememberCopy
import app.zerohead.mobile.desktop.rememberHeld
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.CsvTable
import app.zerohead.mobile.lib.PREVIEW_BYTES
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.csvTable
import app.zerohead.mobile.lib.documentLabel
import app.zerohead.mobile.lib.previewText
import app.zerohead.mobile.model.LibraryAttachment
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.CenterLine
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Spinner
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.OverTheApp
import app.zerohead.mobile.platform.overTheApp
import app.zerohead.mobile.platform.rememberPhoneFileViewer
import app.zerohead.mobile.screens.chats.OldChatRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.attachmentBytes
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/** Where a file came from, and the way there. [go] is null when only its name is known. */
internal class FileSource(val words: String, val go: (() -> Unit)?)

internal fun MediaItem.source(here: Here): FileSource {
    val file = attachment
    val words = when (sourceKind) {
        "standalone_chat" -> chatTitle ?: "Chat"
        "assistant" -> taskTitle ?: "Chat"
        else -> listOfNotNull(taskNumber?.let { "#$it" }, taskTitle).joinToString(" ").ifBlank { "Task" }
    }
    val bot = assistantId ?: file.agentId
    return FileSource(words, when {
        sourceKind == "standalone_chat" && file.chatId != null -> ({ here.go(OldChatRoute(file.chatId)) })
        sourceKind == "assistant" && file.taskId != null && bot != null -> ({ here.openChat(file.taskId, here.all.nameOf(bot)) })
        file.taskId != null -> ({ here.go(TaskRoute(file.taskId)) })
        else -> null
    })
}

internal fun MediaItem.uploader() =
    if (sourceKind == "standalone_chat") agentName ?: "Chat" else if (attachment.agentId != null) agentName ?: "Agent" else "You"

internal fun LibraryAttachment.address(): String? = url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }

private fun hostOf(address: String) = address.substringAfter("://").substringBefore('/').substringBefore('?')

private fun iconOf(kind: String): ImageVector = when (kind) {
    "image" -> Lucide.Image
    "video" -> Lucide.Play
    "audio" -> Lucide.AudioLines
    "link" -> Lucide.ExternalLink
    else -> Lucide.FileText
}

/** What can be done with a file. The same behind a right click, the button beside its name and in the viewer. */
@Composable
private fun rememberActs(here: Here, item: MediaItem, held: HeldFile, work: Work, open: (() -> Unit)?, delete: () -> Unit): List<Act> {
    val viewer = rememberPhoneFileViewer()
    val copy = rememberCopy()
    val address = item.attachment.address()
    val browser = LocalUriHandler.current
    val source = item.source(here)
    return buildList {
        if (address != null) add(Act("Open in the browser", Lucide.ExternalLink) { work.run { browser.openUri(address) } })
        else {
            if (open != null) add(Act("Open", Lucide.Eye, run = open))
            if (viewer != null) {
                add(Act("Open with its own program", Lucide.ExternalLink) { work.run { viewer.view(held.file()) } })
                add(Act("Save a copy", Lucide.Download) { work.run { viewer.share(held.file()) } })
            }
            add(Act("Copy", Lucide.Copy) { work.run { copy(held) } })
        }
        source.go?.let { add(Act("Go to ${source.words}", Lucide.ArrowRight, run = it)) }
        add(Act("Delete", Lucide.Trash2, run = delete))
    }
}

/** One file as a tile. [under] is what stands below its name: in the Library who made it, in the files where it is from. */
@Composable
internal fun DeskMediaTile(here: Here, item: MediaItem, open: () -> Unit, delete: () -> Unit, under: @Composable ColumnScope.() -> Unit) {
    val file = item.attachment
    val held = rememberHeld(here, remember(file) { file.forGallery() })
    val work = rememberWork()
    val address = file.address()
    val browser = LocalUriHandler.current
    val acts = rememberActs(here, item, held, work, open.takeIf { address == null }, delete)
    val colors = Zh.colors
    WithActs(file.title, acts) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(CardShape).background(colors.side)
                    .press(shape = CardShape, label = "Open") { if (address != null) work.run { browser.openUri(address) } else open() }
                    // Inside, because it draws from a copy that does not follow the hover colour and the line of the focus.
                    .dragOut(held)
                    .semantics { contentDescription = "Open ${if (address != null) "link" else file.kind}: ${file.title}" },
                Alignment.Center,
            ) {
                val picture = held.picture
                if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else if (file.kind == "image" && held.problem == null) Spinner(color = colors.textMuted)
                else Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(iconOf(file.kind), size = 18.dp, color = colors.textSecondary)
                    val words = when {
                        address != null -> hostOf(address)
                        file.kind == "document" -> listOfNotNull(documentLabel(file.mimeType), file.bytes?.let(::attachmentBytes)).joinToString(" · ")
                        else -> file.bytes?.let(::attachmentBytes)
                    }
                    if (words != null) Text(words, style = Zh.type.small, color = colors.textSecondary, maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(file.title, Modifier.weight(1f), Zh.type.cardTitle, maxLines = 2)
                MoreButton("More for ${file.title}", acts)
            }
            under()
            Trouble(work.error ?: held.problem)
        }
    }
}

/** Under a file's name on the pages for files: what it says, where it is from, who gave it and how large it is. */
@Composable
internal fun FileFacts(here: Here, item: MediaItem) {
    val file = item.attachment
    file.caption?.let { Text(it, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 2) }
    val source = item.source(here)
    val go = source.go
    if (go != null) TextLink(source.words, onClick = go) else Note(source.words)
    Note(listOfNotNull(item.uploader(), agoWords(file.createdAt, here.all.now), file.bytes?.takeIf { it > 0 }?.let(::attachmentBytes)).joinToString(" · "))
}

/**
 * Files over the whole window, one at a time. The arrow keys go through [items], and Esc closes it.
 * Pictures and text are shown here. A video, a sound, a PDF or a table opens in the program that this
 * computer has for it.
 */
@Composable
internal fun DeskViewer(here: Here, items: List<MediaItem>, open: String, onOpen: (String) -> Unit, onDeleted: () -> Unit, close: () -> Unit) {
    val at = items.indexOfFirst { it.attachment.id == open }
    val item = items.getOrNull(at)
    if (item == null) {
        LaunchedEffect(open) { close() }
        return
    }
    val keys = LocalDesk.current?.keys
    val file = item.attachment
    val several = items.size > 1
    fun step(by: Int) = onOpen(items[(at + by + items.size) % items.size].attachment.id)
    var deleting by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    OverTheDesk()
    Dialog(close, overTheApp()) {
        OverTheApp()
        LaunchedEffect(Unit) { val _ = focus.requestFocus() }
        val held = androidx.compose.runtime.key(file.id) { rememberHeld(here, remember(file) { file.forGallery() }, shows = true, whole = true) }
        val work = rememberWork()
        val acts = rememberActs(here, item, held, work, null) { deleting = true }
        val viewer = rememberPhoneFileViewer()
        val colors = Zh.colors
        Column(
            Modifier.fillMaxSize().background(colors.page).semantics { paneTitle = file.title }.onKeyEvent { event ->
                when {
                    !several || keys == null -> false
                    keys.pressed(Shortcut.LEFT, event) -> true.also { step(-1) }
                    keys.pressed(Shortcut.RIGHT, event) -> true.also { step(1) }
                    else -> false
                }
            }.focusRequester(focus).focusable(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(file.title, Modifier.semantics { heading() }, Zh.type.cardTitle, maxLines = 1)
                    Note(listOfNotNull(file.bytes?.let(::attachmentBytes), "${at + 1} of ${items.size}".takeIf { several }, item.uploader(), agoWords(file.createdAt, here.all.now)).joinToString(" · "))
                }
                val source = item.source(here)
                source.go?.let { go ->
                    PlainButton(source.words, Modifier.widthIn(max = 260.dp)) {
                        close()
                        go()
                    }
                }
                if (viewer != null) OutlineButton("Save a copy", icon = Lucide.Download, enabled = !work.busy) { work.run { viewer.share(held.file()) } }
                MoreButton("More for ${file.title}", acts)
                IconButton(Lucide.X, "Close", key = Shortcut.CLOSE, onClick = close)
            }
            Hairline()
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (several) IconButton(Lucide.ChevronLeft, "The file before", Modifier.padding(horizontal = 8.dp), size = 22.dp, key = Shortcut.LEFT) { step(-1) }
                Box(
                    // A press beside the file closes it, as in the web app.
                    Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) { detectTapGestures { close() } }.padding(20.dp),
                    Alignment.Center,
                ) {
                    val problem = held.problem
                    val again: () -> Unit = { work.run { held.load(true) } }
                    if (problem != null) Failed(problem, modifier = Modifier.widthIn(max = 480.dp), onRetry = again)
                    else androidx.compose.runtime.key(file.id) { Stage(file, held, work) }
                }
                if (several) IconButton(Lucide.ChevronRight, "The next file", Modifier.padding(horizontal = 8.dp), size = 22.dp, key = Shortcut.RIGHT) { step(1) }
            }
            val said = work.error ?: file.caption
            if (said != null) {
                Hairline()
                if (work.error != null) Trouble(said, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                else Text(said, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = colors.textSecondary)
            }
        }
        if (deleting) ConfirmSheet("Delete attachment?", file.title, "Delete", { deleting = false }, calm = true) {
            here.api.media.delete(file.id, file.chatId)
            deleting = false
            onDeleted()
            if (several) step(1) else close()
        }
    }
}

private class Shown(val picture: ImageBitmap? = null, val text: String? = null, val table: CsvTable? = null, val cut: Boolean = false)

/** Rows and columns of a small table. The first row stands out, because it names the columns in nearly every file. */
@Composable
private fun CsvPreview(table: CsvTable, cut: Boolean) {
    val columns = table.rows.maxOfOrNull { it.size } ?: 0
    Note("Showing ${table.rows.size} ${if (table.rows.size == 1) "row" else "rows"}." + if (cut) " Open it with its own program for the whole table." else "")
    SelectionContainer(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState())) {
        Row {
            repeat(columns) { column ->
                Column(Modifier.width(IntrinsicSize.Max).widthIn(max = 280.dp)) {
                    table.rows.forEachIndexed { at, row ->
                        Text(
                            row.getOrNull(column).orEmpty().replace('\n', ' ').replace('\r', ' '),
                            Modifier.fillMaxWidth().padding(end = 20.dp).padding(vertical = 5.dp), if (at == 0) Zh.type.button else Zh.type.small,
                            color = if (at == 0) Zh.colors.text else Zh.colors.textSecondary, maxLines = 1,
                        )
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Zh.colors.line))
                    }
                }
            }
        }
    }
}

@Composable
private fun Stage(file: LibraryAttachment, held: HeldFile, work: Work) {
    val viewer = rememberPhoneFileViewer()
    val text = file.mimeType in listOf("text/plain", "text/markdown", "text/csv")
    // The tile's picture is there at once, and the whole one takes its place.
    val ready = held.kept != null || held.picture != null
    val shown by produceState<Shown?>(null, ready) {
        if (!ready) return@produceState
        val bytes = runCatching { held.file().bytes }.getOrNull() ?: return@produceState
        value = withContext(Dispatchers.Default) {
            when {
                file.kind == "image" -> Shown(picture = runCatching { bytes.decodeToImageBitmap() }.getOrNull())
                text -> {
                    val words = previewText(bytes)
                    val table = if (file.mimeType == "text/csv") csvTable(words) else null
                    Shown(text = words, table = table, cut = bytes.size > PREVIEW_BYTES || table?.clipped == true)
                }
                else -> Shown()
            }
        }
    }
    val picture = shown?.picture ?: held.picture
    val words = shown?.text
    val still = Modifier.pointerInput(Unit) { detectTapGestures {} }
    when {
        picture != null -> Image(picture, file.title, still.dragOut(held).fillMaxSize(), contentScale = ContentScale.Inside)
        words != null -> Box(still.widthIn(max = 860.dp).fillMaxWidth().fillMaxHeight().clip(CardShape).background(Zh.colors.raised).verticalScroll(rememberScrollState()).padding(24.dp)) {
            when {
                words.isBlank() -> Note("This file is empty.")
                shown?.table != null -> Column { shown?.table?.let { CsvPreview(it, shown?.cut == true) } }
                else -> Column {
                    if (shown?.cut == true) Note("Showing the first ${PREVIEW_BYTES / 1024} KB. Open it with its own program for the whole text.", Modifier.padding(bottom = 12.dp))
                    if (file.mimeType == "text/markdown") MarkdownText(words)
                    else SelectionContainer { Text(words, style = Zh.type.code) }
                }
            }
        }
        shown == null -> Loading("Loading ${file.kind}…")
        else -> Column(
            still.dragOut(held).widthIn(min = 280.dp, max = 420.dp).clip(CardShape).background(Zh.colors.raised).border(1.dp, Zh.colors.line, CardShape).padding(28.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Icon(iconOf(file.kind), size = 34.dp, color = Zh.colors.textSecondary)
            Text(if (file.kind == "document") documentLabel(file.mimeType) else if (file.kind == "video") "Video" else "Sound", style = Zh.type.cardTitle)
            Note("It opens in the program this computer has for it.")
            CenterLine(Modifier.heightIn(min = 34.dp)) {
                if (viewer != null) MainButton(if (file.kind == "document") "Open" else "Play", enabled = !work.busy) { work.run { viewer.view(held.file()) } }
            }
        }
    }
}
