package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.account.AccountProblem
import app.zerohead.mobile.account.EnterStep
import app.zerohead.mobile.account.JoinStep
import app.zerohead.mobile.account.Joiner
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.MemberState
import app.zerohead.mobile.account.NEW_DEVICE
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.Standing
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.screens.account.AccountLayer
import app.zerohead.mobile.screens.account.EnterScreens
import app.zerohead.mobile.screens.account.Line
import app.zerohead.mobile.screens.account.LocalThisComputer
import app.zerohead.mobile.screens.account.WelcomeScreen
import app.zerohead.mobile.screens.data.AccountData
import app.zerohead.mobile.screens.data.DataAccount
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.TrustHost
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The computer as its account sees it: the same one, with the zerohead that was found on it. */
private class WithServer(base: Platform) : Platform by base {
    override var beside by mutableStateOf<ServerBeside?>(null)
}

/** The zerohead on this computer as it is found now, which can change while the app runs. */
private class Beside(private val platform: Platform) : ServerBeside {
    private val now get() = platform.beside ?: throw LostError("zerohead on this computer does not answer.", mayBeSaved = false)
    override suspend fun serverId() = now.serverId()
    override suspend fun offer(service: String, app: String?, anew: Boolean) = now.offer(service, app, anew)
    override suspend fun withdraw(service: String, anew: Boolean) = now.withdraw(service, anew)
    override suspend fun linkCredential(service: String) = now.linkCredential(service)
    override suspend fun ownPlace(accountId: String, listId: Hex) = now.ownPlace(accountId, listId)
    override suspend fun trust(accountId: String, listId: Hex) = now.trust(accountId, listId)
    override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) =
        now.attach(service, accountId, email, computerId, credential, entries)
    override suspend fun detach(stopAgents: Boolean) = now.detach(stopAgents)
}

/** What setting zerohead up here is doing. */
internal sealed interface SetUpStep {
    data class Working(val words: String, val note: String? = null) : SetUpStep

    /** Agents need Git to work on files. [words]: the person goes on in another window. */
    data class NeedsGit(val words: String?) : SetUpStep
}

/** One choice on this desktop. Only an approved sign-in can leave Locked. */
private enum class DesktopAccess { First, Local, Out, Locked, Member }

/** The desktop's local setup and optional account. It outlives the window. */
@Stable
class SignedIn(
    base: Platform,
    private val state: DesktopState,
    /** Null where the app carries no zerohead, as in a run from source. */
    private val setUp: ServerSetUp? = null,
    /** Called each time zerohead was set up here by this app, for whoever keeps a note of it. */
    private val onSetUp: () -> Unit = {},
    private val patience: Duration = 90.seconds,
    private val make: (Platform, CoroutineScope) -> Account = { platform, scope -> Account(platform, scope, opens = false) },
) : AccountGate {
    private val platform = WithServer(base)
    private var device by mutableStateOf<Owner?>(null)
    private val account: Account? get() = device?.account
    override val owner get() = device?.takeUnless { access == DesktopAccess.Local && account?.member == null }
    private var access by mutableStateOf(DesktopAccess.entries.find { it.name == base.settings.get(ACCESS) } ?: DesktopAccess.First)
    private var form by mutableStateOf(false)
    private var joining by mutableStateOf<String?>(null)
    private var generation by mutableStateOf(0)

    private fun rememberAccess(next: DesktopAccess) {
        platform.settings.set(ACCESS, next.name)
        access = next
        form = false
    }

    internal fun signIn() { form = true }
    private lateinit var scope: CoroutineScope

    private val servers = MutableStateFlow<LocalServer?>(null)

    /** Every computer of the list, as of now. */
    private var hosts by mutableStateOf<List<TrustHost>>(emptyList())
    private val places = mutableMapOf<String, Place>()

    /** Which computer of the list a place on this computer is, as it said last. */
    private val known = mutableStateMapOf<String, String>()

    /** What the zerohead on this computer says now. */
    private var said by mutableStateOf<ServerAccount?>(null)

    internal var step by mutableStateOf<SetUpStep?>(null)
        private set

    /** What is on this computer in place of a zerohead that this app can open. Only current while a page asks for it. */
    internal var already by mutableStateOf<Already?>(null)
        private set

    /** Whether [already] is known by now. */
    internal var lookedHere by mutableStateOf(false)
        private set

    /** This computer asks to be added, and a trusted device has to say yes. */
    internal var adding by mutableStateOf<Joiner?>(null)
        private set

    /** Why the last thing did not work. */
    internal var trouble by mutableStateOf<String?>(null)
    private var later by mutableStateOf(base.settings.get(LATER))
    private var goOn: CompletableDeferred<Unit>? = null

    internal val canSetUp: Boolean get() = setUp != null
    internal val gitWords: String get() = setUp?.gitWords.orEmpty()
    internal val canGetGit: Boolean get() = setUp?.installGit != null

    override var data by mutableStateOf<DataAccount?>(null)
        private set

    /** What came from a file can have been used with another account. That needs its own yes, on the page that asks. */
    private inner class Data(private val account: Account, private val rest: DataAccount) : DataAccount by rest {
        override suspend fun letIn(computer: Computer) {
            val member = account.member
            val said = servers.value?.look()
            if (member != null && said != null && said.isForeign(member.state.value)) {
                throw AccountProblem("Your companies were used with another account. Open Account and devices and choose “Add it…” first. It asks whether this account may use them.")
            }
            rest.letIn(computer)
        }
    }

    // For the shell

    /** What runs on this computer is among the local ones already. */
    override val others: List<Place>
        get() = hosts.filterNot(::isHere).map { host ->
            val name = shown(host.record.name)
            val before = places[host.record.computerId]
            if (before?.name == name) before else Place(host.record.computerId, name, systemName(host.record.platform), here = false, follow = { account?.followList(it) }) {
                checkNotNull(account).channel(host.record.computerId)
            }.also { places[host.record.computerId] = it }
        }

    /** By what it said, and right after it was added also by its server, because it says so only a moment later. */
    private fun isHere(host: TrustHost): Boolean =
        state.local.any { (known[it.id] ?: platform.settings.get(it.computerKey)) == host.record.computerId } ||
            // Also when it was removed with a command, which tells the account nothing.
            platform.settings.get(keyOf(THIS_SYSTEM)) == host.record.computerId ||
            said?.let { it.serverId == host.record.serverId && !it.runsElsewhere } == true

    override val manage: (() -> Unit)? get() = account?.let { current ->
        { if (current.member == null) signIn() else current.showing = true }
    }

    /** Not for one inside Linux on Windows: the program that is carried here is for Windows. */
    override fun repair(place: Place): (suspend () -> Unit)? = setUp?.takeIf { place.here && "/" !in place.id }?.let { setUp ->
        {
            val _ = bring(setUp, setUp.look()) {}
            state.lookAgain()
        }
    }

    @Composable
    override fun Background(desk: Desk) {
        val here = rememberCoroutineScope()
        LaunchedEffect(this) {
            scope = here
            val account = make(platform, here)
            account.signedOut = { removed ->
                rememberAccess(if (removed) DesktopAccess.Locked else DesktopAccess.Out)
                generation++
                joining = null
                putOff(null)
                here.launch { desk.forgetUnsent() }
            }
            account.signedInHere = { first ->
                val local = servers.value?.account?.value
                joining = local?.takeIf { first && it.unclaimed }?.serverId
                platform.settings.set(UNLOCKED, local?.removal)
                rememberAccess(DesktopAccess.Member)
                putOff(null)
            }
            device = Owner(account, platform)
            data = Data(account, AccountData(account, Beside(platform)))
            account.start()
        }
        val place = state.here
        LaunchedEffect(place) {
            val server = place?.let(::LocalServer)
            servers.value = server
            platform.beside = server
            server?.run()
        }
        val account = account ?: return
        val server by servers.collectAsState()
        LaunchedEffect(server) { server?.let { noticeRemoval(it, desk) } }
        val said = server?.account?.collectAsState()?.value
        // So that a place on this computer is not shown a second time for its entry in the list.
        LaunchedEffect(place, said) {
            this@SignedIn.said = said
            if (place == null || said == null) return@LaunchedEffect
            if (said.computerId == null) known -= place.id else known[place.id] = said.computerId
            platform.settings.set(place.computerKey, said.computerId)
        }
        val member = account.member
        LaunchedEffect(member) {
            if (member == null) hosts = emptyList() else member.state.collect { hosts = it.list.hosts }
        }
        if (member == null) return
        val standing = member.state.collectAsState().value.standing
        LaunchedEffect(member, standing, account.leaving) {
            if (account.member !== member || account.leaving) return@LaunchedEffect
            if (standing == Standing.REMOVED) rememberAccess(DesktopAccess.Locked)
            else if (access != DesktopAccess.Locked) rememberAccess(DesktopAccess.Member)
        }
        LaunchedEffect(member) { desk.wordsBelongTo(member.state.value.saved.accountId) }
        LaunchedEffect(member) { account.watch(member) }
        LaunchedEffect(member, said) { member.runsOn(said?.takeIf { it.isIn(member.state.value.saved.accountId, member.state.value.list.id) }?.computerId) }
        // Read the signed end from the computer too. Connect might be gone by the time the app opens.
        val inList = said != null && member.state.collectAsState().value.let {
            said.isIn(it.saved.accountId, it.list.id) ||
                (said.state == "closed" && said.accountId == it.saved.accountId && said.listId == it.list.id)
        }
        LaunchedEffect(member, server, inList) { if (inList) server?.let { account.followList(it.rpc) } }
        val request = account.approver?.state?.collectAsState()?.value
        val asks = request?.id?.takeIf { request.step == RequestStep.ASKED }
        LaunchedEffect(asks) {
            if (asks != null) desk.system.alert(NEW_DEVICE, "Is this you?") {
                account.looking = true
                desk.system.open()
            }
        }
    }

    /** Somebody can remove zerohead with a command. The app would wait for it for ever, and nobody could start it. */
    private suspend fun noticeRemoval(server: LocalServer, desk: Desk) {
        val setUp = setUp?.takeIf { server.place.id == THIS_SYSTEM } ?: return
        while (true) {
            server.rpc.state.first { it == ConnectionState.Waiting(Problem.NOT_RUNNING) }
            // The dialog that removes it goes on to its own end.
            if (step == null && setUp.isGone() && desk.data.removal == null) return state.forget(server.place)
            delay(1.minutes)
        }
    }

    // Setting up

    /** One thing at a time, and it goes on when the page that began it is gone. */
    private fun go(work: suspend () -> Unit) {
        trouble = null
        scope.launch {
            try {
                work()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                trouble = error.accountTrouble()
            }
        }
    }

    /** The agents are on another computer, and nothing runs on this one. */
    internal fun useOther(place: Place) {
        state.elsewhere = true
        state.show(place)
    }

    /** Looks for as long as the page that needs to know is open: an update can also come by itself. */
    internal suspend fun lookHere() {
        while (true) {
            if (step == null) already = setUp?.look()
            lookedHere = true
            delay(LOOKS)
        }
    }

    internal fun openInBrowser(address: String) = go { setUp?.browse(address) }

    /** Installs the one that is packed with the app, or has the older one that runs update itself. Gives whether Git is there. */
    private suspend fun bring(setUp: ServerSetUp, there: Already?, said: (UpdateStep) -> Unit): Boolean {
        if (there !is Already.Older) return setUp.install().also { onSetUp() }.hasGit
        setUp.update(there, said)
        if (setUp.look() is Already.Older) throw SetUpFailed("The newest zerohead for this computer is still too old for this app. Try again in an hour. Until then it runs on as before.")
        return true
    }

    private fun updating(now: UpdateStep) {
        step = when (now) {
            UpdateStep.ASKING -> SetUpStep.Working("Updating zerohead on this computer…")
            UpdateStep.GETTING -> SetUpStep.Working("Getting the new zerohead…")
            UpdateStep.WAITING -> SetUpStep.Working("Waiting for your agents…", "It waits until your agents have finished their work, and new work waits too. That can take a while. You can close this window.")
            UpdateStep.STARTING -> SetUpStep.Working("Starting the new zerohead…")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun setUpHere(whenItAnswers: () -> Unit = {}) {
        val setUp = setUp ?: return
        if (step != null) return
        step = SetUpStep.Working("Looking at this computer…")
        go {
            try {
                val there = setUp.look()
                if (there !is Already.Older) step = SetUpStep.Working(if (there is Already.Stopped) "Starting zerohead…" else "Setting up zerohead on this computer…")
                val hasGit = bring(setUp, there) { updating(it) }
                state.lookAgain()
                if (!hasGit) waitForGit()
                step = SetUpStep.Working("Starting zerohead…")
                val said = withTimeoutOrNull(patience) { servers.filterNotNull().flatMapLatest { it.account }.filterNotNull().first() }
                    ?: throw SetUpFailed("zerohead is set up and does not answer yet. This goes on by itself as soon as it does. If nothing happens within a few minutes, restart this computer.")
                already = null
                whenItAnswers()
                val entering = (account?.stage as? Stage.Entering)?.entering
                if (entering != null) {
                    // What it is linked to is the proof that the sign-in waited for.
                    entering.withComputer = checkNotNull(account).bringsComputer()
                    checkNotNull(account).stay { entering.begin() }
                } else if (account?.member != null && (there == null || there is Already.InLinux) && said.unclaimed) {
                    // One that was here before is only added after its own question.
                    step = SetUpStep.Working("Adding this computer to your account…")
                    addNow()
                }
                // It was set up to be used, also when the account has other computers.
                state.here?.let(state::show)
            } finally {
                step = null
            }
        }
    }

    private suspend fun waitForGit() {
        val go = CompletableDeferred<Unit>()
        goOn = go
        step = SetUpStep.NeedsGit(null)
        // Whichever is first: it was found, or the person goes on without it.
        val looking = scope.launch {
            while (true) {
                delay(5.seconds)
                if (checkNotNull(setUp).hasGit()) {
                    val _ = go.complete(Unit)
                }
            }
        }
        try {
            go.await()
        } finally {
            looking.cancel()
            goOn = null
        }
    }

    internal fun withoutGit() {
        val _ = goOn?.complete(Unit)
    }

    internal fun getGit() {
        val install = setUp?.installGit ?: return
        go {
            val words = install()
            if (words == null) withoutGit() else if (step is SetUpStep.NeedsGit) step = SetUpStep.NeedsGit(words)
        }
    }

    // This computer in the account

    /**
     * [yesFor]: what is on the zerohead with this ID was used with another account or list, and the person at this computer said yes to
     * this one. It is kept with the request, and the server hears of it only once the computer is in the list.
     */
    internal fun add(yesFor: String? = null) = go { addNow(yesFor) }

    /**
     * Puts the zerohead on this computer into the account, and comes back when it is in. A device that
     * may not approve asks one that may, with a number on both screens. Fails when nobody said yes.
     */
    private suspend fun addNow(yesFor: String? = null) {
        val account = checkNotNull(account)
        if (yesFor != null) {
            val said = servers.value?.look()
            if (said?.serverId != yesFor) throw AccountProblem("Another zerohead on this computer is open by now, so nothing was changed. Read what this page asks about that one.")
            // It takes no other list before that, and then the number would be compared for nothing.
            if (said.branches.isNotEmpty()) throw AccountProblem("The zerohead on this computer has two different lists of your devices. Choose one of them first.")
        }
        account.stay { account.addThisComputer(accepted = yesFor != null) }?.let { joiner ->
            adding = joiner
            account.goOn(joiner) { joiner.run() }
            val end = joiner.state.first { it.step == JoinStep.DONE || it.step == JoinStep.OVER }
            adding = null
            if (end.step == JoinStep.OVER) throw AccountProblem(end.words ?: "The request is over. Start it again.")
        }
        val _ = servers.value?.look()
        putOff(null)
    }

    internal fun stopAdding() {
        val joiner = adding ?: return
        go { joiner.giveUp() }
    }

    internal fun turnAway(device: ServerAccount.OldDevice) = go { checkNotNull(servers.value).turnAway(device) }

    internal fun choose(head: String) = go { checkNotNull(servers.value).choose(head) }

    /** "Not now", for the zerohead with this ID. */
    internal fun putOff(serverId: String?) {
        trouble = null
        later = serverId
        platform.settings.set(LATER, serverId)
    }

    /** Back to the page that asks, after "Not now". */
    internal fun askAgain() {
        putOff(null)
        account?.showing = false
    }

    /** What the person has to decide about the zerohead here before the app is of use, if anything. */
    private fun needsAdding(said: ServerAccount?, member: MemberState): Boolean =
        // With two lists that question comes first.
        said != null && said.branches.isEmpty() && !said.isIn(member.saved.accountId, member.list.id) && !member.hearsLater(said.serverId) && later != said.serverId

    // Drawing

    @Composable
    override fun Gate(here: Place?, app: @Composable () -> Unit) {
        val account = account ?: return Opening()
        val held = androidx.compose.runtime.key(generation) { rememberSaveableStateHolder() }
        val show: @Composable () -> Unit = { held.SaveableStateProvider("desktop") { app() } }
        val server by servers.collectAsState()
        val local = server?.takeIf { it.place === here }
        val status = local?.account?.collectAsState()?.value
        val member = account.member
        val now = member?.state?.collectAsState()?.value
        // A signed close can arrive on either connection. A failed sign-in or a network error is neither.
        if (now?.standing == Standing.CLOSED && !account.leaving) {
            LaunchedEffect(member, local, status) {
                if (status != null && status.isIn(now.saved.accountId, now.list.id)) {
                    go { local.followEnd(now) }
                } else if (here == null && !state.looking || status != null) {
                    account.forgetMember()
                    account.notice = "Your account was deleted. Everything on your computers is still there."
                }
            }
        }
        val removed = status?.removal?.let { it != platform.settings.get(UNLOCKED) } == true
        if (member != null && !account.leaving && (removed || access == DesktopAccess.Locked) && now?.standing != Standing.REMOVED) {
            LaunchedEffect(member) { rememberAccess(DesktopAccess.Locked) }
            return RemovedHere { go { account.signInAgain() } }
        }
        CompositionLocalProvider(LocalThisComputer provides { Card(account) }) {
            AccountLayer(account, platform, watches = false) {
                when (val stage = account.stage) {
                    Stage.Starting -> Opening()
                    is Stage.Failed -> Failed(stage.message, modifier = Modifier.padding(16.dp)) { go { account.start() } }
                    Stage.SignedOut -> Local(account, here, local, status, removed, show)
                    is Stage.Entering -> Entering(account, stage.entering, here)
                    is Stage.Home -> Inside(account, stage.member, here) {
                        if (here != null && status == null && local?.old?.collectAsState()?.value != true) WaitingHere(local) else show()
                    }
                    // Only a phone gets there.
                    is Stage.Computers, is Stage.Open -> app()
                }
            }
        }
    }

    @Composable
    private fun Local(account: Account, here: Place?, server: LocalServer?, status: ServerAccount?, removed: Boolean, app: @Composable () -> Unit) {
        LaunchedEffect(removed) { if (removed) rememberAccess(DesktopAccess.Locked) }
        val locked = removed || access == DesktopAccess.Locked
        val waiting = here != null && status == null && server?.old?.collectAsState()?.value != true
        val busy = step
        if (busy != null) return SettingUpScreen(this, busy)
        if (access != DesktopAccess.Local || form || locked) {
            var resume by remember(server) { mutableStateOf<String?>(null) }
            fun skip() {
                if (locked) return
                rememberAccess(DesktopAccess.Local)
                if (state.elsewhere) state.lookAgain()
            }
            val returning = access == DesktopAccess.Out || access == DesktopAccess.Member || locked || status?.state == "closed"
            val back = access == DesktopAccess.Local && here != null
            WelcomeScreen(account, platform, returning, back, if (locked || state.looking) null else ({
                if (back) form = false
                else if (status?.agentsHeld == true && server != null) go {
                    val holds = Computer(server.rpc).yourData.holds()
                    resume = holds.firstOrNull { it.reason == "signed_out" || it.reason == "closed" }?.reason
                    if (resume == null) skip()
                } else skip()
            }))
            resume?.takeUnless { locked }?.let { reason ->
                ConfirmSheet("Let your agents work again?", "Work that waits can start at once. You can also leave your agents on hold and open zerohead.", "Let them work", { resume = null; skip() }, out = "Keep them on hold") {
                    if (servers.value !== server || server == null || server.look().removal != null) throw AccountProblem("This computer changed. Open zerohead again.")
                    val _ = Computer(server.rpc).yourData.release(reason)
                    resume = null
                    skip()
                }
            }
            return
        }
        when {
            waiting -> WaitingHere(server)
            here != null -> app()
            state.looking || state.elsewhere -> Opening()
            else -> {
                LaunchedEffect(Unit) { lookHere() }
                val there = already
                when {
                    !lookedHere -> Opening("Looking for zerohead on this computer…")
                    there != null -> AlreadyScreen(this, there, null, setsUp = true) { OtherComputerButton(this) }
                    else -> LocalSetup(this)
                }
            }
        }
    }

    @Composable
    private fun WaitingHere(server: LocalServer?) {
        val state = server?.rpc?.state?.collectAsState()?.value
        if (state is ConnectionState.Waiting || state is ConnectionState.Blocked || server?.failed?.collectAsState()?.value == true) {
            LocalUnavailable(this, repair(server.place), state == ConnectionState.Waiting(Problem.NOT_RUNNING)) { server.rpc.reconnectNow() }
        } else Opening()
    }

    @Composable
    private fun Opening(words: String = "Opening zerohead…") = Box(Modifier.fillMaxSize(), Alignment.Center) { Loading(words) }

    /** An account from before there were lists begins at a computer that is in it, and that can be this one with a zerohead that is too old. */
    @Composable
    private fun Entering(account: Account, entering: app.zerohead.mobile.account.Entering, here: Place?) {
        val now by entering.step.collectAsState()
        val busy = step
        if (busy != null) return SettingUpScreen(this, busy)
        // The computer that it waits for can be this one, also when it was updated or started somewhere else.
        val said = servers.collectAsState().value?.account?.collectAsState()?.value?.serverId
        var tried by remember(entering) { mutableStateOf<String?>(null) }
        LaunchedEffect(said, now) {
            if (said == null || now != EnterStep.NeedsComputer || tried == said) return@LaunchedEffect
            tried = said
            entering.withComputer = account.bringsComputer()
            go { account.stay { entering.begin() } }
        }
        var skipped by remember(entering) { mutableStateOf(false) }
        if (now != EnterStep.NeedsComputer || here != null || skipped || !canSetUp) return EnterScreens(account, platform, entering)
        LaunchedEffect(Unit) { lookHere() }
        val there = already
        when {
            !lookedHere -> Opening("Looking for zerohead on this computer…")
            there != null -> AlreadyScreen(this, there, entering.email) { PlainButton("Go on without it") { skipped = true } }
            else -> EnterScreens(account, platform, entering)
        }
    }

    @Composable
    private fun Inside(account: Account, member: Member, here: Place?, app: @Composable () -> Unit) {
        val now by member.state.collectAsState()
        val server by servers.collectAsState()
        val said = server?.account?.collectAsState()?.value
        val joiner = adding
        val busy = step
        var comparing by remember { mutableStateOf(false) }
        when {
            joiner != null -> AddingScreen(this, account, joiner)
            busy != null -> SettingUpScreen(this, busy)
            joining != null && said != null && said.serverId == joining && said.unclaimed -> {
                Opening("Adding this computer to your account…")
                LaunchedEffect(member, server) {
                    val expected = joining
                    go {
                        try {
                            val current = server?.look()
                            if (current != null && current.serverId == expected && current.unclaimed && servers.value === server && account.member === member) addNow()
                        } finally {
                            joining = null
                        }
                    }
                }
            }
            comparing && said != null && said.branches.isNotEmpty() -> BranchScreen(this, said, now.list) { comparing = false }
            said != null && needsAdding(said, now) -> AddThisComputerScreen(this, account, platform, said, now)
            here == null && !state.looking && !state.elsewhere -> {
                if (canSetUp) LaunchedEffect(Unit) { lookHere() }
                val there = already
                when {
                    canSetUp && !lookedHere -> Opening("Looking for zerohead on this computer…")
                    there != null -> AlreadyScreen(this, there, now.saved.email, others, setsUp = true) { PlainButton("Account and devices", icon = Lucide.Shield) { account.showing = true } }
                    else -> WhereScreen(this, account, now, others)
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                // Also after it was taken out of the account: the other list can be the right one.
                if (said != null && said.branches.isNotEmpty()) Line(
                    if (said.state == "branch") "The zerohead on this computer has two different lists of your devices. Until you choose, only devices that are in both can open it from elsewhere."
                    else "The zerohead on this computer has two different lists of your devices. In the one it goes by it is not in your account any more. If the other one is right, choose it.",
                    trouble,
                ) {
                    Button("Look at both") { comparing = true }
                }
                Box(Modifier.weight(1f)) { app() }
            }
        }
    }

    @Composable
    private fun Card(account: Account) {
        val member = account.member ?: return
        val now by member.state.collectAsState()
        val server by servers.collectAsState()
        ThisComputerCard(this, platform, now, server)
    }

    private companion object {
        const val ACCESS = "zerohead.desktop_access"
        const val UNLOCKED = "zerohead.signed_in_after_removal"
        const val LATER = "zerohead.add_computer_later"

        /** Each look starts a program. */
        val LOOKS = 10.seconds

        fun keyOf(place: String) = "zerohead.computer_of.$place"
        val Place.computerKey: String get() = keyOf(id)
    }
}
