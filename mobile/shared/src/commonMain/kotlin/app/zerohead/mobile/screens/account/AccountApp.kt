package app.zerohead.mobile.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.zerohead.mobile.account.ACCOUNT_PATH
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.NEW_DEVICE
import app.zerohead.mobile.account.Standing
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.letIn
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.theme.Zh
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop

/**
 * What an account shows over the app or in its place: a new recovery code, a request, **Account and
 * devices**, and a line at the top for what needs the person. [content] is the app itself. Both the
 * phones and the desktop put this around theirs.
 */
@Composable
fun AccountLayer(
    account: Account,
    platform: Platform,
    /** A desktop app asks the service by itself, also while its window is closed. */
    watches: Boolean = true,
    content: @Composable () -> Unit,
) {
    Layer(account, platform, watches, content)
    // Over everything, because signing waits for it wherever it was asked for.
    platform.signingKeys.password?.let { ApprovalPasswordSheet(it) }
}

@Composable
private fun Layer(account: Account, platform: Platform, watches: Boolean, content: @Composable () -> Unit) {
    val member = account.member ?: return content()
    if (watches) Watch(account, member)
    val state by member.state.collectAsStateWithLifecycle()
    val kept = rememberSaveableStateHolder()
    val approver = account.approver
    val code = account.newCode
    when {
        // On a computer the zerohead beside the app goes on without the service, so only an order shuts it.
        state.standing == Standing.REMOVED || state.standing == Standing.CLOSED || (state.standing != Standing.IN && platform.beside == null) -> OutScreen(account, platform, member, state.standing)
        code != null -> SaveCodeScreen(code, state.saved.email) { saved ->
            if (saved) member.recoverySaved()
            if (account.newCode == code) account.putCodeAway()
        }
        account.codeReplaced -> ReplacedCodeScreen(account, state.mayApprove)
        account.looking && approver != null -> RequestScreen(account, platform, member, approver)
        account.showing -> AccountScreen(account, platform, member) { account.showing = false }
        else -> kept.SaveableStateProvider("app") {
            Column(Modifier.fillMaxSize()) {
                val shown = AccountLine(account, platform, member)
                Box(Modifier.weight(1f).then(if (shown) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier)) { content() }
            }
        }
    }
}

/** Asks the service every minute while the app is on the screen, and at once after a push or a pressed notice. */
@Composable
private fun Watch(account: Account, member: Member) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(account, member, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { account.watch(member) } }
    val phone = account.notifications?.phone ?: return
    suspend fun quietly() = try {
        account.look(member)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // It asks again in a minute.
    }
    LaunchedEffect(phone, member) { phone.accountNews.drop(1).collect { quietly() } }
    LaunchedEffect(phone, member) {
        phone.pressed.collect {
            if (it?.path != ACCOUNT_PATH) return@collect
            phone.pressed.value = null
            quietly()
            if (account.approver?.state?.value?.waits == true) account.looking = true else account.showing = true
        }
    }
    // Before the app is open, `Account.start` opens the right one by itself.
    val stage = account.stage
    if (stage is Stage.Open || stage is Stage.Home) LaunchedEffect(phone, member, stage) {
        phone.pressed.collect {
            if (it == null || it.path == ACCOUNT_PATH) return@collect
            account.showing = false
            it.computer?.let { id -> account.openSender(id) }
        }
    }
}

/** The one thing about the account that needs the person most. False when there is none. */
@Composable
private fun AccountLine(account: Account, platform: Platform, member: Member): Boolean {
    val state by member.state.collectAsStateWithLifecycle()
    val approver = account.approver
    val request = approver?.state?.collectAsStateWithLifecycle()?.value
    val work = rememberWork { it.accountTrouble() }
    val now by produceState(Clock.System.now().toEpochMilliseconds(), state) { value = Clock.System.now().toEpochMilliseconds() }
    val restart = state.restart
    val deletion = state.deletion
    var later by remember(member) { mutableStateOf<String?>(null) }
    when {
        request?.waits == true && later != request.id -> Line("$NEW_DEVICE. Is this you?", work.error) {
            Button("Look at it") { account.looking = true }
            Button("Not now") { later = request.id }
        }
        // Only on a computer with a zerohead of its own, which goes on without the service.
        state.standing == Standing.NEW_LIST -> Line(
            "Your account has a new list of devices, and this ${platform.noun} does not take it by itself. If you started again somewhere, sign in here and get it approved there. If you did not, somebody else may have.", work.error,
        ) {
            Button("Sign in again", enabled = !work.busy) { work.run { account.signInAgain() } }
        }
        state.standing == Standing.SIGNED_OUT -> Line(
            "zerohead Connect does not know this ${platform.noun} any more. What runs here goes on. To reach your other devices, sign in again.", work.error,
        ) {
            Button("Try again", enabled = !work.busy) { work.run { account.stay { member.sync() } } }
            Button("Sign in again", enabled = !work.busy) { work.run { account.signInAgain() } }
        }
        account.notice != null -> Line(account.notice.orEmpty(), null) { Button("I have read it") { account.notice = null } }
        state.saved.turnedUp.isNotEmpty() -> {
            val turnedUp = state.saved.turnedUp.first()
            val name by produceState<String?>(null, turnedUp) { value = turnedUp.letIn()?.let(::shown) }
            when {
                turnedUp.recovery != null -> Line("A new recovery code counts now, although making it had failed. Nobody saw that code, and the one you have stopped working.", work.error) {
                    if (state.mayApprove) Button("Make one now", enabled = !work.busy) { work.run { account.makeCode() } }
                    Button("I have read it", enabled = !work.busy) { work.run { member.putTurnedUpAway { it == turnedUp } } }
                }
                else -> Line(
                    (name?.let { "$it is in your account now, although it was not let in here. If you do not know it, remove it." } ?: "A change to your devices was made after all, although it had failed. Look at the list of them."), work.error,
                ) {
                    Button("Look at my devices", enabled = !work.busy) {
                        work.run {
                            member.putTurnedUpAway { it == turnedUp }
                            account.showing = true
                        }
                    }
                }
            }
        }
        state.branch() -> Line(
            "zerohead Connect showed two different lists of your devices. This ${platform.noun} keeps the one it knows. Someone may be interfering, so approve nothing until you know why.", work.error,
        ) {
            Button("I have read it", enabled = !work.busy) { work.run { member.putBranchAway() } }
        }
        restart != null -> Line(
            "Somebody asked to start your list of devices again. It happens on ${dayWords(restart.at, time = true)}. If it was not you, stop it${if (state.mayApprove) " here" else " on a device that can approve others"}, or set a new password, which stops it too.", work.error,
        ) {
            if (state.mayApprove) Button("Stop it", enabled = !work.busy) { work.run { account.stay { account.connect.stopRestart(member.credential); member.sync() } } }
        }
        deletion != null -> Line("Your account is deleted on ${dayWords(deletion.at, time = true)}. If it was not you, stop it here or set a new password, which stops it too.", work.error) {
            Button("Stop it", enabled = !work.busy) { work.run { account.stay { account.connect.stopDeletion(member.credential); member.sync() } } }
        }
        state.remindOfRecovery(now) -> Line("You have not saved your recovery code. Without it you cannot get back in when your devices are lost.", work.error) {
            Button("Make one now", enabled = !work.busy) { work.run { account.makeCode() } }
            Button("In a week", enabled = !work.busy) { work.run { member.remindOfRecoveryLater() } }
        }
        else -> return false
    }
    return true
}

private fun app.zerohead.mobile.account.MemberState.branch() = saved.branch

/** Words over the whole app, with what can be done about them. */
@Composable
internal fun Line(text: String, error: String?, actions: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().background(Zh.colors.raised).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
        .semantics { liveRegion = LiveRegionMode.Polite },
) {
    Beside(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(text, Modifier.padding(end = 12.dp), Zh.type.body)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Actions { actions() }
            Trouble(error)
        }
    }
    Hairline()
}
