package app.zerohead.mobile

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.platform.DeviceKeyStore
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SecretStore
import app.zerohead.mobile.platform.SettingsStore
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp

/** A phone that keeps everything in memory. */
internal class MemoryPlatform(override val serviceUrl: String = "https://connect.invalid", chosen: Map<String, String> = emptyMap()) : Platform {
    override val deviceName = "Test phone"
    override val appVersion = "0.1.0"
    override val deviceKeys = object : DeviceKeyStore {
        private var key: AgreementKey? = null
        override suspend fun loadOrCreate() = key ?: Crypto.ephemeralKey().also { key = it }
        override suspend fun delete() {
            key = null
        }
    }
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

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit) = HttpClient(OkHttp) { configure() }
}
