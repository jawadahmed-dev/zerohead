package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.canApply
import app.zerohead.mobile.lib.inProgress
import app.zerohead.mobile.lib.line
import app.zerohead.mobile.lib.updateModes
import app.zerohead.mobile.lib.whatsNewHeading
import app.zerohead.mobile.model.ReleaseNoteEntry
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

@Composable
internal fun UpdatesCard(here: Here) {
    val status = rememberLive(here.computer, "update-status", InstallChanges::updates) { here.computer.install.updates() }
    val work = rememberWork()
    SettingsCard("Updates", Lucide.Download) {
        Loaded(status, "Looking at the update state.") { current ->
            val available = current.available
            var confirm by rememberSaveable(available) { mutableStateOf(false) }
            Text(current.line(here.all.now))
            if (current.phase.state !in setOf("restarting", "ready")) current.detail?.let { Note(it) }
            if (!current.canUpdate) current.whyNot?.let { Note(it) }
            // Update now shows what changed in its dialog, which an older computer does not offer here.
            if (available == null) NotesDisclosure(current.installedNotes, current.running)
            else if (!here.levels.hasRemoteSettings) NotesDisclosure(current.availableNotes, available)
            if (here.levels.hasRemoteSettings) {
                for ((mode, words) in updateModes) {
                    Choice(words.first, words.second, current.mode == mode, enabled = !work.busy) {
                        if (current.mode != mode) work.run {
                            status.value = here.computer.settings.updateMode(mode)
                            status.refresh()
                        }
                    }
                }
                Actions {
                    if (current.canApply()) Button("Update now", enabled = !work.busy) {
                        if (current.availableNotes.isNotEmpty()) confirm = true
                        else work.run {
                            status.value = here.computer.settings.applyUpdate()
                            status.refresh()
                        }
                    }
                    Button("Check now", enabled = !work.busy && !current.inProgress()) {
                        work.run { status.value = here.computer.settings.checkUpdate(); status.refresh() }
                    }
                }
            } else {
                val (label, detail) = updateModes[current.mode] ?: (current.mode to "")
                Note("Mode: $label. $detail")
                Note(ON_THE_COMPUTER)
            }
            Trouble(work.error)
            if (confirm && available != null && here.levels.hasRemoteSettings) {
                Sheet("Update zerohead to $available?", { confirm = false },
                    out = { PlainButton("Go back") { confirm = false } },
                    main = {
                        MainButton("Update now", enabled = !work.busy) {
                            confirm = false
                            work.run { status.value = here.computer.settings.applyUpdate(); status.refresh() }
                        }
                    },
                ) {
                    Text("zerohead downloads $available, holds new runs until the runs going end (none is cut short), and restarts.")
                    ReleaseNotes(current.availableNotes)
                }
            }
        }
    }
}

@Composable
private fun NotesDisclosure(notes: List<ReleaseNoteEntry>, version: String) {
    if (notes.isEmpty()) return
    var open by rememberSaveable(version) { mutableStateOf(false) }
    PlainButton(whatsNewHeading(notes), icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
    if (open) ReleaseNotes(notes)
}

@Composable
private fun ReleaseNotes(notes: List<ReleaseNoteEntry>) {
    notes.forEach { entry ->
        if (notes.size > 1) Label(entry.version)
        entry.date?.let { Note("Released $it") }
        MarkdownText(entry.notes)
    }
    if (notes.size >= 10) Note("Earlier releases omitted.")
}
