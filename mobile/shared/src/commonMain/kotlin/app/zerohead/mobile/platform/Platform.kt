package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.SigningKey
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * What the shared code needs from the phone. Each app makes one at start and hands it to
 * `ZeroheadApp`; the tests have one that keeps everything in memory.
 */
interface Platform {
    /** The Connect service. `https`, except for a debug build pointed at a local one. */
    val serviceUrl: String

    /** What the computer shows for this phone, such as "Pixel 9". */
    val deviceName: String

    val appVersion: String

    /** `android`, `ios`, `windows`, `macos` or `linux`. The trust list says it for this device. */
    val system: String

    /** The key of a phone that signed in before there was a trust list, or was paired with a code. */
    val deviceKeys: DeviceKeyStore

    /** The agreement key of this device in the trust list. Another one for each time it is let in. */
    val accountKeys: DeviceKeyStore

    /** The key that signs entries of the trust list. */
    val signingKeys: SigningKeyStore

    val secrets: SecretStore

    val settings: SettingsStore

    /** Null where the app cannot get notifications. */
    val notifications: PhoneNotifications? get() = null

    /** Opens the person's own browser to sign in with Google. Null where the app cannot. */
    val browser: BrowserSignIn? get() = null

    /** The zerohead that runs on this computer beside the app. A phone has none. */
    val beside: ServerBeside? get() = null

    fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient
}

/**
 * The long-lived key that says which device this is. It is made in the phone's key hardware where
 * there is any and cannot be read out of it, also not by this app.
 */
interface DeviceKeyStore {
    suspend fun loadOrCreate(): AgreementKey

    /** Forgets the key. The next [loadOrCreate] makes another one, which is another device. */
    suspend fun delete()
}

/**
 * The key that signs for this device (PROTOCOL.md §17.1). It signs entries of the trust list and
 * nothing else. On a phone it is in the key hardware and asks for the fingerprint or the screen lock
 * each time. The desktop keeps it in a file that only this user can read.
 */
interface SigningKeyStore {
    /** [why] stands on the phone's own question, such as "Approve Laptop". Signing throws [SigningRefused]. */
    suspend fun loadOrCreate(why: String): SigningKey

    suspend fun delete()
}

/** The phone did not sign. [message] is for the person. */
class SigningRefused(message: String, val gone: Boolean = false) : Exception(message) {
    companion object {
        fun cancelled() = SigningRefused("You did not confirm that it is you, so nothing was changed.")
        fun noLock() = SigningRefused("Set a screen lock on this phone first, then try again. zerohead asks for it before it lets another device in.")
        fun gone() = SigningRefused("The screen lock of this phone was taken away or changed, and its key went with it. Sign out here and sign in again.", gone = true)
    }
}

/** Signing in on a web page in the person's own browser (PROTOCOL.md §16). Never a view inside the app. */
interface BrowserSignIn {
    /**
     * Opens [address] and waits for the browser to come back. [address] is given what the service
     * calls the way back: `to=android`, `to=iphone` or `to=desktop&port=<the port that listens>`.
     * Gives the whole address it came back to, or null when the person closed the page.
     */
    suspend fun ask(address: (to: String) -> String): String?
}

/** What a zerohead server says about itself before it is in an account (`account.host_offer`). */
class HostOffer(val serverId: String, val hostKey: ByteArray, val epoch: Long, val name: String, val platform: String)

/** The zerohead on this computer, over the local connection (`plan/61-build-plan.md` §2). */
interface ServerBeside {
    suspend fun offer(service: String): HostOffer

    /** `account.attach`: [entries] is the whole list as base64url, and [credential] the computer's own. */
    suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>)

    /** `account.detach`. */
    suspend fun detach(stopAgents: Boolean)
}

/** Small values kept encrypted on this phone only: never in a backup and never on another phone. */
interface SecretStore {
    suspend fun get(name: String): String?

    /** `null` removes it. */
    suspend fun set(name: String, value: String?)

    suspend fun clear()
}

/**
 * Small choices that are no secret, such as the theme. They are read at once, because the first frame
 * needs them.
 */
interface SettingsStore {
    fun get(name: String): String?

    /** `null` removes it. */
    fun set(name: String, value: String?)
}
