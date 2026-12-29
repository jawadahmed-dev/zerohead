package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.words
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.model.RestoreCheck
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.SheetTone
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** For a computer without companies. Nothing on a phone or for another computer. [first]: on its first screen. */
@Composable
internal fun SetUpEntry(computer: Computer, first: Boolean = false) {
    val place = LocalPlaces.current?.now?.takeIf { it.here } ?: return
    val data = LocalDesk.current?.data ?: return
    val mine = data.of(place.id)
    if (!rememberLevels(computer).hasYourData) return
    var open by remember { mutableStateOf(false) }
    if (first && data.wantsFile) LaunchedEffect(Unit) {
        open = true
        data.wantsFile = false
    }
    // One can go on from before this app was opened.
    LaunchedEffect(computer) {
        try {
            if (mine.settingUp == null) mine.settingUp = SettingUp.found(computer.yourData.status())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Then it is asked again when somebody opens the dialog.
        }
    }
    val going = mine.settingUp
    LaunchedEffect(going, going?.going) { going?.watch(computer) }
    PlainButton(if (going?.going == true) "See how far it is" else "Set up from a saved file") { open = true }
    if (open) SetUpSheet(computer, place.id, mine) { open = false }
}

@Composable
private fun SetUpSheet(computer: Computer, place: String, mine: PlaceData, onClose: () -> Unit) {
    val going = mine.settingUp
    if (going != null && (going.going || going.done)) return SetUpGoesOn(computer, going, onClose)
    val data = LocalDesk.current?.data ?: return
    val api = remember(computer) { computer.yourData }
    var file by remember { mutableStateOf<ChosenFile?>(null) }
    val password = remember { TextFieldState() }
    var wrongPassword by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<RestoreCheck?>(null) }
    var makesRoom by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    var far by remember { mutableStateOf(BackupStatus("planning")) }
    val work = rememberWork()
    val chosen = file
    val check = found
    var reading by remember { mutableStateOf("") }
    if (work.busy && check == null) LaunchedEffect(reading) { computer.rpc.events.collect { event -> YourDataChanges.status(event)?.takeIf { it.id == reading }?.let { far = it } } }

    fun look() {
        tried = true
        val from = chosen ?: return
        val word = password.text.toString()
        if (word.isEmpty()) return
        wrongPassword = null
        far = BackupStatus("planning")
        val id = newKey()
        reading = id
        work.run {
            var over = false
            try {
                found = whenFree(api) { api.check(id, from.path, word) }
                over = true
            } catch (error: ApiError) {
                over = true
                // The computer says it in words, and only these are about the password.
                if ("password" !in error.message.orEmpty().lowercase()) throw error
                wrongPassword = error.words()
            } finally {
                if (!over) withContext(NonCancellable) { val _ = runCatching { api.cancel(id) } }
            }
        }
    }

    fun begin(from: ChosenFile) = work.run {
        val next = SettingUp()
        next.begin(api, from, password.text.toString(), makesRoom)
        mine.settingUp = next
    }

    if (check == null || chosen == null) return Sheet(
        "Set up from a saved file", onClose, "Your companies come back as they were, and your agents wait until you start them.",
        // It can be closed while the file is read, which stops that.
        error = work.error ?: going?.problem,
        out = { PlainButton("Cancel", onClick = onClose) },
        main = { MainButton(if (work.busy) "Opening…" else "Open the file", enabled = !work.busy) { look() } },
    ) {
        val choosing = rememberWork()
        Field("File", error = choosing.error ?: "Choose the file.".takeIf { tried && chosen == null }) {
            if (chosen != null) SelectionContainer { Text(chosen.shown, Modifier.padding(vertical = 6.dp)) }
            OutlineButton(if (chosen == null) "Choose the file…" else "Choose another file…", enabled = !work.busy && !choosing.busy) {
                choosing.run {
                    data.computer.source(place)?.let {
                        file = it
                        wrongPassword = null
                    }
                }
            }
        }
        Field("Its password", error = wrongPassword ?: "Type the password of the file.".takeIf { tried && password.text.isEmpty() }) {
            PasswordInput(password, "Its password", enabled = !work.busy) { look() }
        }
        if (work.busy) {
            Note("Reading all of it, to be sure that it is whole. A large file takes a few minutes.", Modifier.padding(top = 14.dp))
            HowFar(far, "read", null)
        }
    }

    Sheet(
        "Is this the one?", onClose, busy = work.busy, large = true, error = work.error,
        out = { PlainButton("Another file", enabled = !work.busy) { found = null } },
        main = { MainButton(if (work.busy) "Starting…" else "Set up this computer", enabled = !work.busy && (check.replaces.isEmpty() || makesRoom)) { begin(chosen) } },
    ) {
        Facts(
            listOf(
                Fact("From", check.computer), Fact("Saved", dateWords(check.date)), Fact("Size", sizeWords(check.bytes)),
                Fact(if (check.companies.size == 1) "Company" else "Companies", check.companies.joinToString(", "), long = check.companies.size > 2),
            ),
        )
        TicketText("Your agents and routines wait until you start them here. A list then says what is left to do, such as signing in to your AI tools.")
        if (check.replaces.isNotEmpty()) {
            Alert(
                "There is something of zerohead on this computer already (${sizeWords(check.replaces.sumOf { it.bytes })}), without a company. It makes room, and is not in zerohead any more afterwards:",
                Modifier.padding(top = 14.dp), AlertTone.WARNING,
            )
            Lines(check.replaces.map { "${it.name}, ${sizeWords(it.bytes)}" })
            Note("Nothing of it is deleted. It is kept in a folder of its own beside your companies, and nothing puts it back by itself.", Modifier.padding(top = 6.dp))
            Check("Make room for the file", makesRoom, { makesRoom = it }, Modifier.padding(top = 8.dp), enabled = !work.busy)
        }
        if (check.replaces.isEmpty()) Note("zerohead starts again in between, which takes a moment.", Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun SetUpGoesOn(computer: Computer, going: SettingUp, onClose: () -> Unit) {
    val api = remember(computer) { computer.yourData }
    val work = rememberWork()
    Sheet(
        if (going.done) "Your companies are here" else "Setting up this computer", onClose, tone = SheetTone.BIG, busy = work.busy, error = work.error,
        out = { PlainButton("Close", enabled = !work.busy, onClick = onClose) },
        main = if (going.restarts || going.done) null else ({ OnlyByPressing { OutlineButton("Stop", enabled = !work.busy) { work.run { going.stop(api) } } } }),
    ) {
        when {
            going.done -> TicketText("Opening them…")
            going.restarts -> {
                TicketText("zerohead starts again now, to finish. This goes on by itself.")
                Note("If nothing happens within a minute, start zerohead on this computer again yourself.", Modifier.padding(top = 10.dp))
            }
            else -> {
                TicketText("Putting everything in its place.")
                HowFar(going.status, "done", null)
                if (going.lost) Alert("zerohead does not answer for the moment. This goes on as soon as it does.", Modifier.padding(top = 12.dp), AlertTone.WARNING)
            }
        }
    }
}
