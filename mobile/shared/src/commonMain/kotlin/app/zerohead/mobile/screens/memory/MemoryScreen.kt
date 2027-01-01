package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.apart
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.MemoryAuthor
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
    val api = here.api.memory(agent)
    val pages = if (agent == null) here.all.pages else rememberLive(here.computer, here.key("memory/$agent"), { MemoryChanges.pages(it, agent) }) { api.pages() }
    val proposals = memoryProposals(here, agent)
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf("") }
    var titleSort by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val current = proposals.value.orEmpty().sortedBy { it.createdAt }
    val desk = Zh.desk
    var looking by rememberSaveable { mutableStateOf(false) }
    val finding = library?.finding == true || looking || listOf(query, folder, editor).any { it.isNotEmpty() } || titleSort
    Screen(here.onBack, top = if (library == null) 20.dp else 4.dp) {
        if (library != null) item("library") { library.head() }
        live(pages, "Loading your memory.") { list ->
            if (!desk) item {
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
            } else item {
                val (title, sub) = memoryHeading(list.size, current.size, here.memoryOwner(agent))
                if (current.isEmpty()) Say(title, sub)
                else Say(underlined("", title.substringBefore(" for your review."), " for your review."), sub)
                MemoryReadOnly(here, agent)
                if (here.canWriteMemory(agent)) Actions(Modifier.apart()) {
                    PlainButton("Skills") { here.go(CompanySkillsRoute(agent)) }
                    OutlineButton("New page") { here.go(NewMemoryPageRoute(agent)) }
                }
            }
            if (desk && here.canWriteMemory(agent)) items(current.take(3), key = { "proposal/${it.id}" }) { proposal ->
                Card {
                    Text("${here.authorName(proposal.author)} proposes a change to ${proposal.path}.")
                    PlainButton("Read it") { here.go(MemoryProposalsRoute(agent)) }
                }
            }
            if (desk) item {
                Filters(
                    listOf(Filter("pages", "Pages", list.size), Filter("changes", "Changes"), Filter("review", "Waiting for review", current.size, current.isNotEmpty())),
                    "pages",
                    { tab ->
                        when (tab) {
                            "changes" -> here.go(MemoryChangesRoute(agent))
                            "review" -> here.go(MemoryProposalsRoute(agent))
                        }
                    },
                )
                Input(query, { query = it }, "Search memory", Modifier.apart(10.dp), placeholder = "Search memory")
            }
            if (query.isNotBlank()) {
                item { MemorySearchResults(here, agent, query) }
            } else if (list.isNotEmpty()) {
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
                val selectedFolder = folder.takeIf { key -> folders.any { it.value == key } }.orEmpty()
                val selectedEditor = editor.takeIf { key -> editors.any { it.value == key } }.orEmpty()
                val matching = list.filter {
                    (selectedFolder.isEmpty() || folderOf(it.path) == selectedFolder) &&
                        (selectedEditor.isEmpty() || (it.changedBy?.id ?: "unknown") == selectedEditor)
                }.let { subset ->
                    if (titleSort) subset.sortedWith(compareBy({ it.title.lowercase() }, { it.path })) else subset.byMemoryRecency()
                }
                if (desk) item {
                    Actions(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
                        Select("Folder", listOf(Option("", "All folders")) + folders, selectedFolder, { folder = it }, compact = true)
                        Select("Last editor", listOf(Option("", "All editors")) + editors, selectedEditor, { editor = it }, compact = true)
                        Select("Sort by", listOf(Option(false, "Newest change"), Option(true, "Title, A to Z")), titleSort, { titleSort = it }, compact = true)
                        if (selectedFolder.isNotEmpty() || selectedEditor.isNotEmpty() || titleSort) PlainButton("Reset") {
                            folder = ""
                            editor = ""
                            titleSort = false
                        }
                    }
                } else if (finding) item {
                    Field("Folder") { Select("Folder", listOf(Option("", "All folders")) + folders, selectedFolder, { folder = it }) }
                    Field("Last editor") { Select("Last editor", listOf(Option("", "All editors")) + editors, selectedEditor, { editor = it }) }
                    Field("Sort by") { Select("Sort by", listOf(Option(false, "Newest change"), Option(true, "Title, A to Z")), titleSort, { titleSort = it }) }
                    OutlineButton("Reset", enabled = selectedFolder.isNotEmpty() || selectedEditor.isNotEmpty() || titleSort) {
                        folder = ""
                        editor = ""
                        titleSort = false
                    }
                }
                if (matching.isEmpty()) item { Note("No pages match this folder and editor.") }
                items(if (all) matching else matching.take(8), key = { it.path }) { page ->
                    val waits = current.any { it.path == page.path }
                    if (desk) {
                        val state = if (waits) "A change waits for review" else
                            page.changedAt?.let { "${here.authorName(page.changedBy)}, ${agoWords(it, here.all.now)}" }
                        ListRow(page.title, listOfNotNull(page.path, state).joinToString("\n"), { here.go(MemoryPageRoute(page.path, agent)) }, noteLines = Int.MAX_VALUE)
                    } else PageRow(
                        page.title,
                        if (waits) "A change waits for your review" else page.changedAt?.let { "${here.authorName(page.changedBy)}, ${agoWords(it, here.all.now)}" } ?: page.path,
                        waits = waits,
                    ) { here.go(MemoryPageRoute(page.path, agent)) }
                }
                if (!all && matching.size > 8) item { PlainButton("Show all ${matching.size}") { all = true } }
            }
            if (!desk && query.isBlank()) item {
                Actions(Modifier.padding(top = 10.dp)) {
                    PlainButton("See all changes", icon = Lucide.History) { here.go(MemoryChangesRoute(agent)) }
                    if (current.isNotEmpty() && !here.canWriteMemory(agent)) PlainButton("${current.size} waiting for review") { here.go(MemoryProposalsRoute(agent)) }
                }
            }
        }
    }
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
private fun MemorySearchResults(here: Here, agent: String?, input: String) {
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
            if (Zh.desk) ListRow(hit.title, hit.path, { here.go(MemoryPageRoute(hit.path, place)) }, under = {
                if (snippet.isNotBlank()) Text(rich { hit.snippet.forEach { if (it.matched) bold(it.text) else append(it.text) } }, style = Zh.type.small, color = Zh.colors.textSecondary, maxLines = 3)
            }) else ListRow(hit.title, listOf(hit.path, snippet).filter { it.isNotBlank() }.joinToString("\n"), { here.go(MemoryPageRoute(hit.path, place)) }, noteLines = Int.MAX_VALUE)
        }
    }
}

internal fun LazyListScope.memoryHistory(here: Here, agent: String?, path: String?) {
    item { MemoryHistory(here, agent, path) }
}
