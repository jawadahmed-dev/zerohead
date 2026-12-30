package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.trust.Hex
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * What the shared code needs from the phone. Each app makes one at start and hands it to
 * `ZeroheadApp`; the tests have one that keeps everything in memory.
 */
interface Platform {
    val trialNumbers: TrialNumbers? get() = null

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

    /**
     * A second place for the two. A device that signs in again makes its new keys in the one that is free, so
     * it keeps what it has until it is in. Both places ask the person in the same way.
     */
    val spareKeys: AccountKeys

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

/** The keys of one time that this device is let in. */
class AccountKeys(val agree: DeviceKeyStore, val sign: SigningKeyStore) {
    suspend fun delete() {
        agree.delete()
        sign.delete()
    }
}

/** [spare] is what was saved with them. */
fun Platform.keys(spare: Boolean): AccountKeys = if (spare) spareKeys else AccountKeys(accountKeys, signingKeys)

/**
 * The long-lived key that says which device this is. It is made in the phone's key hardware where
 * there is any and cannot be read out of it, also not by this app.
 */
interface DeviceKeyStore {
    suspend fun loadOrCreate(): AgreementKey

    /** Forgets the key. The next [loadOrCreate] makes another one, which is another device. */
    suspend fun delete()
}

/** Signing in on a web page in the person's own browser (PROTOCOL.md §16). Never a view inside the app. */
interface BrowserSignIn {
    /**
     * Opens [address] and waits for the browser to come back. [address] is given what the service
     * calls the way back: `to=android`, `to=iphone` or `to=desktop&port=<the port that listens>`.
     * Gives the whole address it came back to, or null when the person closed the page.
     */
    suspend fun ask(address: (to: String) -> String): String?

    /** Ends the waiting as if the page had been closed. Null where the app sees that by itself. */
    val stop: (() -> Unit)? get() = null
}

/**
 * What a zerohead server says about itself (`account.host_offer`). [computerId] is only there when it is in
 * the account's list already. An app that comes later then joins it, and both count as one device.
 */
class HostOffer(val serverId: String, val hostKey: ByteArray, val epoch: Long, val name: String, val platform: String, val computerId: String? = null)

/** Where a data folder stands in a list, and the server in it now. After a restore that is another server than the one in the list. */
class OwnPlace(val computerId: String, val serverId: String)

/** The zerohead on this computer, over the local connection (`plan/61-build-plan.md` §2). */
interface ServerBeside {
    /**
     * `account.host_offer`. [app] is this app's key ID, when it has one: a computer that is in the list
     * already then vouches for it at the service for ten minutes, which joining it needs (PROTOCOL.md §18.5).
     *
     * [anew]: the person here said that this account may use what is on it, and it is in another one still. It then
     * offers itself with another key and without a place, and stays in the other account until [attach]. Without [app].
     */
    suspend fun offer(service: String, app: String?, anew: Boolean = false): HostOffer

    /** Which zerohead it is. A computer can have two, such as one in Windows and one in Linux. */
    suspend fun serverId(): String

    /**
     * `account.withdraw_offer`: what it offered to [service] is over for good, and the next offer has another
     * key. For a request that ended without **They match** after the key was shown (`plan/61-build-plan.md` §2).
     * [anew] as it was in [offer].
     */
    suspend fun withdraw(service: String, anew: Boolean = false)

    /**
     * `account.link_credential`: the computer's own credential from before there were lists, or null. It
     * proves that the first list of an older account is made by its owner (PROTOCOL.md §18.3).
     */
    suspend fun linkCredential(service: String): String? = null

    /** `account.status`: the place that its data folder has in this list, or null when it goes by another one or by none. */
    suspend fun ownPlace(accountId: String, listId: Hex): OwnPlace?

    /**
     * `account.trust_new_list`: the person at this computer lets this account and this list use what is here.
     * Only `Member.attach` calls it, right before [attach]: by then the list has this computer, so the number was
     * compared or this app signed the entry itself (`plan/61-build-plan.md` §2, "When a number is needed").
     */
    suspend fun trust(accountId: String, listId: Hex)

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

    /** Removes everything whose name begins with [prefix]. Only a window keeps such names (`desktop/Unsent.kt`). */
    fun forget(prefix: String) = Unit
}
