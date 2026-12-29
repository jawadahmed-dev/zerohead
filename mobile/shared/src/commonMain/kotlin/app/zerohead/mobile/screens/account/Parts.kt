package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.theme.Zh

/** What a card is about, and what to do. */
@Composable
internal fun Head(title: String, text: String? = null) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, Zh.type.slip)
    if (text != null) Text(text, color = Zh.colors.textSecondary)
}

/** The number that both screens show. A screen reader says one digit after the other. */
@Composable
internal fun BigNumber(number: String) = Text(
    number.chunked(3).joinToString(" "),
    Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = "The number is " + number.toList().joinToString(" ") },
    Zh.type.figure, align = TextAlign.Center,
)

/** Digits from an email. */
@Composable
internal fun DigitsInput(value: String, onValue: (String) -> Unit, label: String, enabled: Boolean = true, onGo: () -> Unit) = Input(
    value, { onValue(it.filter { letter -> letter.isDigit() || letter == ' ' }.take(12)) }, label, Modifier.semantics { contentType = ContentType.SmsOtpCode },
    enabled = enabled, mono = true, options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Go), onGo = onGo,
)

@Composable
internal fun EmailInput(value: String, onValue: (String) -> Unit, enabled: Boolean = true, last: Boolean = false, onGo: (() -> Unit)? = null) = Input(
    value, onValue, "Email", Modifier.semantics { contentType = ContentType.EmailAddress }, enabled = enabled,
    options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = if (last) ImeAction.Go else ImeAction.Next), onGo = onGo,
)

internal fun digits(text: String) = text.filter(Char::isDigit)
