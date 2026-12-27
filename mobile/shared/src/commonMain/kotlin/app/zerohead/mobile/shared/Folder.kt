package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.shell.Here

/** Picks a folder on the computer (`FolderPickerSheet.tsx`). [onPick] gets its whole path. */
@Composable
fun FolderSheet(here: Here, title: String, start: String?, onClose: () -> Unit, onPick: (String) -> Unit) {
    // Not built yet, and says so.
    Sheet(title, onClose, out = { PlainButton("Close", onClick = onClose) }, main = {}) { Text("Type the folder's path instead.") }
}
