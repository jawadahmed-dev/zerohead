package app.zerohead.mobile.data

import app.zerohead.mobile.account.currentSignIn
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.openWebPush
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.lib.PushNotice
import app.zerohead.mobile.lib.readNotice
import app.zerohead.mobile.lib.unreadableNotice
import app.zerohead.mobile.platform.PhoneNotifications
import app.zerohead.mobile.platform.Platform
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * [auth] is known to this phone and its computers only. [computers] are the ones that send. [account]:
 * the service itself says when something about the account changed.
 */
@Serializable
private data class SavedPush(val auth: String, val computers: Set<String> = emptySet(), val account: Boolean = false) {
    val wanted: Boolean get() = account || computers.isNotEmpty()
}

/**
 * This phone's notifications. The computer seals each one for a key of this phone, the service hands
 * it to Google, and only the app can read it (PROTOCOL.md §8.3). The service knows the address and
 * the computer the keys, and neither knows both.
 */
class Notifications(private val platform: Platform, val phone: PhoneNotifications, service: () -> ConnectService) {
    private val service by lazy(service)
    private val lock = Mutex()

    suspend fun isOn(signIn: SignIn): Boolean = signIn.computer?.id in saved()?.computers.orEmpty()

    /** A phone that had them on before it got into the list of its account keeps them, with its new name there. */
    suspend fun carryOver(signIn: SignIn) {
        if (saved()?.wanted == true) turnOnForAccount(signIn)
    }

    suspend fun isOnForAccount(): Boolean = saved()?.account == true

    /** Lets the service tell this phone that another device wants to be let in. No computer is needed for it. */
    suspend fun turnOnForAccount(signIn: SignIn): Unit = lock.withLock {
        val saved = saved() ?: SavedPush(CryptographyRandom.nextBytes(16).toBase64Url())
        service.setPushAddress(signIn, phone.register())
        save(saved.copy(account = true))
    }

    /** Turns them on for the open computer, with the live status, and gives whether that is on. */
    suspend fun turnOn(signIn: SignIn, computer: Computer): Boolean = lock.withLock {
        val before = saved() ?: SavedPush(CryptographyRandom.nextBytes(16).toBase64Url())
        // Kept before the first message can come, or it could not be opened.
        save(before)
        val address = phone.register()
        service.setPushAddress(signIn, address)
        val live = try {
            subscribe(signIn, computer, before, live = true)
        } catch (error: Exception) {
            // The computer cannot seal for this phone, so the service should not hold its address either.
            if (!before.wanted && error !is CancellationException) {
                val _ = runCatching { service.removePushAddress(signIn) }
                val _ = runCatching { phone.unregister() }
            }
            throw error
        }
        save(before.copy(computers = before.computers + signIn.computerId))
        live
    }

    /** Says it again, in case the service or the computer forgot. Null when they are off here. */
    suspend fun repeat(signIn: SignIn, computer: Computer): Boolean? = lock.withLock {
        val saved = saved()?.takeIf { signIn.computer?.id in it.computers } ?: return null
        service.setPushAddress(signIn, phone.register())
        // Without `live`, which stays as the owner chose.
        subscribe(signIn, computer, saved, live = null)
    }

    /** False when the computer could not be told. Nothing reaches this phone from it all the same. */
    suspend fun turnOff(signIn: SignIn, computer: Computer): Boolean = lock.withLock {
        val saved = saved() ?: return true
        val left = saved.copy(computers = saved.computers - signIn.computerId)
        // What stops them is the service without an address. With another computer left, or for the account, it stays.
        if (!left.wanted) service.removePushAddress(signIn)
        val told = try {
            computer.change("push.unsubscribe") { put("endpoint", endpoint(signIn)) }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (left.wanted) throw error
            false
        }
        save(left)
        if (!left.wanted) {
            val _ = runCatching { phone.unregister() }
        }
        phone.clear()
        told
    }

    suspend fun setLive(computer: Computer, live: Boolean): Boolean {
        val now: Boolean = computer.change("push.set_live") { put("live", live) }.field("live")
        if (!now) phone.clear()
        return now
    }

    suspend fun sendTest(computer: Computer) {
        computer.change("push.test")
    }

    /** The phone's push service gave the app another address, also while nobody looks at it. */
    suspend fun moved(address: String): Unit = lock.withLock {
        if (saved()?.wanted == true) {
            val signIn = currentSignIn(platform, Account.SIGN_IN)
            if (signIn?.device != null) service.setPushAddress(signIn, address)
        }
    }

    /** What a message says. Null when it has nothing to show, or notifications are off. */
    suspend fun open(message: String?): PushNotice? {
        val saved = saved() ?: return null
        if (message == null) return unreadableNotice
        return try {
            readNotice(openWebPush(message.fromBase64Url(), phone.key.loadOrCreate(), saved.auth.fromBase64Url()).decodeToString())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            unreadableNotice
        }
    }

    /** With everything else this phone knows. The service forgot the address with the phone. */
    suspend fun forget() = lock.withLock {
        phone.clear()
        val had = saved() != null
        save(null)
        if (had) {
            val _ = runCatching { phone.unregister() }
        }
        phone.key.delete()
    }

    private suspend fun subscribe(signIn: SignIn, computer: Computer, saved: SavedPush, live: Boolean?): Boolean {
        val key = phone.key.loadOrCreate().publicKey.toBase64Url()
        return computer.change("push.subscribe") {
            putJsonObject("subscription") {
                put("endpoint", endpoint(signIn))
                putJsonObject("keys") {
                    put("p256dh", key)
                    put("auth", saved.auth)
                }
            }
            live?.let { put("live", it) }
        }.field("live")
    }

    /**
     * The computer never contacts this. It only tells one subscription from another, so it stays the
     * same when Google gives the app another address, and says nothing about that address.
     */
    private fun endpoint(signIn: SignIn) = "${platform.serviceUrl.trimEnd('/')}/v1/devices/${checkNotNull(signIn.device).id}"

    private val SignIn.computerId: String get() = checkNotNull(computer).id

    private suspend fun saved(): SavedPush? = platform.secrets.get(SAVED)?.let { WireJson.decodeFromString<SavedPush>(it) }

    private suspend fun save(value: SavedPush?) = platform.secrets.set(SAVED, value?.let { WireJson.encodeToString(it) })

    private companion object {
        const val SAVED = "push"
    }
}

fun Throwable.notificationWords(): String = when {
    this is ServiceError && code == "app_push_unavailable" -> "zerohead Connect cannot send notifications to this app yet."
    this is ServiceError -> accountWords()
    else -> words("Notifications could not be changed. Try again.")
}
