package app.zerohead.mobile.screens.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.theme.Zh

private const val CODE_LETTERS = 10

/** The first screen: a code from the computer, or an account that is there already. */
@Composable
fun SignInScreen(account: Account, deviceName: String) = Frame("zerohead", "Reach your computer from anywhere") {
    PairCard(account, deviceName)
    Note("Or sign in to your account", Modifier.fillMaxWidth().semantics { heading() }, align = TextAlign.Center)
    AccountCard(account)
}

@Composable
private fun CardHead(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, Zh.type.field.copy(fontWeight = Zh.type.button.fontWeight))
    Text(text, color = Zh.colors.textSecondary)
}

@Composable
private fun PairCard(account: Account, deviceName: String) = Card(pad = 20.dp) {
    val work = rememberWork { it.signInWords() }
    var code by rememberSaveable { mutableStateOf("") }
    fun go() {
        if (code.count(Char::isLetterOrDigit) == CODE_LETTERS) work.run { account.pair(code) } else work.error = "Type the code your computer shows."
    }
    CardHead(
        "Enter your pairing code",
        "On your computer, open zerohead, go to Settings and press Pair a device. Type the code it shows. No account is needed.",
    )
    Field("Pairing code", hint = "Your computer shows this phone as $deviceName.") {
        Input(
            code, { code = it.uppercase().take(32) }, "Pairing code", Modifier.semantics { contentType = ContentType.SmsOtpCode },
            placeholder = "ABCDE-FGHJK", enabled = !work.busy, mono = true,
            options = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, KeyboardType.Ascii, ImeAction.Go),
            onGo = ::go,
        )
    }
    work.error?.let { Alert(it) }
    Button("Pair this phone", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.KeyRound, work.busy, ::go)
    Note("Pair only with a computer of yours. This phone keeps a key that never leaves it, and can be removed on your computer at any time.")
}

@Composable
private fun AccountCard(account: Account) = Card(pad = 20.dp) {
    val work = rememberWork { it.signInWords() }
    var email by rememberSaveable { mutableStateOf("") }
    // Not saved: a password is never written to the phone's storage.
    val password = remember { TextFieldState() }
    fun go() {
        if (email.isNotBlank() && password.text.isNotEmpty()) work.run { account.signIn(email.trim(), password.text.toString()) }
        else work.error = "Enter your email and your password."
    }
    Field("Email") {
        Input(
            email, { email = it }, "Email", Modifier.semantics { contentType = ContentType.EmailAddress }, enabled = !work.busy,
            options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
    }
    Field("Password") {
        PasswordInput(password, "Password", Modifier.semantics { contentType = ContentType.Password }, enabled = !work.busy, onGo = ::go)
    }
    work.error?.let { Alert(it) }
    Button("Sign in", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.LogIn, work.busy, ::go)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note("The free plan covers 1 computer and 1 other device.")
        Note("Everything between this phone and your computer is end-to-end encrypted; the service only carries it.")
        Note("An account is made at connect.zerohead.app in the browser.")
    }
}
