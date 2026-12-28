package app.zerohead.mobile.screens.work

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalUriHandler
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.chats.OldChatRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shell.Here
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
    Screen(here.onBack) {
        item {
            Say(titles.getValue(only), media.value?.let { "${it.total} ${if (it.total == 1) "item" else "items"}" })
            Input(search, { search = it }, "Search media", placeholder = "Search titles, captions, tasks and chats")
            if (only == "all") Filters(listOf(Filter("all", "All media"), Filter("image", "Images"), Filter("video", "Videos"), Filter("audio", "Audio"), Filter("links", "Links & media")), type, { type = it })
            Select("Source", listOf(Option("", "All sources"), Option("task", "Tasks"), Option("assistant", "Chats with bots"), Option("standalone_chat", "Old chats")), source, { source = it })
            Select("Uploader", listOf(Option("", "Anyone"), Option("owner", "You (Owner)")) + here.all.agentList.map { Option(it.id, it.name) }, uploader, { uploader = it })
            Select("Date range", listOf(Option(0, "Any time")) + listOf(7, 30, 90).map { Option(it, "Last $it days") }, days, {
                days = it
                cutoff = if (it == 0) null else here.all.now - it * 86_400_000L
            })
            if (filtered) PlainButton("Clear filters") {
                search = ""
                query = ""
                type = only
                source = ""
                uploader = ""
                days = 0
                cutoff = null
            }
        }
        live(media, "Loading media…") {
            val (rows, next) = pagination
            if (rows.isEmpty()) item { Note(if (filtered) "No media matches these filters" else "No media in this company yet") }
            items(rows, key = { it.attachment.id }) { entry ->
                MediaTile(here, entry) { deleting = entry }
            }
            if (next != null) item {
                val work = rememberWork()
                OutlineButton(if (work.busy) "Loading…" else "Load more", enabled = !work.busy) {
                    work.run {
                        val page = api.list(filters, next)
                        pagination.append(page.items, page.next)
                    }
                }
                Trouble(work.error)
            }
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

private val titles = mapOf("all" to "All files", "image" to "Pictures", "video" to "Video", "audio" to "Sound")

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
    val source = when (item.sourceKind) {
        "standalone_chat" -> item.chatTitle ?: "Chat"
        "assistant" -> item.taskTitle ?: "Chat"
        else -> listOfNotNull(item.taskNumber?.let { "#$it" }, item.taskTitle).joinToString(" ").ifBlank { "Task" }
    }
    Card {
        if (file.kind == "link") {
            val url = file.url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            if (url != null) OutlineButton(url.substringAfter("://").substringBefore('/').substringBefore('?')) { uriHandler.openUri(url) }
            Label(file.title)
            file.caption?.let { Text(it) }
        } else Gallery(here, listOf(file.forGallery()))
        when {
            item.sourceKind == "standalone_chat" && file.chatId != null -> TextLink(source) { here.go(OldChatRoute(file.chatId)) }
            item.sourceKind == "assistant" && file.taskId != null && (item.assistantId ?: file.agentId) != null ->
                TextLink(source) { here.openChat(file.taskId, here.all.nameOf(item.assistantId ?: file.agentId)) }
            file.taskId != null -> TextLink(source) { here.go(TaskRoute(file.taskId)) }
            else -> Note(source)
        }
        val uploader = if (item.sourceKind == "standalone_chat") item.agentName ?: "Chat"
            else if (file.agentId != null) item.agentName ?: "Agent" else "You"
        Note(listOfNotNull(uploader, agoWords(file.createdAt, here.all.now), file.bytes?.let(::attachmentBytes)).joinToString(" · "))
        PlainButton("Delete attachment", onClick = delete)
    }
}

private fun attachmentBytes(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes + 512) / 1024} KB"
    else -> {
        val tenths = (bytes * 10 + 524_288) / 1_048_576
        "${tenths / 10}.${tenths % 10} MB"
    }
}
