package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.zerohead.mobile.parts.TicketText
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
    if (open != null && open.step == Removal.Step.DONE) return end(true)
    (open ?: Removal(THIS_SYSTEM, bySystem = true).also { data.removal = it }).waiting += end
}

/** Around the whole app, also around its sign-in, so that zerohead can be removed when nothing of it works. */
@Composable
internal fun DataLayer(desk: Desk, state: DesktopState, gate: AccountGate, app: @Composable () -> Unit) {
    desk.data.account = gate.data
    app()
    val removal = desk.data.removal ?: return
    RemoveSheets(desk, removal, state.local.firstOrNull { it.id == removal.place }, state.local.filter { it.here && it.id != removal.place && it.id != THIS_SYSTEM })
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
    var home by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(computer) {
        home = data.computer.home(removal.place)
        companies = computer?.let { withTimeoutOrNull(8.seconds) { runCatching { it.companies() }.onFailure { error -> if (error is CancellationException) throw error }.getOrNull() } }
        asked = true
    }
    var saves by remember { mutableStateOf(false) }
    val mine = data.of(removal.place)
    // It goes on when a dialog closes, and nothing else is pressed meanwhile.
    val work = rememberWork()

    fun close() {
        data.removal = null
        removal.end(false)
    }

    fun go(withoutAccount: Boolean = false) = work.run { remove(desk, removal, withoutAccount) }

    if (saves && computer != null) return SaveSheet(computer, removal.place) { saves = false }
    when (removal.step) {
        Removal.Step.ASK -> Ask(
            removal, home, companies, asked, computer, mine, data.account, others, { close() },
            save = { mine.saving = mine.saving?.takeIf { it.going || it.done }; saves = true },
        ) { if (removal.data) removal.step = Removal.Step.SURE else go() }
        Removal.Step.SURE -> Sure(companies, mine, { removal.step = Removal.Step.ASK }) { go() }
        Removal.Step.ACCOUNT -> AccountTrouble(removal, { close() }) { go(withoutAccount = true) }
        Removal.Step.WORKING -> Sheet("Removing zerohead", {}, tone = SheetTone.CALM, busy = true) { Loading("Stopping it and taking it away…") }
        Removal.Step.DONE -> Gone(removal, desk) {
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
    try {
        removal.result = data.computer.remove(removal.place, removal.data)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        removal.problem = error.words("zerohead could not be removed. Try again.")
        removal.step = Removal.Step.ASK
        return
    }
    if (removal.place == THIS_SYSTEM && desk.system.startsAtLogin == true) desk.system.startsAtLogin = false
    data.computer.forget(removal.place, removal.data, keys = removal.accountLeft == null)
    removal.step = Removal.Step.DONE
    removal.end(true)
}

@Composable
private fun Ask(
    removal: Removal, home: String?, companies: List<Company>?, asked: Boolean, computer: Computer?, mine: PlaceData, account: DataAccount?, others: List<Place>,
    onClose: () -> Unit, save: () -> Unit, onRemove: () -> Unit,
) {
    val saving = mine.saving
    val level = computer?.let { rememberLevels(it) }
    val connected = computer?.rpc?.state?.value is ConnectionState.Connected
    LaunchedEffect(saving, saving?.going) { if (computer != null) saving?.watch(computer) }
    Sheet(
        "Remove zerohead from this computer?", onClose, "Your agents stop, and zerohead no longer starts with this computer.", tone = SheetTone.CALM, error = removal.problem,
        out = { PlainButton("Keep it", onClick = onClose) },
        main = {
            OnlyByPressing { OutlineButton(if (removal.data) "Go on…" else "Remove", enabled = asked && saving?.going != true, onClick = onRemove) }
        },
    ) {
        if (!asked) return@Sheet Loading("Looking at what is here…")
        if (!removal.data) SelectionContainer { TicketText("Your companies stay on this computer${home?.let { ", in $it" }.orEmpty()}. Install zerohead again, and everything is as it was.") }
        val email = account?.email
        if (email != null && removal.place == THIS_SYSTEM && !removal.accountDone) {
            TicketText("This computer is also taken off your account, $email.")
            account.warning?.let { Alert(it, Modifier.padding(top = 14.dp), AlertTone.WARNING) }
        }
        for (other in others) Note("zerohead in ${other.name} stays. Open it, and remove it in its Settings.", Modifier.padding(top = 10.dp))
        val file = saving?.file
        if (saving?.going == true) {
            Label("Saving everything to a file", top = 18.dp)
            HowFar(saving.status, "saved", saving.left?.let(::leftWords))
            Note("You can remove zerohead as soon as the file is finished.", Modifier.padding(top = 6.dp))
        } else if (saving?.done == true) {
            Label("Everything is saved", top = 18.dp)
            if (file != null) SelectionContainer { Note(file.shown) }
        } else if (!companies.isNullOrEmpty()) {
            Label("Save everything to a file first?", top = 18.dp)
            if (level?.hasYourData == true) {
                Note("With it you can set up another computer, or this one again.", Modifier.padding(bottom = 8.dp))
                OutlineButton("Save everything first…", onClick = save)
            } else Note("The zerohead here is too old for that. Update it first if you want a file.")
        } else if (!connected) Note("zerohead does not run, so nothing can be saved to a file now. Start it first if you want one.", Modifier.padding(top = 14.dp))
        Check("Also delete my companies from this computer", removal.data, { removal.data = it }, Modifier.padding(top = 14.dp), hint = "With all their agents, chats, files and memory. You are asked once more.", enabled = saving?.going != true)
    }
}

/** The second yes. Only from here is anything deleted. */
@Composable
private fun Sure(companies: List<Company>?, mine: PlaceData, onBack: () -> Unit, onDelete: () -> Unit) {
    val file = mine.saving?.takeIf { it.done }?.file
    val names = companies.orEmpty().map { it.name }
    Sheet(
        if (names.isEmpty()) "Delete your companies for good?" else "Delete ${someOf(names)} for good?", onBack, tone = SheetTone.CALM,
        out = { PlainButton("Go back", onClick = onBack) },
        main = { OnlyByPressing { OutlineButton("Delete and remove", onClick = onDelete) } },
    ) {
        TicketText("Everything your agents made here is deleted with them. Nobody can bring it back" + if (file != null) ", except from the file you saved." else ".")
        if (file == null) Alert("You did not save everything to a file.", Modifier.padding(top = 14.dp), AlertTone.WARNING)
        else SelectionContainer { Note(file.shown, Modifier.padding(top = 10.dp)) }
    }
}

@Composable
private fun AccountTrouble(removal: Removal, onClose: () -> Unit, onAnyway: () -> Unit) = Sheet(
    "Your account still has this computer", onClose, tone = SheetTone.CALM, error = removal.problem,
    out = { PlainButton("Keep zerohead", onClick = onClose) },
    main = { OnlyByPressing { OutlineButton("Remove it anyway", onClick = onAnyway) } },
) { TicketText("It could not be taken off your account, so nothing was removed yet. You can remove zerohead all the same, and take the computer off later from another device of yours, under Account and devices.") }

@Composable
private fun Gone(removal: Removal, desk: Desk, onQuit: () -> Unit) {
    val result = removal.result
    val left = result?.left.orEmpty()
    Sheet(
        "zerohead is removed", onQuit, tone = SheetTone.CALM, large = left.isNotEmpty(),
        main = { MainButton(if (removal.bySystem) "Finish" else if (removal.place == THIS_SYSTEM) "Quit" else "Close", onClick = onQuit) },
    ) {
        val home = result?.home
        SelectionContainer {
            TicketText(
                if (removal.data) "Your companies were deleted from this computer."
                else if (home != null) "Your companies are still in $home. Install zerohead again, and everything is as it was."
                else "Your companies are still on this computer. Install zerohead again, and everything is as it was.",
            )
        }
        if (left.isNotEmpty()) {
            Label("Left in ${home ?: "the folder"}", top = 18.dp)
            Note("These are none of zerohead's, so they were not touched.")
            SelectionContainer { Lines(left) }
        }
        removal.accountLeft?.let { Alert("Your account $it still names this computer, because it could not be told. Take it off from another device of yours, under Account and devices.", Modifier.padding(top = 14.dp), AlertTone.WARNING) }
        // The app is signed in for the zerohead beside it, so it cannot sign for another one.
        desk.data.account?.email?.takeIf { removal.place != THIS_SYSTEM }?.let {
            Alert("If your account $it names this one too, take it off under Account and devices.", Modifier.padding(top = 14.dp), AlertTone.WARNING)
        }
        val last = if (removal.bySystem) "The app itself goes next." else desk.data.computer.lastStep.takeIf { removal.place == THIS_SYSTEM }
        if (last != null) TicketText(last)
    }
}
