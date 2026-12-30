package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.account.Joiner
import app.zerohead.mobile.account.MemberState
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.either
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.KeepScreenPrivate
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.keys
import app.zerohead.mobile.screens.account.ApprovalSteps
import app.zerohead.mobile.screens.account.Head
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.theme.Zh
import app.zerohead.mobile.trust.TrustList
import kotlinx.coroutines.CancellationException

/** No zerohead was found on this computer: the agents are somewhere else, or it is set up here. */
@Composable
internal fun WhereScreen(gate: SignedIn, account: Account, now: MemberState, others: List<Place>) =
    Frame("zerohead", if (others.isEmpty()) "One more step" else "Your agents", now.saved.email) {
        if (others.isNotEmpty()) {
            Head("Where are your agents?")
            for (place in others) OtherCard(gate, place, ButtonKind.PRIMARY)
        }
        Card(pad = 20.dp) {
            if (others.isEmpty()) Head("Set up zerohead on this computer", "Your agents run here, in the background, also while this window is closed. What they make stays on this computer.")
            else Head("Also run zerohead on this computer", "This computer gets its own agents and companies, beside the others. You switch between them at the top left.")
            if (gate.canSetUp) SetUpButtons(gate, if (others.isEmpty()) ButtonKind.PRIMARY else ButtonKind.SECONDARY)
            else Note("This app came without the program that does it. Start zerohead on this computer, and this goes on by itself.")
            gate.trouble?.let { Alert(it) }
        }
        PlainButton("Account and devices", icon = Lucide.Shield) { account.showing = true }
    }

@Composable
internal fun LocalSetup(gate: SignedIn) = Frame("zerohead", "This computer") {
    Card(pad = 20.dp) {
        Head("Set up zerohead on this computer", "Your agents work here even when you close the window. Everything they make stays on this computer.")
        if (gate.canSetUp) SetUpButtons(gate, ButtonKind.PRIMARY)
        else Note("Start zerohead on this computer. This page opens it as soon as it runs.")
        gate.trouble?.let { Alert(it) }
    }
    OtherComputerButton(gate)
}

@Composable
internal fun OtherComputerButton(gate: SignedIn) {
    PlainButton("My agents are on another computer") { gate.signIn() }
}

@Composable
internal fun RemovedHere(again: () -> Unit) = Frame("zerohead", "This computer") {
    Card(pad = 20.dp) {
        Head("This computer was removed from your account", "Sign in again to open zerohead here.")
        Button("Sign in again", kind = ButtonKind.PRIMARY, onClick = again)
    }
}

@Composable
internal fun LocalUnavailable(gate: SignedIn, repair: (suspend () -> Unit)?, stopped: Boolean, retry: () -> Unit) = Frame("zerohead", "This computer") {
    val work = rememberWork { it.accountTrouble() }
    Card(pad = 20.dp) {
        Head(if (stopped) "zerohead is not running" else "zerohead is not answering", "Start zerohead on this computer. This page opens it as soon as it answers.")
        work.error?.let { Alert(it) }
        Button("Try again", enabled = !work.busy, onClick = retry)
        if (repair != null) Button("Repair zerohead", enabled = !work.busy) { work.run { repair(); retry() } }
    }
    if (gate.owner == null) OtherComputerButton(gate)
    else gate.manage?.let { PlainButton("Account and devices", onClick = it) }
}

@Composable
private fun SetUpButtons(gate: SignedIn, kind: ButtonKind) {
    Button("Set up zerohead here", Modifier.fillMaxWidth(), kind, onClick = { gate.setUpHere() })
    val data = LocalDesk.current?.data ?: return
    Button("Open a saved file", Modifier.fillMaxWidth()) { gate.setUpHere { data.wantsFile = true } }
    Note("With a saved file your companies come back as they were. zerohead is set up here first, and then it asks for the file.")
}

@Composable
private fun OtherCard(gate: SignedIn, place: Place, kind: ButtonKind) = Card(pad = 20.dp) {
    Head("On ${place.name}", "Your agents keep working there, and you see and steer them from here. ${place.name} has to be on.")
    Button("Use ${place.name}", Modifier.fillMaxWidth(), kind) { gate.useOther(place) }
}

/**
 * zerohead is on this computer, and this app cannot open it as it is. So nothing here offers to set one up
 * or to take a file: the companies are there. Only beside one in a Linux on Windows there can be another one in
 * Windows itself, and [setsUp] says whether that is of use now.
 */
@Composable
internal fun AlreadyScreen(gate: SignedIn, there: Already, email: String?, others: List<Place> = emptyList(), setsUp: Boolean = false, last: @Composable () -> Unit) = Frame("zerohead", "This computer", email) {
    val kept = "Your companies and everything your agents made stay as they are."
    Card(pad = 20.dp) {
        when (there) {
            is Already.Older -> {
                Head("zerohead ${there.version} on this computer has to be updated first", "This app needs a newer one. $kept")
                Note("If agents are at work, the update waits until they have finished.")
                gate.trouble?.let { Alert(it) }
                Button("Update", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = { gate.setUpHere() })
            }
            is Already.ByHand -> {
                Head("zerohead ${there.version} on this computer has to be updated first", "Somebody started it by hand, so this app cannot do it while it runs. Close it where it was started, for example the window it runs in. $kept")
                Note("This page goes on by itself as soon as it is closed.")
            }
            is Already.Stopped -> {
                Head("zerohead does not run at the moment", "It is set up on this computer, and your companies are there." + if (there.older) " It is also brought up to date when it starts." else "")
                gate.trouble?.let { Alert(it) }
                Button("Start it", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = { gate.setUpHere() })
            }
            is Already.InLinux -> {
                val address = there.address
                when {
                    !there.older -> Head("zerohead in ${there.name} does not run at the moment", "${there.name} is a Linux on this computer, and this app cannot start zerohead in there. Open ${there.name} from the Start menu. If zerohead does not start with it, start it there the way you did before.")
                    address != null -> Head("zerohead ${there.version} in ${there.name} has to be updated first", "${there.name} is a Linux on this computer, and this app cannot update zerohead in there. Open its page in your browser, go to Settings, then Updates, and press Update now. $kept")
                    else -> Head("zerohead ${there.version} in ${there.name} has to be updated first", "${there.name} is a Linux on this computer, and zerohead does not run in there at the moment. Open ${there.name} from the Start menu and start zerohead the way you did before. This page then says how to update it. $kept")
                }
                gate.trouble?.let { Alert(it) }
                if (there.older && address != null) Button("Open it in my browser", Modifier.fillMaxWidth(), ButtonKind.PRIMARY) { gate.openInBrowser(address) }
                Note("This page goes on by itself.")
            }
        }
    }
    for (place in others) OtherCard(gate, place, ButtonKind.SECONDARY)
    if (setsUp && there is Already.InLinux) Card(pad = 20.dp) {
        Head("Or run zerohead in Windows itself", "Then it gets its own agents and companies, and what is in ${there.name} stays there.")
        // Both answer at the same address.
        if (there.address == null) SetUpButtons(gate, ButtonKind.SECONDARY)
        else Note("The one in ${there.name} runs at the moment, and only one of them can. Remove it there, or shut ${there.name} down. This page then offers it.")
    }
    last()
}

@Composable
internal fun SettingUpScreen(gate: SignedIn, step: SetUpStep) = Frame("zerohead", "Setting up") {
    Card(pad = 20.dp) {
        when (step) {
            is SetUpStep.Working -> {
                Loading(step.words)
                step.note?.let { Note(it) }
            }
            is SetUpStep.NeedsGit -> {
                Head("Your agents also need Git", "Git keeps every version of the files they work on. It is free, and most programs for code use it.")
                step.words?.let { Alert(it, tone = AlertTone.WARNING) } ?: if (!gate.canGetGit) Note(gate.gitWords) else Unit
                gate.trouble?.let { Alert(it) }
                if (gate.canGetGit) Button("Install Git", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = gate::getGit)
                Note("This page goes on by itself as soon as Git is there.")
                PlainButton("Go on without it", onClick = gate::withoutGit)
            }
        }
    }
}

/** Whether the data here was used with another account, or another list of this one. */
internal fun ServerAccount.isForeign(now: MemberState): Boolean = isInAnother(now) ||
    belongsTo?.let { it.accountId != now.saved.accountId || (it.listId != null && it.listId != now.list.id) } == true

/** It is in another account at this moment, and would leave it. */
private fun ServerAccount.isInAnother(now: MemberState): Boolean = (state == "attached" || state == "branch") && accountId != now.saved.accountId

/** The zerohead on this computer is not in the account. What is on it is only used after a yes at this computer. */
@Composable
internal fun AddThisComputerScreen(gate: SignedIn, account: Account, platform: Platform, said: ServerAccount, now: MemberState) =
    Frame("zerohead", "This computer", now.saved.email) {
        val foreign = said.isForeign(now)
        val asks by produceState<Confirmation?>(null, platform) {
            value = try {
                platform.keys(now.saved.spare).sign.asks()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
        var pressed by remember { mutableStateOf(false) }
        LaunchedEffect(gate.trouble) { if (gate.trouble != null) pressed = false }
        Card(pad = 20.dp) {
            if (!foreign) Head(
                "Add this computer to your account?",
                "zerohead runs here already. In your account, your other devices can open it too, and it stands in your list of devices.",
            ) else {
                val same = said.belongsTo?.accountId == now.saved.accountId
                Head(
                    "May this account use what is on this computer?",
                    if (same) "The companies here were used with an earlier list of your devices. If you started that list again, say yes."
                    else "The companies here were used with another account${said.email?.takeIf { it != now.saved.email }?.let { ", ${shown(it)}" }.orEmpty()}. After a yes, every device of ${now.saved.email} can open them.",
                )
                if (said.isInAnother(now)) Note("It leaves ${said.email?.let(::shown) ?: "the other account"}. Devices of that account can no longer open it. It stays in that account’s list until you remove it there.", color = Zh.colors.textSecondary)
                // Whoever took over the account made a list too. The person knows their own devices.
                Alert("${listWords(now.list)} If you do not know one of them, say no.", tone = AlertTone.WARNING)
            }
            when {
                !now.mayApprove -> Note("A device that can approve others then asks whether this is you, and both show a number." + if (foreign) " Nothing here is used before the numbers match." else "")
                asks != null -> Note("Next you confirm it with ${asks?.words}.")
            }
            gate.trouble?.let { Alert(it) }
            Button(if (foreign) "Yes, add this computer" else "Add this computer", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !pressed, busy = pressed) {
                pressed = true
                gate.add(yesFor = said.serverId.takeIf { foreign })
            }
            PlainButton("Not now", enabled = !pressed) { gate.putOff(said.serverId) }
        }
        Note(if (said.isInAnother(now)) "Until then it stays in the other account, and your agents go on as before." else "Until then only this app can open it, and your agents go on as before.")
        PlainButton("Account and devices", icon = Lucide.Shield) { account.showing = true }
    }

private fun listWords(list: TrustList): String {
    val names = list.devices.map { shown(it.record.name) }
    return "The devices of this account are ${if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()}. The oldest was added on ${dayWords(list.devices.minOf { it.addedAt }, year = true)}."
}

/** A device that may not approve asks one that may. */
@Composable
internal fun AddingScreen(gate: SignedIn, account: Account, joiner: Joiner) = Frame("zerohead", "This computer") {
    val join by joiner.state.collectAsState()
    ApprovalSteps(account, joiner, "Say yes on ${either(join.on)}", join.approver ?: either(join.on), onAgain = null)
    PlainButton("Stop", onClick = gate::stopAdding)
}

/** Two versions of the list. The computer cannot know which one is right (PROTOCOL.md §17.3). */
@Composable
internal fun BranchScreen(gate: SignedIn, said: ServerAccount, own: TrustList, onClose: () -> Unit) = Frame("zerohead", "Two lists of your devices") {
    var chosen by remember { mutableStateOf<ServerAccount.Branch?>(null) }
    Head(
        "Which one is right?",
        "Two of your devices changed the list at the same place. That happens when a change was held back, or when somebody used a device after it was removed. The other list is then never taken again.",
    )
    gate.trouble?.let { Alert(it) }
    for (branch in said.branches) Card(pad = 20.dp) {
        val mine = own.knows(branch.head)
        Head(if (mine) "The one this app knows" else "The other one", "${branch.count} changes")
        Text("Devices: ${branch.devices.joinToString(", ") { shown(it.name) }}")
        if (branch.computers.isNotEmpty()) Text("Computers: ${branch.computers.joinToString(", ") { shown(it) }}")
        val meaning = branch.meaning()
        if (meaning != null) Text(meaning)
        Button("This one is right", kind = if (mine) ButtonKind.PRIMARY else ButtonKind.SECONDARY) { chosen = branch }
    }
    PlainButton("Decide later", onClick = onClose)
    chosen?.let { branch ->
        val mine = own.knows(branch.head)
        ConfirmSheet(
            "Go by this list?",
            (branch.meaning() ?: "This computer then opens only for ${branch.devices.joinToString(", ") { shown(it.name) }}.") + (if (branch.stopsAgents) " Your agents here stop." else "") + if (mine) "" else " This app knows the other list. It can still open this computer from here, and nothing else in your account.",
            "Go by this list", { chosen = null },
        ) {
            chosen = null
            onClose()
            gate.choose(branch.head)
        }
    }
}

/** What choosing it means for this computer, when that is more than who can open it. */
private fun ServerAccount.Branch.meaning(): String? = when {
    accountClosed -> "In this one the account was deleted."
    computerRemoved -> "In this one this computer was taken out of your account, so only this app can open it."
    runsElsewhere -> "In this one another computer runs your companies."
    else -> null
}

/** In **Account and devices**: the zerohead here, and how this computer asks before it signs. */
@Composable
internal fun ThisComputerCard(gate: SignedIn, platform: Platform, now: MemberState, server: LocalServer?) = SettingsCard("This computer", Lucide.Monitor) {
    val said = server?.account?.collectAsState()?.value
    val old = server?.old?.collectAsState()?.value == true
    val busy = gate.step != null || gate.adding != null
    val there = gate.already.takeIf { server == null }
    if (server == null && gate.canSetUp) LaunchedEffect(Unit) { gate.lookHere() }
    when {
        old -> SettingRow("zerohead on this computer", "It is too old for your account. Update it first.") {
            if (gate.canSetUp) Button("Update it", enabled = !busy, onClick = { gate.setUpHere() })
        }
        said == null && server != null -> SettingRow("zerohead on this computer", "It does not answer at the moment.")
        there is Already.Older -> SettingRow("zerohead on this computer", "It is version ${there.version}, and this app needs a newer one. If agents are at work, the update waits for them.") {
            Button("Update it", enabled = !busy) { gate.setUpHere() }
        }
        there is Already.Stopped -> SettingRow("zerohead on this computer", "It does not run at the moment.") { Button("Start it", enabled = !busy) { gate.setUpHere() } }
        there is Already.InLinux && there.address == null -> SettingRow("zerohead on this computer", "This app cannot open the one in ${there.name}. You can also run one in Windows itself, with its own agents and companies.") {
            Button("Set up zerohead here", enabled = !busy) { gate.setUpHere() }
        }
        // What to do is on the page about it.
        there != null -> SettingRow("zerohead on this computer", "This app cannot open it as it is.")
        said == null -> SettingRow("No agents run here", "You can also run zerohead on this computer. It then gets its own agents and companies.") {
            if (gate.canSetUp) Button("Set up zerohead here", enabled = !busy, onClick = { gate.setUpHere() })
        }
        said.isIn(now.saved.accountId, now.list.id) -> {
            val alone = now.list.host(said.computerId.orEmpty())?.record?.let { it.app != now.saved.keyId } == true
            SettingRow("Runs agents", "It is in your account as ${shown(said.name)}." + if (alone) " It counts as a device of its own, because it was added without this app." else "") {
                if (alone) Button("Make them one", enabled = !busy) { gate.add() }
            }
            if (said.runsElsewhere) Note("Another computer runs these companies now, so the agents here are on hold.")
            if (said.linkProblem == "missing") Alert("It cannot reach your other devices, because its own sign-in is gone. Sign out this computer below, and sign in again.", tone = AlertTone.WARNING)
        }
        now.hearsLater(said.serverId) -> SettingRow("Runs agents", "Your account has it, and it is told as soon as it answers.")
        else -> SettingRow("Runs agents", "It is not in your account, so only this app can open it.") {
            Button("Add it…", enabled = !busy) { gate.askAgain() }
        }
    }
    gate.trouble?.let { Alert(it) }
    if (said != null) {
        if (said.commandsMayApprove) Alert("Every program on this computer can let devices into your account at the moment, because zerohead was signed in with a command. That ends by itself as soon as a phone or an app of yours may approve others.", tone = AlertTone.WARNING)
        if (said.fromBefore.isNotEmpty()) {
            Hairline()
            Note("These opened this computer before you approved devices. They still can, until you turn them away.")
            for (device in said.fromBefore) SettingRow(shown(device.name), "From before") { Button("Turn away", enabled = !busy) { gate.turnAway(device) } }
        }
    }
    var asks by remember { mutableStateOf<Confirmation?>(null) }
    LaunchedEffect(platform) {
        asks = try {
            platform.keys(now.saved.spare).sign.asks()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
    var changing by remember { mutableStateOf(false) }
    val how = asks
    if (how != null) {
        Hairline()
        SettingRow("Before it lets a device in", "It asks for ${how.words}.") {
            if (how == Confirmation.PASSWORD) Button("Change it") { changing = true }
        }
    }
    if (changing) ApprovalPasswordChange(platform, now.saved.spare) { changing = false }
}

/** Another approval password. Nobody can reset it, so the one of now is needed. */
@Composable
private fun ApprovalPasswordChange(platform: Platform, spare: Boolean, onClose: () -> Unit) {
    val work = rememberWork { it.accountTrouble() }
    val now = remember { TextFieldState() }
    val new = remember { TextFieldState() }
    val again = remember { TextFieldState() }
    var done by remember { mutableStateOf(false) }
    fun go() {
        val word = new.text.toString()
        when {
            now.text.isEmpty() -> work.error = "Type the approval password of now."
            word != again.text.toString() -> work.error = "The two new ones are not the same."
            else -> work.run {
                platform.keys(spare).sign.changePassword(now.text.toString(), word)
                done = true
            }
        }
    }
    if (done) return Sheet("It is changed", onClose, out = { PlainButton("Close", onClick = onClose) }) {
        TicketText("This computer now asks for the new approval password.")
        Note("Someone who copied this computer’s files before the change can still use the old password if they know it. To stop that, remove this computer from your account and add it again.")
    }
    Sheet(
        "Change the approval password", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) },
        main = { OutlineButton("Change it", enabled = !work.busy, onClick = { go() }) },
    ) {
        KeepScreenPrivate()
        TicketText("It is only for this computer, and not the password of your account.")
        Field("Approval password now") { PasswordInput(now, "Approval password now", enabled = !work.busy, go = ImeAction.Next) {} }
        Field("New approval password", hint = "At least 10 characters.") { PasswordInput(new, "New approval password", enabled = !work.busy, go = ImeAction.Next) {} }
        Field("Once more") { PasswordInput(again, "Once more", enabled = !work.busy, onGo = { go() }) }
        Note("If you forgot it, nobody can reset it. Remove this computer on another trusted device, or sign out here, and sign in again. It then gets a new one, and has to be approved again or let in with your recovery code.")
    }
}
