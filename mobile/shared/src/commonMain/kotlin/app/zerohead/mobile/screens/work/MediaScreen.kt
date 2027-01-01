package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.ListHead
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.desktop.Tiled
import app.zerohead.mobile.desktop.tiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.library.FileSheet
import app.zerohead.mobile.screens.library.InLibrary
import app.zerohead.mobile.screens.library.fileColumns
import app.zerohead.mobile.screens.library.fileGrid
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

/** [only] is the part of the Library it shows, and [library] what the Library on a phone puts over it. */
@Composable
internal fun MediaScreen(here: Here, only: String = "all", library: InLibrary? = null) {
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
    if (Zh.desk) Tiled(least = 176.dp) { columns ->
        Screen(if (library == null) here.onBack else null, wide = Wide.LIST) {
            item {
                val find = @Composable { SearchBox(search, { search = it }, "Search media", placeholder = "Search titles and tasks") }
                if (library != null) library.top(find, null, null) else ListHead(titles.getValue(only), search = find)
                FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (count != null) Text(count, Modifier.padding(end = 6.dp), color = Zh.colors.textSecondary)
                    if (only == "all") Select("Kind of file", kinds(here).map { Option(it.value, it.label) }, type, { type = it }, compact = true)
                    Select("Source", sources, source, { source = it }, compact = true)
                    Select("Uploader", uploaders, uploader, { uploader = it }, compact = true)
                    Select("Date range", ranges, days, range, compact = true)
                    if (filtered) PlainButton("Clear filters", onClick = clear)
                }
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
    } else {
        var looking by rememberSaveable { mutableStateOf(false) }
        var shown by remember { mutableStateOf<MediaItem?>(null) }
        val columns = fileColumns
        Screen(here.onBack, top = if (library == null) 20.dp else 4.dp) {
            item {
                library?.head?.invoke()
                if (library == null) {
                    Say(titles.getValue(only), count)
                    PlainButton("Search and filter", icon = Lucide.SlidersHorizontal) { looking = !looking }
                }
                if (library?.finding == true || looking || filtered || search.isNotEmpty()) Column(Modifier.padding(top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Input(search, { search = it }, "Search media", placeholder = "Search titles, captions, tasks and chats")
                    if (only == "all") Filters(kinds(here), type, { type = it }, over = 0.dp)
                    Select("Source", sources, source, { source = it })
                    Select("Uploader", uploaders, uploader, { uploader = it })
                    Select("Date range", ranges, days, range)
                    if (filtered) PlainButton("Clear filters", onClick = clear)
                }
                if (library != null && count != null && firstPage?.total != 0) Text(count, Modifier.padding(top = 10.dp), color = Zh.colors.textSecondary)
            }
            live(media, "Loading media…") {
                val (rows, next) = pagination
                if (rows.isEmpty()) item { Note(if (filtered) "No media matches these filters" else "No media in this company yet", Modifier.padding(top = 20.dp)) }
                fileGrid(here, rows, columns) { shown = it }
                if (next != null) item { LoadMore(Modifier.padding(top = 12.dp)) { val page = api.list(filters, next); pagination.append(page.items, page.next) } }
            }
        }
        shown?.let { entry -> FileSheet(here, entry, { shown = null }) { shown = null; deleting = entry } }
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
