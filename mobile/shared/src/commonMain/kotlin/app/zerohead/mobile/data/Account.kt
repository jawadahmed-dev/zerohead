package app.zerohead.mobile.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.account.AccountProblem
import app.zerohead.mobile.account.Approver
import app.zerohead.mobile.account.Channels
import app.zerohead.mobile.account.ENTERING
import app.zerohead.mobile.account.Entered
import app.zerohead.mobile.account.Entering
import app.zerohead.mobile.account.FreshCode
import app.zerohead.mobile.account.JOINING_COMPUTER
import app.zerohead.mobile.account.Joiner
import app.zerohead.mobile.account.MEMBERSHIP
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.SavedEntering
import app.zerohead.mobile.account.SavedJoin
import app.zerohead.mobile.account.SavedMembership
import app.zerohead.mobile.account.Standing
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.entering
import app.zerohead.mobile.account.forgetEntering
import app.zerohead.mobile.account.googleSignIn
import app.zerohead.mobile.account.list
import app.zerohead.mobile.account.noun
import app.zerohead.mobile.account.save
import app.zerohead.mobile.account.saved
import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectHttp
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.connect.Relay
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.keys
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Where the app is before a computer is open. */
sealed interface Stage {
    data object Starting : Stage

    /** The phone's own storage did not answer. Nothing is deleted for it. */
    data class Failed(val message: String) : Stage

    data object SignedOut : Stage

    /** Signed in, and not in the account's list of devices yet. */
    data class Entering(val entering: app.zerohead.mobile.account.Entering) : Stage

    /** In the list, with no computer open: there are several, or none yet. */
    data class Home(val member: Member) : Stage

    /** Signed in to an account from before there were lists, with a computer still to pick. */
    data class Computers(val signIn: SignIn) : Stage

    data class Open(val signIn: SignIn, val computer: ConnectComputer, val api: Computer) : Stage
}

/** Who is signed in on this device and which computer is open. Runs on the main thread. */
@Stable
class Account(
    private val platform: Platform,
    private val scope: CoroutineScope,
    /** For tests: another way to a computer than the relay, how often the other side of an approval is asked, and the clock. */
    relay: Relay? = null,
    private val pace: Duration = 2.seconds,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** A phone shows one computer and opens it from here. A window opens each of them itself, with [channel]. */
    private val opens: Boolean = true,
) {
    internal val phoneSettings get() = platform.settings

    private val http = ConnectHttp(platform)
    private val service = ConnectService(platform, http)
    private val relay = relay ?: Relay(http::relay)

    /** The account part of the service, for signing in and changing the account. */
    val connect = AccountService(http)
    private var connection: Job? = null
    private var loop: Pair<Any, Job>? = null

    /** The person signed out, or a signed order ended this device. Signing in again is neither. */
    internal var signedOut: (removed: Boolean) -> Unit = {}
    internal var signedInHere: (first: Boolean) -> Unit = {}
    internal var leaving by mutableStateOf(false)
        private set

    /** Null where the app cannot get notifications. */
    val notifications: Notifications? = platform.notifications?.let { Notifications(platform, it) { service } }

    var stage by mutableStateOf<Stage>(Stage.Starting)
        private set

    /** This device in the list of its account. Null before that, and for a phone from before. */
    var member by mutableStateOf<Member?>(null)
        private set

    /** Requests of other devices, while this one may approve them. */
    var approver by mutableStateOf<Approver?>(null)
        private set

    private var madeCode by mutableStateOf<FreshCode?>(null)

    /**
     * A recovery code that was just made. It is only here, and gone once the person went on. Null as well when it is not
     * the one of the list: whoever keeps a code that fits nothing has none.
     */
    val newCode: String? get() = madeCode?.takeIf { it.key == member?.state?.value?.list?.recoveryKey }?.words

    val codeReplaced: Boolean get() = madeCode != null && newCode == null

    fun putCodeAway() {
        madeCode = null
    }

    suspend fun makeCode() = stay { madeCode = checkNotNull(member).newRecoveryCode() }

    /** **Account and devices** over everything else. */
    var showing by mutableStateOf(false)

    /** What became of something that was tried, in words, until it is put away. */
    var notice by mutableStateOf<String?>(null)

    /** The person is looking at the request. */
    var looking by mutableStateOf(false)

    /** Whether a device that is let in brings the zerohead beside it along, in the same step. */
    var bringsComputer: () -> Boolean = { false }

    private var channels: Channels? = null

    /** Work that goes on when the screen that began it is gone, as it is once somebody has signed in. */
    suspend fun <T> stay(work: suspend () -> T): T {
        val done = CompletableDeferred<Result<T>>()
        scope.launch { done.complete(runCatching { work() }) }
        return done.await().getOrThrow()
    }

    /** Goes on asking [about] something until it is over, behind whatever is on the screen. */
    fun goOn(about: Any, work: suspend () -> Unit) {
        val now = loop
        if (now?.first === about && now.second.isActive) return
        now?.second?.cancel()
        loop = about to scope.launch { work() }
    }

    suspend fun start() {
        stage = Stage.Starting
        try {
            val membership = platform.saved<SavedMembership>(MEMBERSHIP)
            val entering = platform.saved<SavedEntering>(ENTERING)
            val saved = platform.saved<SignIn>(SIGN_IN)
            when {
                // Signing in again, and the keys of the time before are still there.
                membership != null && entering != null && entering.spare != membership.spare -> enter(entering)
                membership != null -> {
                    if (entering != null) {
                        // It was let in, and the app was closed before it had tidied up.
                        platform.save<SavedEntering>(ENTERING, null)
                        platform.keys(!membership.spare).delete()
                    }
                    join(Member(platform, connect, membership, membership.list(), now))
                    goHome(membership.computerId)
                }
                entering != null -> enter(entering)
                saved == null -> stage = Stage.SignedOut
                saved.computer != null && saved.device != null && (saved.paired || saved.isKnown()) -> show(saved)
                else -> stage = Stage.Computers(saved)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            stage = Stage.Failed("This ${platform.noun}’s secure storage could not be read. Unlock it and try again.")
        }
    }

    // Signing in

    suspend fun signUp(email: String, password: String) = stay { signedIn(connect.signUp(email, password)) }

    suspend fun signIn(email: String, password: String) = stay { signedIn(connect.signIn(email, password)) }

    /** False when the person closed the page. */
    suspend fun signInWithGoogle(): Boolean = stay {
        googleSignIn(connect, checkNotNull(platform.browser))?.let { signedIn(it) } != null
    }

    /** Goes on with what was begun here before, when nobody knows yet what came of it. */
    private suspend fun signedIn(session: AccountSession) {
        val before = platform.saved<SavedEntering>(ENTERING)?.takeIf { it.unfinished }
        if (before != null && !before.session.email.equals(session.email, ignoreCase = true)) {
            val _ = runCatching { connect.signOut(session) }
            throw AccountProblem("Signing in as ${before.session.email} is not finished on this ${platform.noun}. Sign in with that account, or give it up first.")
        }
        renewOld(session)
        enter(before?.copy(session = session) ?: platform.entering(session))
    }

    /**
     * What this phone had before there were lists goes on with the newest session of the same person, because
     * the one it had may be over (PROTOCOL.md §18.1). It is still the same device there and at its computer.
     */
    private suspend fun renewOld(session: AccountSession) {
        val old = platform.saved<SignIn>(SIGN_IN)?.takeIf { it.email.equals(session.email, ignoreCase = true) && it.token != session.token } ?: return
        save(old.copy(token = session.token))
        val _ = runCatching { service.signOut(old.token) }
    }

    /** The email of a sign-in that was begun here and has no end yet. */
    suspend fun unfinished(): String? = platform.saved<SavedEntering>(ENTERING)?.takeIf { it.unfinished }?.session?.email

    /** The session ran out while something was on its way. It goes on when the same person signs in again. */
    fun signInToGoOn() {
        loop?.second?.cancel()
        stage = Stage.SignedOut
    }

    /** The person gives it up, with the keys it had. */
    suspend fun giveUpUnfinished() = stay { platform.forgetEntering() }

    /** Signs in once more, for a change of the account. Null when the person closed Google's page. */
    suspend fun confirmWithGoogle(): AccountSession? = googleSignIn(connect, checkNotNull(platform.browser))

    /**
     * A phone that is signed in the old way gets into the list. What it has works until then. One that
     * was paired with a code has no account here, so it signs in first.
     */
    suspend fun joinTheList() = stay {
        val old = platform.saved<SignIn>(SIGN_IN)
        close()
        if (old?.email != null) enter(platform.entering(AccountSession(old.token, old.email)))
        else stage = Stage.SignedOut
    }

    /** Who used this device last, for the page that asks to sign in. */
    suspend fun knownEmail(): String? = unfinished() ?: platform.saved<SavedMembership>(MEMBERSHIP)?.email ?: platform.saved<SignIn>(SIGN_IN)?.email

    /** Whether there is an older sign-in to go back to. */
    suspend fun hasOld(): Boolean = member == null && (platform.saved<SignIn>(SIGN_IN) != null || platform.saved<SavedMembership>(MEMBERSHIP) != null)

    /**
     * The service does not take this device any more, or the session of one from before there were lists. The
     * person signs in once more, and until this device is in again everything it had stays, so there is a way
     * back. Only a signed order ends that.
     */
    suspend fun signInAgain() = stay {
        val gone = member?.state?.value?.run { standing == Standing.REMOVED || standing == Standing.CLOSED } == true
        if (gone) return@stay forgetMember(removed = member?.state?.value?.standing == Standing.REMOVED)
        close()
        forgetScreens()
        stage = Stage.SignedOut
    }

    /** Stops signing in. A phone with an older sign-in goes back to it. */
    suspend fun stopEntering() = stay {
        val entering = (stage as? Stage.Entering)?.entering
        val old = platform.saved<SignIn>(SIGN_IN)
        // The session of an older sign-in is still needed.
        val keep = old != null && old.token == platform.saved<SavedEntering>(ENTERING)?.session?.token
        if (entering != null && !entering.leave(keep)) {
            notice = "This ${platform.noun} was let in before that could be stopped. To take it out again, sign it out under Account and devices."
            return@stay
        }
        // Only now, because what could not be stopped goes on.
        loop?.second?.cancel()
        putCodeAway()
        start()
    }

    private suspend fun enter(saved: SavedEntering) {
        platform.save(ENTERING, saved)
        val entering = Entering(platform, connect, pace, now, saved, if (opens) ::old else null, ::sessionOver, ::entered)
        entering.withComputer = bringsComputer()
        stage = Stage.Entering(entering)
        entering.begin()
    }

    /** Signed out before this device was let in, for example with **This was not me** on another one. */
    private suspend fun sessionOver() {
        platform.forgetEntering()
        notice = "You were signed out before this device was approved. If you did not do that, sign in and change your password."
        start()
    }

    /**
     * An account without a list and with computers. The service could say that of any account and show any
     * computer, so a phone goes back only to the one that it had open before there were lists, with the key it
     * kept then. Nothing new is opened this way.
     */
    private suspend fun old(session: AccountSession): Boolean {
        val before = platform.saved<SignIn>(SIGN_IN) ?: return false
        if (!before.isKnown() || before.email?.equals(session.email, ignoreCase = true) == false) return false
        platform.forgetEntering()
        notice = "Your account has no list of devices yet. Sign in with zerohead on your computer first. Until then everything here works as before."
        start()
        return true
    }

    /** This phone had the computer open before, and has its key. */
    private suspend fun SignIn.isKnown() = device != null && computer != null && knows(computer)

    private suspend fun knows(computer: ConnectComputer) = platform.secrets.get(ConnectService.PIN_PREFIX + computer.id) != null

    private suspend fun entered(entered: Entered) {
        forgetOld()
        notice = listOfNotNull(
            entered.met.takeIf { it.isNotEmpty() }?.let { "While you were getting back in, a device that you lost let in ${it.joinToString(" and ")}." + if (entered.left) "" else " That was taken out of your account again." },
            "Not everything that you ticked as lost could be taken out of your account. Open Account and devices and remove it there.".takeIf { entered.left },
        ).joinToString(" ").ifEmpty { null }
        madeCode = entered.code
        join(entered.member)
        signedInHere(entered.first)
        goHome(null)
        val _ = runCatching { notifications?.carryOver(entered.member.signIn()) }
    }

    /** What this phone had before is worth nothing any more once it is in the list. */
    private suspend fun forgetOld() {
        val old = platform.saved<SignIn>(SIGN_IN) ?: return
        val _ = runCatching {
            service.removeDevice(old)
            if (!old.paired) service.signOut(old.token)
        }
        platform.secrets.set(SIGN_IN, null)
        old.computer?.let { platform.secrets.set(ConnectService.PIN_PREFIX + it.id, null) }
        platform.deviceKeys.delete()
    }

    private fun join(member: Member) {
        this.member = member
        channels = Channels(platform, member, relay)
        approver = Approver(member, pace, scope)
        member.onRemoval = ::tellComputers
        scope.launch { attachBeside(member) }
    }

    /** The zerohead beside this app hears that it is in the account, now or the next time it answers. */
    private suspend fun attachBeside(member: Member) = try {
        member.dropUnsigned()
        platform.beside?.let { member.attach(it) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // It is asked again in a minute.
    }

    // The device in its account

    /** Asks whether anything changed, now and every minute. For as long as the app is on the screen. */
    suspend fun watch(member: Member) {
        while (true) {
            try {
                look(member)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // An outage changes nothing.
            }
            delay(60.seconds)
        }
    }

    suspend fun look(member: Member) {
        attachBeside(member)
        lookForNews(member)
    }

    /** What changed at the service: the list, or a device that asks to be let in. */
    private suspend fun lookForNews(member: Member) {
        val changes = try {
            connect.changes(member.credential)
        } catch (error: ServiceError) {
            // Signed out, or deleted. The list says which.
            if (error.status == 401 || error.status == 410) member.sync()
            throw error
        }
        val held = member.state.value
        if (changes.head?.let(held.list::knows) == false || changes.restart != (held.restart != null) || changes.deletion != (held.deletion != null) || held.saved.sent != null) member.sync()
        val approver = approver ?: return
        if (changes.approval != null || approver.state.value?.step == RequestStep.ASKED) approver.check()
        if (approver.state.value?.step == RequestStep.OPENED) follow(approver)
    }

    /** The person looks at the request. From here on it goes on by itself, also behind another screen. */
    suspend fun openRequest() {
        val approver = approver ?: return
        approver.open()
        follow(approver)
    }

    private fun follow(approver: Approver) = goOn(approver) { approver.run() }

    /** A removal counts at a computer as soon as it knows of it, so every one that can be reached is told. */
    private fun tellComputers() {
        val open = (stage as? Stage.Open)?.computer?.id
        scope.launch { channels?.tellAll(open) }
    }

    /** Takes away a device from before there was a list. Only a session can do that. */
    suspend fun removeOldDevice(session: AccountSession, deviceId: String) {
        connect.removeDevice(session, deviceId)
        member?.refresh()
    }

    /**
     * Adds the zerohead on this computer to the account. Null when it is done, and otherwise what waits for a
     * trusted device. [accepted]: the person said here that this account may use what was used with another one.
     */
    suspend fun addThisComputer(accepted: Boolean = false): Joiner? {
        val member = checkNotNull(member)
        val beside = checkNotNull(platform.beside)
        if (member.state.value.mayApprove) {
            member.addComputer(beside, accepted)
            return null
        }
        val record = checkNotNull(member.state.value.self).record
        return Joiner(platform, connect, member.credential, record, own = member.state.value.list, withComputer = true, pace, now, platform.saved<SavedJoin>(JOINING_COMPUTER), { platform.save(JOINING_COMPUTER, it) }, accepted) { joined ->
            member.take(joined.entries)
            check(member.state.value.list.knows(joined.list.head))
            joined.computer?.let { member.attachLater(it.copy(accepted = accepted)) }
            platform.save<SavedJoin>(JOINING_COMPUTER, null)
            attachBeside(member)
        }
    }

    /**
     * Signs this device out of its account and forgets its keys. When the service cannot be told,
     * nothing is forgotten, unless [anyway].
     */
    private suspend fun leaving(work: suspend (Member) -> Unit) = stay {
        val member = member ?: return@stay
        if (leaving) return@stay
        leaving = true
        try {
            work(member)
        } finally {
            leaving = false
        }
    }

    suspend fun signOut(stopAgents: Boolean = true, anyway: Boolean = false) = leaving { member ->
        if (member.state.value.standing == Standing.REMOVED) return@leaving forgetMember(removed = true)
        val runsAgents = member.state.value.mine.isNotEmpty()
        try {
            if (member.state.value.standing == Standing.IN) member.leave(stopAgents)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!anyway) throw error
        }
        if (runsAgents) tellBeside(stopAgents)
        forgetMember()
    }

    /** One that does not answer reads the same in the list. */
    private suspend fun tellBeside(stopAgents: Boolean) = try {
        platform.beside?.detach(stopAgents)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    suspend fun deleteAccount(session: AccountSession, stopAgents: Boolean) = leaving { member ->
        val runsAgents = member.state.value.mine.isNotEmpty()
        member.deleteAccount(session, stopAgents)
        if (runsAgents) tellBeside(stopAgents)
        forgetMember()
        notice = "Your account is deleted. Everything on your computers is still there."
    }

    /** Puts away a sign-in that is over. Everything on the computers stays. */
    suspend fun forgetMember(removed: Boolean = false) {
        // Remember a removal before erasing the membership which proves it, even across a restart.
        signedOut(removed)
        close()
        notice = null
        loop?.second?.cancel()
        notifications?.forget()
        KnownCompanies.forget(platform.settings)
        platform.secrets.clear()
        platform.keys(spare = false).delete()
        platform.keys(spare = true).delete()
        forgetScreens()
        stage = Stage.SignedOut
    }

    private fun forgetScreens() {
        member = null
        approver = null
        channels = null
        putCodeAway()
        showing = false
        looking = false
    }

    /** Opens [computerId], or the only one there is, or the list of them. */
    private suspend fun goHome(computerId: String?) {
        val member = checkNotNull(member)
        if (!opens) {
            stage = Stage.Home(member)
            return
        }
        val hosts = member.state.value.list.hosts
        // A pressed notification started the app, and is from another one than was open last.
        val computerId = platform.notifications?.pressed?.value?.computer?.takeIf { id -> hosts.any { it.record.computerId == id } } ?: computerId
        val id = hosts.firstOrNull { it.record.computerId == computerId }?.record?.computerId ?: hosts.singleOrNull()?.record?.computerId
        if (id != null && member.state.value.standing != Standing.REMOVED && member.state.value.standing != Standing.CLOSED) openComputer(id) else stage = Stage.Home(member)
    }

    suspend fun openComputer(computerId: String) = stay {
        val member = checkNotNull(member)
        val channels = checkNotNull(channels)
        member.remember(computerId)
        val signIn = member.signIn(computerId)
        show(signIn) { channels.open(computerId) }
    }

    internal val wanted = WantedCompany()

    /** Opens another computer from the switcher, at one of its companies when that was pressed. The button is gone before it is open. */
    internal fun switchTo(computerId: String, company: String?) = leaveFor {
        wanted.of(computerId, company)
        openComputer(computerId)
    }

    internal fun chooseAnother() = leaveFor { leaveComputer() }

    private fun leaveFor(work: suspend () -> Unit) {
        // What waited for this computer does not wait for the next one.
        platform.notifications?.pressed?.value = null
        scope.launch {
            try {
                work()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                wanted.at = null
                notice = error.accountTrouble()
            }
        }
    }

    /** Opens the computer that a pressed notification is from. Only that one has what it is about. */
    internal suspend fun openSender(computerId: String) {
        val member = member ?: return
        when {
            (stage as? Stage.Open)?.computer?.id == computerId -> Unit
            member.state.value.list.host(computerId) != null -> openComputer(computerId)
            else -> {
                platform.notifications?.pressed?.value = null
                if (notice == null) notice = "That notification is from a computer that is no longer in your account."
            }
        }
    }

    /**
     * Gives the other computers that send here a secret of their own, so that their notifications say who
     * they are from. One that cannot be reached is asked again the next time.
     */
    internal suspend fun sealApart() {
        val notifications = notifications ?: return
        val member = member ?: return
        val channels = channels ?: return
        for (id in notifications.sharing()) {
            if (id == (stage as? Stage.Open)?.computer?.id || member.state.value.list.host(id) == null) continue
            coroutineScope {
                val rpc = RpcClient { channels.open(id) }
                val running = rpc.start(this)
                try {
                    // Asked first, because `repeat` keeps everybody else waiting.
                    val state = withTimeoutOrNull(20.seconds) { rpc.state.first { it is ConnectionState.Connected || it is ConnectionState.Blocked } }
                    if (state is ConnectionState.Connected) notifications.repeat(member.signIn(id), Computer(rpc))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                } finally {
                    running.cancel()
                }
            }
        }
    }

    /** A connection to a computer of the account, for a window that shows it. */
    suspend fun channel(computerId: String): MessageChannel = checkNotNull(channels).open(computerId)

    private var following: Job? = null

    /** The computer behind [rpc] and this device tell each other what is new in the list (PROTOCOL.md §17.6), for as long as this runs. */
    suspend fun followList(rpc: RpcClient) {
        val member = member ?: return
        coroutineScope {
            suspend fun read() {
                val answer = rpc.call("trust.entries", buildJsonObject { put("after", member.state.value.list.size - 1) }, changes = false) as? JsonObject
                val entries = (answer?.get("entries") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                if (entries.isNotEmpty()) member.take(entries)
            }
            suspend fun quietly(work: suspend () -> Unit) = try {
                work()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The next event, the next connection or the service says it again.
            }
            val known = { (rpc.state.value as? ConnectionState.Connected)?.server?.let { it.apiLevel >= Levels.ACCOUNT_API_LEVEL } == true }
            launch { rpc.state.collect { if (known()) quietly(::read) } }
            launch {
                rpc.events.collect {
                    if (it.name != "account.changed" || !known()) return@collect
                    quietly { member.sync(); read() }
                    // Somebody at another device may be waiting for this one, so not only at the next minute.
                    quietly { lookForNews(member) }
                }
            }
            launch {
                // The computer knew the newest entry when the channel opened, so from there on it is told each new one.
                var told = member.state.value.list.size
                member.state.map { it.list.head }.distinctUntilChanged().drop(1).collect {
                    if (known()) quietly {
                        val entries = member.state.value.saved.entries
                        try {
                            rpc.call("trust.follow", buildJsonObject { putJsonArray("entries") { entries.drop(told).forEach { add(it) } } }, changes = false)
                        } catch (error: ApiError) {
                            // A computer without a list says no too, and that is no second one.
                            if (error.code == "conflict" && error.message == "branch") member.sawBranch()
                            throw error
                        }
                        told = entries.size
                    }
                }
            }
        }
    }

    // From before there were lists

    suspend fun computers(signIn: SignIn): List<ConnectComputer> = service.computers(signIn.token)

    suspend fun open(signIn: SignIn, computer: ConnectComputer) {
        // One that this phone never opened is only the service's word. It needs the list.
        if (signIn.email != null && !knows(computer)) return enter(platform.entering(AccountSession(signIn.token, signIn.email)))
        val device = signIn.device ?: try {
            service.registerDevice(signIn.token)
        } catch (error: ServiceError) {
            // The account got its list since.
            if (error.code != "approval_needed" || signIn.email == null) throw error
            return enter(platform.entering(AccountSession(signIn.token, signIn.email)))
        }
        val ready = signIn.copy(device = device, computer = computer)
        save(ready)
        show(ready)
    }

    /** Back to the list of computers. A phone paired with a code has only its one. */
    suspend fun leaveComputer() {
        // What waited for this computer does not wait for the next one.
        platform.notifications?.pressed?.value = null
        member?.let {
            close()
            it.remember(null)
            stage = Stage.Home(it)
            return
        }
        val signIn = (stage as? Stage.Open)?.signIn ?: return
        if (signIn.paired) return
        close()
        // Asked for again when the next one opens, in case this phone was removed at the service.
        val left = signIn.copy(computer = null, device = null)
        save(left)
        stage = Stage.Computers(left)
    }

    /**
     * Signs out and removes this phone at the service, with its key and every remembered computer.
     * When the service cannot be told, nothing is forgotten, unless [anyway].
     */
    suspend fun forget(anyway: Boolean = false) {
        if (member != null) return signOut(anyway = anyway)
        val signIn = when (val now = stage) {
            is Stage.Open -> now.signIn
            is Stage.Computers -> now.signIn
            else -> return
        }
        try {
            service.removeDevice(signIn)
            if (!signIn.paired) {
                try {
                    service.signOut(signIn.token)
                } catch (error: ServiceError) {
                    if (error.status != 401) throw error
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!anyway) throw error
        }
        close()
        notifications?.forget()
        KnownCompanies.forget(platform.settings)
        platform.secrets.clear()
        platform.deviceKeys.delete()
        stage = Stage.SignedOut
    }

    private fun show(signIn: SignIn) = show(signIn) { service.openChannel(signIn, checkNotNull(signIn.computer).id) }

    private fun show(signIn: SignIn, open: suspend () -> MessageChannel) {
        close()
        val computer = checkNotNull(signIn.computer)
        val rpc = RpcClient(open = open)
        connection = rpc.start(scope)
        following = scope.launch { followList(rpc) }
        stage = Stage.Open(signIn, computer, Computer(rpc))
    }

    private fun close() {
        connection?.cancel()
        connection = null
        following?.cancel()
        following = null
    }

    private suspend fun save(signIn: SignIn) = platform.secrets.set(SIGN_IN, WireJson.encodeToString(signIn))

    internal companion object {
        const val SIGN_IN = "sign-in"
    }
}

/** What went wrong at the service. */
fun Throwable.accountWords(): String = when ((this as? ServiceError)?.code) {
    else -> accountTrouble()
}
