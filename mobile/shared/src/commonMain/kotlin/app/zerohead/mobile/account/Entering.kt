package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ListPage
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.Waiting
import app.zerohead.mobile.connect.newCredential
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.FirstEntry
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.platform.keys
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.payload
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.recoveryKey
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.signPayloads
import app.zerohead.mobile.trust.toHex
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where somebody is who has signed in and is not in the list yet. */
sealed interface EnterStep {
    data object Checking : EnterStep

    /** The service could not be asked. [signIn]: only another sign-in goes on, with what was begun here. */
    data class Failed(val words: String, val signIn: Boolean = false) : EnterStep
    data class ConfirmEmail(val email: String) : EnterStep

    /**
     * This device needs a key that asks the person, in the way of [with]. Shown before one is made where that
     * asks something itself, and with [words] when the person said no or the device cannot ask yet.
     */
    data class Protect(val with: Confirmation, val words: String?) : EnterStep

    /** The account has a list. Somebody in it has to let this device in. */
    data class Approve(val joiner: Joiner) : EnterStep

    /** From before there were lists, and only a computer of it may begin one, or a week of waiting (§18.3, §18.6). */
    data object NeedsComputer : EnterStep

    /**
     * Before the first list of an older account, on one of its computers: these are linked to it already. The
     * person says that they know them all, or removes one.
     */
    data class KnownComputers(val computers: List<ConnectComputer>) : EnterStep

    /** The list begins again at [at], unless one of the old devices stops it. */
    data class Restarting(val at: Long) : EnterStep

    /** It was stopped, here or on another device. */
    data object Stopped : EnterStep
}

/** What this device became. [code] is the recovery code to show, once. */
internal class Entered(
    val member: Member,
    val code: FreshCode?,
    /** Something the person ticked as lost could not be taken out afterwards. */
    val left: Boolean = false,
    /** What a lost device let in meanwhile. It was taken out as well. */
    val met: Set<String> = emptySet(),
    /** This app made the first entry, without a computer from before. */
    val first: Boolean = false,
)

/**
 * From a sign-in to a device in the list (PROTOCOL.md §18.3, §18.5 and §18.6): the first device begins
 * the list, another one is approved, and one with the recovery code lets itself in.
 */
class Entering internal constructor(
    private val platform: Platform,
    private val service: AccountService,
    private val pace: Duration,
    private val now: () -> Long,
    private var saved: SavedEntering,
    /**
     * An account without a list and with computers. True when this device had one of them open before there
     * were lists and went back to it. Null for an app that knows no other way than a list.
     */
    private val onOld: (suspend (AccountSession) -> Boolean)?,
    /** The session is over before anything came of it. */
    private val onOut: suspend () -> Unit,
    private val onEntered: suspend (Entered) -> Unit,
) {
    private val session get() = saved.session

    /** The recovery codes that were made here, by their public half. One is only shown for the list that it fits. */
    private val codes = mutableMapOf<Hex, FreshCode>()

    /** The keys of this device, made once and used for the one thing that lets it in. */
    private var fresh: FreshDevice? = null
    private var agreed = false
    private var knows = false
    private var isIn = false

    /** The list that the person chooses from, as it was put on the screen. */
    private var shownList: TrustList? = null
    private val mine get() = platform.keys(saved.spare)

    /** Looking after a new list that waits, and stopping it, do not cross. */
    private val turn = Mutex()

    /** A desktop that also runs a zerohead offers both in one step. One that is in the list already always joins. */
    var withComputer = false
    private val _step = MutableStateFlow<EnterStep>(EnterStep.Checking)
    val step: StateFlow<EnterStep> = _step.asStateFlow()
    val email: String get() = session.email

    /** Finds out what this account needs, and goes on by itself as far as it can. */
    suspend fun begin() {
        _step.value = EnterStep.Checking
        try {
            next()
        } catch (error: CancellationException) {
            throw error
        } catch (error: SigningRefused) {
            agreed = false
            _step.value = EnterStep.Protect(confirmation() ?: return, error.message)
        } catch (error: Exception) {
            if ((error as? ServiceError)?.status == 401 && !saved.unfinished) onOut() else failed(error)
        }
    }

    private fun failed(error: Exception) {
        _step.value = EnterStep.Failed(error.accountTrouble(), signIn = (error as? ServiceError)?.status == 401 && saved.unfinished)
    }

    // On a desktop even finding out how to ask starts the helper. This can fail inside
    // the refusal handler above, or during recovery and restart outside begin().
    private suspend fun confirmation(): Confirmation? = try {
        mine.sign.asks()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        agreed = false
        failed(error)
        null
    }

    /** The person read what the key is for, so it is made now. */
    suspend fun protect() {
        agreed = true
        begin()
    }

    /**
     * The keys of this device. Null when the page that says so comes first. Throws [SigningRefused] and
     * leaves none when the person says no.
     */
    private suspend fun keys(why: String): FreshDevice? {
        fresh?.let { return it }
        // What was refused can only go out again with its own key, so that one is kept for as long as nobody was shown it.
        if (saved.refused.any { it.keyId != saved.offered }) keyHere(why)?.let { key ->
            val id = keyId(key.publicKey)
            val refused = saved.refused.lastOrNull { it.keyId == id && id != saved.offered } ?: return@let
            return FreshDevice((readEntry(refused.entries.first().fromBase64Url()).entry.body as Body.Recover).device, key).also { fresh = it }
        }
        return if (mayMakeKeys()) platform.freshDevice(why, saved.spare).also { fresh = it } else null
    }

    /** The key of this device. Null when there is none, or none that can ever be used again: then it gets another one. */
    private suspend fun keyHere(why: String): SigningKey? = try {
        mine.sign.load(why)
    } catch (error: SigningRefused) {
        if (error.reason != SigningRefused.Reason.GONE) throw error
        null
    }

    private class FirstList(val signed: FirstEntry, val code: FreshCode)

    /** The first entry of a list, signed with new keys, and its recovery code. Null when the page that says so comes first. */
    private suspend fun first(why: String, accountId: String): FirstList? {
        if (!mayMakeKeys()) return null
        fresh = null
        mine.agree.delete()
        val device = DeviceRecord("", mine.agree.loadOrCreate().publicKey.toHex(), recordName(platform.deviceName), platform.system)
        var made: FreshCode? = null
        val signed = mine.sign.createFirst(why, now(), Body.Start(accountId, service.address, device, "")) { firstDevice -> freshCode(accountId, firstDevice).also { made = it }.key }
        val code = checkNotNull(made)
        check(TrustList.start(signed.entry).recoveryKey == code.key)
        return FirstList(signed, code)
    }

    private suspend fun mayMakeKeys(): Boolean {
        // What an earlier try left would say how the old key asks.
        mine.sign.delete()
        val with = confirmation() ?: return false
        if (with != Confirmation.SCREEN_LOCK && !agreed) {
            _step.value = EnterStep.Protect(with, null)
            return false
        }
        return true
    }

    private suspend fun next() {
        saved.begun?.let { return goOn(it) }
        saved.join?.let { return approve(it) }
        val page: ListPage? = try {
            service.list(session.token)
        } catch (error: ServiceError) {
            // A service from before there were lists.
            if (error.status != 404) throw error
            null
        }
        // What was signed with the recovery code was signed for a list.
        if (page?.list == null && (saved.refused.isNotEmpty() || platform.saved<SavedMembership>(MEMBERSHIP)?.let { if (page == null) it.email.equals(email, ignoreCase = true) else it.accountId == page.accountId } == true)) {
            throw AccountProblem("zerohead Connect says that your account has no list of devices, but this ${platform.noun} knows one. So nothing was changed here. Try again later, and approve nothing until you know why.")
        }
        val computers = if (page?.list == null) service.computers(session.token) else emptyList()
        val proof = if (page != null && computers.isNotEmpty()) platform.beside?.linkCredential(service.address) else null
        if (page == null || (page.list == null && computers.isNotEmpty() && proof == null)) {
            if (onOld?.invoke(session) == true) return
            _step.value = if (page == null) EnterStep.Failed("This zerohead Connect is too old for this app.") else EnterStep.NeedsComputer
            return
        }
        if (!service.me(session.token).user.emailConfirmed && service.options().emailCodes) {
            _step.value = EnterStep.ConfirmEmail(email)
            return
        }
        if (page.list != null) {
            // Refused, and in the list all the same.
            tookAfterAll()?.let { return goOn(it) }
            return approve(null)
        }
        if (computers.isNotEmpty() && !knows) {
            _step.value = EnterStep.KnownComputers(computers)
            return
        }
        start(page.accountId, proof)
    }

    private suspend fun tookAfterAll(): Begun? {
        if (saved.refused.isEmpty()) return null
        val key = keyHere("Get back into your account")?.let { keyId(it.publicKey) } ?: return null
        return saved.refused.firstOrNull { it.keyId == key && known(it) }
    }

    /** The person knows every computer that is linked. */
    suspend fun knowComputers() {
        knows = true
        begin()
    }

    /** Only before there is a list. Afterwards it takes an entry. */
    suspend fun removeComputer(id: String) {
        service.discardComputer(session.token, id)
        begin()
    }

    suspend fun sendEmailCode() = service.sendEmailCode(session)

    suspend fun confirmEmail(code: String) {
        service.confirmEmail(session, code)
        begin()
    }

    // The first device

    private suspend fun start(accountId: String, proof: String?) {
        val first = first("Make this ${platform.noun} your first device", accountId) ?: return
        codes[first.code.key] = first.code
        goOn(Begun(Begun.Kind.START, listOf(first.signed.entry.toBase64Url()), newCredential(), keyId(first.signed.publicKey), first.code.key, proof = proof))
    }

    // Another device

    private suspend fun approve(join: SavedJoin?) {
        // One that was pressed already has its keys, and another number is never made for it.
        val device = if (join != null) checkNotNull(Offer.parse(join.offer.fromBase64Url()).device) else (keys("Let this ${platform.noun} into your account") ?: return).record
        val joiner = Joiner(platform, service, session.token, device, own = null, withComputer, pace, now, join, { hold(saved.copy(join = it)) }, onAnswer = { hold(saved.copy(offered = keyId(device.signKey.fromHex()))) }) { joined ->
            enter(joined.list, joined.entries, joined.accountId, joined.keyId, checkNotNull(joined.credential), null, attach = joined.computer)
        }
        _step.value = EnterStep.Approve(joiner)
    }

    /** Asks once more, from the beginning. Keys that were shown to anybody are not offered again. */
    suspend fun askAgain() {
        if ((_step.value as? EnterStep.Approve)?.joiner?.spent == true) fresh = null
        hold(saved.copy(join = null))
        begin()
    }

    // With the recovery code

    /**
     * The list of the account, when [typed] is its code. It is shown before anything is decided. A list that
     * the service began itself is sound too, and it can have the person's public recovery key in it. The code
     * does not fit it, because the device that began it is mixed into the key (PROTOCOL.md §17.4). So nothing
     * of the list is shown or used before this comparison.
     */
    suspend fun checkCode(typed: String): TrustList = listFor(typed).also { shownList = it }

    private suspend fun listFor(typed: String): TrustList {
        val list = soundList(service, session.token).list
        val key = recoveryKey(typed, list.accountId, list.firstDevice) ?: throw AccountProblem("A recovery code has 30 letters and digits. Check what you typed.")
        if (key.publicKey.toHex() != list.recoveryKey) throw AccountProblem("That is not the recovery code of this account, or a newer one was made since.")
        return list
    }

    /**
     * Lets this device in with the code, in place of [lost], and takes their computers with it unless they
     * are still there. The code stops working and there is a new one. It is done on the list that the person saw
     * ([checkCode]), and throws [ListChanged] when there is another one by now: whoever has a lost device can let
     * others in with it meanwhile. Throws [TakesMore] when a try before this one goes out again and does something else.
     */
    suspend fun recover(typed: String, lost: Set<Hex>, stopAgents: Boolean, withComputers: Boolean = true) {
        // One is on its way already, and another one for the same place is never signed.
        if (saved.begun != null) return begin()
        if (stopAsking()) return
        val seen = shownList ?: checkCode(typed)
        suspend fun sameList(): TrustList {
            val list = listFor(typed)
            if (list.head == seen.head) return list
            shownList = list
            throw ListChanged(list)
        }
        // What was refused is still good at its place, so nothing else is signed for it before each of them is refused again.
        if (saved.refused.isNotEmpty()) {
            val key = keyHere("Get back into your account")?.let { keyId(it.publicKey) }
            val head = sameList().head
            val again = saved.refused.filter { it.keyId == key && readEntry(it.entries.first().fromBase64Url()).entry.previous == head }
                .map { it to it.takesMore(seen, lost, withComputers, stopAgents) }.sortedBy { (_, more) -> more != null }
            for ((last, more) in again) {
                if (more != null) throw more
                // The signed entries can move a lost app's computer to this app.
                val kept = last.entries.mapNotNull { (readEntry(it.fromBase64Url()).entry.body as? Body.Host)?.host?.computerId }
                val theirs = seen.hosts.filter { withComputers && it.record.app in lost }.map { it.record.computerId } - kept.toSet()
                try {
                    return sent { goOn(last.copy(devices = lost.toList(), computers = theirs, stopAgents = stopAgents)) }
                } catch (error: ServiceError) {
                    if (!error.definite) throw error
                }
            }
        }
        var tries = 0
        while (true) {
            val list = sameList()
            val key = checkNotNull(recoveryKey(typed, list.accountId, list.firstDevice))
            val made = freshCode(list.accountId, list.firstDevice)
            val mine = keys("Get back into your account") ?: return
            val self = keyId(mine.key.publicKey)
            var planned = list
            val payloads = mutableListOf<ByteArray>()
            suspend fun plan(signer: Hex, body: Body) {
                val entry = planned.next(signer, now(), body)
                planned = planned.propose(entry)
                payloads += entry.payload()
            }
            plan(keyId(key.publicKey), Body.Recover(mine.record, lost.filter { list.device(it) != null }, made.key))
            // The zerohead beside this app may be one that a lost app had.
            val beside = runCatching { platform.beside?.offer(service.address, self) }.getOrNull()?.let { joined(list, it) }?.takeIf { it.app == null || planned.device(it.app) == null }
            if (beside != null) plan(self, Body.Host(beside.copy(app = self)))
            val going = list.hosts.map { it.record }.filter { withComputers && it.app in lost && it.computerId != beside?.computerId }.map { it.computerId }
            val now = going.take(MOST - payloads.size)
            for (computer in now) plan(self, Body.RemoveHost(computer, stopAgents))
            val credential = newCredential()
            try {
                service.check(session.token, "recover", payloads, credential = credential)
                val signed = key.signPayloads(payloads.take(1)) + if (payloads.size > 1) mine.key.signPayloads(payloads.drop(1)) else emptyList()
                check(signed.fold(list) { held, entry -> held.add(entry) }.head == planned.head)
                codes[made.key] = made
                return sent { goOn(Begun(Begun.Kind.RECOVER, signed.asText(), credential, self, made.key, going - now.toSet(), stopAgents)) }
            } catch (error: ServiceError) {
                if (error.code != "list_moved" || ++tries == 4) throw error
            }
        }
    }

    /** What these entries take away of [seen] beyond what the person chose now. */
    private suspend fun Begun.takesMore(seen: TrustList, lost: Set<Hex>, withComputers: Boolean, stopAgents: Boolean): TakesMore? {
        val bodies = entries.map { readEntry(it.fromBase64Url()).entry.body }
        val devices = bodies.filterIsInstance<Body.Recover>().flatMap { it.removes }.toSet() - lost
        val hosts = bodies.filterIsInstance<Body.RemoveHost>()
        val computers = !withComputers && hosts.isNotEmpty()
        val stops = !stopAgents && hosts.any { it.stopAgents }
        // Nobody can say it to them once they are out of the list.
        val leaves = stopAgents && !computers && hosts.any { !it.stopAgents }
        if (devices.isEmpty() && !computers && !stops && !leaves) return null
        val what = devices.mapNotNull { seen.device(it)?.record?.name?.let(::shown) } + listOfNotNull("their computers".takeIf { computers })
        return TakesMore(
            devices, computers, stops, leaves,
            "Your last try was signed already, and zerohead Connect can still use it. So it goes out again first, and it " +
                listOfNotNull(what.takeIf { it.isNotEmpty() }?.let { "takes ${it.joinToString(" and ")} out of your account" }, "stops the agents there".takeIf { stops }, "leaves the agents on the lost computers at work".takeIf { leaves }).joinToString(" and ") +
                ". What is ticked above shows that now. If you agree, press the button once more." + (if (devices.isEmpty()) "" else " If you have the device again, approve this ${platform.noun} on it instead.") +
                if (leaves) " To stop those agents, remove zerohead on that computer, or switch it off." else "",
        )
    }

    /** What was sent and has no answer goes on from the page that says so, with the same bytes. */
    private suspend fun sent(work: suspend () -> Unit) = try {
        work()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        if (saved.begun == null) throw error
        failed(error)
    }

    // Again from the beginning

    suspend fun sendRestartCode() = service.sendCode(session, "restart")

    /** A new and empty list. It begins at once, or later when a device of the old one was there lately. */
    suspend fun restart(emailCode: String) {
        if (saved.begun != null) return begin()
        if (stopAsking()) return
        val accountId = service.list(session.token).accountId
        val first = first("Start your list of devices again", accountId) ?: return
        codes[first.code.key] = first.code
        sent { goOn(Begun(Begun.Kind.RESTART, listOf(first.signed.entry.toBase64Url()), newCredential(), keyId(first.signed.publicKey), first.code.key), emailCode) }
    }

    /** When there was nothing to stop any more, it may have begun, and then this device is in it. */
    suspend fun stopRestart() = turn.withLock { if (saved.begun != null && service.stopRestart(session.token)) stopped() else begin() }

    /** The recovery code of the new list, to be shown while it still waits. Null when it was shown, or lost. */
    fun takeCode(): String? = saved.begun?.let { codes.remove(it.recoveryKey) }?.words

    /** The person looked at it, and kept it or put it off. */
    suspend fun codeShown(kept: Boolean) {
        saved.begun?.let { hold(saved.copy(begun = it.copy(shown = true, savedAt = now().takeIf { kept }))) }
    }

    /** Waits for the new list. The service says nothing by itself to a session. */
    suspend fun watchRestart() {
        while (_step.value is EnterStep.Restarting) {
            delay(pace * 30)
            try {
                turn.withLock { saved.begun?.let { goOn(it) } }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Asked again after the next wait.
            }
        }
    }

    suspend fun sendDeleteCode() = service.sendCode(session, "delete")

    /** When the account goes, or null when it is gone. */
    suspend fun askDeletion(code: String): Waiting? = service.askDeletion(session, code) ?: if (saved.refused.isEmpty()) null
        else throw AccountProblem("zerohead Connect says that your account is gone already, but none of your devices signed that. So nothing was deleted on this ${platform.noun}. Try again later.")

    /**
     * Signs out again. What was sent for this device is stopped first, and when that cannot be known nothing is
     * deleted. False when it turned out to be in the list: then it goes on from there. [keepSession]: the
     * session is the one of an older sign-in, which goes on with it.
     */
    suspend fun leave(keepSession: Boolean = false): Boolean = turn.withLock {
        if (cameIn()) return@withLock false
        if (!keepSession) {
            val _ = runCatching { service.signOut(session) }
        }
        platform.forgetEntering()
        saved = SavedEntering(session)
        true
    }

    private suspend fun cameIn(): Boolean {
        val begun = saved.begun ?: return stopAsking()
        try {
            if (!known(begun)) {
                if (begun.kind == Begun.Kind.RESTART && service.stopRestart(session.token)) return false
                // Nothing was waiting, so either nothing came of it, or it has happened by now.
                val there = if (begun.kind == Begun.Kind.RECOVER) soundList(service, session.token).list.device(begun.keyId) != null
                else service.list(session.token).list?.id == readEntry(begun.entries.single().fromBase64Url()).hash
                if (!there) return false
            }
            goOn(begun)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw AccountProblem("${error.accountTrouble()} What was begun for this ${platform.noun} could not be stopped, so nothing was signed out or deleted.")
        }
        return isIn
    }

    /** Sends what was begun, or finds out what became of it. */
    private suspend fun goOn(begun: Begun, emailCode: String? = null) {
        if (saved.begun != begun || saved.join != null) hold(saved.copy(begun = begun, join = null))
        // In the list from now on, or on the way there.
        fresh = null
        val entries = begun.entries.map { it.fromBase64Url() }
        try {
            if (!known(begun)) when (begun.kind) {
                Begun.Kind.START -> service.start(session, entries.single(), begun.credential, begun.proof)
                Begun.Kind.RECOVER -> service.recover(session, entries, begun.credential)
                Begun.Kind.RESTART -> {
                    val waiting = if (emailCode != null) service.restart(session, emailCode, entries.single(), begun.credential) else service.list(session.token).let { page ->
                        // It neither waits nor happened: somebody stopped it.
                        page.restart ?: if (page.list?.id == readEntry(entries.single()).hash) null else return stopped()
                    }
                    if (waiting != null) {
                        hold(saved.copy(begun = begun.copy(at = waiting.at)))
                        _step.value = EnterStep.Restarting(waiting.at)
                        return
                    }
                }
            }
        } catch (error: ServiceError) {
            // Only a real no ends it. Otherwise it stays, with its keys, to be asked for again.
            if (!error.definite) throw error
            val exists = begun.kind == Begun.Kind.START && error.code == "list_exists"
            // It can be this very one.
            if (!exists || service.list(session.token).list?.id != readEntry(entries.single()).hash) {
                hold(saved.copy(begun = null, refused = if (begun.kind != Begun.Kind.RECOVER || saved.refused.any { it.entries == begun.entries }) saved.refused else saved.refused + begun))
                if (exists) return next()
                if (error.code != "computer_credential_needed") throw error
                _step.value = EnterStep.NeedsComputer
                return
            }
        }
        val sound = soundList(service, begun.credential)
        val there = sound.list.device(begun.keyId) != null && entries.all { sound.list.knows(readEntry(it).hash) } && (begun.kind == Begun.Kind.RECOVER || sound.list.id == readEntry(entries.single()).hash)
        if (!there) throw AccountProblem("The list that came back is not the one that was made here. Try again later.")
        enter(sound.list, sound.entries, sound.accountId, begun.keyId, begun.credential, recovery(begun), begun)
    }

    /** A code that nobody saw, because the app was closed in between, is asked for again at once. */
    private fun recovery(begun: Begun): SavedRecovery = SavedRecovery(begun.recoveryKey, now(), begun.savedAt).let { if (begun.recoveryKey !in codes && !begun.shown) it.copy(remindAt = now()) else it }

    /** Two requests with one device's keys would spoil each other. True when this one was let in by then. */
    private suspend fun stopAsking(): Boolean {
        val joiner = (_step.value as? EnterStep.Approve)?.joiner ?: return false
        joiner.giveUp()
        if (joiner.spent) fresh = null
        return isIn
    }

    private suspend fun stopped() {
        saved.begun?.let { codes -= it.recoveryKey }
        hold(saved.copy(begun = null))
        _step.value = EnterStep.Stopped
    }

    /** Whether the service took it already and only the answer was lost. */
    private suspend fun known(begun: Begun): Boolean = try {
        val _ = service.list(begun.credential)
        true
    } catch (error: ServiceError) {
        if (error.status != 401) throw error
        false
    }

    private suspend fun enter(list: TrustList, entries: List<String>, accountId: String, keyId: Hex, credential: String, recovery: SavedRecovery?, begun: Begun? = null, attach: SavedAttach? = null) {
        val deviceId = service.devices(credential).firstOrNull { it.keyId == keyId }?.id ?: error("the service does not know this device yet")
        // What this device signed before and nobody took is still good at its place, also after it signed in again.
        val before = platform.saved<SavedMembership>(MEMBERSHIP)
        val same = before?.takeIf { it.accountId == accountId && it.service == service.address }
        val refused = same?.refused.orEmpty() + listOfNotNull(same?.sent) + saved.refused.filter { it.entries != begun?.entries }.map { it.asSent() }
        val membership = SavedMembership(
            service.address, accountId, session.email, session.google, deviceId, keyId, credential, entries, recovery ?: same?.recovery, attach = listOfNotNull(attach), spare = saved.spare, refused = refused, turnedUp = same?.turnedUp.orEmpty(),
        ).settled(list)
        platform.save(MEMBERSHIP, membership)
        val member = Member(platform, service, membership, list, now)
        platform.save<SavedEntering>(ENTERING, null)
        isIn = true
        // What this device was before ends here, and not earlier.
        if (before != null) {
            val _ = runCatching { platform.keys(!membership.spare).delete() }
        }
        var left = false
        val met = mutableSetOf<String>()
        // A lost device can be gone from the list and have left another one there, so this goes by all that were ticked.
        if (begun != null && (begun.devices.isNotEmpty() || begun.computers.isNotEmpty())) try {
            // The list that the person chose from is the one that these entries were signed for.
            val seen = TrustList.verify(entries.take(readEntry(begun.entries.first().fromBase64Url()).entry.number.toInt()).map { it.fromBase64Url() })
            if (member.removeLost(begun.devices.toSet(), begun.computers.toSet(), begun.stopAgents, seen, met)) {
                // Kept first: when no new one can be made now, the person is asked for it.
                member.distrustCode()
                val _ = runCatching { member.newRecoveryCode().let { codes[it.key] = it } }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            left = true
        }
        val first = begun?.kind == Begun.Kind.START && begun.proof == null && list.size == 1
        onEntered(Entered(member, codes[member.state.value.list.recoveryKey], left, met, first))
        // From here on the credential does everything, and a session is only for changing the account.
        val _ = runCatching { service.signOut(session) }
    }

    private suspend fun hold(next: SavedEntering) {
        platform.save(ENTERING, next)
        saved = next
    }

    private companion object {
        /** Entries in one request (PROTOCOL.md §18.6). */
        const val MOST = 8
    }
}
