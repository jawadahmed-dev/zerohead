package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.folders
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.folderCrumbs
import app.zerohead.mobile.lib.looksAbsoluteFolder
import app.zerohead.mobile.model.FsListDirsResult
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.delay

/** Picks a folder on the computer. [onPick] gets its whole path. */
@Composable
fun FolderSheet(here: Here, title: String, start: String?, onClose: () -> Unit, onPick: (String) -> Unit) {
    if (!here.levels.hasRemoteSettings) {
        Sheet(title, onClose, out = { PlainButton("Close", onClick = onClose) }, main = {}) { Note(ON_THE_COMPUTER) }
        return
    }
    val initial = start?.trim()?.takeIf(::looksAbsoluteFolder)
    var path by remember(here.computer, here.company.id, initial) { mutableStateOf(initial) }
    var initialOpen by remember(initial) { mutableStateOf(initial != null) }
    var fallback by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var query by remember { mutableStateOf<String?>(null) }
    var truncated by remember { mutableStateOf(false) }
    var last by remember(here.computer, here.company.id) { mutableStateOf<FsListDirsResult?>(null) }
    var panel by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val folder = rememberLive(here.computer, here.key("folders:${Triple(path, hidden, query)}"), { false }) {
        here.computer.folders.list(path, hidden, query)
    }
    val data = folder.value
    val error = folder.error
    val meta = data ?: last
    val displayPath = data?.current ?: path ?: meta?.current
    val up = if (error == null) data?.parent
        else last?.current?.takeIf { it != path } ?: path?.let { folderCrumbs(it).dropLast(1).lastOrNull()?.path }
    val navigate: (String?) -> Unit = {
        initialOpen = false
        fallback = false
        filter = ""
        query = null
        truncated = false
        panel = null
        problem = null
        path = it
    }
    LaunchedEffect(data, error, path) {
        if (data != null && error == null) {
            last = data
            initialOpen = false
            if (query == null && data.truncated) truncated = true
        } else if (initialOpen && error != null) {
            navigate(null)
            fallback = true
        }
    }
    LaunchedEffect(filter, truncated) {
        if (truncated) {
            delay(200)
            query = filter.trim().ifEmpty { null }
        }
    }
    val dismiss: () -> Unit = {
        if (panel == null) onClose() else if (!work.busy) { panel = null; problem = null }
    }
    Sheet(title, dismiss, busy = work.busy,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton("Select this folder", enabled = data != null && error == null && !work.busy) {
                data?.current?.let { onPick(it); onClose() }
            }
        },
    ) {
        Note("Browse folders on the computer and pick one.")
        if (fallback) Alert("Could not open that folder — showing Home instead.", tone = AlertTone.WARNING)
        if (meta != null) {
            val recent = here.all.projects.value.orEmpty().asSequence()
                .filter { looksAbsoluteFolder(it.path) && it.path !in meta.roots && it.path != meta.home }
                .distinctBy { it.path }.take(4).toList()
            Actions {
                Button("Home", icon = Lucide.Home, enabled = !work.busy) { navigate(meta.home) }
                meta.roots.forEach { root -> Button(root, enabled = !work.busy) { navigate(root) } }
                recent.forEach { project -> Button(project.name, enabled = !work.busy) { navigate(project.path) } }
            }
        }
        Actions {
            Button("Up", icon = Lucide.ArrowUp, enabled = up != null && !work.busy) { navigate(up) }
            displayPath?.let { current ->
                folderCrumbs(current).forEach { part -> PlainButton(part.label, enabled = !work.busy) { navigate(part.path) } }
            }
            PlainButton("Go to path", icon = Lucide.Pencil, enabled = !work.busy) {
                panel = "path"; draft = displayPath.orEmpty(); problem = null
            }
        }
        Input(filter, { filter = it }, "Filter folders", placeholder = "Filter folders…", enabled = !work.busy)
        Actions {
            Check("Hidden", hidden, { hidden = it; truncated = false; query = null }, enabled = !work.busy)
            Button("New folder", icon = Lucide.FolderPlus, enabled = data != null && error == null && !work.busy) {
                panel = "new"; draft = ""; problem = null
            }
        }
        if (panel != null) {
            val label = if (panel == "path") "Go to folder path" else "New folder name"
            val submit: () -> Unit = {
                val value = draft.trim()
                if (panel == "path") {
                    when {
                        value.isEmpty() -> dismiss()
                        !looksAbsoluteFolder(value) -> problem = "Enter an absolute folder path."
                        else -> navigate(value)
                    }
                } else if (data != null && error == null && value.isNotEmpty()) {
                    work.run { navigate(here.computer.folders.create(data.current, value).path) }
                }
            }
            Field(label, error = problem) {
                Input(draft, { draft = it; problem = null }, label, enabled = !work.busy, onGo = submit)
            }
            Actions {
                Button(if (panel == "path") "Open" else if (work.busy) "Creating…" else "Create",
                    enabled = !work.busy && (panel == "path" || draft.isNotBlank()), onClick = submit)
                PlainButton("Cancel", enabled = !work.busy, onClick = dismiss)
            }
            Trouble(work.error)
        }
        Loaded(folder, "Loading folders…") { listing ->
            if (error == null) {
                val visible = listing.entries.filter { it.name.contains(filter.trim(), ignoreCase = true) }
                if (visible.isEmpty()) Note(if (filter.isBlank()) "No subfolders here." else "No folders match “${filter.trim()}”.")
                visible.forEach { entry ->
                    ListRow(entry.name, if (entry.isGitRepo) "Git" else null,
                        if (work.busy) null else ({ navigate(entry.path) }),
                        leading = { Icon(if (entry.isGitRepo) Lucide.FolderGit2 else Lucide.Folder) },
                        trailing = { if (entry.hasChildren) Icon(Lucide.ChevronRight) },
                    )
                }
                if (listing.truncated) Note("Showing the first 500 folders. Filter to narrow results.")
            }
        }
        displayPath?.let { Note(it) }
        if (data?.currentIsGitRepo == true) Note("Git repository")
    }
}
