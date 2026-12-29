package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ListPage
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.Waiting
import app.zerohead.mobile.connect.bytesOrNull
import app.zerohead.mobile.connect.newCredential
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.recoveryKey
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Duration

/** Where somebody is who has signed in and is not in the list yet. */
sealed interface EnterStep {
    data object Checking : EnterStep

    /** The service could not be asked. */
    data class Failed(val words: String) : EnterStep
    data class ConfirmEmail(val email: String) : EnterStep

    /** The account has a list. Somebody in it has to let this device in. */
    data class Approve(val joiner: Joiner) : EnterStep

    /** From before there were lists, and only a computer of it may begin one (§18.3). */
    data object NeedsComputer : EnterStep

    /** The list begins again at [at], unless one of the old devices stops it. */
    data class Restarting(val at: Long) : EnterStep

    /** Somebody stopped it. */
    data object Stopped : EnterStep
}

/** What this device became. [code] is the recovery code to show, once. */
internal class Entered(val member: Member, val code: String?)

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
    /** An account without a list and with computers: everything stays as it was before. */
    private val onOld: suspend (AccountSession, List<ConnectComputer>) -> Unit,
    private val onEntered: suspend (Entered) -> Unit,
) {
    private val session get() = saved.session
    private var code: String? = null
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
        } catch (error: Exception) {
            _step.value = EnterStep.Failed(error.accountTrouble())
        }
    }

    private suspend fun next() {
        saved.begun?.let { return goOn(it) }
        if (saved.join != null) return approve()
        val page: ListPage? = try {
            service.list(session.token)
        } catch (error: ServiceError) {
            // A service from before there were lists.
            if (error.status != 404) throw error
            null
        }
        val computers = if (page?.list == null) service.computers(session.token) else emptyList()
        if (page == null || (page.list == null && computers.isNotEmpty())) return onOld(session, computers)
        if (!service.me(session.token).user.emailConfirmed && service.options().emailCodes) {
            _step.value = EnterStep.ConfirmEmail(email)
            return
        }
        if (page.list == null) start(page.accountId) else approve()
    }

    suspend fun sendEmailCode() = service.sendEmailCode(session)

    suspend fun confirmEmail(code: String) {
        service.confirmEmail(session, code)
        begin()
    }

    // The first device

    private suspend fun start(accountId: String) {
        val fresh = freshCode(accountId)
        val device = platform.freshDevice("Make this ${platform.noun} your first device")
        val body = Body.Start(accountId, service.address, device, fresh.key)
        val entry = TrustList.first(now(), body).sign(platform.signingKeys.loadOrCreate("Make this ${platform.noun} your first device"))
        TrustList.start(entry)
        code = fresh.words
        goOn(Begun(Begun.Kind.START, entry.toBase64Url(), newCredential(), keyId(device.signKey.fromHex()), fresh.key))
    }

    // Another device

    private suspend fun approve() {
        val joiner = Joiner(platform, service, session.token, platform.deviceName, null, pace, saved.join, { hold(saved.copy(join = it)) }) { joined ->
            enter(joined.list, joined.entries, joined.accountId, checkNotNull(joined.keyId), checkNotNull(joined.credential), null)
        }
        _step.value = EnterStep.Approve(joiner)
    }

    /** Asks once more, with new keys: those of a request that is over may be in the list already. */
    suspend fun askAgain() {
        hold(saved.copy(join = null))
        begin()
    }

    // With the recovery code

    /** The list of the account, when [typed] is its code. It is shown before anything is decided. */
    suspend fun checkCode(typed: String): TrustList {
        val (list, accountId) = readList(session.token)
        val key = recoveryKey(typed, accountId) ?: throw AccountProblem("A recovery code has 30 letters and digits. Check what you typed.")
        if (key.publicKey.toHex() != list.recoveryKey) throw AccountProblem("That is not the recovery code of this account, or a newer one was made since.")
        return list
    }

    /** Lets this device in with the code, in place of [lost]. The code stops working and there is a new one. */
    suspend fun recover(typed: String, lost: Set<Hex>, stopAgents: Boolean) {
        stopAsking()
        var tries = 0
        while (true) {
            val list = checkCode(typed)
            val key = checkNotNull(recoveryKey(typed, list.accountId))
            val fresh = freshCode(list.accountId)
            val device = platform.freshDevice("Get back into your account")
            val body = Body.Recover(device, lost.filter { list.device(it) != null }, fresh.key)
            val entry = list.next(keyId(key.publicKey), now(), body).sign(key)
            list.add(entry)
            code = fresh.words
            val computers = list.hosts.filter { it.record.app in lost }.map { it.record.computerId }
            try {
                return goOn(Begun(Begun.Kind.RECOVER, entry.toBase64Url(), newCredential(), keyId(device.signKey.fromHex()), fresh.key, computers, stopAgents))
            } catch (error: ServiceError) {
                if (error.code != "list_moved" || ++tries == 4) throw error
            }
        }
    }

    // Again from the beginning

    suspend fun sendRestartCode() = service.sendCode(session, "restart")

    /** A new and empty list. It begins at once, or in a day when a device of the old one was there lately. */
    suspend fun restart(emailCode: String) {
        stopAsking()
        val accountId = service.list(session.token).accountId
        val fresh = freshCode(accountId)
        val device = platform.freshDevice("Start your list of devices again")
        val entry = TrustList.first(now(), Body.Start(accountId, service.address, device, fresh.key)).sign(platform.signingKeys.loadOrCreate("Start your list of devices again"))
        TrustList.start(entry)
        code = fresh.words
        goOn(Begun(Begun.Kind.RESTART, entry.toBase64Url(), newCredential(), keyId(device.signKey.fromHex()), fresh.key), emailCode)
    }

    suspend fun stopRestart() {
        service.stopRestart(session.token)
        hold(saved.copy(begun = null))
        begin()
    }

    /** The recovery code of the new list, to be shown while it still waits. Null when it was shown, or lost. */
    fun takeCode(): String? = code.also { code = null }

    /** The person looked at it, and kept it or put it off. */
    suspend fun codeShown(kept: Boolean) {
        saved.begun?.let { hold(saved.copy(begun = it.copy(shown = true, savedAt = now().takeIf { kept }))) }
    }

    /** Waits for the new list. The service says nothing by itself to a session. */
    suspend fun watchRestart() {
        while (_step.value is EnterStep.Restarting) {
            delay(pace * 30)
            try {
                saved.begun?.let { goOn(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Asked again after the next wait.
            }
        }
    }

    suspend fun sendDeleteCode() = service.sendCode(session, "delete")

    /** When the account goes, or null when it is gone. */
    suspend fun askDeletion(code: String): Waiting? = service.askDeletion(session, code)

    /** Signs out again. [keepSession]: it is the one of an older sign-in, which goes on with it. */
    suspend fun leave(keepSession: Boolean = false) {
        stopAsking()
        if (!keepSession) {
            val _ = runCatching { service.signOut(session) }
        }
        platform.save<SavedEntering>(ENTERING, null)
        platform.accountKeys.delete()
        platform.signingKeys.delete()
    }

    /** Sends what was begun, or finds out what became of it. */
    private suspend fun goOn(begun: Begun, emailCode: String? = null) {
        hold(saved.copy(begun = begun, join = null))
        val entry = begun.entry.fromBase64Url()
        try {
            when (begun.kind) {
                Begun.Kind.START -> service.start(session, entry, begun.credential)
                Begun.Kind.RECOVER -> if (!known(begun)) service.recover(session, listOf(entry), begun.credential)
                Begun.Kind.RESTART -> if (!known(begun)) {
                    val waiting = if (emailCode != null) service.restart(session, emailCode, entry, begun.credential) else service.list(session.token).let { page ->
                        // It neither waits nor happened: somebody stopped it.
                        page.restart ?: if (page.list?.id == readEntry(entry).hash) null else return stopped()
                    }
                    if (waiting != null) {
                        hold(saved.copy(begun = begun.copy(at = waiting.at)))
                        _step.value = EnterStep.Restarting(waiting.at)
                        return
                    }
                }
            }
        } catch (error: ServiceError) {
            // Refused, so nothing of it is in any list. An outage leaves it, to be asked for again.
            if (error.status in 400..499) hold(saved.copy(begun = null))
            when {
                begun.kind == Begun.Kind.START && error.code == "list_exists" -> return next()
                error.code == "computer_credential_needed" -> {
                    _step.value = EnterStep.NeedsComputer
                    return
                }
                begun.kind == Begun.Kind.RESTART && emailCode == null && error.status == 401 -> return stopped()
            }
            throw error
        }
        val (list, accountId, entries) = readList(begun.credential)
        val hash = readEntry(entry).hash
        val there = list.knows(hash) && list.device(begun.keyId) != null && (begun.kind == Begun.Kind.RECOVER || list.id == hash)
        if (!there) throw AccountProblem("The list that came back is not the one that was made here. Try again later.")
        enter(list, entries, accountId, begun.keyId, begun.credential, recovery(begun), begun)
    }

    /** A code that nobody saw, because the app was closed in between, is asked for again at once. */
    private fun recovery(begun: Begun): SavedRecovery = SavedRecovery(begun.recoveryKey, now(), begun.savedAt).let { if (code == null && !begun.shown) it.copy(remindAt = now()) else it }

    /** Two requests with one device's keys would spoil each other. */
    private suspend fun stopAsking() {
        (_step.value as? EnterStep.Approve)?.joiner?.giveUp()
    }

    private suspend fun stopped() {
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

    private data class Read(val list: TrustList, val accountId: String, val entries: List<String>)

    private suspend fun readList(token: String): Read {
        val (entries, accountId) = wholeList(service, token)
        val list = try {
            TrustList.verify(entries.map { it.bytesOrNull() ?: throw AccountProblem(UNSOUND) })
        } catch (_: TrustException) {
            throw AccountProblem(UNSOUND)
        }
        if (list.accountId != accountId || list.service != service.address) throw AccountProblem(UNSOUND)
        return Read(list, accountId, entries)
    }

    private suspend fun enter(list: TrustList, entries: List<String>, accountId: String, keyId: Hex, credential: String, recovery: SavedRecovery?, begun: Begun? = null) {
        val deviceId = service.devices(credential).firstOrNull { it.keyId == keyId }?.id ?: error("the service does not know this device yet")
        val membership = SavedMembership(service.address, accountId, session.email, session.google, deviceId, keyId, credential, entries, recovery)
        platform.save(MEMBERSHIP, membership)
        val member = Member(platform, service, membership, list, now)
        // From here on the credential does everything, and a session is only for changing the account.
        val _ = runCatching { service.signOut(session) }
        platform.save<SavedEntering>(ENTERING, null)
        if (begun != null && begun.computers.isNotEmpty()) {
            val _ = runCatching { member.remove(emptySet(), begun.computers.toSet(), begun.stopAgents) }
        }
        onEntered(Entered(member, takeCode()))
    }

    private suspend fun hold(next: SavedEntering) {
        platform.save(ENTERING, next)
        saved = next
    }

    private companion object {
        const val UNSOUND = "The list of your devices that zerohead Connect showed does not hold together, so nothing was changed. Try again later."
    }
}
