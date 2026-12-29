package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.line
import app.zerohead.mobile.lib.updateModes
import app.zerohead.mobile.lib.whatsNewHeading
import app.zerohead.mobile.model.ReleaseNoteEntry
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here

/**
 * What the computer's zerohead runs and how it updates, to read only. A phone updates itself and
 * never the computer: updating, checking and the mode are changed on the computer.
 */
@Composable
internal fun UpdatesCard(here: Here) {
    val status = rememberLive(here.computer, "update-status", InstallChanges::updates) { here.computer.install.updates() }
    SettingsCard("Updates", Lucide.Download) {
        Loaded(status, "Looking at the update state.") { current ->
            val available = current.available
            Text(current.line(here.all.now))
            if (current.phase.state !in setOf("restarting", "ready")) current.detail?.let { Note(it) }
            if (available == null) NotesDisclosure(current.installedNotes, current.running)
            else NotesDisclosure(current.availableNotes, available)
            val (label, detail) = updateModes[current.mode] ?: (current.mode to "")
            Note("Mode: $label. $detail")
            Note(ON_THE_COMPUTER)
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
