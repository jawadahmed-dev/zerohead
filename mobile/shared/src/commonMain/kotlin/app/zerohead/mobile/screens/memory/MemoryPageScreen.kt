package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.memoryFolders
import app.zerohead.mobile.lib.newMemoryPath
import app.zerohead.mobile.lib.pageOf
import app.zerohead.mobile.lib.withPageLinks
import app.zerohead.mobile.lib.withoutMemoryTitle
import app.zerohead.mobile.model.MemoryPage
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
internal fun MemoryPageScreen(here: Here, path: String, agent: String?) {
    if (agent != null && path in listOf("soul.md", "memory.md")) {
        LaunchedEffect(agent) { here.replace(AgentRoute(agent)) }
        return
    }
    val api = here.api.memory(agent)
    val page = rememberLive(here.computer, here.key("memory/page/$agent/$path"), { MemoryChanges.pages(it, agent) }) { api.page(path) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var initialText by rememberSaveable { mutableStateOf("") }
    var initialRevision by rememberSaveable { mutableStateOf("") }
    val writable = here.canWriteMemory(agent)
    val own = rememberLive(here.computer, here.key("memory/$agent"), { MemoryChanges.pages(it, agent) }, ask = Zh.desk && agent != null) { api.pages() }
    val proposals = memoryProposals(here, agent)
    val desk = Zh.desk
    val drafts = LocalDesk.current?.drafts
    val kept = "memory/${here.company.id}/$agent/$path"
    // What was written here and not saved, from before another page or the end of the app.
    var left by remember(kept, editing) { mutableStateOf(drafts?.get(kept).orEmpty()) }
    if (desk && editing && writable) {
        MemoryEditor(here, agent, path, initialText, initialRevision, {
            editing = false
            page.refresh()
        }, { editing = false }, page.value?.revision, page.value?.title, page.value?.content, kept)
        return
    }
    Screen(here.onBack, "Memory") {
        if (editing && writable) item {
            Say(page.value?.title ?: path)
            MemoryEditor(here, agent, path, initialText, initialRevision, {
                editing = false
                page.refresh()
            }, { editing = false }, page.value?.revision)
        } else live(page, "Loading this page.", "page") { entry ->
            item {
                Say(entry.title, path)
                MemoryReadOnly(here, agent)
                entry.changedAt?.let { Note("${here.authorName(entry.changedBy)} · Changed ${agoWords(it, here.all.now)}") }
                if (path.startsWith("handoffs/")) Note("This handoff page was written by an older zerohead after a run on this task.")
                if (writable && proposals.value.orEmpty().any { it.path == path }) {
                    Note("A change waits for review.")
                    PlainButton("Read it") { here.go(MemoryProposalsRoute(agent)) }
                }
                if (desk && writable && left.isNotEmpty()) Raised(Modifier.padding(vertical = 10.dp)) {
                    Text("You changed this page and did not save it.")
                    Actions {
                        OutlineButton("Go on writing") {
                            initialText = left
                            initialRevision = drafts?.get("$kept/from")?.ifEmpty { null } ?: entry.revision
                            editing = true
                        }
                        PlainButton("Discard it") {
                            drafts?.set(kept, "")
                            left = ""
                        }
                    }
                } else if (writable) Actions(if (desk) Modifier.padding(top = 10.dp, bottom = 4.dp) else Modifier) {
                    OutlineButton("Edit") {
                        initialText = entry.content
                        initialRevision = entry.revision
                        editing = true
                    }
                    PlainButton("Delete") { deleting = true }
                }
            }
            item {
                val content = withoutMemoryTitle(entry.content, entry.title)
                if (content.isBlank()) Note("This page is empty.")
                else if (!desk) MarkdownText(content)
                else {
                    val pages = if (agent == null) here.all.pages.value.orEmpty() else own.value.orEmpty()
                    MarkdownText(withPageLinks(content), Modifier.padding(top = 12.dp)) { link -> pageOf(link, path, pages)?.let { here.go(MemoryPageRoute(it, agent)) } != null }
                }
            }
            if (desk && agent == null) item { PageNeighbours(here, path) }
            memoryHistory(here, agent, path)
        }
    }
    page.value?.let { entry ->
        if (deleting && writable) ConfirmSheet(
            "Delete memory page?",
            "This deletes $path. You can restore it later by undoing the deletion in the Changes feed.",
            "Delete page", { deleting = false }, calm = true,
        ) {
            api.delete(path, entry.revision)
            deleting = false
            here.back()
        }
    }
}

@Composable
internal fun NewMemoryPageScreen(here: Here, agent: String?) {
    if (Zh.desk && here.canWriteMemory(agent)) {
        MemoryEditor(here, agent, null, "", "absent", { here.replace(MemoryPageRoute(it, agent)) }, here::back, kept = "memory/${here.company.id}/$agent/new")
        return
    }
    Screen(here.onBack, "Memory") {
        item {
            Say("New memory page")
            if (here.canWriteMemory(agent)) {
                MemoryEditor(here, agent, null, "", "absent", { here.replace(MemoryPageRoute(it, agent)) }, here::back)
            } else MemoryReadOnly(here, agent)
        }
    }
}

@Composable
private fun MemoryEditor(
    here: Here, agent: String?, path: String?, initial: String, initialRevision: String,
    saved: (String) -> Unit, cancel: () -> Unit, observedRevision: String? = null, title: String? = null,
    /** What the page says now. */
    base: String? = null,
    /** In a window: under which name what is written is kept until it is saved. */
    kept: String? = null,
) {
    val api = here.api.memory(agent)
    val drafts = LocalDesk.current?.drafts?.takeIf { kept != null }
    var draft by rememberSaveable { mutableStateOf(initial.ifEmpty { drafts?.get(kept.orEmpty()).orEmpty() }) }
    var note by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("decisions") }
    var name by rememberSaveable { mutableStateOf("") }
    var revision by rememberSaveable { mutableStateOf(initialRevision) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var conflictPath by rememberSaveable { mutableStateOf<String?>(null) }
    var conflictVisible by rememberSaveable { mutableStateOf(false) }
    var load by remember { mutableStateOf(false) }
    val work = rememberWork()
    LaunchedEffect(observedRevision) {
        if (path != null && observedRevision != null && observedRevision != revision) {
            conflictPath = path
            conflictVisible = true
        }
    }
    val latest = conflictPath?.let { changed ->
        rememberLive(here.computer, here.key("memory/conflict/$agent/$changed"), { MemoryChanges.pages(it, agent) }) {
            try {
                NewMemoryVersion(api.page(changed))
            } catch (error: ApiError) {
                if (error.code != "not_found") throw error
                NewMemoryVersion(null)
            }
        }
    }
    fun save(base: String, forget: () -> Unit = {}) {
        work.run {
            val target = path ?: newMemoryPath(folder, name)
            try {
                api.write(target, draft, base, note)
                forget()
                saved(target)
            } catch (error: ApiError) {
                if (error.code != "conflict") throw error
                conflictPath = target
                conflictVisible = true
                latest?.refresh()
            }
        }
    }
    val folders = memoryFolders.filterKeys { it != "handoffs" }.map { Option(it.key, "${it.key}/") } +
        if (agent == null) here.all.teams.value.orEmpty().map { Option("teams/${it.id}", it.name) } else emptyList()
    if (Zh.desk) {
        if (drafts != null && kept != null) {
            LaunchedEffect(draft) {
                drafts.set(kept, draft.takeIf { it != base }.orEmpty())
                drafts.set("$kept/from", revision)
            }
        }
        val forget: () -> Unit = {
            drafts?.set(kept.orEmpty(), "")
            drafts?.set("$kept/from", "")
        }
        val theirs = latest?.value?.page?.content?.takeIf { conflictVisible && path != null }
        DeskEditor(
            title ?: path ?: "New memory page", draft, { draft = it }, note, { note = it }, changed = draft != (base ?: "") || note.isNotBlank(),
            busy = work.busy, canSave = !conflictVisible || path == null, error = work.error, other = theirs, save = { save(revision, forget) },
            cancel = { forget(); cancel() }, dictate = { DictateButton(here, !work.busy) { draft += it } },
            place = if (path != null) null else ({
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Select("Folder", folders, folder, { folder = it }, enabled = !work.busy, compact = true)
                    Input(name, { name = it }, "File name", Modifier.weight(1f), placeholder = "File name, such as pricing.md", enabled = !work.busy)
                }
            }),
            conflict = if (!conflictVisible || latest == null) null else ({
                Card {
                    if (path == null) {
                        Text("A page already exists at this path.")
                        PlainButton("Open existing page") { conflictPath?.let { here.go(MemoryPageRoute(it, agent)) } }
                    } else Loaded(latest, "Your text has not been changed. Fetching the new version…") { current ->
                        val gone = current.page == null
                        Text(if (gone) "This page was deleted while you were editing." else "This page changed while you were editing.", style = Zh.type.strong)
                        Note(
                            if (gone) "Your text has not been changed. You can keep editing or save anyway to recreate the page."
                            else "Your text has not been changed. Load the new version, keep editing your draft, or save anyway on top of the latest version.",
                        )
                        Actions {
                            if (!gone) OutlineButton("Load the new version", enabled = !work.busy) { load = true }
                            PlainButton("Keep editing", enabled = !work.busy) { conflictVisible = false }
                            OutlineButton("Save anyway", enabled = !work.busy && latest.error == null) { save(current.page?.revision ?: "absent", forget) }
                        }
                    }
                }
            }),
        )
    } else Card {
        if (path == null) {
            Field("Folder") {
                Select("Folder", folders, folder, { folder = it }, enabled = !work.busy)
            }
            Field("File name") { Input(name, { name = it }, "File name", placeholder = "example.md", enabled = !work.busy) }
        }
        if (conflictVisible && latest != null) {
            if (path == null) {
                Alert("A page already exists at this path.")
                PlainButton("Open existing page") { conflictPath?.let { here.go(MemoryPageRoute(it, agent)) } }
            } else Loaded(latest, "Fetching the new version…") { current ->
                Alert(if (current.page == null) "This page was deleted while you were editing." else "This page changed while you were editing.")
                Actions {
                    if (current.page != null) PlainButton("Load the new version", enabled = !work.busy) { load = true }
                    PlainButton("Keep editing", enabled = !work.busy) { conflictVisible = false }
                    OutlineButton("Save anyway", enabled = !work.busy && latest.error == null) { save(current.page?.revision ?: "absent") }
                }
            }
        }
        Filters(listOf(Filter(false, "Write"), Filter(true, "Preview")), preview, { preview = it })
        if (preview) {
            if (draft.isBlank()) Note("Nothing to preview yet.") else MarkdownText(draft)
        } else Field("Markdown content", action = { DictateButton(here, !work.busy) { draft += it } }) {
            Input(draft, { draft = it }, "Markdown content", rows = 8, mono = true, enabled = !work.busy)
        }
        Field("Change note (optional)", hint = "Recorded in the memory change feed.") {
            Input(note, { note = it }, "Change note (optional)", enabled = !work.busy)
        }
        Trouble(work.error)
        Actions {
            PlainButton("Cancel", enabled = !work.busy, onClick = cancel)
            MainButton(if (work.busy) "Saving…" else "Save page", enabled = !work.busy && (!conflictVisible || path == null)) {
                save(revision)
            }
        }
    }
    if (load) ConfirmSheet(
        "Load the new version?",
        "This will replace your unsaved edits in the editor with the newest version of the page.",
        "Load the new version", { load = false },
    ) {
        latest?.value?.page?.let {
            draft = it.content
            revision = it.revision
            conflictVisible = false
        }
        load = false
    }
}

private data class NewMemoryVersion(val page: MemoryPage?)
