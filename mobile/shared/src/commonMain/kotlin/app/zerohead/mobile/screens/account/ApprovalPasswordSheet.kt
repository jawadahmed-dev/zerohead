package app.zerohead.mobile.screens.account

import androidx.compose.foundation.text.input.TextFieldState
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

/** Asks for the approval password while something waits to be signed. Closing it is a no. */
@Composable
internal fun ApprovalPasswordSheet(password: ApprovalPassword) {
    val asked by password.question.collectAsStateWithLifecycle()
    val question = asked ?: return
    key(question) { Asked(question) }
}

@Composable
private fun Asked(question: ApprovalPassword.Question) {
    val typed = remember { TextFieldState() }
    val again = remember { TextFieldState() }
    var trouble by remember { mutableStateOf(question.trouble) }
    var forgot by remember { mutableStateOf(false) }
    fun go() {
        val word = typed.text.toString()
        when {
            word.isEmpty() -> trouble = "Type the approval password."
            question.new && word.length < 8 -> trouble = "It needs at least 8 letters or digits."
            question.new && word != again.text.toString() -> trouble = "The two are not the same."
            else -> question.answer(word)
        }
    }
    Sheet(
        if (forgot) "It cannot be reset" else if (question.new) "Choose an approval password" else question.why, { question.answer(null) },
        out = { PlainButton("Go back") { if (forgot) forgot = false else question.answer(null) } },
        main = { if (forgot) OutlineButton("Close") { question.forgotten() } else OutlineButton(if (question.new) "Use this one" else "Confirm") { go() } },
    ) {
        if (forgot) {
            TicketText("Nobody can reset the approval password of this computer. On another trusted device, remove this computer and add it again. Without one, your recovery code does it.")
            return@Sheet
        }
        TicketText(if (question.new) "zerohead asks for it before it lets another device in. It is only for this computer, and nobody can reset it." else "Type the approval password of this computer. It is not the one of your account.")
        Field("Approval password", hint = "At least 8 letters or digits.".takeIf { question.new }) {
            PasswordInput(typed, "Approval password", go = if (question.new) ImeAction.Next else ImeAction.Go) { if (!question.new) go() }
        }
        if (question.new) Field("Once more") { PasswordInput(again, "Once more") { go() } }
        trouble?.let { Alert(it, tone = AlertTone.WARNING) }
        if (!question.new) TextLink("I forgot it") { forgot = true }
    }
}
