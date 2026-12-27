package app.zerohead.mobile

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.platform.DeviceKeyStore
import app.zerohead.mobile.platform.PhoneNotifications
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.SecretStore
import app.zerohead.mobile.platform.SettingsStore
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow

/** A phone that keeps everything in memory. */
internal class MemoryPlatform(
    override val serviceUrl: String = "https://connect.invalid",
    chosen: Map<String, String> = emptyMap(),
    override val notifications: MemoryNotifications? = null,
    /** Answers for the service. Without it the real address is asked. */
    private val service: MockEngine? = null,
) : Platform {
    override val deviceName = "Test phone"
    override val appVersion = "0.1.0"
    override val deviceKeys = MemoryKeys()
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
    }

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit) = if (service != null) HttpClient(service) { configure() } else HttpClient(OkHttp) { configure() }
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
