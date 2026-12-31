package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.account.Entering
import app.zerohead.mobile.account.ListChanged
import app.zerohead.mobile.account.TakesMore
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.KeepScreenPrivate
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.trust.MAX_TRUSTED
import app.zerohead.mobile.trust.TrustList

/** For somebody whose other devices are gone: the recovery code, or an empty list. */
@Composable
internal fun LostScreen(account: Account, platform: Platform, entering: Entering, onBack: () -> Unit) {
    // Neither of the two is ever written to the device's storage.
    var typed by remember { mutableStateOf("") }
    var list by remember { mutableStateOf<TrustList?>(null) }
    var starting by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val back = {
        when {
            list != null -> list = null
            starting -> starting = false
            deleting -> deleting = false
            else -> onBack()
        }
    }
    Back(onBack = back)
    Frame("zerohead", "Getting back in", entering.email) {
        val known = list
        when {
            known != null -> WhichLost(account, platform, entering, known, typed) { list = it }
            starting -> StartAgain(account, entering)
            deleting -> DeleteByEmail({ entering.sendDeleteCode() }, { entering.askDeletion(it) }) { account.stopEntering() }
            else -> {
                TypeCode(entering, typed, { typed = it }) { list = it }
                Card(pad = 20.dp) {
                    Head("No code?", "You can start again with an empty list of devices. Your computers keep everything, but they do not open for you until somebody sits at each one and accepts the new list.")
                    Button("Start again…") { starting = true }
                }
                TextLink("Delete the account instead") { deleting = true }
            }
        }
        PlainButton("Back", icon = Lucide.ArrowLeft, onClick = back)
    }
}

@Composable
private fun TypeCode(entering: Entering, typed: String, onTyped: (String) -> Unit, onList: (TrustList) -> Unit) = Card(pad = 20.dp) {
    KeepScreenPrivate()
    val work = rememberWork { it.accountTrouble() }
    fun go() = work.run { onList(entering.checkCode(typed)) }
    Head("Type your recovery code", "The 30 letters and digits you saved when the account was made, or later. Large or small letters and dashes do not matter.")
    Field("Recovery code") {
        Input(
            typed, { onTyped(it.take(80)) }, "Recovery code", placeholder = "XXXXX-XXXXX-…", enabled = !work.busy, mono = true,
            options = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, KeyboardType.Ascii, ImeAction.Go), onGo = { go() },
        )
    }
    work.error?.let {
        Alert(it)
        Note("If you are sure that it is the right one, the list of devices that zerohead Connect shows may not be yours. Then do not start again before you know why.")
    }
    Button("Go on", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy && typed.isNotBlank(), busy = work.busy, onClick = { go() })
}

@Composable
private fun WhichLost(account: Account, platform: Platform, entering: Entering, list: TrustList, typed: String, onChanged: (TrustList) -> Unit) = Card(pad = 20.dp) {
    val work = rememberWork { it.accountTrouble() }
    var lost by remember { mutableStateOf(emptySet<String>()) }
    val first = remember { list }
    var stop by remember { mutableStateOf(true) }
    var gone by remember { mutableStateOf(true) }
    val room = list.trusted < MAX_TRUSTED || list.devices.any { it.mayApprove && it.id in lost }
    Head("Which devices did you lose?", "This ${platform.noun} takes their place.")
    for (device in list.devices) {
        val about = listOfNotNull(
            "new since you looked".takeIf { first.device(device.id) == null },
            systemName(device.record.platform), "added on ${dayWords(device.addedAt)}", "can approve others".takeIf { device.mayApprove },
            "runs agents".takeIf { list.hosts.any { it.record.app == device.id } },
        )
        Check(shown(device.record.name), device.id in lost, { lost = if (it) lost + device.id else lost - device.id }, hint = about.joinToString(", "), enabled = !work.busy)
    }
    Alert("What you do not tick stays in your account and can open your computers. Tick everything you do not know.", tone = AlertTone.WARNING)
    if (list.hosts.any { it.record.app in lost }) {
        Check("Their computers are gone as well", gone, { gone = it }, hint = if (gone) "The zerohead on them leaves your account too." else "The zerohead on them stays in your account and counts as a device.", enabled = !work.busy)
        if (gone) Check("If one comes online again, its agents should stop", stop, { stop = it }, hint = "Its files stay on it. They cannot be deleted from here.", enabled = !work.busy)
    }
    if (!room) Note("3 devices can approve others, the most there can be. Tick at least one of them.")
    work.error?.let { Alert(it) }
    Button("Get back in", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy && room, busy = work.busy) {
        work.run {
            try {
                account.stay { entering.recover(typed, lost, stop, gone) }
            } catch (changed: ListChanged) {
                onChanged(changed.list)
                throw changed
            } catch (more: TakesMore) {
                lost = lost + more.devices
                if (more.computers) gone = true
                if (more.stopsAgents) stop = true
                if (more.leavesAgents) stop = false
                throw more
            }
        }
    }
    Note("The code you typed stops working, and you get a new one.")
}

/** Also for an account from before whose computer is gone. */
@Composable
internal fun StartAgain(account: Account, entering: Entering) = Card(pad = 20.dp) {
    val work = rememberWork { it.accountTrouble() }
    var sent by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    Head("Start again with an empty list", "All your devices are signed out. Your computers keep everything on them and go on working, but each one has to accept the new list on its own screen.")
    Note("If one of your devices was used in the last 30 days, this waits for 7 days. Your devices and your email are told, and a trusted device or a new password stops it.")
    fun send() = work.run {
        entering.sendRestartCode()
        sent = true
    }
    fun go() {
        if (digits(code).length != 8) work.error = "Type the 8 digits from the email." else work.run { account.stay { entering.restart(digits(code)) } }
    }
    if (sent) Field("The 8 digits", hint = "We sent them to ${entering.email}. They work for 10 minutes.") { DigitsInput(code, { code = it }, "The 8 digits", !work.busy, { go() }) }
    work.error?.let { Alert(it) }
    if (sent) {
        Button("Start again", Modifier.fillMaxWidth(), enabled = !work.busy, busy = work.busy, onClick = { go() })
        PlainButton("Send the digits again", enabled = !work.busy) { send() }
    } else Button("Email me the digits", Modifier.fillMaxWidth(), enabled = !work.busy, icon = Lucide.Mail, busy = work.busy) { send() }
}
