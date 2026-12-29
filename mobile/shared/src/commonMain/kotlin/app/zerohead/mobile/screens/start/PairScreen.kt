package app.zerohead.mobile.screens.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.accountWords
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.theme.Zh

private const val CODE_LETTERS = 10

/** A code from a computer whose zerohead is from before accounts were needed. */
@Composable
fun PairScreen(account: Account, deviceName: String, onBack: () -> Unit) = Frame("zerohead", "An older zerohead") {
    PairCard(account, deviceName)
    PlainButton("Back to sign in", icon = Lucide.ArrowLeft, onClick = onBack)
}

@Composable
private fun CardHead(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, Zh.type.field.copy(fontWeight = Zh.type.button.fontWeight))
    Text(text, color = Zh.colors.textSecondary)
}

@Composable
private fun PairCard(account: Account, deviceName: String) = Card(pad = 20.dp) {
    val work = rememberWork { it.accountWords() }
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
            onGo = { go() },
        )
    }
    work.error?.let { Alert(it) }
    Button("Pair this phone", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy, Lucide.KeyRound, work.busy, { go() })
    Note("Pair only with a computer of yours. This phone keeps a key that never leaves it, and can be removed on your computer at any time.")
}
