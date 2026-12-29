package app.zerohead.mobile.screens.work

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shared.FolderSheet
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(here: Here, show: String? = null) {
    val projects = here.all.projects
    val settings = rememberLive(here.computer, here.key("work/settings"), ProjectChanges::settings) { here.api.projects.settings() }
    var editing by remember(here.api) { mutableStateOf<Project?>(null) }
    var open by remember(here.api) { mutableStateOf(false) }
    val create = { editing = null; open = true }
    val list = rememberLazyListState()
    // The one it was opened for comes into view and has the focus. Nothing opens.
    val shown = remember { FocusRequester() }
    var looked by rememberSaveable { mutableStateOf(show == null) }
    val rows = projects.value
    if (Zh.desk && !looked && rows != null) LaunchedEffect(Unit) {
        val at = rows.indexOfFirst { it.id == show }
        if (at >= 0) {
            list.scrollToItem(at)
            withFrameNanos {}
            val _ = runCatching { shown.requestFocus(FocusDirection.Enter) }
        }
        // Last, because this ends the effect.
        looked = true
    }
    if (Zh.desk) Screen(here.onBack, state = list, wide = Wide.LIST) {
        item {
            Top("Projects", "Folders on this computer that your agents work in.", Modifier.padding(bottom = 14.dp)) {
                MainButton("New project", icon = Lucide.Plus, onClick = create)
            }
        }
        live(projects, "Loading projects…") { rows ->
            if (rows.isEmpty()) item {
                Empty("No projects yet", "Add a folder, and give it to a task. The agent then works on the files in it.", Lucide.FolderGit2) {
                    OutlineButton("Create project", onClick = create)
                }
            }
            items(rows, key = { it.id }) { project ->
                val edit = { editing = project; open = true }
                Room { width ->
                    DeskRow(
                        AnnotatedString(project.name), edit, if (project.id == show) Modifier.focusRequester(shown) else Modifier, leading = { Icon(Lucide.FolderGit2, size = 18.dp, color = Zh.colors.textMuted) },
                        under = {
                            Text(project.path, style = Zh.type.code, color = Zh.colors.textSecondary)
                            if (width < 760.dp) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Kinds(project) }
                        },
                    ) {
                        if (width >= 760.dp) Row(Modifier.width(290.dp), Arrangement.spacedBy(6.dp)) { Kinds(project) }
                        Note("Updated ${relativeTime(project.updatedAt, here.all.now)}", Modifier.width(130.dp))
                        PlainButton("Edit", Modifier.semantics { contentDescription = "Edit ${project.name}" }, icon = Lucide.Pencil, onClick = edit)
                    }
                }
            }
        }
    } else Screen(here.onBack) {
        item {
            Text("Projects", style = Zh.type.field.copy(fontWeight = FontWeight(650)))
            Note("Folders on this computer that your agents work in.", Modifier.padding(top = 4.dp))
            MainButton("New project", Modifier.padding(top = 12.dp, bottom = 16.dp), icon = Lucide.Plus, onClick = create)
        }
        live(projects, "Loading projects…") { rows ->
            if (rows.isEmpty()) item {
                Empty("No projects yet", "Add a folder, and give it to a task. The agent then works on the files in it.", Lucide.FolderGit2) {
                    OutlineButton("Create project", onClick = create)
                }
            } else item {
                Card(pad = 0.dp) {
                    rows.forEachIndexed { index, project ->
                        if (index > 0) Hairline()
                        FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(project.name, style = Zh.type.body.copy(fontWeight = FontWeight(650)))
                            Kinds(project)
                        }
                        Text(project.path, Modifier.padding(horizontal = 16.dp), style = Zh.type.code, color = Zh.colors.textSecondary)
                        Note("Updated ${relativeTime(project.updatedAt, here.all.now)}", Modifier.padding(horizontal = 16.dp))
                        OutlineButton("Edit", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), icon = Lucide.Pencil) {
                            editing = project
                            open = true
                        }
                    }
                }
            }
        }
    }
    if (open) ProjectSheet(here, editing, settings.value?.defaultWorkspaceMode ?: "worktree", { open = false }) {
        projects.refresh()
    }
}

/** Where its work runs, and on whose files. */
@Composable
private fun Kinds(project: Project) {
    val mode = project.workspaceMode ?: "in_place"
    val sandbox = project.sandboxMode ?: "local"
    Badge(sandboxWords[sandbox] ?: sandbox)
    Badge((workspaceWords[mode] ?: mode) + if (mode == "worktree" && project.baseBranch != null) " (${project.baseBranch})" else "")
}

@Composable
private fun ProjectSheet(here: Here, editing: Project?, defaultMode: String, close: () -> Unit, saved: () -> Unit) {
    val work = rememberWork()
    val inspect = rememberWork()
    val environment = rememberWork()
    val remoteSettings = here.levels.hasRemoteSettings
    val existing = editing?.environmentConfig
    fun setting(key: String, fallback: String = "") = (existing?.get(key) as? JsonPrimitive)?.contentOrNull ?: fallback
    var picker by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    var path by remember { mutableStateOf(editing?.path.orEmpty()) }
    var mode by remember { mutableStateOf(if (editing == null) defaultMode else editing.workspaceMode ?: "in_place") }
    var modeChosen by remember { mutableStateOf(false) }
    var branch by remember { mutableStateOf(editing?.baseBranch.orEmpty()) }
    var sandbox by remember { mutableStateOf(editing?.sandboxMode ?: "local") }
    var image by remember { mutableStateOf(setting("image", "zerohead-agent:latest")) }
    var network by remember { mutableStateOf(setting("network", "bridge")) }
    var host by remember { mutableStateOf(setting("host")) }
    var user by remember { mutableStateOf(setting("user")) }
    var remotePath by remember { mutableStateOf(setting("remote_path")) }
    var gitHint by remember { mutableStateOf<String?>(null) }
    var envHint by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(sandbox != "local") }
    LaunchedEffect(defaultMode) {
        if (editing == null && !modeChosen && gitHint == null) mode = defaultMode
    }
    fun config() = environmentConfig(sandbox, existing, image, network, host, user, remotePath)
    fun inspectFolder(target: String = path) {
        if (!remoteSettings || target.isBlank()) return
        val requestPath = target.trim()
        gitHint = null
        inspect.run {
            val info = here.api.projects.inspect(requestPath)
            if (path.trim() == requestPath) {
                if (editing == null) mode = if (info.isGitRepo) defaultMode else "in_place"
                if (info.isGitRepo && branch.isBlank()) branch = info.defaultBranch.orEmpty()
                gitHint = if (info.isGitRepo) info.defaultBranch?.let { "Git repository detected (default branch: $it)." }
                    ?: "Git repository detected." else "Folder found. Agents work directly on the files in it."
            }
        }
    }
    val action = if (editing == null) "Create project" else "Save project"
    Sheet(
        editing?.let { "Edit ${it.name}" } ?: "New project", close,
        lead = "Agents work in this folder whenever a task belongs to the project.", busy = work.busy,
        error = problem ?: work.error, out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton(if (work.busy) "Saving…" else action, enabled = !work.busy) {
                problem = when {
                    name.isBlank() -> "Project name is required."
                    path.isBlank() -> "Working folder path is required."
                    else -> null
                }
                if (problem == null) work.run {
                    val fields = buildJsonObject {
                        put("name", name.trim())
                        put("path", path.trim())
                        put("workspace_mode", mode)
                        if (branch.isNotBlank() || editing != null) put("base_branch", branch.trim().ifEmpty { null })
                        put("sandbox_mode", sandbox)
                        val environmentConfig = config()
                        if (environmentConfig != null || editing != null) put("environment_config", environmentConfig ?: JsonNull)
                    }
                    if (editing == null) here.api.projects.create(fields) else here.api.projects.update(editing.id, fields)
                    saved()
                    close()
                }
            }
        },
    ) {
        Field("Name") { Input(name, { name = it }, "Name", placeholder = "Web app", enabled = !work.busy) }
        Field("Working folder", hint = if (remoteSettings)
            "Choose it with Browse, or type its full path."
        else "Type the folder’s full path on that computer. Browsing only works on the computer itself.") {
            Input(path, { path = it; gitHint = null }, "Working folder", placeholder = "/home/user/projects/my-app", mono = true, enabled = !work.busy)
        }
        if (remoteSettings) {
            Actions {
                OutlineButton("Browse…", enabled = !work.busy && !inspect.busy, icon = Lucide.FolderOpen) { picker = true }
                OutlineButton("Check folder", enabled = !work.busy && !inspect.busy && path.isNotBlank()) { inspectFolder() }
            }
            gitHint?.let { Note(it) }
            Trouble(inspect.error)
        } else Note(ON_THE_COMPUTER)
        Fold("Advanced", advanced, { advanced = it }) {
            PickRow("Workspace mode", listOf(Option("worktree", "Worktree (isolated per task)"), Option("in_place", "In place (shared folder)")),
                mode, { mode = it; modeChosen = true }, hint = "Worktree gives every task its own git branch and folder so parallel agents never collide.", enabled = !work.busy)
            if (mode == "worktree") Field("Base branch", hint = "Leave blank to auto-detect from origin/HEAD or the current branch.") {
                Input(branch, { branch = it }, "Base branch", placeholder = "main", mono = true, enabled = !work.busy)
            }
            val environments = sandboxWords.map { Option(it.key, it.value) }
            val chooseEnvironment: (String) -> Unit = { sandbox = it; envHint = null }
            if (LocalDensity.current.fontScale >= 1.45f) {
                Field("Environment") { Select("Environment", environments, sandbox, chooseEnvironment, enabled = !work.busy) }
            } else PickRow("Environment", environments, sandbox, chooseEnvironment, enabled = !work.busy)
            when (sandbox) {
                "docker" -> {
                    Field("Container image") { Input(image, { image = it; envHint = null }, "Container image", mono = true, enabled = !work.busy) }
                    PickRow("Network", listOf(Option("bridge", "Bridge (API access)"), Option("none", "None (offline / local model)")),
                        network, { network = it; envHint = null }, enabled = !work.busy)
                }
                "ssh" -> {
                    Field("SSH host") { Input(host, { host = it; envHint = null }, "SSH host", placeholder = "dev.example.com", mono = true, enabled = !work.busy) }
                    Field("SSH user (optional)") { Input(user, { user = it; envHint = null }, "SSH user (optional)", placeholder = "deploy", mono = true, enabled = !work.busy) }
                    Field("Remote folder path") { Input(remotePath, { remotePath = it; envHint = null }, "Remote folder path", placeholder = "/srv/repos/my-app", mono = true, enabled = !work.busy) }
                }
            }
            if (sandbox != "local" && remoteSettings) {
                OutlineButton(if (environment.busy) "Checking…" else "Test connection", enabled = !work.busy && !environment.busy) {
                    val kind = sandbox
                    val target = config()
                    environment.run {
                        val result = here.api.projects.check(kind, target)
                        if (kind == sandbox && target == config()) envHint = result.detail
                    }
                }
                envHint?.let { Note(it) }
                Trouble(environment.error)
            }
        }
    }
    if (picker) FolderSheet(here, "Choose working folder", path.ifBlank { null }, { picker = false }) { selected ->
        picker = false
        path = selected
        if (editing == null && name.isBlank()) name = projectBasename(selected)
        inspectFolder(selected)
    }
}
