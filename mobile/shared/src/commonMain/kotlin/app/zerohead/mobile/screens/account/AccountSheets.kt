package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.AccountProblem
import app.zerohead.mobile.account.Installation
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.codeFrom
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.letInBy
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ServiceDevice
import app.zerohead.mobile.connect.Waiting
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.SheetTone
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Platform
import kotlinx.coroutines.CancellationException

/** What is asked over **Account and devices**. */
internal sealed interface AccountSheet {
    data object Password : AccountSheet
    data object NewCode : AccountSheet
    data object SignOut : AccountSheet
    data object Delete : AccountSheet

    /** After a removal: whoever has that device may know the password too. */
    data class Removed(val name: String, val devices: Set<String>) : AccountSheet
    data class Remove(val one: Installation) : AccountSheet
    data class RemoveOld(val device: ServiceDevice) : AccountSheet
}

@Composable
internal fun AccountSheets(account: Account, platform: Platform, member: Member, sheet: AccountSheet?, onNext: (AccountSheet) -> Unit, onClose: () -> Unit) {
    when (sheet) {
        null -> Unit
        AccountSheet.Password -> Sheet("Your password", onClose, out = { PlainButton("Close", onClick = onClose) }) { ChangePassword(account, member, onClose) }
        AccountSheet.NewCode -> ConfirmSheet(
            "Make a new recovery code?", "The code you have stops working at once, also where you wrote it down. The new one is shown next.", "Make a new one", onClose,
            work = rememberWork { it.accountTrouble() },
        ) {
            account.makeCode()
            onClose()
        }
        AccountSheet.SignOut -> SignOutSheet(account, platform, member, onClose)
        AccountSheet.Delete -> DeleteSheet(account, platform, member, onClose)
        is AccountSheet.Remove -> RemoveSheet(account, member, sheet.one, onClose) { onNext(AccountSheet.Removed(shown(sheet.one.name), it)) }
        is AccountSheet.Removed -> {
            val state by member.state.collectAsStateWithLifecycle()
            val replace = state.mayApprove && state.list.codeFrom(sheet.devices, state.saved.keyId)
            Sheet("${sheet.name} is out", onClose,
                out = { PlainButton("Not now", onClick = onClose) },
                main = { Button("Set a new password", kind = ButtonKind.PRIMARY) { onNext(AccountSheet.Password) } },
            ) {
                if (replace) {
                    val where = if (state.list.recoveryBy in sheet.devices) "a device you removed" else "a device ${sheet.name} let in"
                    TicketText("Your current recovery code was made on $where. Make a new one so only you have it.")
                    OutlineButton("Make a new recovery code") { onNext(AccountSheet.NewCode) }
                }
                TicketText("If it was lost or stolen, set a new password too. Other sign-ins to your account were ended already, and your devices stay as they are.")
            }
        }
        is AccountSheet.RemoveOld -> RemoveOldSheet(account, platform, member, sheet.device, onClose)
    }
}

/** With the password now, or with digits by email for who does not know it or uses Google. */
@Composable
internal fun ChangePassword(account: Account, member: Member, onDone: () -> Unit) {
    val saved = member.state.value.saved
    var byEmail by remember { mutableStateOf(saved.google) }
    var done by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    if (done) {
        Alert("The password is changed. Your devices stay as they are." + if (cleared) " $CLEARED" else "", tone = AlertTone.SUCCESS)
        Button("Done", kind = ButtonKind.PRIMARY, onClick = onDone)
        return
    }
    if (byEmail) return PasswordByEmail(account, saved.email, null, saved.credential) { gone ->
        cleared = gone
        done = true
    }
    val work = rememberWork { it.accountTrouble() }
    val now = remember { TextFieldState() }
    val new = remember { TextFieldState() }
    fun go() {
        if (now.text.isEmpty()) work.error = "Enter your password now."
        else if (new.text.length < 8) work.error = "The new password needs at least 8 letters or digits."
        else work.run {
            val session = account.connect.signIn(saved.email, now.text.toString())
            try {
                account.connect.changePassword(session, now.text.toString(), new.text.toString())
            } finally {
                val _ = runCatching { account.connect.signOut(session) }
            }
            done = true
        }
    }
    Field("Password now") {
        PasswordInput(now, "Password now", Modifier.semantics { contentType = ContentType.Password }, enabled = !work.busy, go = ImeAction.Next) {}
    }
    Field("New password", hint = "At least 8 letters or digits.") {
        PasswordInput(new, "New password", Modifier.semantics { contentType = ContentType.NewPassword }, enabled = !work.busy, onGo = { go() })
    }
    work.error?.let { Alert(it) }
    Button("Change the password", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, busy = work.busy, onClick = { go() })
    TextLink("I do not know it") { byEmail = true }
}

@Composable
private fun RemoveSheet(account: Account, member: Member, asked: Installation, onClose: () -> Unit, onRemoved: (Set<String>) -> Unit) {
    val work = rememberWork { it.accountTrouble() }
    val state by member.state.collectAsStateWithLifecycle()
    // As it is now, because it can let more in while this is open.
    val one = state.installations.firstOrNull { it.key == asked.key } ?: asked
    val name = shown(one.name)
    val first = remember { state.list }
    // For a stolen device: what it let in may be the thief's.
    val letIn = state.list.letInBy(setOfNotNull(one.device?.id), state.saved.keyId)
    val by = letIn + setOfNotNull(one.device?.id)
    val approved = state.installations.filter { other -> other.key != one.key && other.device?.id != state.saved.keyId && if (other.device != null) other.device.id in letIn else other.hosts.any { it.addedBy in by } }
    var also by remember { mutableStateOf(emptySet<String>()) }
    var stop by remember { mutableStateOf(true) }
    // A zerohead that goes on without its app counts as a device of its own.
    var computers by remember { mutableStateOf(true) }
    val going = listOf(one) + approved.filter { it.key in also }
    val removed = going.filter { computers || it.device == null }.flatMapTo(mutableSetOf()) { it.hosts }.mapTo(mutableSetOf()) { it.record.computerId }
    Sheet(
        "Remove $name?", onClose, tone = SheetTone.CALM, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) },
        main = {
            OutlineButton("Remove", enabled = !work.busy) {
                val seen = state.list
                val devices = going.mapNotNullTo(mutableSetOf()) { it.device?.id }
                work.run {
                    account.stay { member.remove(devices, removed, stop, seen) }
                    onRemoved(devices)
                }
            }
        },
    ) {
        TicketText("It can no longer open your computers. To come back it has to sign in and be approved again.")
        if (one.device != null && going.any { it.runsAgents }) {
            Check("That computer is gone as well", computers, { computers = it }, hint = "The zerohead on it leaves your account too. Leave this on for a computer that is lost, stolen or sold.", enabled = !work.busy)
        }
        if (removed.isNotEmpty()) {
            Note("Out of your account: " + state.list.hosts.filter { it.record.computerId in removed }.joinToString(", ") { shown(it.record.name) } + ".")
            Check("If it comes online again, its agents should stop", stop, { stop = it }, hint = "This is right for a computer that is lost, stolen or sold. Its files stay on it: they cannot be deleted from here.", enabled = !work.busy)
        }
        if (approved.isNotEmpty()) {
            TicketText("$name let these in, or one of them did. If it was stolen, tick the ones you do not know, and they go with it.")
            for (other in approved) Check(
                shown(other.name), other.key in also, { also = if (it) also + other.key else also - other.key }, enabled = !work.busy,
                hint = listOfNotNull(
                    other.device?.takeIf { it.addedBy == null && it.id in letIn }?.let {
                        if (state.list.letIn[it.id] == one.device?.id) "Signed in with a recovery code made on $name" else "Signed in with a recovery code"
                    },
                    "New since you opened this".takeIf { if (other.device != null) first.device(other.device.id) == null else other.hosts.any { first.host(it.record.computerId) == null } },
                    other.hosts.takeIf { it.isNotEmpty() && other.device != null }?.let { hosts -> "With ${hosts.joinToString(", ") { shown(it.record.name) }}" },
                ).joinToString(". ").ifEmpty { null },
            )
        }
        if (one.device != null && state.list.hosts.any { it.record.computerId !in removed }) {
            Alert("If someone else may have used it, also renew the trusted computers it could reach. To renew one, remove it here and sign in on it again.", tone = AlertTone.WARNING)
        }
    }
}

@Composable
private fun SignOutSheet(account: Account, platform: Platform, member: Member, onClose: () -> Unit) {
    val work = rememberWork { it.accountTrouble() }
    val state = member.state.value
    val runsAgents = state.mine.isNotEmpty()
    var stop by remember { mutableStateOf(true) }
    // The service could not be told once: then this device can still be cleared.
    val offline = work.error != null
    Sheet(
        "Sign out this ${platform.noun}?", onClose, tone = SheetTone.CALM, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) },
        main = {
            val action = when {
                offline -> "Sign out anyway"
                runsAgents && stop -> "Stop them and sign out"
                runsAgents -> "Sign out and let them work"
                else -> "Sign out"
            }
            OutlineButton(action, enabled = !work.busy) { work.run { account.signOut(stop, anyway = offline) } }
        },
    ) {
        TicketText(
            if (offline) "zerohead Connect could not be told. You can still sign out here, and remove this ${platform.noun} from your account on another device later."
            else "Everything on your computers stays. To come back, this ${platform.noun} has to be approved again.",
        )
        if (runsAgents) {
            TicketText("Your agents are still working. What should they do?")
            Choice("Stop them", "They start again when you do.", stop, !work.busy) { stop = true }
            Choice("Let them work", "They go on, and nobody can open them from another device.", !stop, !work.busy) { stop = false }
        }
        if (state.lastTrusted) {
            Alert("This is your only device that can approve others, so nobody can take it out of the list. It stays there, and this ${platform.noun} forgets its keys. You will need your recovery code to get back in.", tone = AlertTone.WARNING)
            Button("Make a new recovery code first", enabled = !work.busy, icon = Lucide.KeyRound) {
                work.run {
                    account.makeCode()
                    onClose()
                }
            }
        }
    }
}

/** Somebody who signs in once more, because what comes next needs it. */
@Stable
private class Again(val account: Account, val email: String) {
    val password = TextFieldState()
    var google by mutableStateOf<AccountSession?>(null)

    suspend fun session(): AccountSession =
        google ?: account.connect.signIn(email, password.text.toString().ifEmpty { throw AccountProblem("Enter your password.") })
}

@Composable
private fun SignInAgain(again: Again, platform: Platform, busy: Boolean) {
    val work = rememberWork { it.accountTrouble() }
    var google by remember { mutableStateOf(false) }
    LaunchedEffect(again) {
        google = platform.browser != null && try {
            again.account.connect.options().google
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }
    if (again.google != null) return Alert("You signed in as ${again.google?.email}.", tone = AlertTone.SUCCESS)
    Field("Password", hint = "For ${again.email}, to be sure that it is you.") {
        PasswordInput(again.password, "Password", Modifier.semantics { contentType = ContentType.Password }, enabled = !busy && !work.busy) {}
    }
    if (google) Button("Continue with Google instead", enabled = !busy && !work.busy, icon = Lucide.Globe) { work.run { again.google = again.account.confirmWithGoogle() } }
    work.error?.let { Alert(it) }
}

@Composable
private fun RemoveOldSheet(account: Account, platform: Platform, member: Member, device: ServiceDevice, onClose: () -> Unit) {
    val work = rememberWork { it.accountTrouble() }
    val again = remember { Again(account, member.state.value.saved.email) }
    Sheet(
        "Remove ${shown(device.name)}?", onClose, tone = SheetTone.CALM, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) },
        main = {
            OutlineButton("Remove", enabled = !work.busy) {
                work.run {
                    val session = again.session()
                    account.stay {
                        account.removeOldDevice(session, device.id)
                        val _ = runCatching { account.connect.signOut(session) }
                    }
                    onClose()
                }
            }
        },
    ) {
        TicketText("It signed in the old way, before devices were approved. It can no longer open your computers after this.")
        SignInAgain(again, platform, work.busy)
    }
}

@Composable
private fun DeleteSheet(account: Account, platform: Platform, member: Member, onClose: () -> Unit) {
    val state = member.state.value
    if (!state.mayApprove) return DeleteWithoutRight(account, platform, member, onClose)
    val work = rememberWork { it.accountTrouble() }
    val again = remember { Again(account, state.saved.email) }
    var stop by remember { mutableStateOf(true) }
    Sheet(
        "Delete your account?", onClose, tone = SheetTone.CALM, busy = work.busy, error = work.error,
        out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) },
        main = { OutlineButton("Delete the account", enabled = !work.busy) { work.run { account.deleteAccount(again.session(), stop) } } },
    ) {
        TicketText("What goes: the account, the list of your devices, and our copy of your email address. Your devices can no longer reach your computers.")
        TicketText("What stays: everything on your computers.")
        if (state.list.hosts.isNotEmpty()) Check("The agents on my computers should stop", stop, { stop = it }, enabled = !work.busy)
        SignInAgain(again, platform, work.busy)
    }
}

/** On a device that may not approve: with digits by email, and a week in which any device can stop it. */
@Composable
private fun DeleteWithoutRight(account: Account, platform: Platform, member: Member, onClose: () -> Unit) {
    val again = remember { Again(account, member.state.value.saved.email) }
    var session by remember { mutableStateOf<AccountSession?>(null) }
    val work = rememberWork { it.accountTrouble() }
    Sheet("Delete your account?", onClose, tone = SheetTone.CALM, busy = work.busy, error = work.error, out = { PlainButton("Go back", enabled = !work.busy, onClick = onClose) }, main = {
        if (session == null) OutlineButton("Go on", enabled = !work.busy) { work.run { session = again.session() } }
    }) {
        TicketText("A device that can approve others deletes the account at once. From here it takes 7 days, and each of your devices can stop it.")
        val signedIn = session
        if (signedIn == null) SignInAgain(again, platform, work.busy)
        else DeleteByEmail({ account.connect.sendCode(signedIn, "delete") }, { digits ->
            // An account with a list goes after a week, or at once with an entry of a device that may approve.
            // Nobody signed one here, so "it is gone" cannot be right, and nothing is given up for it.
            account.connect.askDeletion(signedIn, digits) ?: throw AccountProblem("zerohead Connect says that your account is gone already, but none of your devices signed that. So nothing was deleted on this ${platform.noun}. Look at your account again later.")
        }) {}
    }
}

@Composable
internal fun DeleteByEmail(onSend: suspend () -> Unit, onDelete: suspend (String) -> Waiting?, onGone: suspend () -> Unit) = Card(pad = 20.dp) {
    val work = rememberWork { it.accountTrouble() }
    var sent by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf<Waiting?>(null) }
    fun send() = work.run {
        onSend()
        sent = true
    }
    fun go() {
        if (digits(code).length != 8) work.error = "Type the 8 digits from the email." else work.run { waiting = onDelete(digits(code)).also { if (it == null) onGone() } }
    }
    Head("Delete the account by email", "For when no device of yours can do it. Everything on your computers stays there.")
    waiting?.let {
        Alert("The account is deleted on ${dayWords(it.at, time = true)}. Until then each of your devices can stop it.", tone = AlertTone.WARNING)
        return@Card
    }
    if (sent) Field("The 8 digits") { DigitsInput(code, { code = it }, "The 8 digits", !work.busy, { go() }) }
    else Note("We email you 8 digits. After that it takes 7 days, in which each of your devices is told and can stop it.")
    work.error?.let { Alert(it) }
    if (sent) Button("Delete the account", enabled = !work.busy, busy = work.busy, onClick = { go() })
    else Button("Email me the digits", enabled = !work.busy, icon = Lucide.Mail, busy = work.busy) { send() }
}
