package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.parts.Fold
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.rememberNow
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Whether [saved] may still be called everything: it is new, its computer answers, and nothing was seen
 * to happen there since. False as long as nobody knows.
 */
@Composable
internal fun isWhole(computer: Computer?, saved: Saving?): Boolean {
    if (computer == null || saved == null) return false
    val at = saved.savedAt
    val state by computer.rpc.state.collectAsState()
    val turn by rememberNow()
    val worked = rememberLive(computer, "your-data/since/$at", YourDataChanges::work, every = 30.seconds) { computer.yourData.workSince(at.toEpochMilliseconds()) }
    return state is ConnectionState.Connected && worked.error == null && worked.value == false &&
        // The turn draws this again, and can be from before a file that was finished meanwhile.
        isStillEverything(at, maxOf(Instant.fromEpochMilliseconds(turn), Clock.System.now()))
}

/** The file of the last save, with when it was. [whole] is from [isWhole]. */
@Composable
internal fun SavedFile(saved: Saving, whole: Boolean) {
    val at = dateWords(saved.savedAt)
    Label(if (whole) "Everything is saved" else "Saved on $at", top = 18.dp)
    Note(if (whole) "On $at." else "Work since then is not in it.")
    SelectionContainer { Note(saved.where) }
}

internal val Saving.where: String get() = file?.shown ?: "It is where it was saved to. That was chosen before this app was opened."

/** What nobody expected to be missing from a file, by name. [then] is what to do about it. */
@Composable
internal fun ColumnScope.Missing(out: LeftOut, then: String) {
    if (out.unexpected.isEmpty()) return
    Label("Not in the file")
    SelectionContainer { Lines(out.unexpected.take(MOST)) }
    if (out.unexpected.size > MOST) Note("And ${out.unexpected.size - MOST} more, in the list below.", Modifier.padding(top = 6.dp))
    Note(then, Modifier.padding(top = 6.dp))
}

internal const val MOST = 12

/** All of it, also what was expected. */
@Composable
internal fun ColumnScope.ByName(out: LeftOut) {
    if (out.all.isNotEmpty()) Names("Everything that is not in it, by name", out.all)
}

@Composable
internal fun ColumnScope.Names(title: String, all: List<String>) {
    var open by remember { mutableStateOf(false) }
    Fold("$title (${all.size})", open, { open = it }, Modifier.padding(top = 14.dp)) { SelectionContainer { Lines(all) } }
}
