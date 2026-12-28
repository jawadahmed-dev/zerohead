package app.zerohead.mobile.screens.memory

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.memoryFolders
import app.zerohead.mobile.lib.newMemoryPath
import app.zerohead.mobile.lib.withoutMemoryTitle
import app.zerohead.mobile.model.MemoryPage
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shell.Here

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
    val proposals = memoryProposals(here, agent)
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
                if (writable) Actions {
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
                if (content.isBlank()) Note("This page is empty.") else MarkdownText(content)
            }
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
    saved: (String) -> Unit, cancel: () -> Unit, observedRevision: String? = null,
) {
    val api = here.api.memory(agent)
    var draft by rememberSaveable { mutableStateOf(initial) }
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
    fun save(base: String) {
        work.run {
            val target = path ?: newMemoryPath(folder, name)
            try {
                api.write(target, draft, base, note)
                saved(target)
            } catch (error: ApiError) {
                if (error.code != "conflict") throw error
                conflictPath = target
                conflictVisible = true
                latest?.refresh()
            }
        }
    }
    Card {
        if (path == null) {
            Field("Folder") {
                val options = memoryFolders.filterKeys { it != "handoffs" }.map { Option(it.key, "${it.key}/") } +
                    if (agent == null) here.all.teams.value.orEmpty().map { Option("teams/${it.id}", it.name) } else emptyList()
                Select("Folder", options, folder, { folder = it }, enabled = !work.busy)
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
