package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.AtWork
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.ConnectorChanges
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.connectors
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.words
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.lib.shortDuration
import app.zerohead.mobile.model.BackupPlan
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.model.RestoreCheck
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Fold
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.settings.CopySetting
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** The same number as the computer has (`crates/backup`). */
private const val LEAST_PASSWORD = 12

@Composable
internal fun SaveScreen(here: Here) {
    val place = LocalPlaces.current?.now?.id ?: return
    SaveSheet(here.computer, place, here::back)
}

/**
 * Everything in one locked file: the size, where and the password, then how far it is, and at the end
 * what is not in it. Closing it stops nothing.
 */
@Composable
internal fun SaveSheet(computer: Computer, place: String, onClose: () -> Unit) {
    val data = LocalDesk.current?.data ?: return
    val mine = data.of(place)
    val saving = mine.saving
    LaunchedEffect(saving, saving?.going) { saving?.watch(computer) }
    when {
        saving?.going == true -> SaveGoesOn(computer, saving, onClose)
        saving?.done == true -> SaveIsDone(computer, saving, onClose)
        else -> SaveForm(computer, place, data, mine, onClose)
    }
}

@Composable
private fun SaveForm(computer: Computer, place: String, data: DataDesk, mine: PlaceData, onClose: () -> Unit) {
    val api = remember(computer) { computer.yourData }
    var plan by remember { mutableStateOf<BackupPlan?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, tries) {
        problem = null
        var over = false
        try {
            // One can go on that was started before this app was opened.
            val found = Saving.found(api.status())
            if (found != null) mine.saving = found else plan = whenFree { api.plan() }
            over = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            over = true
            problem = error.words()
        } finally {
            // Closed while it still counts. Nobody needs the answer.
            if (!over) withContext(NonCancellable) { val _ = runCatching { api.cancel() } }
        }
    }

    var file by remember { mutableStateOf<ChosenFile?>(null) }
    val first = remember { TextFieldState() }
    val second = remember { TextFieldState() }
    var suggested by remember { mutableStateOf<String?>(null) }
    var stop by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    val work = rememberWork()
    val choosing = rememberWork()

    val chosen = file
    val size = plan?.bytes
    val room = chosen?.free
    val wrongFile = when {
        chosen == null -> "Choose where to save it."
        chosen.there -> "There is a file with this name already, and zerohead never writes over one. Choose another name."
        size != null && room != null && room < size -> "There is not enough room there: the file needs about ${sizeWords(size)}, and ${sizeWords(room)} are free. Choose another place."
        else -> null
    }
    val word = first.text.toString()
    val wrongWord = if (word.trim().length < LEAST_PASSWORD) "Choose at least $LEAST_PASSWORD characters." else null
    val wrongAgain = if (word != second.text.toString()) "The two are not the same. Type it again." else null

    fun choose() = choosing.run {
        data.computer.target(place, fileNameFor(Clock.System.now()))?.let { file = it }
    }

    fun save() {
        tried = true
        if (plan == null || chosen == null || wrongFile != null || wrongWord != null || wrongAgain != null) return
        work.run {
            val next = Saving(chosen, word)
            next.begin(api, stop)
            mine.saving = next
        }
    }

    Sheet(
        "Save everything to a file", onClose, "All your companies in one locked file: to keep, or to take to another computer.", busy = work.busy,
        error = work.error ?: mine.saving?.problem,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = { MainButton(if (work.busy) "Starting…" else "Save", enabled = plan != null && !work.busy && !choosing.busy, onClick = ::save) },
    ) {
        val counted = plan
        val trouble = problem
        if (trouble != null) Failed(trouble, "It cannot be saved now", Modifier.padding(top = 14.dp)) { tries++ }
        else if (counted == null) Loading("Counting what there is. This can take a few minutes…")
        else {
            TicketText("${counted.companies.joinToString(", ")}. The file will be about ${sizeWords(counted.bytes)}.")
            Field("Where", error = choosing.error ?: wrongFile?.takeIf { tried || chosen != null }, hint = "A USB disk or a folder that is copied elsewhere is safest.") {
                if (chosen != null) SelectionContainer { Text(chosen.shown, Modifier.padding(vertical = 6.dp)) }
                OutlineButton(if (chosen == null) "Choose a place…" else "Choose another place…", enabled = !work.busy && !choosing.busy, onClick = ::choose)
            }
            Field("Password", error = wrongWord?.takeIf { tried }, hint = "At least $LEAST_PASSWORD characters.", action = {
                PlainButton("Suggest one", enabled = !work.busy && !choosing.busy) {
                    choosing.run {
                        val made = api.suggestPassword()
                        suggested = made
                        first.setTextAndPlaceCursorAtEnd(made)
                        second.setTextAndPlaceCursorAtEnd(made)
                    }
                }
            }) { PasswordInput(first, "Password", enabled = !work.busy, go = ImeAction.Next) {} }
            suggested?.takeIf { it == word }?.let {
                Exact(it, Modifier.padding(top = 8.dp))
                Note("Write it down, or keep it in a password manager.", Modifier.padding(vertical = 6.dp))
                CopySetting("Copy it", it)
            }
            Field("Password again", error = wrongAgain?.takeIf { tried }) { PasswordInput(second, "Password again", enabled = !work.busy, onGo = ::save) }
            Alert(WITHOUT_THE_PASSWORD, Modifier.padding(top = 14.dp), AlertTone.WARNING)
            Label("If an agent is at work", top = 18.dp)
            Choice("Let running work finish", "New work waits until the file is written.", !stop, !work.busy) { stop = false }
            Choice("Stop it now", "What it did so far stays.", stop, !work.busy) { stop = true }
        }
    }
}

@Composable
private fun SaveGoesOn(computer: Computer, saving: Saving, onClose: () -> Unit) {
    val api = remember(computer) { computer.yourData }
    val work = rememberWork()
    val status = saving.status
    Sheet(
        if (saving.waits) "Waiting for running work" else "Saving everything", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Close", enabled = !work.busy, onClick = onClose) },
        main = { OnlyByPressing { OutlineButton("Stop saving", enabled = !work.busy) { work.run { val _ = api.cancel() } } } },
    ) {
        if (saving.waits) {
            val running = rememberLive(computer, "your-data/at-work", RunChanges::list, every = 10.seconds) { api.atWork() }
            TicketText("New work waits. The file is written as soon as the running work is finished.")
            running.value?.let { AtWorkList(it) }
            val ready = afterAMoment()
            if (saving.mayStopWork) {
                OutlineButton(if (work.busy) "Stopping…" else "Stop the work and save now", Modifier.padding(top = 12.dp), enabled = ready && !work.busy) { work.run { saving.stopWork(api) } }
                Note("What it did so far stays.", Modifier.padding(top = 6.dp))
            }
        } else {
            TicketText(if (status.phase == "checking") "Reading the file back, to be sure that it is whole." else "Writing the file. New work waits until it is done.")
            HowFar(status, if (status.phase == "checking") "checked" else "saved", saving.left?.let(::leftWords))
        }
        saving.file?.let { Note("To ${it.shown}", Modifier.padding(top = 12.dp)) }
        if (saving.lost) Alert("zerohead does not answer for the moment. This goes on as soon as it does.", Modifier.padding(top = 12.dp), AlertTone.WARNING)
        Note("You can close this. It goes on, and Settings shows how far it is.", Modifier.padding(top = 12.dp))
    }
}

/** Also for a file that is read. [done] is what happened to the part that is through. */
@Composable
internal fun HowFar(status: BackupStatus, done: String, left: String?) {
    val total = status.totalBytes
    if (total <= 0) return Loading(status.message.ifBlank { "One moment…" })
    val percent = (status.bytes.coerceIn(0, total) * 100 / total).toInt()
    BudgetBar(percent, "$percent% $done", Modifier.padding(top = 16.dp))
    Note("${sizeWords(status.bytes)} of ${sizeWords(total)}" + left?.let { ". $it" }.orEmpty(), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun AtWorkList(all: List<AtWork>) {
    val now = Clock.System.now().toEpochMilliseconds()
    Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
        if (all.isEmpty()) Note("Nobody is at work any more. It starts in a moment.")
        for (one in all) Text("${one.agent} in ${one.company}, ${shortDuration(one.since, now).replaceFirstChar(Char::lowercase)}")
    }
}

@Composable
private fun SaveIsDone(computer: Computer, saving: Saving, onClose: () -> Unit) {
    val report = saving.status.report
    Sheet("Everything is saved", onClose, large = true, out = null, main = { MainButton("Done", onClick = onClose) }) {
        saving.file?.let { file -> SelectionContainer { TicketText(file.shown) } }
        if (report != null) TicketText("${sizeWords(report.bytes)}, read back and checked. Keep the password in another place than the file.")
        else TicketText("Keep the password in another place than the file.")
        if (report != null) NotInTheFile(computer, report)
    }
}

/** What a person does again or copies on their own, with what nobody expected first. */
@Composable
internal fun ColumnScope.NotInTheFile(computer: Computer, report: RestoreCheck) {
    // Names for the IDs in the list. Without them it is the same list, only harder to read.
    val names = rememberLive(computer, "your-data/names", { false }) { computer.companies().associate { it.id to it.name } }
    val tools = rememberLive(computer, "your-data/tools", { false }) { computer.install.tools().filter { it.state == "connected" }.map { it.label } }
    val apps = rememberLive(computer, "your-data/apps", ConnectorChanges::list) {
        computer.companies().flatMap { computer.company(it.id).connectors.list() }.filter { it.signIn != null }.map { it.name }.distinct()
    }
    val out = leftOut(report.excluded, names.value.orEmpty())
    if (out.unexpected.isNotEmpty()) {
        Label("Could not be taken along")
        Lines(out.unexpected.take(12))
        if (out.unexpected.size > 12) Note("And ${out.unexpected.size - 12} more, in the list below.")
        Note("They could not be read, or are none of zerohead's. Copy them yourself if you need them.", Modifier.padding(top = 6.dp))
    }
    if (report.foldersOutside.isNotEmpty() || report.linkedSkills.isNotEmpty()) {
        Label("Folders outside zerohead")
        Note("Copy these yourself, or get them from Git again.")
        for (folder in report.foldersOutside) NameAndPath(folder.project, folder.path)
        for (path in report.linkedSkills) NameAndPath("Skills", path)
    }
    Label("To do again on another computer")
    Lines(
        listOfNotNull(
            "Sign in to ${tools.value?.takeIf { it.isNotEmpty() }?.let { someOf(it) } ?: "Claude Code, Codex and your other AI tools"}.",
            apps.value?.takeIf { it.isNotEmpty() }?.let { "Sign in to ${someOf(it)}." },
            "Sign in to the websites your agents' browser was signed in to.",
        ),
    )
    if (report.uncommitted.isNotEmpty()) {
        Label("Unfinished changes in tasks")
        Note("They are in the file, and nothing puts them back by itself.")
        Lines(report.uncommitted.map { "${it.title}, in ${it.project}" })
    }
    if (report.renamed.isNotEmpty()) {
        Label("Files with a new name")
        Note("Their names do not work on every system.")
        Lines(report.renamed.map { "${it.original}, now ${it.savedAs}" })
    }
    if (out.madeAgain > 0) Note("${counted(out.madeAgain, "folder")} with packages stayed behind. Your agents' tools make them again.", Modifier.padding(top = 14.dp))
    if (out.ofThisComputer) Note("What belongs to this computer alone stayed too: its sign-in, logs, updates, voice programs and browser.", Modifier.padding(top = 6.dp))
    if (out.all.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        Fold("Everything that stayed, by name (${out.all.size})", open, { open = it }, Modifier.padding(top = 14.dp)) { SelectionContainer { Lines(out.all) } }
    }
}
