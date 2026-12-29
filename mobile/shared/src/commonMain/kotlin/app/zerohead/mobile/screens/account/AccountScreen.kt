package app.zerohead.mobile.screens.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.Installation
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.MemberState
import app.zerohead.mobile.account.NEW_DEVICE
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.dayWords
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ServiceDevice
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.notificationWords
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.relativeTime
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.BackLink
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsCard
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.rememberAskToNotify
import app.zerohead.mobile.shell.Back
import app.zerohead.mobile.theme.Zh
import app.zerohead.mobile.trust.MAX_TRUSTED
import kotlin.time.Clock

/** **Account and devices** on a page of its own, for when no computer is open. */
@Composable
fun AccountScreen(account: Account, platform: Platform, member: Member, onBack: () -> Unit) {
    Back(onBack = onBack)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp)) {
            BackLink(onBack = onBack)
            Say("Account and devices")
            AccountContent(account, platform, member)
        }
    }
}

/** What **Account and devices** says about the computer the app runs on. Null on a phone. */
internal val LocalThisComputer = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** The account, its devices, and what one can do about them. Also the last part of Settings. */
@Composable
fun AccountContent(account: Account, platform: Platform, member: Member) {
    val state by member.state.collectAsStateWithLifecycle()
    val loading = rememberWork { it.accountTrouble() }
    LaunchedEffect(member) { loading.run { account.stay { member.refresh() } } }
    var sheet by remember { mutableStateOf<AccountSheet?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        loading.error?.let { Alert("$it What you see is from before.", tone = AlertTone.WARNING) }
        WaitingForYou(account)
        YourAccount(state) { sheet = it }
        NotifyMe(account, platform, member)
        LocalThisComputer.current?.invoke()
        Devices(member, state) { sheet = it }
        if (state.waiting.isNotEmpty()) WaitingComputers(account, member, state.waiting)
        if (state.devices.any { it.fromBefore }) FromBefore(state.devices.filter { it.fromBefore }) { sheet = AccountSheet.RemoveOld(it) }
        NewsCard(member)
        Button("Sign out this ${platform.noun}", icon = Lucide.LogOut) { sheet = AccountSheet.SignOut }
        AdvancedAccount(state) { sheet = AccountSheet.Delete }
    }
    AccountSheets(account, platform, member, sheet, { sheet = it }) { sheet = null }
}

@Composable
private fun WaitingForYou(account: Account) {
    val approver = account.approver ?: return
    val state by approver.state.collectAsStateWithLifecycle()
    val request = state?.takeIf { it.waits } ?: return
    NeedsCard(NEW_DEVICE) {
        Text("Is this you?")
        Button("Look at it", kind = ButtonKind.PRIMARY) { account.looking = true }
    }
}

@Composable
private fun YourAccount(state: MemberState, open: (AccountSheet) -> Unit) = SettingsCard("Your account", Lucide.User) {
    SettingRow(state.saved.email, if (state.saved.google) "You sign in with Google" else "You sign in with your email and a password") {
        Button(if (state.saved.google) "Set a password" else "Change password") { open(AccountSheet.Password) }
    }
    Hairline()
    val recovery = state.recovery
    val words = when {
        recovery == null -> "Made on another device"
        recovery.savedAt != null -> "Saved on ${dayWords(recovery.savedAt)}"
        else -> "Not saved yet"
    }
    SettingRow("Recovery code", words) {
        if (state.mayApprove) Button("Make a new one") { open(AccountSheet.NewCode) }
    }
    Note(
        if (state.lastTrusted) "This is your only device that can approve others. If it is lost, only the recovery code gets you back in. Save it, or let a second device approve others too."
        else "It gets you back in when all your devices are lost.",
        color = Zh.colors.textSecondary,
    )
}

/** Without this a new sign-in is only seen while the app is open. */
@Composable
private fun NotifyMe(account: Account, platform: Platform, member: Member) {
    val notifications = account.notifications ?: return
    val ask = rememberAskToNotify()
    val work = rememberWork { it.notificationWords() }
    var on by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(notifications) { on = notifications.isOnForAccount() && notifications.phone.allowed }
    if (on != false) return
    SettingsCard("Know when somebody signs in", Lucide.Bell, actions = {
        Button("Tell me", enabled = !work.busy, busy = work.busy) {
            work.run {
                if (ask()) {
                    notifications.turnOnForAccount(member.signIn())
                    on = true
                } else notifications.phone.openSettings()
            }
        }
    }) {
        Note("This ${platform.noun} can tell you at once when a new device wants to be let in. Until then you see it only while zerohead is open here.")
        work.error?.let { Alert(it) }
    }
}

@Composable
private fun Devices(member: Member, state: MemberState, open: (AccountSheet) -> Unit) {
    val all = state.installations
    // How many count is the service's to say: a second zerohead of one app is one more.
    val used = state.me?.usage?.devices
    val limit = state.me?.plan?.maxDevices?.takeIf { it < 1000 }
    val work = rememberWork { it.accountTrouble() }
    SettingsCard("Devices" + used?.let { ", $it" + limit?.let { most -> " of $most" }.orEmpty() }.orEmpty(), Lucide.Laptop) {
        all.forEachIndexed { at, one ->
            if (at > 0) Hairline()
            DeviceRow(state, one, work.busy, { may -> work.run { member.mayApprove(checkNotNull(one.device).id, may) } }) { open(AccountSheet.Remove(one)) }
        }
        work.error?.let { Alert(it) }
        Note("Each phone or computer counts once, no matter how many computers it opens.", color = Zh.colors.textSecondary)
        if (!state.mayApprove) Note("Devices are let in and removed on one that can approve others.")
    }
}

@Composable
private fun DeviceRow(state: MemberState, one: Installation, busy: Boolean, onMay: (Boolean) -> Unit, onRemove: () -> Unit) {
    val self = one.device?.id == state.saved.keyId
    val now = Clock.System.now().toEpochMilliseconds()
    val computers = one.hosts.map { state.computer(it.record.computerId) }
    val seen = (listOf(one.device?.let { state.seen(it.id) }) + computers.map { it.lastSeenAt }).filterNotNull().maxOrNull()
    val facts = listOfNotNull(
        systemName(one.system),
        when {
            self -> null
            computers.any { it.online } -> "on now"
            seen != null -> "last seen ${relativeTime(seen, now)}"
            else -> null
        },
        "This device".takeIf { self }, "Can approve others".takeIf { one.device?.mayApprove == true }, "Runs agents".takeIf { one.runsAgents },
    )
    var menu by remember { mutableStateOf(false) }
    val may = one.device?.mayApprove == true
    app.zerohead.mobile.parts.Beside {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(shown(one.name), style = Zh.type.strong)
            Note(facts.joinToString(" · "), color = Zh.colors.textSecondary)
        }
        if (state.mayApprove) Actions {
            if (!self) Button("Remove", enabled = !busy, onClick = onRemove)
            // At least one device has to be able to approve, and at most three.
            if (one.device != null && if (may) state.list.trusted > 1 else state.list.trusted < MAX_TRUSTED) Box {
                IconButton(Lucide.Ellipsis, "More about ${shown(one.name)}", enabled = !busy) { menu = true }
                if (menu) Menu("More about ${shown(one.name)}", { menu = false }) {
                    MenuItem(if (may) "It may no longer approve others" else "Let it approve others", { menu = false; onMay(!may) }, if (may) Lucide.ShieldOff else Lucide.ShieldCheck)
                }
            }
        }
    }
}

/** Registered by somebody who signed in, and approved by nobody. They open nothing, and go by themselves after a day. */
@Composable
private fun WaitingComputers(account: Account, member: Member, computers: List<ConnectComputer>) = SettingsCard("Computers that wait to be added", Lucide.Clock) {
    val work = rememberWork { it.accountTrouble() }
    Note("Nobody can open these, and they open nothing, until you approve them. Remove the ones you do not know or no longer have.")
    for (computer in computers) SettingRow(shown(computer.name), if (computer.state == "rejoin") "From before you started again" else "Somebody signed in and wants to add it") {
        Button("Remove", enabled = !work.busy) {
            work.run {
                account.stay {
                    account.connect.discardComputer(member.state.value.saved.credential, computer.id)
                    member.refresh()
                }
            }
        }
    }
    work.error?.let { Alert(it) }
}

@Composable
private fun FromBefore(devices: List<ServiceDevice>, onRemove: (ServiceDevice) -> Unit) = SettingsCard("From before", Lucide.History) {
    Note("These signed in the old way or with a pairing code. They work until they are removed, or sign in again and are approved.")
    for (device in devices) SettingRow(shown(device.name), device.lastSeenAt?.let { "last seen ${relativeTime(it, Clock.System.now().toEpochMilliseconds())}" } ?: "Not seen yet") {
        Button("Remove") { onRemove(device) }
    }
}

@Composable
private fun AdvancedAccount(state: MemberState, onDelete: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        PlainButton("Advanced", icon = if (open) Lucide.ChevronDown else Lucide.ChevronRight) { open = !open }
        if (open) Card(Modifier.padding(top = 8.dp)) {
            SettingRow("Service address", state.saved.service)
            for (host in state.list.hosts) SettingRow("Computer ID of ${shown(host.record.name)}", host.record.computerId)
            Hairline()
            SettingRow("Delete account", "Your computers keep everything on them.") { Button("Delete account…", onClick = onDelete) }
        }
    }
}
