package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.rememberLevels
import app.zerohead.mobile.data.words
import app.zerohead.mobile.desktop.AccountGate
import app.zerohead.mobile.desktop.Desk
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.Place
import app.zerohead.mobile.desktop.THIS_SYSTEM
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.SheetTone
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** Asked from outside the app, by an uninstaller. [end] is told once whether zerohead was removed. */
fun Desk.askToRemove(end: (removed: Boolean) -> Unit) {
    val open = data.removal
    // What is about one in Linux, or about an earlier removal, says nothing about the zerohead asked for here.
    val same = open?.takeIf { it.place == THIS_SYSTEM && !it.again }
    if (same == null && open?.step == Removal.Step.WORKING) return end(false)
    if (same?.step == Removal.Step.DONE) return end(true)
    if (same == null) open?.end(false)
    (same ?: Removal(THIS_SYSTEM, bySystem = true).also { data.removal = it }).waiting += end
}

/** Around the whole app, also around its sign-in, so that zerohead can be removed when nothing of it works. */
@Composable
internal fun DataLayer(desk: Desk, state: DesktopState, gate: AccountGate, app: @Composable () -> Unit) {
    desk.data.account = gate.data
    LaunchedEffect(desk) { desk.remindOfLeft() }
    app()
    val removal = desk.data.removal ?: return
    // Another one asks everything anew.
    key(removal) { RemoveSheets(desk, removal, state.local.firstOrNull { it.id == removal.place }, state.local.filter { it.here && it.id != removal.place && it.id != THIS_SYSTEM }) }
}

/** Where there is no Settings to open: zerohead is not running. */
@Composable
internal fun RemoveEntry() {
    val data = LocalDesk.current?.data ?: return
    PlainButton("Remove zerohead from this computer…") { data.removal = Removal(THIS_SYSTEM, bySystem = false) }
}

@Composable
private fun RemoveSheets(desk: Desk, removal: Removal, place: Place?, others: List<Place>) {
    val data = desk.data
    // A connection of its own: the window may show another computer, or a sign-in.
    val scope = rememberCoroutineScope()
    val computer = remember(place) { place?.let { Computer(RpcClient { it.open() }) } }
    DisposableEffect(computer) {
        val connection = computer?.rpc?.start(scope)
        onDispose { connection?.cancel() }
    }
    var companies by remember { mutableStateOf<List<Company>?>(null) }
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(computer) {
        removal.home = data.computer.home(removal.place)
        companies = computer?.let { withTimeoutOrNull(8.seconds) { runCatching { it.companies() }.onFailure { error -> if (error is CancellationException) throw error }.getOrNull() } }
        asked = true
    }
    var saves by remember { mutableStateOf(false) }
    val mine = data.of(removal.place)
    val whole = isWhole(computer, mine.saved)
    val canSave = computer != null && !companies.isNullOrEmpty() && rememberLevels(computer).hasYourData
    // It goes on when a dialog closes, and nothing else is pressed meanwhile.
    val work = rememberWork()

    fun close() {
        data.removal = null
        removal.end(false)
    }

    /** A new file, also when there is one already. One that goes on is shown instead. */
    fun save() {
        if (mine.saving?.going != true) mine.saving = null
        // What was decided before is decided again with the new file.
        removal.step = Removal.Step.ASK
        saves = true
    }

    fun go(withoutAccount: Boolean = false) = work.run { remove(desk, removal, withoutAccount) }

    if (saves && computer != null) return SaveSheet(computer, removal.place) { saves = false }
    when (removal.step) {
        Removal.Step.ASK -> Ask(
            removal, companies, asked, computer, mine, whole, canSave, data.account, others, { close() }, { save() },
        ) { if (removal.data) removal.step = Removal.Step.SURE else go() }
        Removal.Step.SURE -> Sure(removal.home, companies, mine, whole, canSave, { removal.step = Removal.Step.ASK }, { save() }) { go() }
        Removal.Step.ACCOUNT -> AccountTrouble(removal, { close() }) { go(withoutAccount = true) }
        Removal.Step.WORKING -> Sheet("Removing zerohead", {}, tone = SheetTone.CALM, busy = true) { Loading("Stopping it and taking it away…") }
        Removal.Step.DONE -> if (removal.again) LeftAgain(removal, desk) else Gone(removal, desk) {
            // Without its zerohead this app has nothing to show. One in Linux was not the only one.
            if (removal.place == THIS_SYSTEM) data.computer.quit() else data.removal = null
        }
    }
}

/** The account first, because nothing can sign for this computer afterwards. Every part is done once. */
private suspend fun remove(desk: Desk, removal: Removal, withoutAccount: Boolean) {
    val data = desk.data
    removal.problem = null
    removal.step = Removal.Step.WORKING
    val account = data.account
    val email = account?.email
    // Another zerohead, in Linux on Windows, is not what this app is signed in for.
    if (account != null && email != null && !removal.accountDone && !withoutAccount && removal.place == THIS_SYSTEM) {
        try {
            account.leave()
            removal.accountDone = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: NotReached) {
            removal.accountLeft = email
        } catch (error: Exception) {
            removal.problem = error.words()
            removal.step = Removal.Step.ACCOUNT
            return
        }
    }
    if (withoutAccount) removal.accountLeft = email
    val removed = try {
        data.computer.remove(removal.place, removal.data, removal.home)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        removal.problem = error.words("zerohead could not be removed. Try again.")
        // It may use another folder by now, and the person has to be shown that one before the next yes.
        removal.home = data.computer.home(removal.place)
        removal.step = Removal.Step.ASK
        return
    }
    if (removal.place == THIS_SYSTEM && desk.system.startsAtLogin == true) desk.system.startsAtLogin = false
    data.computer.forget(removal.place, removal.data, keys = removal.accountLeft == null)
    val home = removed.home
    // Forgetting takes away what this app put there itself.
    val left = home?.let { data.computer.stillThere(it, removed.left) } ?: removed.left
    removal.result = Removed(home, left)
    // Kept after everything else was forgotten. Not when the app goes next: then nobody would read it.
    if (home != null && toLookAt(left).isNotEmpty() && !removal.bySystem && removal.waiting.isEmpty()) keepLeft(desk.settings, LeftNote(removal.place, home, left))
    removal.step = Removal.Step.DONE
    removal.end(true)
}

@Composable
private fun Ask(
    removal: Removal, companies: List<Company>?, asked: Boolean, computer: Computer?, mine: PlaceData, whole: Boolean, canSave: Boolean, account: DataAccount?, others: List<Place>,
    onClose: () -> Unit, save: () -> Unit, onRemove: () -> Unit,
) {
    val saving = mine.saving
    val saved = mine.saved
    val connected = computer?.rpc?.state?.collectAsState()?.value is ConnectionState.Connected
    // The button that opened this can lie under the one here, and many people press everything twice.
    val ready = afterAMoment()
    LaunchedEffect(saving, saving?.going) { if (computer != null) saving?.watch(computer) }
    Sheet(
        "Remove zerohead from this computer?", closing(ready, onClose), "Your agents stop, and zerohead no longer starts with this computer.", tone = SheetTone.CALM, error = removal.problem,
        out = { PlainButton("Keep it", onClick = onClose) },
        main = {
            OnlyByPressing { OutlineButton(if (removal.data) "Go on…" else "Remove", enabled = ready && asked && saving?.going != true, onClick = onRemove) }
        },
    ) {
        if (!asked) return@Sheet Loading("Looking at what is here…")
        if (!removal.data) SelectionContainer { TicketText("Your companies stay on this computer${removal.home?.let { ", in $it" }.orEmpty()}. Install zerohead again, and everything is as it was.") }
        val email = account?.email
        if (email != null && removal.place == THIS_SYSTEM && !removal.accountDone) {
            TicketText("This computer is also taken off your account, $email.")
            account.warning?.let { Alert(it, Modifier.padding(top = 14.dp), AlertTone.WARNING) }
        }
        for (other in others) Note("zerohead in ${other.name} stays. Open it, and remove it in its Settings.", Modifier.padding(top = 10.dp))
        if (saving?.going == true) {
            Label("Saving everything to a file", top = 18.dp)
            HowFar(saving.status, "saved", saving.left?.let(::leftWords))
            Note("You can remove zerohead as soon as the file is finished.", Modifier.padding(top = 6.dp))
        } else {
            saving?.problem?.let { Alert(it, Modifier.padding(top = 14.dp)) }
            if (saved != null) SavedFile(saved, whole)
            else if (!companies.isNullOrEmpty()) Label("Save everything to a file first?", top = 18.dp)
            when {
                canSave -> {
                    if (saved == null) Note("With it you can set up another computer, or this one again.")
                    OutlineButton(if (saved == null) "Save everything first…" else "Save everything again…", Modifier.padding(top = 8.dp), onClick = save)
                }
                !companies.isNullOrEmpty() -> Note("The zerohead here is too old for that. Update it first if you want a file.")
                !connected -> Note("zerohead does not run, so nothing can be saved to a file now. Start it first if you want one.", Modifier.padding(top = 14.dp))
            }
        }
        Check("Also delete my companies from this computer", removal.data, { removal.data = it }, Modifier.padding(top = 14.dp), hint = "With all their agents, chats, files and memory. You are asked once more.", enabled = saving?.going != true)
    }
}

/**
 * The second yes. Only from here is anything deleted, so what a person would miss stands here once more,
 * also for whoever closed the save before it was finished. The two buttons have changed sides: where
 * "Go on…" was is the way back, however high the names and the list make the dialog, and a second click
 * there does nothing.
 */
@Composable
private fun Sure(home: String?, companies: List<Company>?, mine: PlaceData, whole: Boolean, canSave: Boolean, onBack: () -> Unit, save: () -> Unit, onDelete: () -> Unit) {
    val saved = mine.saved
    val names = companies.orEmpty().map { it.name }
    val report = saved?.status?.report
    val out = report?.let { leftOut(it.excluded, companies.orEmpty().associate { company -> company.id to company.name }) }
    val ready = afterAMoment()
    val back = closing(ready, onBack)
    Sheet(
        if (names.isEmpty()) "Delete your companies for good?" else "Delete ${someOf(names)} for good?", back, tone = SheetTone.CALM, large = out?.unexpected?.isNotEmpty() == true,
        out = { OutlineButton("Delete and remove", Modifier.padding(start = 9.dp), enabled = ready && mine.saving?.going != true, onClick = onDelete) },
        main = { MainButton("Go back", onClick = back) },
    ) {
        val one = names.size == 1
        TicketText("Everything your agents made here is deleted with ${if (one) "it" else "them"}. Nobody can bring it back" + if (saved != null) ", except from the file you saved." else ".")
        if (home != null) SelectionContainer { Note("${if (one) "It is" else "They are"} in $home.", Modifier.padding(top = 10.dp)) }
        if (saved == null) return@Sheet Alert("You did not save everything to a file.", Modifier.padding(top = 14.dp), AlertTone.WARNING)
        SavedFile(saved, whole)
        if (!whole) {
            Alert("What was done here since then is deleted too, and is in no file.", Modifier.padding(top = 14.dp), AlertTone.WARNING)
            if (canSave) OutlineButton("Save everything again…", Modifier.padding(top = 10.dp), onClick = save)
        }
        if (out == null) return@Sheet Note("zerohead did not say what is not in this file.", Modifier.padding(top = 14.dp))
        Missing(out, "What of this is zerohead's is deleted too. Copy what you need before you go on.")
        ByName(out)
    }
}

@Composable
private fun AccountTrouble(removal: Removal, onClose: () -> Unit, onAnyway: () -> Unit) = Sheet(
    "Your account still has this computer", onClose, tone = SheetTone.CALM, error = removal.problem,
    out = { PlainButton("Keep zerohead", onClick = onClose) },
    main = {
        val ready = afterAMoment()
        OnlyByPressing { OutlineButton("Remove it anyway", enabled = ready, onClick = onAnyway) }
    },
) { TicketText("It could not be taken off your account, so nothing was removed yet. You can remove zerohead all the same, and take the computer off later from another device of yours, under Account and devices.") }

@Composable
private fun Gone(removal: Removal, desk: Desk, onQuit: () -> Unit) {
    val result = removal.result
    val left = toLookAt(result?.left.orEmpty())
    val ready = afterAMoment()
    val quit = closing(ready, onQuit)
    val opening = rememberWork()
    Sheet(
        "zerohead is removed", quit, tone = SheetTone.CALM, large = left.isNotEmpty(), error = opening.error,
        main = { MainButton(if (removal.bySystem) "Finish" else if (removal.place == THIS_SYSTEM) "Quit" else "Close", enabled = ready, onClick = quit) },
    ) {
        val home = result?.home
        SelectionContainer {
            TicketText(
                if (removal.data) "Your companies were deleted from this computer."
                else if (home != null) "Your companies are still in $home. Install zerohead again, and everything is as it was."
                else "Your companies are still on this computer. Install zerohead again, and everything is as it was.",
            )
        }
        if (left.isNotEmpty()) WhatWasLeft(home, left, desk, opening)
        removal.accountLeft?.let { Alert("Your account $it still names this computer, because it could not be told. Take it off from another device of yours, under Account and devices.", Modifier.padding(top = 14.dp), AlertTone.WARNING) }
        // The app is signed in for the zerohead beside it, so it cannot sign for another one.
        desk.data.account?.email?.takeIf { removal.place != THIS_SYSTEM }?.let {
            Alert("If your account $it names this one too, take it off under Account and devices.", Modifier.padding(top = 14.dp), AlertTone.WARNING)
        }
        val last = if (removal.bySystem) "The app itself goes next." else desk.data.computer.lastStep.takeIf { removal.place == THIS_SYSTEM }
        if (last != null) TicketText(last)
    }
}

/** After a restart of the app, until the person says that they looked. */
@Composable
private fun LeftAgain(removal: Removal, desk: Desk) {
    val opening = rememberWork()
    fun close() {
        desk.data.removal = null
    }
    Sheet(
        "Some things were left here", { close() }, tone = SheetTone.CALM, large = true, error = opening.error,
        out = { PlainButton("Later") { close() } },
        main = {
            OutlineButton("I have looked through them") {
                keepLeft(desk.settings, null)
                close()
            }
        },
    ) {
        TicketText("zerohead was removed from this computer, and your companies were deleted.")
        WhatWasLeft(removal.result?.home, toLookAt(removal.result?.left.orEmpty()), desk, opening)
    }
}

@Composable
private fun ColumnScope.WhatWasLeft(home: String?, left: List<String>, desk: Desk, opening: Work) {
    Label("Left in ${home ?: "the folder"}", top = 18.dp)
    Text("These were left, because other things are in this folder and they may be yours. Look through them and delete what you do not need.")
    val lines = left.map { stayedLine(it) }
    SelectionContainer { Lines(lines.take(MOST)) }
    if (lines.size > MOST) Names("All of them", lines)
    if (home != null) OutlineButton("Open the folder", Modifier.padding(top = 12.dp), enabled = !opening.busy) { opening.run { desk.data.computer.openFolder(home) } }
}
