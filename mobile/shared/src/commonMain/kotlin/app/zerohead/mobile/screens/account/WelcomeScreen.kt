package app.zerohead.mobile.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.connect.SignInOptions
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.desktop.MainKey
import app.zerohead.mobile.desktop.OverTheDesk
import app.zerohead.mobile.desktop.dialogKeys
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Inset
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.OverTheApp
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.overTheApp
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.screens.start.PairScreen
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

private const val NEW = "new"
private const val KNOWN = "known"
private const val FORGOT = "forgot"
private const val PAIR = "pair"

/** The first screen: an account, new or known. A phone can still use a code of an older computer. */
@Composable
fun WelcomeScreen(account: Account, platform: Platform, returning: Boolean = false, back: Boolean = false, skip: (() -> Unit)? = null) {
    var place by rememberSaveable { mutableStateOf(if (returning) KNOWN else NEW) }
    var email by rememberSaveable { mutableStateOf("") }
    val work = rememberWork { it.accountTrouble() }
    LaunchedEffect(account) {
        val known = account.knownEmail()
        if (known != null && email.isEmpty()) {
            email = known
            place = KNOWN
        }
    }
    fun goBack() {
        if (place == FORGOT || place == PAIR) place = KNOWN
        else if (back && !work.busy) skip?.invoke()
    }
    Back(place == FORGOT || place == PAIR || back) { goBack() }
    val page: @Composable () -> Unit = {
        when (place) {
            FORGOT -> Frame("zerohead", "A new password") {
                Card(pad = 20.dp) {
                    PasswordByEmail(account, email, { email = it }) { cleared ->
                        account.notice = "Your password is changed. Sign in with the new one." + if (cleared) " $CLEARED" else ""
                        place = KNOWN
                    }
                }
                PlainButton("Back to sign in", icon = Lucide.ArrowLeft) { place = KNOWN }
            }
            PAIR -> PairScreen(account, platform.deviceName) { place = KNOWN }
            else -> SignInPage(account, platform, email, { email = it }, place == NEW, { place = it }, back, skip, work)
        }
    }
    if (back) {
        // The page beneath keeps its fields, selection and scroll position while the owner considers signing in.
        OverTheDesk()
        Dialog({ goBack() }, overTheApp()) {
            OverTheApp()
            Box(Modifier.fillMaxSize().background(Zh.colors.page).dialogKeys(remember { MainKey() })) { page() }
        }
    } else page()
}

@Composable
private fun SignInPage(account: Account, platform: Platform, email: String, onEmail: (String) -> Unit, new: Boolean, go: (String) -> Unit, back: Boolean, skip: (() -> Unit)?, work: Work) = Frame("zerohead", "One account for all your devices") {
    var options by remember { mutableStateOf(SignInOptions()) }
    var checked by remember { mutableStateOf(false) }
    var hasOld by remember { mutableStateOf(false) }
    var unfinished by remember { mutableStateOf<String?>(null) }
    var givingUp by remember { mutableStateOf(false) }
    // Not saved: a password is never written to the device's storage.
    val password = remember { TextFieldState() }
    LaunchedEffect(account) {
        hasOld = account.hasOld()
        unfinished = account.unfinished()
        checked = true
        try {
            options = account.connect.options()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Signing in says what is wrong. Until then there is no Google.
        }
    }
    fun send() {
        val typed = password.text.toString()
        when {
            '@' !in email || typed.isEmpty() -> work.error = "Enter your email and ${if (new) "a" else "your"} password."
            new && typed.length < 8 -> work.error = "The password needs at least 8 letters or digits."
            else -> work.run {
                account.notice = null
                if (new) account.signUp(email.trim(), typed) else account.signIn(email.trim(), typed)
            }
        }
    }
    account.notice?.let { Alert(it, tone = AlertTone.WARNING) }
    unfinished?.let {
        Alert("Signing in as $it is not finished on this ${platform.noun}. Sign in with that account to go on.", tone = AlertTone.WARNING)
        if (skip != null) {
            Note("Giving up clears this attempt on this computer. If it already joined, you may need your recovery code.")
            PlainButton("Give it up", enabled = !work.busy) { work.run { account.giveUpUnfinished(); unfinished = null } }
        } else TextLink("Give it up") { givingUp = true }
        if (givingUp) ConfirmSheet(
            "Give up signing in?",
            "This is about $it. If your account already has this ${platform.noun} in its list of devices, this ${platform.noun} can no longer use that. Without another device you then need your recovery code.",
            "Give it up", { givingUp = false }, calm = true,
        ) {
            account.giveUpUnfinished()
            unfinished = null
            givingUp = false
        }
    }
    Card(pad = 20.dp) {
        Head(
            if (new) "Create your account" else "Sign in",
            if (platform.noun == "phone") "You need zerohead on a computer. Use the same account on this phone and that computer."
            else "You need a free account only to open zerohead from your phone or another computer. Your agents and their work stay on your computer.",
        )
        if (options.google && platform.browser != null) {
            Button("Continue with Google", Modifier.fillMaxWidth(), enabled = !work.busy, icon = Lucide.Globe) {
                work.run {
                    account.notice = null
                    account.signInWithGoogle()
                }
            }
            // A desktop cannot see that the page was closed.
            platform.browser?.stop?.let { stop -> if (work.busy) TextLink("Stop waiting for the browser", onClick = stop) }
            Note("or with your email", Modifier.fillMaxWidth(), align = TextAlign.Center)
        }
        Inset(listOf(Option(NEW, "New account"), Option(KNOWN, "I have one")), if (new) NEW else KNOWN, { work.error = null; go(it) }, raised = true)
        Field("Email") { EmailInput(email, onEmail, !work.busy) }
        Field("Password", hint = "At least 8 letters or digits.".takeIf { new }) {
            PasswordInput(password, "Password", Modifier.semantics { contentType = if (new) ContentType.NewPassword else ContentType.Password }, enabled = !work.busy, onGo = { send() })
        }
        work.error?.let { Alert(it) }
        Button(if (new) "Create account" else "Sign in", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.LogIn, work.busy, { send() })
        if (!new && options.emailCodes) TextLink("I forgot my password") { go(FORGOT) }
    }
    if (skip != null && checked && !hasOld && unfinished == null) {
        PlainButton(if (back) "Back" else if (new) "Skip sign-up" else "Skip sign-in", enabled = !work.busy, onClick = skip)
    }
    Note("A password alone opens none of your computers. A new device also has to be approved on one you already have. What your devices say to each other is encrypted, and zerohead cannot read it.")
    if (platform.noun == "phone") TextLink("I have a pairing code from an older zerohead") { go(PAIR) }
    if (hasOld) PlainButton("Go back to what was here", icon = Lucide.ArrowLeft) { work.run { account.start() } }
}

/** What somebody else may have linked goes too, when an address is confirmed for the first time. */
internal const val CLEARED = "The computers of this account have to be linked again."

/** A new password with a code that is sent to the address, for who forgot it or never had one. */
@Composable
internal fun PasswordByEmail(account: Account, email: String, onEmail: ((String) -> Unit)?, token: String? = null, onDone: (cleared: Boolean) -> Unit) {
    val work = rememberWork { it.accountTrouble() }
    var code by remember { mutableStateOf("") }
    // Belongs to the newest digits, and is sent back with them.
    var request by remember { mutableStateOf<String?>(null) }
    val sent = request != null
    val password = remember { TextFieldState() }
    fun ask() {
        if ('@' !in email) work.error = "Enter your email." else work.run {
            request = account.connect.sendPasswordCode(email, token)
        }
    }
    fun change() {
        when {
            digits(code).length != 8 -> work.error = "Type the 8 digits from the email."
            password.text.length < 8 -> work.error = "The password needs at least 8 letters or digits."
            else -> work.run {
                onDone(account.connect.resetPassword(email, digits(code), password.text.toString(), checkNotNull(request)))
            }
        }
    }
    if (!sent) {
        Head("Set a new password", "We email you 8 digits. They change only the password. Your devices stay as they are.")
        if (onEmail != null) Field("Email") { EmailInput(email, onEmail, !work.busy, last = true, onGo = { ask() }) } else Note("The digits go to $email.")
        work.error?.let { Alert(it) }
        Button("Email me the digits", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.Mail, work.busy, { ask() })
    } else {
        Head("Look at your email", "If there is an account for $email, 8 digits are on their way. They work for 10 minutes. Use the ones of the newest email, and look in the spam folder too.")
        Field("The 8 digits") { DigitsInput(code, { code = it }, "The 8 digits", !work.busy, { change() }) }
        Field("New password", hint = "At least 8 letters or digits.") {
            PasswordInput(password, "New password", Modifier.semantics { contentType = ContentType.NewPassword }, enabled = !work.busy, onGo = { change() })
        }
        work.error?.let { Alert(it) }
        Button("Change the password", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, busy = work.busy, onClick = { change() })
        PlainButton("Send the digits again", enabled = !work.busy, onClick = { ask() })
    }
}
