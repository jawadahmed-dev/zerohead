package app.zerohead.mobile.screens.memory

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.model.SkillScanEntry
import app.zerohead.mobile.model.SkillSource
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shared.FolderSheet
import app.zerohead.mobile.shell.Here

@Composable
internal fun SkillFolders(here: Here, initialPersonal: Boolean, close: () -> Unit, changed: () -> Unit) {
    var personal by remember { mutableStateOf(initialPersonal) }
    var mode by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var team by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var overwrite by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<List<SkillScanEntry>?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<SkillSource?>(null) }
    val api = here.api.skills(personal)
    val sources = rememberLive(here.computer, if (personal) "skills/sources" else here.key("skills/sources"), SkillChanges::list) { api.sources() }
    val work = rememberWork()
    fun refresh() {
        sources.refresh()
        changed()
    }
    Sheet(
        when (mode) { "import" -> "Import skills"; "link" -> "Link folder"; else -> "Skill sources" },
        close, busy = work.busy, error = work.error,
        out = { PlainButton(if (mode.isEmpty()) "Close" else "Cancel", enabled = !work.busy) { if (mode.isEmpty()) close() else mode = "" } },
        main = {
            if (mode.isNotEmpty() && here.levels.hasRemoteSettings) MainButton(
                if (mode == "link") "Link folder" else if (scanned == null) "Scan folder" else "Import selected",
                enabled = !work.busy && path.isNotBlank() && (scanned == null || selected.isNotEmpty()),
            ) {
                work.run {
                    when {
                        mode == "link" -> {
                            api.link(path.trim(), label.trim().ifBlank { path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\') }, team)
                            mode = ""
                            refresh()
                        }
                        scanned == null -> {
                            val rows = api.scan(path.trim(), team)
                            scanned = rows
                            selected = rows.mapTo(mutableSetOf()) { it.slug }
                        }
                        else -> {
                            api.import(path.trim(), team, selected, overwrite)
                            mode = ""
                            refresh()
                        }
                    }
                }
            }
        },
    ) {
        if (mode.isEmpty()) {
            Select("Skill sources", listOf(Option(true, "Personal"), Option(false, "Company")), personal, { personal = it }, enabled = !work.busy)
            Loaded(sources, "Loading skill sources…") { rows ->
                if (rows.isEmpty()) Note("No linked folders.")
                rows.forEach { source ->
                    Card {
                        Text(source.name)
                        Note("${source.path} · ${source.count} skills")
                        source.lastError?.let { Trouble(it) }
                        if (here.levels.hasRemoteSettings) Actions {
                            PlainButton("Refresh ${source.name}", enabled = !work.busy) { work.run { api.sync(source.id); refresh() } }
                            PlainButton("Remove ${source.name}", enabled = !work.busy) { deleting = source }
                        }
                    }
                }
            }
            if (here.levels.hasRemoteSettings) Actions {
                OutlineButton("Import from folder", enabled = !work.busy) { mode = "import"; scanned = null; selected = emptySet() }
                OutlineButton("Link folder", enabled = !work.busy) { mode = "link"; scanned = null }
            } else Note(ON_THE_COMPUTER)
        } else {
            Field("Folder path") { Input(path, { path = it; scanned = null }, "Folder path", enabled = !work.busy) }
            OutlineButton("Choose folder…", enabled = !work.busy) { picked = true }
            if (!personal) Field("Team") {
                Select("Team", listOf(Option("", "Company")) + here.all.teams.value.orEmpty().map { Option(it.id, it.name) }, team, { team = it; scanned = null }, enabled = !work.busy)
            }
            if (mode == "link") Field("Name (optional)") { Input(label, { label = it }, "Name (optional)", enabled = !work.busy) }
            else scanned?.let { matches ->
                if (matches.isEmpty()) Note("No skills were found in this folder.")
                matches.forEach { entry ->
                    Check(entry.name, entry.slug in selected, { selected = if (it) selected + entry.slug else selected - entry.slug },
                        hint = listOfNotNull(entry.whenToUse.ifBlank { null }, "Already exists".takeIf { entry.exists }).joinToString(" · "), enabled = !work.busy)
                }
                if (matches.any { it.exists }) Check("Overwrite existing skills", overwrite, { overwrite = it }, enabled = !work.busy)
            }
        }
    }
    if (picked) FolderSheet(here, "Choose a folder", path.ifBlank { null }, { picked = false }) {
        path = it
        scanned = null
        picked = false
    }
    deleting?.let { source ->
        ConfirmSheet("Remove linked folder?", source.name, "Remove", { deleting = null }, calm = true) {
            api.unlink(source.id)
            deleting = null
            refresh()
        }
    }
}
