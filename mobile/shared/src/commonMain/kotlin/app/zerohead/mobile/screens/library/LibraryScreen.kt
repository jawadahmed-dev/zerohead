package app.zerohead.mobile.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.MediaChanges
import app.zerohead.mobile.data.MediaFilter
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.media
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.ListHead
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.SearchBox
import app.zerohead.mobile.desktop.columnsIn
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.desktop.tiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.LibraryItem
import app.zerohead.mobile.lib.byMemoryRecency
import app.zerohead.mobile.lib.memoryFolders
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.parts.Chip
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.deskSides
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.memory.MemoryScreen
import app.zerohead.mobile.screens.memory.NewMemoryPageRoute
import app.zerohead.mobile.screens.memory.SkillsScreen
import app.zerohead.mobile.screens.work.DeskMediaTile
import app.zerohead.mobile.screens.work.DeskViewer
import app.zerohead.mobile.screens.work.MediaScreen
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

private const val SHOWN = 48

/** Pages on a phone before **Show all**, so that the files are near. */
private const val PAGES = 5

private val parts = listOf("all" to "Everything", "pages" to "Pages", "image" to "Pictures", "video" to "Video", "audio" to "Sound", "document" to "Documents", "files" to "All files", "skills" to "Skills")

/** Everything the team wrote and made (`LibraryPage` with `LibraryTabs`). */
@Composable
internal fun LibraryScreen(here: Here) = Column {
    val available = parts.filter { it.first != "document" || here.levels.hasDocumentAttachments }
    var selected by rememberSaveable(here.company.id) { mutableStateOf("all") }
    var finding by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var turned by remember { mutableStateOf(false) }
    val part = selected.takeIf { key -> available.any { it.first == key } } ?: "all"
    val library = if (Zh.desk) InLibrary(false, top = { search, acts, end ->
        ListHead("Library", search = search, acts = acts)
        Kinds(available, part, turned, { turned = false }, end) { key, focused ->
            turned = focused
            selected = key
        }
    }) else InLibrary(finding) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", Modifier.padding(start = 4.dp).weight(1f).semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))
            val ink = Zh.colors.textSecondary
            IconButton(Lucide.SlidersHorizontal, "Search and filter", Modifier.background(if (finding) Zh.colors.current else Color.Transparent, ControlShape), color = ink, size = 20.dp) { finding = !finding }
            if (part == "all" || part == "pages") IconButton(Lucide.Plus, "Write a page", color = ink, size = 22.dp) { here.go(NewMemoryPageRoute()) }
        }
        Filters(available.map { Filter(it.first, it.second) }, part, { selected = it }, over = 0.dp)
    }
    when (part) {
        "all" -> Everything(here, library)
        "pages" -> MemoryScreen(here, null, library)
        "skills" -> SkillsScreen(here, false, null, library)
        else -> androidx.compose.runtime.key(part) { MediaScreen(here, if (part == "files") "all" else part, library) }
    }
}

/** The kinds as one quiet row, which goes on under itself in a narrow list. Each part draws it anew, so the one that was [turned] to with the keyboard takes it again. */
@Composable
private fun Kinds(all: List<Pair<String, String>>, now: String, turned: Boolean, taken: () -> Unit, end: (@Composable () -> Unit)?, choose: (String, focused: Boolean) -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!turned) return@LaunchedEffect
        withFrameNanos {}
        val _ = runCatching { focus.requestFocus() }
        taken()
    }
    FlowRow(Modifier.padding(top = 10.dp).onFocusChanged { focused = it.hasFocus }.wider(9.dp).selectableGroup(), Arrangement.spacedBy(2.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        for ((key, name) in all) Chip(name, key == now, if (key == now) Modifier.focusRequester(focus) else Modifier) { if (key != now) choose(key, focused) }
        if (end != null) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.padding(horizontal = 9.dp)) { end() }
        }
    }
}

/** The button of the Library in a window for a new page. */
@Composable
internal fun WritePage(here: Here, agent: String? = null) = OutlineButton("Write a page", icon = Lucide.Plus) { here.go(NewMemoryPageRoute(agent)) }

/** Pages and files: what waits for the owner, then the pages as rows, then the files as small pictures. */
@Composable
private fun Everything(here: Here, library: InLibrary) {
    var search by rememberSaveable { mutableStateOf("") }
    var maker by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(search.trim()) }
    var limit by rememberSaveable(query, maker) { mutableIntStateOf(SHOWN) }
    var allPages by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(search) {
        delay(250)
        query = search.trim()
    }
    val pages = here.all.pages
    val found = rememberLive(here.computer, here.key("library/$query"), { MemoryChanges.pages(it, null) }, ask = query.isNotEmpty()) { here.api.memory().search(query) }
    val filters = MediaFilter("all", "", maker, query, null)
    val api = here.api.media
    val media = rememberLive(here.computer, here.key("library/media/$filters"), MediaChanges::list) { api.list(filters) }
    val first = media.value
    var later by remember(filters, first) { mutableStateOf(emptyList<MediaItem>()) }
    var next by remember(filters, first) { mutableStateOf(first?.next) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<MediaItem?>(null) }
    val work = rememberWork()

    val narrowed = query.isNotEmpty() || maker.isNotEmpty()
    val snippets = if (query.isEmpty()) emptyMap() else found.value.orEmpty().associate { hit -> hit.path to hit.snippet.joinToString("") { it.text } }
    val written = pages.value.orEmpty().filter { page ->
        (query.isEmpty() || page.path in snippets || page.title.contains(query, ignoreCase = true)) && (maker.isEmpty() || LibraryItem.Page(page).maker == maker)
    }.byMemoryRecency()
    val files = first?.items.orEmpty() + later
    val waiting = here.all.proposals.value.orEmpty().sortedBy { it.createdAt }
    val problem = pages.error ?: media.error ?: found.error.takeIf { query.isNotEmpty() }
    val loading = problem == null && (pages.value == null || first == null || (query.isNotEmpty() && found.value == null))
    val makers = listOf(Option("", "Made by anyone"), Option("owner", "You")) + (here.all.agentList + here.all.archivedAgents).map { Option(it.id, it.name) }
    val desk = Zh.desk
    val beside = here.standsBeside()
    val opened = beside.idOf<MemoryPageRoute> { if (it.agent == null) it.path else "" }
    Sized(desk) { columns, width -> Screen(wide = Wide.LIST, top = 4.dp) {
        item("head") {
            if (desk) library.top({ SearchBox(search, { search = it }, "Search everything") }, { WritePage(here) }) { Select("Made by", makers, maker, { maker = it }, compact = true) }
            else library.head()
            if (!desk && (library.finding || search.isNotEmpty() || maker.isNotEmpty())) Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                Input(search, { search = it }, "Search everything", placeholder = "Search everything")
                Select("Made by", makers, maker, { maker = it })
            }
            if (!narrowed) ReviewCard(here, null, waiting) { path -> pages.value.orEmpty().any { it.path == path } }
            if (problem != null) Failed(problem, modifier = Modifier.padding(top = 12.dp)) {
                pages.refresh()
                media.refresh()
                if (query.isNotEmpty()) found.refresh()
            } else if (loading) Loading("Loading.")
            else if (written.isEmpty() && files.isEmpty()) Note(nothing(narrowed), Modifier.padding(top = 20.dp))
        }
        if (written.isNotEmpty()) {
            item("pages") { Part("Company memory, what everybody knows") }
            val shown = if (narrowed || allPages) written else written.take(PAGES)
            if (desk) items(shown, { "page/${it.path}" }) { DeskPageRow(here, it, opened == it.path, beside == null, width, snippet = snippets[it.path]) } else
            items(shown, { "page/${it.path}" }) { page ->
                val item = LibraryItem.Page(page)
                PageRow(page.title, madeWords(here, item.maker, item.at).ifEmpty { memoryFolders[page.path.substringBefore('/')].orEmpty() }, snippets[page.path]) { here.go(MemoryPageRoute(page.path)) }
            }
            if (!narrowed && written.size > PAGES) item("pages/all") {
                PlainButton(if (allPages) "Show fewer pages" else "Show all ${written.size} pages", icon = if (allPages) Lucide.ChevronUp else Lucide.ChevronDown) { allPages = !allPages }
            }
        }
        if (files.isNotEmpty()) {
            item("files") { Part("Files") }
            if (!desk) fileGrid(here, files.take(limit), columns) { open = it.attachment.id }
            else tiles(files.take(limit), columns, { it.attachment.id }) { item ->
                DeskMediaTile(here, item, { open = item.attachment.id }, { deleting = item }) { Note(madeWords(here, item.attachment.agentId ?: "owner", item.attachment.createdAt)) }
            }
        }
        if (!loading && (files.size > limit || next != null)) item("more") {
            OutlineButton(if (work.busy) "Loading…" else "Show more files", Modifier.padding(top = 12.dp), enabled = !work.busy) {
                val more = next
                if (more == null || files.size > limit) limit += SHOWN
                else work.run {
                    val page = api.list(filters, more)
                    later = (later + page.items).distinctBy { it.attachment.id }
                    next = page.next
                    limit += SHOWN
                }
            }
            Trouble(work.error)
        }
    } }
    open?.let { id ->
        val item = files.firstOrNull { it.attachment.id == id }
        if (desk) DeskViewer(here, files.take(limit).filter { it.attachment.kind != "link" }, id, { open = it }, media::refresh) { open = null }
        else if (item != null) FileSheet(here, item, { open = null }) { open = null; deleting = item }
    }
    deleting?.let { entry ->
        ConfirmSheet("Delete attachment?", entry.attachment.title, "Delete", { deleting = null }, calm = true) {
            api.delete(entry.attachment.id, entry.attachment.chatId)
            deleting = null
            media.refresh()
        }
    }
}

private fun nothing(filtered: Boolean) = if (filtered) "Nothing here matches." else "Nothing here yet. What your team writes and makes comes here."

/** How many small pictures stand beside each other here, and how wide the list is. */
@Composable
private fun Sized(desk: Boolean, content: @Composable (columns: Int, width: Dp) -> Unit) =
    if (!desk) content(fileColumns, 0.dp)
    else Room { room ->
        val width = room - deskSides(room, Wide.LIST) * 2
        // Beside an open page they are a little smaller, so that three fit.
        content(columnsIn(width, if (width < 520.dp) 112.dp else 132.dp).coerceAtLeast(2), width)
    }
