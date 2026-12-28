package app.zerohead.mobile.screens.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.accountWords
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.theme.Zh

/** The page around every screen before a computer is open (`HostedFrame`). */
@Composable
internal fun Frame(
    title: String,
    subtitle: String?,
    /** Who is signed in. Null leaves the line out. */
    email: String? = null,
    onSignOut: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Zh.colors
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(horizontal = 16.dp, vertical = 32.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(colors.action, RoundedCornerShape(12.dp)), Alignment.Center) {
                    Text("z", Modifier.semantics { hideFromAccessibility() }, Zh.type.field.copy(fontWeight = FontWeight(700)), colors.actionText)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, Zh.type.body.copy(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight(600)))
                    if (subtitle != null) Note(subtitle)
                }
            }
            content()
            if (email != null) {
                Beside {
                    Note("Signed in as $email")
                    if (onSignOut != null) Button("Sign out", kind = ButtonKind.GHOST, icon = Lucide.LogOut, onClick = onSignOut)
                }
            }
        }
    }
}

/** Signing out, or forgetting a paired phone. Both remove this phone at the service. */
@Composable
fun ForgetSheet(account: Account, paired: Boolean, onClose: () -> Unit) {
    val work = rememberWork { it.accountWords() }
    // The service could not be told once: then the owner may still clear the phone itself.
    val offline = work.error != null
    ConfirmSheet(
        if (paired) "Forget this computer?" else "Sign out?",
        when {
            offline ->
                "The service could not be told. You can still remove everything from this phone, and then remove the phone on the computer in Settings → Phone and other devices."
            paired -> "This phone can then no longer reach it. To come back you need a new code from the computer."
            else -> "This phone is removed from your account and forgets your computers."
        },
        if (offline) "Remove from this phone" else if (paired) "Forget it" else "Sign out",
        onClose, calm = true, work = work,
    ) { account.forget(anyway = offline) }
}

/** What the service said, as `accountErrorMessage` of the web has it. */
internal fun Throwable.signInWords(): String = when ((this as? ServiceError)?.code) {
    "INVALID_EMAIL_OR_PASSWORD" -> "The email or the password is wrong."
    else -> accountWords()
}
