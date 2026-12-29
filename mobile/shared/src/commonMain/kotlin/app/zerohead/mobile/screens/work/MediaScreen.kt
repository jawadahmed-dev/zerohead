package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.Tiled
import app.zerohead.mobile.desktop.tiles
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.attachmentBytes
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** [only] is the part of the Library it shows. */
@Composable
internal fun MediaScreen(here: Here, only: String = "all") {
    var type by rememberSaveable { mutableStateOf(only) }
    var source by rememberSaveable { mutableStateOf("") }
    var uploader by rememberSaveable { mutableStateOf("") }
    var days by rememberSaveable { mutableStateOf(0) }
    var cutoff by rememberSaveable { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(search.trim()) }
    LaunchedEffect(search) { delay(300); query = search.trim() }
    val filters = MediaFilter(type, source, uploader, query, cutoff)
    val api = here.api.media
    val media = rememberLive(here.computer, here.key("media/$filters"), MediaChanges::list) { api.list(filters) }
    val filtered = filters != MediaFilter(only, "", "", "", null)
    var deleting by remember { mutableStateOf<MediaItem?>(null) }
    val firstPage = media.value
    val pagination = remember(filters, firstPage) { MediaPagination(firstPage?.items.orEmpty(), firstPage?.next) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val count = media.value?.let { "${it.total} ${if (it.total == 1) "item" else "items"}" }
    val clear = {
        search = ""
        query = ""
        type = only
        source = ""
        uploader = ""
        days = 0
        cutoff = null
    }
    val sources = listOf(Option("", "All sources"), Option("task", "Tasks"), Option("assistant", "Chats with bots"), Option("standalone_chat", "Old chats"))
    val uploaders = listOf(Option("", "Anyone"), Option("owner", "You (Owner)")) + here.all.agentList.map { Option(it.id, it.name) }
    val ranges = listOf(Option(0, "Any time")) + listOf(7, 30, 90).map { Option(it, "Last $it days") }
    val range: (Int) -> Unit = {
        days = it
        cutoff = if (it == 0) null else here.all.now - it * 86_400_000L
    }
    if (Zh.desk) Tiled { columns ->
        Screen(here.onBack, wide = Wide.LIST) {
            item {
                Say(titles.getValue(only), count)
                Actions(Modifier.padding(top = 14.dp)) {
                    Input(search, { search = it }, "Search media", Modifier.widthIn(max = 340.dp), placeholder = "Search titles, captions, tasks and chats")
                    Select("Source", sources, source, { source = it }, compact = true)
                    Select("Uploader", uploaders, uploader, { uploader = it }, compact = true)
                    Select("Date range", ranges, days, range, compact = true)
                    if (filtered) PlainButton("Clear filters", onClick = clear)
                }
                if (only == "all") Filters(kinds(here), type, { type = it })
            }
            live(media, "Loading media…") {
                val (rows, next) = pagination
                if (rows.isEmpty()) item { Note(if (filtered) "No media matches these filters" else "No media in this company yet", Modifier.padding(top = 18.dp)) }
                tiles(rows, columns, { it.attachment.id }) { entry ->
                    DeskMediaTile(here, entry, { open = entry.attachment.id }, { deleting = entry }) { FileFacts(here, entry) }
                }
                if (next != null) item { LoadMore(Modifier.padding(top = 18.dp)) { val page = api.list(filters, next); pagination.append(page.items, page.next) } }
            }
        }
        open?.let { id -> DeskViewer(here, pagination.component1().filter { it.attachment.kind != "link" }, id, { open = it }, media::refresh) { open = null } }
    } else Screen(here.onBack) {
        item {
            Say(titles.getValue(only), count)
            Input(search, { search = it }, "Search media", placeholder = "Search titles, captions, tasks and chats")
            if (only == "all") Filters(kinds(here), type, { type = it })
            Select("Source", sources, source, { source = it })
            Select("Uploader", uploaders, uploader, { uploader = it })
            Select("Date range", ranges, days, range)
            if (filtered) PlainButton("Clear filters", onClick = clear)
        }
        live(media, "Loading media…") {
            val (rows, next) = pagination
            if (rows.isEmpty()) item { Note(if (filtered) "No media matches these filters" else "No media in this company yet") }
            items(rows, key = { it.attachment.id }) { entry ->
                MediaTile(here, entry) { deleting = entry }
            }
            if (next != null) item { LoadMore { val page = api.list(filters, next); pagination.append(page.items, page.next) } }
        }
    }
    deleting?.let { entry ->
        ConfirmSheet("Delete attachment?", entry.attachment.title, "Delete", { deleting = null }, calm = true) {
            api.delete(entry.attachment.id, entry.attachment.chatId)
            deleting = null
            media.refresh()
        }
    }
}

private fun kinds(here: Here) = listOfNotNull(
    Filter("all", "All media"), Filter("image", "Images"), Filter("video", "Videos"), Filter("audio", "Audio"),
    if (here.levels.hasDocumentAttachments) Filter("document", "Documents") else null, Filter("links", "Links & media"),
)

@Composable
private fun LoadMore(modifier: Modifier = Modifier, load: suspend () -> Unit) {
    val work = rememberWork()
    OutlineButton(if (work.busy) "Loading…" else "Load more", modifier, enabled = !work.busy) { work.run(load) }
    Trouble(work.error)
}

private val titles = mapOf("all" to "All files", "image" to "Pictures", "video" to "Video", "audio" to "Sound", "document" to "Documents")

private class MediaPagination(first: List<MediaItem>, cursor: String?) {
    private var rows by mutableStateOf(first)
    private var next by mutableStateOf(cursor)
    operator fun component1() = rows
    operator fun component2() = next

    fun append(items: List<MediaItem>, cursor: String?) {
        rows = (rows + items).distinctBy { it.attachment.id }
        next = cursor
    }
}

@Composable
internal fun MediaTile(here: Here, item: MediaItem, delete: () -> Unit) {
    val file = item.attachment
    val uriHandler = LocalUriHandler.current
    val source = item.source(here)
    Card {
        if (file.kind == "link") {
            val url = file.address()
            if (url != null) OutlineButton(url.substringAfter("://").substringBefore('/').substringBefore('?')) { uriHandler.openUri(url) }
            Label(file.title)
            file.caption?.let { Text(it) }
        } else Gallery(here, listOf(file.forGallery()))
        val go = source.go
        if (go != null) TextLink(source.words, onClick = go) else Note(source.words)
        Note(listOfNotNull(item.uploader(), agoWords(file.createdAt, here.all.now), file.bytes?.takeUnless { file.kind == "document" }?.let(::attachmentBytes)).joinToString(" · "))
        PlainButton("Delete attachment", onClick = delete)
    }
}
