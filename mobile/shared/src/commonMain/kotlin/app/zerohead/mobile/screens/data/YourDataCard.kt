package app.zerohead.mobile.screens.data

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** Only for a zerohead on the computer the app runs on. */
@Composable
internal fun hasYourDataCard(): Boolean = LocalDesk.current != null && LocalPlaces.current?.now?.here == true

/** Settings, General: everything in a file, back from one, and removing zerohead. */
@Composable
internal fun YourDataCard(here: Here) {
    val desk = LocalDesk.current ?: return
    val place = LocalPlaces.current?.now ?: return
    val mine = desk.data.of(place.id)
    val saving = mine.saving
    val saved = mine.saved
    val can = here.levels.hasYourData
    val list = rememberLive(here.computer, "your-data/checklist", YourDataChanges::holds, ask = can) { here.computer.yourData.checklist() }
    SettingsCard("Your data", Lucide.FolderArchive) {
        when {
            !can -> Note("The zerohead on this computer is too old to save everything to a file. Update it first, a little further up here.", color = Zh.colors.textSecondary)
            here.company.id.isEmpty() -> {
                Note("Bring your companies here from a file that was saved on another computer, or on this one before.", color = Zh.colors.textSecondary)
                SetUpEntry(here.computer)
            }
            else -> {
                Note("All your companies in one locked file, with their chats, tasks, files and memory. Keep it, or take it to another computer.", color = Zh.colors.textSecondary)
                if (saving?.going == true) {
                    Note(if (saving.waits) "Waiting for running work to finish." else "Saving now.", color = Zh.colors.textSecondary)
                    if (!saving.waits) HowFar(saving.status, "saved", saving.left?.let(::leftWords))
                    Button("See how far it is") { here.go(SaveRoute) }
                } else {
                    saving?.problem?.let { Alert(it) }
                    // Always with its date: this app stays open for weeks.
                    if (saved != null) SelectionContainer { Note("Saved on ${dateWords(saved.savedAt)}" + saved.file?.let { " to ${it.shown}" }.orEmpty() + ". Work since then is not in it.") }
                    Actions {
                        Button("Save everything to a file…") {
                            mine.saving = null
                            here.go(SaveRoute)
                        }
                        if (saved != null) Button("See what is not in it", kind = ButtonKind.GHOST) {
                            mine.saving = saved
                            here.go(SaveRoute)
                        }
                    }
                }
                if (list.value?.computer?.isNotEmpty() == true) Button("What is left after setting up from a file", kind = ButtonKind.GHOST) { here.go(ChecklistRoute) }
            }
        }
        Button("Remove zerohead from this computer…", kind = ButtonKind.GHOST, icon = Lucide.Trash2) { desk.data.removal = Removal(place.id, bySystem = false) }
    }
}
