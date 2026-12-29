package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.Approver
import app.zerohead.mobile.account.Decision
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.start.Frame
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.trust.MAX_TRUSTED

/** Another device wants to be let in. Opening this lets nobody in: only **They match** on both sides does. */
@Composable
fun RequestScreen(account: Account, member: Member, approver: Approver) {
    val state by approver.state.collectAsStateWithLifecycle()
    val opening = rememberWork { it.accountTrouble() }
    val work = rememberWork { it.accountTrouble() }
    val close = {
        account.looking = false
        approver.close()
    }
    LaunchedEffect(approver, state?.id, state?.step) {
        if (state?.step == RequestStep.ASKED) opening.run { account.stay { account.openRequest() } }
    }
    Back(onBack = close)
    val request = state
    Frame("zerohead", "New sign-in", member.state.value.saved.email) {
        if (request == null) {
            Card(pad = 20.dp) { Head("Nobody is waiting", "The request is over. If it was you, start it again there.") }
            Button("Done", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = close)
            return@Frame
        }
        val name = "${request.name}, ${systemName(request.system)}"
        when (request.step) {
            RequestStep.ASKED, RequestStep.OPENED -> Card(pad = 20.dp) {
                Head("New sign-in: $name", "Is this you?")
                Loading("Getting the number…")
                opening.error?.let {
                    Alert(it)
                    Button("Try again", icon = Lucide.RefreshCw) { opening.run { account.stay { account.openRequest() } } }
                }
                NotMe(approver, work.busy) { work.run { approver.refuse() } }
            }
            RequestStep.COMPARE, RequestStep.MATCHED, RequestStep.SIGNING -> Compare(member, approver, name, request.step, work.busy) { work.run { approver.refuse() } }
            RequestStep.DONE -> {
                Card(pad = 20.dp) { Head("${request.name} is in", "It sees your computers by itself. You can remove it under Account and devices at any time.") }
                request.words?.let { Alert(it) }
                Button("Done", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = close)
            }
            RequestStep.REFUSED -> {
                Card(pad = 20.dp) {
                    Head("${request.name} was refused", "It has nothing of yours. But whoever it was could sign in to your account, so change the password now.")
                    ChangePassword(account, member, onDone = close)
                }
                PlainButton("Not now", onClick = close)
            }
            RequestStep.OVER -> {
                Card(pad = 20.dp) { Head("Not approved", request.words) }
                Button("Done", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, onClick = close)
            }
        }
        work.error?.let { Alert(it) }
        if (request.step < RequestStep.DONE) PlainButton("Later", icon = Lucide.ArrowLeft, onClick = close)
    }
}

@Composable
private fun NotMe(approver: Approver, busy: Boolean, onRefuse: () -> Unit) {
    val state by approver.state.collectAsStateWithLifecycle()
    Button("This was not me", Modifier.fillMaxWidth(), enabled = !busy && state?.step != RequestStep.SIGNING, icon = Lucide.Ban, onClick = onRefuse)
}

@Composable
private fun Compare(member: Member, approver: Approver, name: String, step: RequestStep, busy: Boolean, onRefuse: () -> Unit) {
    val state by approver.state.collectAsStateWithLifecycle()
    val request = state ?: return
    val account by member.state.collectAsStateWithLifecycle()
    var mayApprove by remember(request.id) { mutableStateOf(false) }
    var goes by remember(request.id) { mutableStateOf<String?>(null) }
    var stop by remember(request.id) { mutableStateOf(true) }
    val open = step == RequestStep.COMPARE
    // This one signs, so it cannot be the one that goes.
    val others = account.installations.filter { it.device?.id != account.saved.keyId }
    val full = account.me?.full == true && request.oneMore
    val leaving = others.firstOrNull { it.key == goes }
    val trustedAfter = account.list.trusted - if (leaving?.device?.mayApprove == true) 1 else 0

    Card(pad = 20.dp) {
        when (step) {
            RequestStep.MATCHED -> Head("Now press They match on ${request.name} too", "It is let in after that.")
            RequestStep.SIGNING -> Head("Letting ${request.name} in", "Confirm that it is you, if this device asks.")
            else -> Head("New sign-in: $name", "Is this you? Then ${request.name} shows this same number. If it shows another one, or you have no such device, it is not you.")
        }
        BigNumber(request.number.orEmpty())
        if (request.runsAgents && open) Note(if (request.newDevice) "It also runs agents, and your devices can open it." else "It adds a zerohead that runs agents, and your devices can open it.")
        if (full && open) {
            Head("Which one does it replace?", "Your account has ${account.me?.plan?.maxDevices} devices, the most it can have.")
            Column(Modifier.selectableGroup()) {
                for (one in others) Choice(shown(one.name), listOfNotNull(systemName(one.system), "runs agents".takeIf { one.runsAgents }).joinToString(", "), goes == one.key) { goes = one.key }
            }
            if (leaving?.runsAgents == true) Check("If ${shown(leaving.name)} comes online again, its agents should stop", stop, { stop = it })
        }
        if (request.newDevice && open) {
            val possible = trustedAfter < MAX_TRUSTED
            Check(
                "This device may approve others", mayApprove && possible, { mayApprove = it }, enabled = possible,
                hint = if (possible) "Then it can also let devices in and remove them. Leave it off when you are not sure." else "3 devices can do that already, the most there can be.",
            )
        }
        when (step) {
            RequestStep.COMPARE -> Button("They match", Modifier.fillMaxWidth(), ButtonKind.PRIMARY, !busy && (!full || leaving != null), Lucide.Check) {
                approver.theyMatch(Decision(mayApprove && trustedAfter < MAX_TRUSTED, goes.takeIf { full }, stop))
            }
            RequestStep.MATCHED -> Waits("Waiting for ${request.name}")
            else -> Waits("Signing")
        }
        NotMe(approver, busy, onRefuse)
        request.words?.let { Alert(it) }
    }
}
