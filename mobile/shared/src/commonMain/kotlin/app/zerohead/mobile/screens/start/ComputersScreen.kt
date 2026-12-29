package app.zerohead.mobile.screens.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.accountWords
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.theme.Zh
import kotlin.time.Clock

/** The computers of an account. */
@Composable
fun ComputersScreen(account: Account, stage: Stage.Computers) {
    var computers by remember(stage) { mutableStateOf<List<ConnectComputer>?>(null) }
    var leaving by remember { mutableStateOf(false) }
    val loading = rememberWork { it.accountWords() }
    val opening = rememberWork { it.accountWords() }
    fun load() = loading.run { computers = account.computers(stage.signIn) }
    LaunchedEffect(stage) { load() }
    val busy = loading.busy || opening.busy
    Frame("Your computers", "Pick the one to open", stage.signIn.email, { leaving = true }) {
        loading.error?.let { Failed(it, onRetry = { load() }) }
        opening.error?.let { Failed(it) }
        val all = computers
        when {
            all == null -> if (loading.error == null) Loading("Loading your computers…")
            all.isEmpty() -> Card(pad = 20.dp) {
                Name("No computer is linked to this account yet")
                Text("Linking starts on the computer. Open zerohead there, go to Settings and press Pair a device. It signs in to this account there.", color = Zh.colors.textSecondary)
                Button("Check again", enabled = !busy, icon = Lucide.RefreshCw, onClick = { load() })
            }
            else -> Card(pad = 0.dp) {
                Column {
                    all.forEachIndexed { at, computer ->
                        if (at > 0) Hairline()
                        ComputerRow(computer, busy, { load() }) { opening.run { account.open(stage.signIn, computer) } }
                    }
                }
            }
        }
    }
    if (leaving) ForgetSheet(account, paired = false) { leaving = false }
}

@Composable
private fun Name(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Lucide.Laptop, size = 16.dp, color = Zh.colors.textMuted)
    Text(text, style = Zh.type.body.copy(fontSize = 14.sp, fontWeight = FontWeight(500)))
}

@Composable
private fun ComputerRow(computer: ConnectComputer, busy: Boolean, onRetry: () -> Unit, onOpen: () -> Unit) = Column(
    Modifier.padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp),
) {
    Beside {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Name(computer.name)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val ink = if (computer.online) Zh.colors.textSecondary else Zh.colors.textMuted
                Box(Modifier.size(6.dp).background(if (computer.online) ink else Zh.colors.fieldLine, CircleShape))
                val seen = computer.lastSeenAt?.takeIf { !computer.online }?.let { " · last seen ${relativeTime(it, Clock.System.now().toEpochMilliseconds())}" }
                Note((if (computer.online) "Online" else "Offline") + seen.orEmpty(), color = ink)
            }
        }
        if (computer.online) Button("Open", kind = ButtonKind.PRIMARY, enabled = !busy, onClick = onOpen)
        else Button("Retry", enabled = !busy, icon = Lucide.RefreshCw, onClick = onRetry)
    }
    if (!computer.online) {
        Note("This computer is not connected to Connect right now. Check that it is on and online and that zerohead is running, then retry.", color = Zh.colors.textSecondary)
    }
}
