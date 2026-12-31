package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.KeepScreenPrivate
import app.zerohead.mobile.platform.rememberKeepText
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.theme.Zh

@Composable
internal fun ReplacedCodeScreen(account: Account, mayApprove: Boolean) = Frame("zerohead", "Your recovery code") {
    val work = rememberWork { it.accountTrouble() }
    Card(pad = 20.dp) {
        Head("Your recovery code changed", "Another device made a newer recovery code, so the one you just saw no longer works.")
        work.error?.let { Alert(it) }
        if (mayApprove) Button("Make a new recovery code", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy) { work.run { account.makeCode() } }
        PlainButton("Close", enabled = !work.busy) { account.putCodeAway() }
    }
}

/**
 * A recovery code, shown once. The app keeps it nowhere. [onDone] says whether the person kept it or
 * will do it later.
 */
@Composable
fun SaveCodeScreen(code: String, email: String, onDone: suspend (kept: Boolean) -> Unit) = Frame("zerohead", "Your recovery code") {
    KeepScreenPrivate()
    val keep = rememberKeepText()
    val work = rememberWork { it.message ?: it.accountTrouble() }
    var kept by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    val text = "zerohead recovery code\n\n$code\n\nFor the account $email. You need it together with your sign-in when all your devices are lost.\nKeep it where nobody else finds it."
    Card(pad = 20.dp) {
        Head("Save your recovery code", "If you lose all your devices, this code gets you back into your account. We do not have it and cannot send it to you.")
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = "Recovery code: " + code.toList().joinToString(" ") },
            Arrangement.spacedBy(4.dp),
        ) {
            for (row in code.split('-').chunked(2)) Text(row.joinToString("-"), Modifier.fillMaxWidth(), Zh.type.code.copy(fontSize = 20.sp), align = TextAlign.Center)
        }
        Actions {
            keep.save?.let { save ->
                Button("Save as a file", enabled = !work.busy, icon = Lucide.Download) { work.run { if (save("zerohead-recovery-code.txt", text)) kept = "The file is saved." } }
            }
            keep.share?.let { share ->
                Button("Share or print".takeIf { keep.save == null } ?: "Share", enabled = !work.busy, icon = Lucide.Upload) { sharing = true }
                if (sharing) ConfirmSheet("Give the code to another app?", keep.shareWarns ?: "The app you choose can read the code and may keep it.", "Choose where", { sharing = false }) {
                    sharing = false
                    work.run { if (share(text)) kept = "Check that it arrived where you wanted it." }
                }
            }
            keep.copy?.let { copy ->
                Button("Copy", enabled = !work.busy, icon = Lucide.Copy) { work.run { copy(code); kept = "The code is copied for 2 minutes. Paste it into your password manager now." + if (keep.copyIsKept) " If this computer keeps a history of what you copy, delete it there." else "" } }
            }
            keep.print?.let { print -> Button("Print", enabled = !work.busy) { work.run { if (print(text)) kept = "It is on its way to the printer." } } }
        }
        kept?.let { Alert(it, tone = AlertTone.SUCCESS) }
        work.error?.let { Alert(it) }
        Note("Good places are a password manager or a sheet of paper at home. Not only on this device, because it can get lost with it.")
        Button("I have saved it", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !work.busy) { work.run { onDone(true) } }
        PlainButton("I will do this later", enabled = !work.busy) { work.run { onDone(false) } }
    }
}
