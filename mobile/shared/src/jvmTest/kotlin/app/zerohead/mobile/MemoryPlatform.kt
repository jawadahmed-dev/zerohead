package app.zerohead.mobile

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.platform.AccountKeys
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.BrowserSignIn
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.DeviceKeyStore
import app.zerohead.mobile.platform.PhoneNotifications
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.SecretStore
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.platform.SigningKeyStore
import app.zerohead.mobile.platform.SigningRefused
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.SecureRandom

/** A phone that keeps everything in memory. */
internal class MemoryPlatform(
    override val serviceUrl: String = "https://connect.invalid",
    chosen: Map<String, String> = emptyMap(),
    override val notifications: MemoryNotifications? = null,
    /** Answers for the service. Without it the real address is asked. */
    private val service: MockEngine? = null,
    override val deviceName: String = "Test phone",
    override val system: String = "android",
    override val browser: BrowserSignIn? = null,
    override val beside: ServerBeside? = null,
) : Platform {
    override val appVersion = "0.1.0"
    override val deviceKeys = MemoryKeys()
    override val accountKeys = MemoryKeys()
    override val signingKeys = MemorySigningKeys()
    private val spareSigning = MemorySigningKeys(signingKeys.person)
    override val spareKeys = AccountKeys(MemoryKeys(), spareSigning)
    override val secrets = object : SecretStore {
        private val values = mutableMapOf<String, String>()
        override suspend fun get(name: String) = values[name]
        override suspend fun set(name: String, value: String?) {
            if (value == null) values.remove(name) else values[name] = value
        }
        override suspend fun clear() = values.clear()
    }
    override val settings = object : SettingsStore {
        private val values = chosen.toMutableMap()
        override fun get(name: String) = values[name]
        override fun set(name: String, value: String?) {
            if (value == null) values.remove(name) else values[name] = value
        }
        override fun forget(prefix: String) = values.keys.filter { it.startsWith(prefix) }.forEach { values -= it }
    }

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit) = if (service != null) HttpClient(service) { configure() } else HttpClient(OkHttp) { configure() }
}

/** Who sits at the device, and how it asks them. Both places for keys have the same one. */
class Person {
    var refuse: SigningRefused? = null
    var with = Confirmation.SCREEN_LOCK

    /** A desktop's program for the key is not there or does not answer, so nobody can say how it asks. */
    var cannotSay: SigningRefused? = null
    var refuseMaking: SigningRefused? = null
    var made = 0
    val asked = mutableListOf<String>()
    var password: ApprovalPassword? = null
    var changed: Pair<String, String>? = null
}

/** Signs without asking anybody, unless [refuse] says how the phone answers. */
class MemorySigningKeys(internal val person: Person = Person()) : SigningKeyStore {
    private var key: SigningKey? = null
    var refuse by person::refuse

    /** A desktop asks in another way, and its store may ask when the key is made too. */
    var with by person::with
    var refuseMaking by person::refuseMaking
    var made by person::made

    /** One for each question to the person, however much was signed with it. */
    val asked get() = person.asked

    override suspend fun asks(): Confirmation {
        person.cannotSay?.let { throw it }
        return with
    }

    /** What a store with an approval password has for the screens. */
    override var password by person::password

    /** The key is there and cannot be used any more, as a desktop's store says it. */
    var lost: SigningRefused? = null

    override suspend fun load(why: String): SigningKey? {
        lost?.let { throw it }
        return key?.let { asking(it, why) }
    }

    override suspend fun createNew(why: String): SigningKey {
        check(key == null) { "somebody else's key" }
        refuseMaking?.let { throw it }
        made++
        return asking(Crypto.signingKey(SecureRandom().generateSeed(32).also { it[0] = 1 }).also { key = it }, why)
    }

    private fun asking(held: SigningKey, why: String): SigningKey {
        return object : SigningKey {
            override val publicKey = held.publicKey
            override suspend fun sign(message: ByteArray): ByteArray = signAll(listOf(message)).single()
            override suspend fun signAll(messages: List<ByteArray>): List<ByteArray> {
                asked += why
                refuse?.let { throw it }
                return held.signAll(messages)
            }
        }
    }

    var changed by person::changed

    override suspend fun changePassword(now: String, new: String) {
        changed = now to new
    }

    override suspend fun delete() {
        key = null
        lost = null
    }
}

class MemoryKeys(private var key: AgreementKey? = null) : DeviceKeyStore {
    override suspend fun loadOrCreate() = key ?: Crypto.ephemeralKey().also { key = it }
    override suspend fun delete() {
        key = null
    }
}

/** A phone's push service that says yes. */
class MemoryNotifications(override val key: MemoryKeys = MemoryKeys()) : PhoneNotifications {
    override var allowed = true
    override val pressed = MutableStateFlow<Pressed?>(null)
    override val accountNews = MutableStateFlow(0)
    var address = "installation-1-abcdef"
    var registered = false
    var cleared = 0
    override suspend fun register(): String {
        registered = true
        return address
    }
    override suspend fun unregister() {
        registered = false
    }
    override fun clear() {
        cleared++
    }
    override fun openSettings() = Unit
}
