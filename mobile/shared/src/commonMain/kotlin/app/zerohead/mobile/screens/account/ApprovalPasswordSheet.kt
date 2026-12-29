package app.zerohead.mobile.screens.account

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PasswordInput
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.KeepScreenPrivate

/** Asks for the approval password while something waits to be signed. Closing it is a no. */
@Composable
internal fun ApprovalPasswordSheet(password: ApprovalPassword) {
    val asked by password.question.collectAsStateWithLifecycle()
    val question = asked ?: return
    key(question) { Asked(question) }
}

/** As `crates/presence` takes one. Counted as people do, so a letter of two halves is one. */
private const val LEAST = 10
private const val MOST_BYTES = 1024

private fun passwordTrouble(word: String): String? = when {
    word.count { !it.isLowSurrogate() } < LEAST -> "It needs at least $LEAST characters."
    word.any(Char::isISOControl) -> "It has a character that cannot be typed again. Use another one."
    word.encodeToByteArray().size > MOST_BYTES -> "It is too long."
    else -> null
}

@Composable
private fun Asked(question: ApprovalPassword.Question) {
    val typed = remember { TextFieldState() }
    val again = remember { TextFieldState() }
    var trouble by remember { mutableStateOf(question.trouble) }
    var forgot by remember { mutableStateOf(false) }
    fun answer(password: String?) {
        typed.clearText()
        again.clearText()
        question.answer(password)
    }
    fun go() {
        val word = typed.text.toString()
        trouble = when {
            word.isEmpty() -> "Type the approval password."
            question.new -> passwordTrouble(word) ?: "The two are not the same.".takeIf { word != again.text.toString() }
            else -> null
        }
        if (trouble == null) answer(word)
    }
    Sheet(
        if (forgot) "It cannot be reset" else if (question.new) "Choose an approval password" else question.why, { answer(null) },
        out = { PlainButton("Go back") { if (forgot) forgot = false else answer(null) } },
        main = { if (forgot) OutlineButton("Close") { question.forgotten() } else OutlineButton(if (question.new) "Use this one" else "Confirm") { go() } },
    ) {
        KeepScreenPrivate()
        if (forgot) {
            TicketText("Nobody can reset the approval password of this computer. On another trusted device, remove this computer and add it again. Without one, your recovery code does it.")
            return@Sheet
        }
        TicketText(if (question.new) "zerohead asks for it before it lets another device in. It is only for this computer, and nobody can reset it." else "Type the approval password of this computer. It is not the one of your account.")
        Field("Approval password", hint = "At least $LEAST characters.".takeIf { question.new }) {
            PasswordInput(typed, "Approval password", go = if (question.new) ImeAction.Next else ImeAction.Go) { if (!question.new) go() }
        }
        if (question.new) Field("Once more") { PasswordInput(again, "Once more") { go() } }
        trouble?.let { Alert(it, tone = AlertTone.WARNING) }
        if (!question.new) TextLink("I forgot it") { forgot = true }
    }
}
