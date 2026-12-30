package app.zerohead.mobile.screens.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.desktop.OtherPlaces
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
import app.zerohead.mobile.rpc.Retry
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.theme.Zh

internal const val ENDED = "Older sign-ins end when a device is removed from your account or its password changes. Nothing on this phone was deleted."

/** Only a new sign-in or a new code helps with these. */
private val GONE = setOf(Problem.SIGNED_OUT, Problem.DEVICE_REMOVED, Problem.COMPUTER_UNLINKED, Problem.NOT_APPROVED)

/**
 * In place of the app while the computer cannot be reached and nothing of it is loaded, or when it
 * refuses this phone. It says why and what to do, and every way of leaving it is a button.
 */
@Composable
fun ReachScreen(phone: Phone, connection: ConnectionState) {
    val stage = phone.stage
    val paired = stage.signIn.paired
    val said = when (connection) {
        is ConnectionState.Blocked -> connection.problem
        is ConnectionState.Waiting -> connection.problem
        else -> null
    }
    // On the same computer it is asked every two seconds, and the words stay while it is.
    var before by remember { mutableStateOf<Problem?>(null) }
    if (said != null) SideEffect { before = said }
    val problem = said ?: before?.takeIf { it.retry == Retry.HERE }
    // Its session ended, and nothing is wrong with it. The service does not say why, so both reasons stand here.
    val ended = problem == Problem.SIGNED_OUT && !paired && phone.account.member == null
    val stopped = connection is ConnectionState.Blocked
    val work = rememberWork { it.accountWords() }
    var leaving by remember { mutableStateOf(false) }
    val desk = Zh.desk
    Frame(stage.computer.name, if (desk) null else "Reaching your computer", stage.signIn.email, if (paired || phone.account.member != null) null else ({ leaving = true })) {
        Card(pad = 20.dp) {
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = if (stopped) LiveRegionMode.Assertive else LiveRegionMode.Polite },
                Arrangement.spacedBy(12.dp),
            ) {
                val place = Modifier.padding(top = 2.dp)
                when {
                    problem == null -> Spinner(place, 20.dp)
                    ended -> Icon(Lucide.LogIn, place, 20.dp, Zh.colors.textSecondary)
                    stopped -> Icon(Lucide.ShieldAlert, place, 20.dp)
                    problem == Problem.COMPUTER_OFFLINE || problem == Problem.NOT_RUNNING -> Icon(Lucide.WifiOff, place, 20.dp, Zh.colors.textSecondary)
                    else -> Icon(Lucide.AlertTriangle, place, 20.dp, Zh.colors.textSecondary)
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (ended) "Sign in again" else problem?.title ?: "Connecting to ${stage.computer.name}…", Modifier.semantics { heading() },
                        Zh.type.field.copy(fontWeight = Zh.type.button.fontWeight),
                    )
                    Text(if (ended) ENDED else problem?.message ?: if (desk) "This takes a moment." else "Opening an encrypted channel through the service.", color = Zh.colors.textSecondary)
                }
            }
            work.error?.let { Alert(it) }
            Actions {
                if (problem !in GONE) {
                    Button(if (stopped) "Try again" else "Try now", kind = ButtonKind.PRIMARY, enabled = problem != null, icon = Lucide.RefreshCw) { phone.computer.rpc.retryNow() }
                }
                if (!desk && !paired && problem != Problem.SIGNED_OUT) {
                    Button("Choose another computer", enabled = !work.busy) { work.run { phone.account.leaveComputer() } }
                }
                if (desk) {
                    val repair = LocalPlaces.current?.repair
                    if (repair != null && (problem == Problem.NOT_RUNNING || problem == Problem.NOT_LET_IN || problem == Problem.SERVER_OUTDATED)) {
                        Button("Repair zerohead", enabled = !work.busy, icon = Lucide.Wrench, busy = work.busy) {
                            work.run {
                                repair()
                                phone.computer.rpc.retryNow()
                            }
                        }
                    }
                    return@Actions
                }
                if (phone.account.member != null) Button("Account and devices", kind = ButtonKind.GHOST) { phone.account.showing = true }
                else if (paired) Button("Forget this computer", kind = ButtonKind.GHOST) { leaving = true }
                else if (problem == Problem.SIGNED_OUT) Button("Sign in again", kind = ButtonKind.PRIMARY, enabled = !work.busy) { work.run { phone.account.signInAgain() } }
            }
        }
        if (desk) OtherPlaces()
    }
    if (leaving) ForgetSheet(phone.account, paired) { leaving = false }
}
