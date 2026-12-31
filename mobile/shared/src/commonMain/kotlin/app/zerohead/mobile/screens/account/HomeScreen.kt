package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.Standing
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.theme.Zh
import kotlin.time.Clock

/** The computers of the account, from its list. Without one it says how to get there. */
@Composable
fun YourComputersScreen(account: Account, platform: Platform, member: Member) {
    val state by member.state.collectAsStateWithLifecycle()
    val work = rememberWork { it.accountTrouble() }
    fun look() = work.run { account.stay { member.refresh() } }
    LaunchedEffect(member) { look() }
    val hosts = state.list.hosts
    Frame("zerohead", if (hosts.isEmpty()) "One more step" else "Your computers", state.saved.email) {
        if (hosts.isEmpty()) Card(pad = 20.dp) {
            Head(
                "Install zerohead on a computer next",
                if (platform.noun == "phone") "Your agents run on a computer, because a phone cannot run them. This phone then opens it from anywhere." else "Your agents run on a computer. This one can be the first.",
            )
            Text("1. On your computer, open zerohead.app and install zerohead.")
            Text("2. Sign in there with ${state.saved.email}.")
            Text("3. This ${platform.noun} asks whether that was you. Press They match on both.")
            Button("Look again", enabled = !work.busy, icon = Lucide.RefreshCw, busy = work.busy) { look() }
        } else Card(pad = 0.dp) {
            Column {
                hosts.forEachIndexed { at, host ->
                    if (at > 0) Hairline()
                    val computer = state.computer(host.record.computerId)
                    Beside(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
                            Text(shown(host.record.name), style = Zh.type.strong)
                            val seen = computer.lastSeenAt?.let { "last seen ${relativeTime(it, Clock.System.now().toEpochMilliseconds())}" }
                            Note(listOfNotNull(systemName(host.record.platform), if (computer.online) "on now" else seen).joinToString(", "), color = Zh.colors.textSecondary)
                        }
                        Button("Open", kind = if (at == 0) ButtonKind.PRIMARY else ButtonKind.SECONDARY, enabled = !work.busy) { work.run { account.openComputer(host.record.computerId) } }
                    }
                }
            }
        }
        work.error?.let { Alert(it) }
        PlainButton("Account and devices", icon = Lucide.Shield) { account.showing = true }
    }
}

/** This device is not in the account any more. Nothing on it is deleted without a press. */
@Composable
fun OutScreen(account: Account, platform: Platform, member: Member, standing: Standing) {
    val state by member.state.collectAsStateWithLifecycle()
    val work = rememberWork { it.accountTrouble() }
    val me = "This ${platform.noun}"
    Frame("zerohead", "Your account", state.saved.email) {
        Card(pad = 20.dp) {
            when (standing) {
                Standing.REMOVED -> Head("$me was removed from your account", "One of your devices took it out. Sign in again to get it approved once more.")
                Standing.CLOSED -> Head("The account of this ${platform.noun} no longer exists", "It was deleted on one of your devices. Everything on your computers is still there. Sign in with another account.")
                Standing.NEW_LIST -> Head(
                    "Your account has a new list of devices",
                    "$me does not take it by itself. If you started again somewhere, sign in here and get it approved there. If you did not, somebody else may have: do not press They match for a device you do not know.",
                )
                else -> if (state.saidRemoved) Head("$me was removed from your account", "zerohead Connect says so. Sign in again to get it approved once more.")
                else Head("$me is signed out", "zerohead Connect does not know it any more, and none of your devices said why. Nothing here was deleted. Try again, or sign in again and get it approved once more.")
            }
            work.error?.let { Alert(it) }
            Button("Sign in again", kind = ButtonKind.PRIMARY, enabled = !work.busy, icon = Lucide.LogIn) { work.run { account.signInAgain() } }
            if (standing == Standing.SIGNED_OUT || standing == Standing.NEW_LIST) Button("Try again", enabled = !work.busy, icon = Lucide.RefreshCw) { work.run { account.stay { member.sync() } } }
        }
    }
}
