package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.library.InLibrary
import app.zerohead.mobile.screens.library.PageRow
import app.zerohead.mobile.screens.library.ReviewCard
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay

internal fun Here.canWriteMemory(agent: String?) = agent == null || all.agentList.any { it.id == agent && it.status != "archived" }

internal fun Here.memoryOwner(agent: String?) = agent?.let(all::nameOf)

@Composable
internal fun MemoryReadOnly(here: Here, agent: String?) {
    if (agent != null && here.all.agents.settled && !here.canWriteMemory(agent)) {
        val name = here.all.nameOf(agent)
        Note("$name is archived. Its memory can be read. Restore $name to change it.")
    }
}

internal fun Here.authorName(author: MemoryAuthor?) = when (author?.id) {
    "user" -> "You"
    "system" -> "zerohead"
    null -> "Unknown editor"
    else -> all.nameOf(author.id.removePrefix("agent:")).takeUnless { it == "An agent" } ?: author.name.ifBlank { "Unknown editor" }
}

/** [library] is what the Library on a phone puts over it. */
@Composable
internal fun MemoryScreen(here: Here, agent: String?, library: InLibrary? = null) {
    if (Zh.desk) return DeskPages(here, agent, library)
    val api = here.api.memory(agent)
    val pages = if (agent == null) here.all.pages else rememberLive(here.computer, here.key("memory/$agent"), { MemoryChanges.pages(it, agent) }) { api.pages() }
    val proposals = memoryProposals(here, agent)
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf("") }
    var titleSort by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val current = proposals.value.orEmpty().sortedBy { it.createdAt }
    var looking by rememberSaveable { mutableStateOf(false) }
    val finding = library?.finding == true || looking || listOf(query, folder, editor).any { it.isNotEmpty() } || titleSort
    Screen(here.onBack, top = if (library == null) 20.dp else 4.dp) {
        if (library != null) item("library") { library.head() }
        live(pages, "Loading your memory.") { list ->
            item {
                val (title, sub) = memoryHeading(list.size, 0, here.memoryOwner(agent))
                if (library == null) Say(title, sub)
                else if (list.isEmpty()) Note("$title $sub", Modifier.padding(top = 20.dp))
                else Text(title, Modifier.padding(top = 10.dp), color = Zh.colors.textSecondary)
                MemoryReadOnly(here, agent)
                if (library == null) Actions(Modifier.padding(top = 6.dp)) {
                    if (here.canWriteMemory(agent)) {
                        OutlineButton("New page") { here.go(NewMemoryPageRoute(agent)) }
                        PlainButton("Skills") { here.go(CompanySkillsRoute(agent)) }
                    }
                    PlainButton("Search and filter", icon = Lucide.SlidersHorizontal) { looking = !looking }
                }
                if (here.canWriteMemory(agent)) ReviewCard(here, agent, current) { path -> list.any { it.path == path } }
                if (finding) Input(query, { query = it }, "Search memory", Modifier.padding(top = 12.dp), placeholder = "Search memory")
            }
            if (query.isNotBlank()) {
                item { MemorySearchResults(here, agent, query) }
            } else if (list.isNotEmpty()) {
                val narrowed = narrow(here, list, folder, editor, titleSort)
                if (finding) item {
                    Field("Folder") { Select("Folder", listOf(Option("", "All folders")) + narrowed.folders, narrowed.folder, { folder = it }) }
                    Field("Last editor") { Select("Last editor", listOf(Option("", "All editors")) + narrowed.editors, narrowed.editor, { editor = it }) }
                    Field("Sort by") { Select("Sort by", listOf(Option(false, "Newest change"), Option(true, "Title, A to Z")), titleSort, { titleSort = it }) }
                    OutlineButton("Reset", enabled = narrowed.on) {
                        folder = ""
                        editor = ""
                        titleSort = false
                    }
                }
                val matching = narrowed.pages
                if (matching.isEmpty()) item { Note("No pages match this folder and editor.") }
                items(if (all) matching else matching.take(8), key = { it.path }) { page ->
                    val waits = current.any { it.path == page.path }
                    PageRow(
                        page.title,
                        if (waits) "A change waits for your review" else page.changedAt?.let { "${here.authorName(page.changedBy)}, ${agoWords(it, here.all.now)}" } ?: page.path,
                        waits = waits,
                    ) { here.go(MemoryPageRoute(page.path, agent)) }
                }
                if (!all && matching.size > 8) item { PlainButton("Show all ${matching.size}") { all = true } }
            }
            if (query.isBlank()) item {
                Actions(Modifier.padding(top = 10.dp)) {
                    PlainButton("See all changes", icon = Lucide.History) { here.go(MemoryChangesRoute(agent)) }
                    if (current.isNotEmpty() && !here.canWriteMemory(agent)) PlainButton("${current.size} waiting for review") { here.go(MemoryProposalsRoute(agent)) }
                }
            }
        }
    }
}

/** The pages of [folder] by [editor], with what both can be chosen from. */
internal class Narrowed(val pages: List<MemoryPageInfo>, val folders: List<Option<String>>, val folder: String, val editors: List<Option<String>>, val editor: String, val on: Boolean)

internal fun narrow(here: Here, list: List<MemoryPageInfo>, folder: String, editor: String, titleSort: Boolean): Narrowed {
    val teams = here.all.teams.value.orEmpty().associate { it.id to it.name }
    val folderOf: (String) -> String = { path ->
        val parts = path.split('/')
        when {
            parts.size < 2 -> "other"
            parts[0] == "teams" && parts.size > 2 -> "teams/${parts[1]}"
            parts[0] in memoryFolders -> parts[0]
            else -> "other"
        }
    }
    val folders = list.map { folderOf(it.path) }.distinct().map { id ->
        val label = if (id.startsWith("teams/")) teams[id.substringAfter('/')]?.let { "Team: $it" } ?: "Unknown team"
            else memoryFolders[id] ?: "Other"
        Option(id, label)
    }.sortedBy { it.label }
    val editors = list.distinctBy { it.changedBy?.id }.map { Option(it.changedBy?.id ?: "unknown", here.authorName(it.changedBy)) }.sortedBy { it.label }
    val inFolder = folder.takeIf { key -> folders.any { it.value == key } }.orEmpty()
    val byEditor = editor.takeIf { key -> editors.any { it.value == key } }.orEmpty()
    val pages = list.filter {
        (inFolder.isEmpty() || folderOf(it.path) == inFolder) && (byEditor.isEmpty() || (it.changedBy?.id ?: "unknown") == byEditor)
    }.let { subset -> if (titleSort) subset.sortedWith(compareBy({ it.title.lowercase() }, { it.path })) else subset.byMemoryRecency() }
    return Narrowed(pages, folders, inFolder, editors, byEditor, inFolder.isNotEmpty() || byEditor.isNotEmpty() || titleSort)
}

@Composable
internal fun memoryProposals(here: Here, agent: String?) =
    if (agent == null) here.all.proposals else rememberLive(here.computer, here.key("memory/review/$agent"), MemoryChanges::proposals) { here.api.memory(agent).proposals() }

@Composable
internal fun MemorySearchScreen(here: Here, agent: String?) {
    var query by rememberSaveable { mutableStateOf("") }
    Screen(here.onBack, "Memory") {
        item {
            Say("Search memory")
            Input(query, { query = it }, "Search memory", placeholder = "Search memory")
        }
        if (query.isNotBlank()) item { MemorySearchResults(here, agent, query) }
    }
}

@Composable
internal fun MemorySearchResults(here: Here, agent: String?, input: String) {
    var query by remember { mutableStateOf("") }
    LaunchedEffect(input) {
        delay(250)
        query = input.trim()
    }
    if (query.isEmpty()) return
    val hits = rememberLive(here.computer, here.key("memory/search/$agent/$query"), { MemoryChanges.pages(it, agent) || MemoryChanges.pages(it, null) }) {
        here.api.memory(agent).search(query)
    }
    Loaded(hits, "Searching memory.") { results ->
        if (results.isEmpty()) Note("No page matches “$query”.")
        results.forEach { hit ->
            val place = if (hit.scope == "company") null else agent
            val snippet = hit.snippet.joinToString("") { it.text }
            if (Zh.desk) DeskRow(AnnotatedString(hit.title), { here.go(MemoryPageRoute(hit.path, place)) }, Modifier.wider(10.dp), line = false, under = {
                if (snippet.isNotBlank()) Text(rich { hit.snippet.forEach { if (it.matched) bold(it.text) else append(it.text) } }, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 3)
            }) else ListRow(hit.title, listOf(hit.path, snippet).filter { it.isNotBlank() }.joinToString("\n"), { here.go(MemoryPageRoute(hit.path, place)) }, noteLines = Int.MAX_VALUE)
        }
    }
}

internal fun LazyListScope.memoryHistory(here: Here, agent: String?, path: String?) {
    item { MemoryHistory(here, agent, path) }
}
