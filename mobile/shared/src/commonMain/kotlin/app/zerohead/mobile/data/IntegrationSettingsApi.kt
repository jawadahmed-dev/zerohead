package app.zerohead.mobile.data

import app.zerohead.mobile.model.OpenRouterStatus
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

val Computer.integrations get() = IntegrationSettingsApi(this)

class IntegrationSettingsApi internal constructor(private val computer: Computer) {
    suspend fun saveOpenRouter(key: String): OpenRouterStatus =
        computer.change("openrouter.set_key") { put("api_key", key) }.field("status")

    suspend fun testOpenRouter(): Pair<Boolean, OpenRouterStatus> =
        computer.read("openrouter.test_key").let { it.field<Boolean>("ok") to it.field("status") }

    suspend fun removeOpenRouter(): OpenRouterStatus = computer.change("openrouter.remove_key").whole()

    suspend fun operator(): JsonObject = computer.read("operator.config_get").whole()

    suspend fun saveOperator(config: JsonObjectBuilder.() -> Unit): JsonObject =
        computer.change("operator.config_set", config).whole()

    suspend fun voice(): JsonObject = computer.read("voice.status").whole()

    suspend fun saveVoice(config: JsonObjectBuilder.() -> Unit): JsonObject =
        computer.change("voice.configure", config).whole()

    suspend fun testVoice(): JsonObject = computer.read("voice.test").whole()

    suspend fun installVoice(target: String, preset: String?): JsonObject =
        computer.change("voice.install") {
            put("target", target)
            preset?.let { put("model_preset", it) }
        }.field("status")

    suspend fun cancelVoice(): JsonObject = computer.change("voice.install_cancel").field("status")
}

object IntegrationSettingsChanges {
    fun voice(event: ServerEvent) = event.name == "voice.changed"

    fun operator(event: ServerEvent) = event.name == "openrouter.changed"
}
