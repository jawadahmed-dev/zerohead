package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.EnterStep
import app.zerohead.mobile.account.Entering
import app.zerohead.mobile.account.JoinState
import app.zerohead.mobile.account.JoinStep
import app.zerohead.mobile.account.Joiner
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.either
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Spinner
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.theme.Zh
import kotlin.time.Clock

/** From the sign-in until this device is in the account's list. */
@Composable
fun EnterScreens(account: Account, platform: Platform, entering: Entering) {
    val step by entering.step.collectAsStateWithLifecycle()
    val leaving = rememberWork { it.accountTrouble() }
    val leave: () -> Unit = { leaving.run { account.stopEntering() } }
    var lost by rememberSaveable { mutableStateOf(false) }
    leaving.error?.let { words ->
        Sheet("Not signed out", { leaving.error = null }, out = { PlainButton("Close") { leaving.error = null } }) { TicketText(words) }
    }
    when (val now = step) {
        EnterStep.Checking -> Frame("zerohead", "Signing in", entering.email, leave) { Loading("Looking at your account…") }
        is EnterStep.Failed -> Frame("zerohead", "Signing in", entering.email, leave) {
            val again = rememberWork { it.accountTrouble() }
            Failed(now.words) { again.run { account.stay { entering.begin() } } }
            if (now.signIn) {
                Note("What was begun on this ${platform.noun} is kept. It goes on when you sign in again as ${entering.email}.")
                Button("Sign in again", icon = Lucide.LogIn) { account.signInToGoOn() }
            }
        }
        is EnterStep.ConfirmEmail -> ConfirmEmailScreen(account, entering, now.email, leave)
        is EnterStep.Protect -> ProtectScreen(account, platform, entering, now, leave)
        is EnterStep.Approve -> if (lost) LostScreen(account, platform, entering) { lost = false } else ApproveThisScreen(account, platform, entering, now.joiner, leave) { lost = true }
        EnterStep.NeedsComputer -> Frame("zerohead", "Signing in", entering.email, leave) {
            Card(pad = 20.dp) {
                Head(
                    "Start on your computer",
                    "This account was used with zerohead before. So that nobody can take it with the password alone, the first step has to be made on a computer of yours: sign in with zerohead there, then come back here.",
                )
                val again = rememberWork { it.accountTrouble() }
                Button("Check again", enabled = !again.busy, icon = Lucide.RefreshCw) { again.run { account.stay { entering.begin() } } }
            }
            var gone by rememberSaveable { mutableStateOf(false) }
            if (gone) StartAgain(account, entering) else TextLink("I no longer have that computer") { gone = true }
        }
        is EnterStep.KnownComputers -> KnownComputersScreen(account, platform, entering, now.computers, leave)
        is EnterStep.Restarting -> RestartingScreen(account, entering, now.at, leave)
        EnterStep.Stopped -> Frame("zerohead", "Signing in", entering.email, leave) {
            Card(pad = 20.dp) {
                Head("Starting again was stopped", "So your list of devices is as it was. Get this ${platform.noun} approved on one of them, or use your recovery code.")
                Note("If you saved a recovery code when you started again, that one is worth nothing. The code from before counts.")
                val again = rememberWork { it.accountTrouble() }
                Button("Go on", kind = ButtonKind.PRIMARY, enabled = !again.busy) { again.run { account.stay { entering.begin() } } }
            }
        }
    }
}

@Composable
private fun ConfirmEmailScreen(account: Account, entering: Entering, email: String, leave: () -> Unit) = Frame("zerohead", "Your email address", email, leave) {
    val work = rememberWork { it.accountTrouble() }
    var code by remember { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    var again by remember { mutableStateOf(false) }
    fun send() = work.run {
        entering.sendEmailCode()
        again = sent
        sent = true
    }
    fun go() {
        if (digits(code).length != 6) work.error = "Type the 6 digits from the email." else work.run { account.stay { entering.confirmEmail(digits(code)) } }
    }
    LaunchedEffect(entering) { if (!sent) send() }
    Card(pad = 20.dp) {
        Head("Type the 6 digits", "We sent them to $email. This proves that the address is yours. They work for 10 minutes. Look in the spam folder too.")
        Field("The 6 digits") { DigitsInput(code, { code = it }, "The 6 digits", !work.busy || !sent, { go() }) }
        if (again) Alert("New digits are on their way. The ones before do not work any more.", tone = AlertTone.SUCCESS)
        work.error?.let { Alert(it) }
        Button("Go on", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, busy = work.busy, onClick = { go() })
        PlainButton("Send the digits again", enabled = !work.busy, onClick = { send() })
    }
}

/** This device waits to be let in. */
@Composable
private fun ApproveThisScreen(account: Account, platform: Platform, entering: Entering, joiner: Joiner, leave: () -> Unit, onLost: () -> Unit) {
    val join by joiner.state.collectAsStateWithLifecycle()
    LaunchedEffect(joiner) { account.goOn(joiner) { joiner.run() } }
    val me = "this ${platform.noun}"
    val there = join.approver ?: either(join.on)
    Frame("zerohead", "Approve $me", entering.email, leave) {
        ApprovalSteps(account, joiner, "Approve $me on ${either(join.on)}", there, onAgain = { entering.askAgain() })
        if (join.step == JoinStep.WAITING || join.step == JoinStep.OVER) TextLink("I cannot use any of my other devices", onClick = onLost)
    }
}

/** The card of a request that was made here, also when an app only adds its own computer. */
@Composable
fun ApprovalSteps(account: Account, joiner: Joiner, title: String, there: String, onAgain: (suspend () -> Unit)?) = Card(pad = 20.dp) {
    val join by joiner.state.collectAsStateWithLifecycle()
    val work = rememberWork { it.accountTrouble() }
    when (join.step) {
        JoinStep.ASKING -> Loading("Asking your devices…")
        JoinStep.WAITING -> {
            Head(title, "Open zerohead there. It asks whether this is you, and then both screens show a number.")
            join.full?.let { Alert("Your account has $it devices, the most it can have. Approve this one on a trusted device and choose which one it replaces.", tone = AlertTone.WARNING) }
            Waits("Waiting for $there" + join.expiresAt?.let { ", until ${clockTime(it, Clock.System.now().toEpochMilliseconds())}" }.orEmpty())
        }
        JoinStep.COMPARE -> {
            Head("Does $there show the same number?", "Compare all six digits. Somebody else could be signing in at the same moment.")
            BigNumber(join.number.orEmpty())
            Since(join)
            Button("They match", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.Check, work.busy) { work.run { joiner.theyMatch() } }
            PlainButton("They are different", enabled = !work.busy) {
                work.run { joiner.theyDiffer() }
            }
        }
        JoinStep.MATCHED -> {
            Head("Now press They match on $there too", "This device opens by itself after that.")
            BigNumber(join.number.orEmpty())
            Since(join)
            Waits("Waiting for $there")
        }
        JoinStep.DONE -> Loading("You are in. Opening zerohead…")
        // Nothing to try again: what comes next is on the other device.
        JoinStep.OVER -> if (join.alarm) {
            Head("Someone may be between your devices")
            Alert(join.words.orEmpty())
        } else {
            Head("Not approved", join.words)
            if (onAgain != null) Button("Ask again", kind = ButtonKind.PRIMARY, enabled = !work.busy, icon = Lucide.RefreshCw) { work.run { account.stay { onAgain() } } }
        }
    }
    if (join.step != JoinStep.OVER) join.words?.let { Alert(it) }
    work.error?.let { Alert(it) }
}

/** Which device approves, and how old the list is. Only the number proves it: before that it is the service's word. */
@Composable
private fun Since(join: JoinState) {
    val since = join.since ?: return
    Note("If the numbers match, ${join.approver} approves this one, and your list of devices exists since ${dayWords(since, year = true)}.", color = Zh.colors.textSecondary)
}

/** Before a key is made that asks the person, and when they said no. A phone only gets here with [EnterStep.Protect.words]. */
@Composable
private fun ProtectScreen(account: Account, platform: Platform, entering: Entering, step: EnterStep.Protect, leave: () -> Unit) = Frame("zerohead", "Signing in", entering.email, leave) {
    val work = rememberWork { it.accountTrouble() }
    Card(pad = 20.dp) {
        when (step.with) {
            Confirmation.PASSWORD -> Head("Choose an approval password", "zerohead asks for it before it lets another device in. It is only for this computer, and nobody can reset it.")
            Confirmation.SCREEN_LOCK -> Head("Confirm that it is you", "zerohead asks for your fingerprint, your face or your screen lock before it lets another device in.")
            else -> Head("Confirm with ${step.with.words}", "zerohead asks for ${step.with.words} before it lets another device in.")
        }
        if (step.with == Confirmation.WINDOWS_HELLO) Note("Windows Hello asks twice during setup: once to make your approval key and once to check that it opens.")
        if (step.with != Confirmation.SCREEN_LOCK) Note("Say no whenever it asks and you did not just press something in zerohead.")
        if (step.with == Confirmation.PASSWORD) Note("If you forget it, this computer has to be removed and approved again by another trusted device, or with your recovery code.")
        step.words?.let { Alert(it) }
        work.error?.let { Alert(it) }
        Button("Go on", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, busy = work.busy) { work.run { account.stay { entering.protect() } } }
    }
    if (step.words != null) Note("Nothing was changed on this ${platform.noun} or in your account.")
}

/** An older account gets its first list. Whoever had only the password could have linked a computer before. */
@Composable
private fun KnownComputersScreen(account: Account, platform: Platform, entering: Entering, computers: List<ConnectComputer>, leave: () -> Unit) = Frame("zerohead", "Signing in", entering.email, leave) {
    val work = rememberWork { it.accountTrouble() }
    Card(pad = 20.dp) {
        Head("Do you know these computers?", "They are linked to your account from before. This ${platform.noun} becomes your first device, and it approves the others. Remove what you do not know.")
        for (computer in computers) SettingRow(shown(computer.name), computer.lastSeenAt?.let { "last seen ${relativeTime(it, Clock.System.now().toEpochMilliseconds())}" } ?: "Not seen yet") {
            Button("Remove", enabled = !work.busy) { work.run { account.stay { entering.removeComputer(computer.id) } } }
        }
        work.error?.let { Alert(it) }
        Button("I know them all", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, busy = work.busy) { work.run { account.stay { entering.knowComputers() } } }
    }
}

@Composable
internal fun Waits(words: String) = Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Spinner(color = Zh.colors.textSecondary)
    Text(words, Modifier.weight(1f, fill = false), color = Zh.colors.textSecondary)
}

@Composable
private fun RestartingScreen(account: Account, entering: Entering, at: Long, leave: () -> Unit) {
    // Only in memory, so it is shown before anything else.
    var code by remember(entering) { mutableStateOf(entering.takeCode()) }
    LaunchedEffect(entering) { account.goOn(entering) { entering.watchRestart() } }
    code?.let {
        return SaveCodeScreen(it, entering.email) { kept ->
            entering.codeShown(kept)
            code = null
        }
    }
    Frame("zerohead", "Starting again", entering.email, leave) {
        val work = rememberWork { it.accountTrouble() }
        Card(pad = 20.dp) {
            Head(
                "Your new list begins on ${dayWords(at, time = true)}",
                "One of your devices was used not long ago, so there is time to stop this until then, on a trusted device or with a new password. Every device of your account and your email were told.",
            )
            Note("After that this is your only device. Someone has to sit at each of your computers and press Trust the new list there. Until then they do not open for it.")
            work.error?.let { Alert(it) }
            Actions {
                Button("Look again", enabled = !work.busy, icon = Lucide.RefreshCw) { work.run { account.stay { entering.begin() } } }
                Button("Stop it", enabled = !work.busy) { work.run { account.stay { entering.stopRestart() } } }
            }
        }
    }
    Back(false) {}
}
