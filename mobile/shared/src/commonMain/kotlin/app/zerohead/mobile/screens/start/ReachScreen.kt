package app.zerohead.mobile.screens.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.accountWords
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Spinner
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.theme.Zh

/** Only a new sign-in or a new code helps with these. */
private val GONE = setOf(Problem.SIGNED_OUT, Problem.DEVICE_REMOVED, Problem.COMPUTER_UNLINKED)

/**
 * In place of the app while the computer cannot be reached and nothing of it is loaded, or when it
 * refuses this phone. It says why and what to do, and every way of leaving it is a button.
 */
@Composable
fun ReachScreen(phone: Phone, connection: ConnectionState) {
    val stage = phone.stage
    val paired = stage.signIn.paired
    val problem = when (connection) {
        is ConnectionState.Blocked -> connection.problem
        is ConnectionState.Waiting -> connection.problem
        else -> null
    }
    val stopped = connection is ConnectionState.Blocked
    val work = rememberWork { it.accountWords() }
    var leaving by remember { mutableStateOf(false) }
    Frame(stage.computer.name, "Reaching your computer", stage.signIn.email, if (paired) null else ({ leaving = true })) {
        Card(pad = 20.dp) {
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = if (stopped) LiveRegionMode.Assertive else LiveRegionMode.Polite },
                Arrangement.spacedBy(12.dp),
            ) {
                val place = Modifier.padding(top = 2.dp)
                when {
                    problem == null -> Spinner(place, 20.dp)
                    stopped -> Icon(Lucide.ShieldAlert, place, 20.dp)
                    problem == Problem.COMPUTER_OFFLINE -> Icon(Lucide.WifiOff, place, 20.dp, Zh.colors.textSecondary)
                    else -> Icon(Lucide.AlertTriangle, place, 20.dp, Zh.colors.textSecondary)
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(
                        problem?.title ?: "Connecting to ${stage.computer.name}…", Modifier.semantics { heading() },
                        Zh.type.field.copy(fontWeight = Zh.type.button.fontWeight),
                    )
                    Text(problem?.message ?: "Opening an encrypted channel through the service.", color = Zh.colors.textSecondary)
                }
            }
            work.error?.let { Alert(it) }
            Actions {
                if (problem !in GONE) {
                    Button(if (stopped) "Try again" else "Try now", kind = ButtonKind.PRIMARY, enabled = problem != null, icon = Lucide.RefreshCw) { phone.computer.rpc.retryNow() }
                }
                if (!paired && problem != Problem.SIGNED_OUT) {
                    Button("Choose another computer", enabled = !work.busy) { work.run { phone.account.leaveComputer() } }
                }
                if (paired) Button("Forget this computer", kind = ButtonKind.GHOST) { leaving = true }
                else if (problem == Problem.SIGNED_OUT) Button("Sign in again", kind = ButtonKind.PRIMARY) { leaving = true }
            }
        }
    }
    if (leaving) ForgetSheet(phone.account, paired) { leaving = false }
}

/** The computer has no company yet. Making the first one is still done there. */
@Composable
fun FirstCompanyScreen(phone: Phone) {
    var leaving by remember { mutableStateOf(false) }
    val paired = phone.stage.signIn.paired
    Frame(phone.stage.computer.name, "No company yet", phone.stage.signIn.email, if (paired) null else ({ leaving = true })) {
        Card(pad = 20.dp) {
            Text("Make your first company on the computer", Modifier.semantics { heading() }, Zh.type.field.copy(fontWeight = Zh.type.button.fontWeight))
            Text(
                "Open zerohead there, or connect.zerohead.app in a browser, and make your first bot or company. It then shows up here by itself. This phone cannot make it yet.",
                color = Zh.colors.textSecondary,
            )
        }
        if (paired) Button("Forget this computer", kind = ButtonKind.GHOST) { leaving = true }
    }
    if (leaving) ForgetSheet(phone.account, paired) { leaving = false }
}
