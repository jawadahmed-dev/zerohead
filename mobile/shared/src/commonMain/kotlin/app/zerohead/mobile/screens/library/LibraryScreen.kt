package app.zerohead.mobile.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.MediaChanges
import app.zerohead.mobile.data.MediaFilter
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.media
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Tiled
import app.zerohead.mobile.desktop.tiles
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.LibraryItem
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.byMemoryRecency
import app.zerohead.mobile.lib.memoryFolders
import app.zerohead.mobile.lib.mergeLibrary
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.Tabs
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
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
    val part = selected.takeIf { key -> available.any { it.first == key } } ?: "all"
    if (Zh.desk) Tabs(available.map { Option(it.first, it.second) to null }, part, { selected = it }, Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp))
    val library = if (Zh.desk) null else InLibrary(finding) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", Modifier.padding(start = 4.dp).weight(1f).semantics { heading() }, Zh.type.say.copy(fontSize = 32.sp))
            val ink = Zh.colors.textSecondary
            IconButton(Lucide.SlidersHorizontal, "Search and filter", Modifier.background(if (finding) Zh.colors.current else Color.Transparent, ControlShape), color = ink, size = 20.dp) { finding = !finding }
            if (part == "all" || part == "pages") IconButton(Lucide.Plus, "Write a page", color = ink, size = 22.dp) { here.go(NewMemoryPageRoute()) }
        }
        Filters(available.map { Filter(it.first, it.second) }, part, { selected = it }, over = 0.dp)
    }
    when (part) {
        "all" -> if (library != null) PhoneLibrary(here, library) else Everything(here)
        "pages" -> MemoryScreen(here, null, library)
        "skills" -> SkillsScreen(here, false, null, library)
        else -> androidx.compose.runtime.key(part) { MediaScreen(here, if (part == "files") "all" else part, library) }
    }
}

/** Pages and files on a phone: what waits for the owner, then the pages as rows, then the files as small pictures. */
@Composable
private fun PhoneLibrary(here: Here, library: InLibrary) {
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
    var open by remember { mutableStateOf<MediaItem?>(null) }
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
    val columns = fileColumns
    Screen(top = 4.dp) {
        item("head") {
            library.head()
            if (library.finding || search.isNotEmpty() || maker.isNotEmpty()) Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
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
            items(if (narrowed || allPages) written else written.take(PAGES), { "page/${it.path}" }) { page ->
                val item = LibraryItem.Page(page)
                PageRow(page.title, madeWords(here, item.maker, item.at).ifEmpty { memoryFolders[page.path.substringBefore('/')].orEmpty() }, snippets[page.path]) { here.go(MemoryPageRoute(page.path)) }
            }
            if (!narrowed && written.size > PAGES) item("pages/all") {
                PlainButton(if (allPages) "Show fewer pages" else "Show all ${written.size} pages", icon = if (allPages) Lucide.ChevronUp else Lucide.ChevronDown) { allPages = !allPages }
            }
        }
        if (files.isNotEmpty()) {
            item("files") { Part("Files") }
            fileGrid(here, files.take(limit), columns) { open = it }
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
    }
    open?.let { item -> FileSheet(here, item, { open = null }) { open = null; deleting = item } }
    deleting?.let { entry ->
        ConfirmSheet("Delete attachment?", entry.attachment.title, "Delete", { deleting = null }, calm = true) {
            api.delete(entry.attachment.id, entry.attachment.chatId)
            deleting = null
            media.refresh()
        }
    }
}

/** The same in a window, in one list. */
@Composable
private fun Everything(here: Here) {
    val now = here.all.now
    var search by rememberSaveable { mutableStateOf("") }
    var maker by rememberSaveable { mutableStateOf("") }
    var query by remember { mutableStateOf(search.trim()) }
    var limit by rememberSaveable(query, maker) { mutableIntStateOf(SHOWN) }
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
    var deleting by remember { mutableStateOf<MediaItem?>(null) }
    val work = rememberWork()

    val snippets = if (query.isEmpty()) emptyMap() else found.value.orEmpty().associate { hit -> hit.path to hit.snippet.joinToString("") { it.text } }
    val mine = pages.value.orEmpty().filter { page ->
        (query.isEmpty() || page.path in snippets || page.title.contains(query, ignoreCase = true)) && (maker.isEmpty() || LibraryItem.Page(page).maker == maker)
    }
    val (items, held) = mergeLibrary(mine, first?.items.orEmpty() + later, next != null)
    val problem = pages.error ?: media.error ?: found.error.takeIf { query.isNotEmpty() }
    val loading = problem == null && (pages.value == null || first == null || (query.isNotEmpty() && found.value == null))
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val again = {
        pages.refresh()
        media.refresh()
        if (query.isNotEmpty()) found.refresh()
    }
    val everybody = here.all.agentList + here.all.archivedAgents
    val makers = listOf(Option("", "Made by anyone"), Option("owner", "You")) + everybody.map { Option(it.id, it.name) }
    Tiled { columns -> Screen(wide = Wide.LIST) {
        item(key = "head") {
            Head(columns, { Input(search, { search = it }, "Search everything", it, placeholder = "Search everything") },
                { Select("Made by", makers, maker, { maker = it }, compact = true) }, { here.go(NewMemoryPageRoute()) })
            if (problem != null) Failed(problem, modifier = Modifier.padding(top = 16.dp), onRetry = again)
            else if (loading) Loading("Loading.")
            else if (items.isEmpty() && held == 0 && next == null) Note(nothing(query.isNotEmpty() || maker.isNotEmpty()), Modifier.padding(top = 18.dp))
        }
        tiles(items.take(limit), columns, { it.key }) { item ->
            when (item) {
                is LibraryItem.Page -> PageTile(here, item.page, snippets[item.page.path]) { MadeBy(here, item.maker, item.at, now) }
                is LibraryItem.File -> DeskMediaTile(here, item.media, { open = item.media.attachment.id }, { deleting = item.media }) { MadeBy(here, item.maker, item.at, now) }
            }
        }
        if (!loading && (items.size > limit || held > 0 || next != null)) item(key = "more") {
            OutlineButton(if (work.busy) "Loading…" else "Show more", Modifier.padding(top = 12.dp), enabled = !work.busy) {
                val more = next
                if (more == null || items.size > limit + SHOWN) limit += SHOWN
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
        DeskViewer(here, items.take(limit).filterIsInstance<LibraryItem.File>().map { it.media }.filter { it.attachment.kind != "link" }, id, { open = it }, media::refresh) { open = null }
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

/** The Library's name, and what is over its tiles: on one line, or on two where it is a narrow list. */
@Composable
private fun Head(columns: Int, search: @Composable (Modifier) -> Unit, maker: @Composable () -> Unit, write: () -> Unit) {
    val title: @Composable (Modifier) -> Unit = { Text("Library", it.semantics { heading() }, Zh.type.say) }
    val add: @Composable () -> Unit = { MainButton("Write a page", icon = Lucide.Plus, onClick = write) }
    val line = Arrangement.spacedBy(12.dp)
    if (columns > 2) Row(Modifier.fillMaxWidth(), line, Alignment.CenterVertically) {
        title(Modifier.weight(1f))
        search(Modifier.width(300.dp))
        maker()
        add()
    } else Column(verticalArrangement = line) {
        Row(Modifier.fillMaxWidth(), line, Alignment.CenterVertically) {
            title(Modifier.weight(1f))
            add()
        }
        // Beside an open page there is no room for both in one line.
        if (columns == 1) {
            search(Modifier)
            maker()
        } else Row(Modifier.fillMaxWidth(), line, Alignment.CenterVertically) {
            search(Modifier.weight(1f))
            maker()
        }
    }
}

@Composable
private fun PageTile(here: Here, page: MemoryPageInfo, snippet: String?, by: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(CardShape).background(Zh.colors.raised).press(shape = CardShape) { here.go(MemoryPageRoute(page.path)) }
        .semantics(mergeDescendants = true) {}.heightIn(min = 132.dp).padding(16.dp),
    Arrangement.spacedBy(6.dp),
) {
    Text(page.title, style = Zh.type.cardTitle)
    val under = snippet?.ifBlank { null } ?: memoryFolders[page.path.substringBefore('/')]
    if (under != null) Text(under, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 3)
    by()
}

@Composable
private fun MadeBy(here: Here, maker: String?, at: Long, now: Long) {
    val name = if (maker == "owner") "You" else maker?.let(here.all::nameOf)
    val words = listOfNotNull(name, at.takeIf { it > 0 }?.let { agoWords(it, now) }).joinToString(", ")
    if (words.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (maker != null && maker != "owner") AgentFace(maker, name.orEmpty(), mood = Mood.IDLE, size = 20.dp)
        Note(words)
    }
}
