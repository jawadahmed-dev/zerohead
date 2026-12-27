package app.zerohead.mobile.data

import app.zerohead.mobile.model.ChatBridgeChannel
import app.zerohead.mobile.model.ChatBridgePair
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val Computer.chatBridge get() = ChatBridgeSettingsApi(this)

class ChatBridgeSettingsApi internal constructor(private val computer: Computer) {
    suspend fun status(): List<ChatBridgeChannel> = computer.read("chat.status").field("channels")

    suspend fun configure(platform: String, credentials: Map<String, String>): List<ChatBridgeChannel> =
        computer.change("chat.configure") {
            put("platform", platform)
            credentials.forEach { (key, value) -> put(key, value) }
        }.field("channels")

    suspend fun pair(platform: String): Pair<ChatBridgePair, List<ChatBridgeChannel>> {
        val result = computer.change("chat.pair_start") { put("platform", platform) }
        val status = result.field<JsonObject>("status")
        return result.field<ChatBridgePair>("pair") to status.field("channels")
    }

    suspend fun cancel(platform: String): List<ChatBridgeChannel> =
        computer.change("chat.pair_cancel") { put("platform", platform) }.field("channels")

    suspend fun unpair(platform: String): List<ChatBridgeChannel> =
        computer.change("chat.unpair") { put("platform", platform) }.field("channels")

    suspend fun remove(platform: String): List<ChatBridgeChannel> =
        computer.change("chat.remove") { put("platform", platform) }.field("channels")

    suspend fun options(platform: String, config: JsonObject): List<ChatBridgeChannel> =
        computer.change("chat.set_options") { put("platform", platform); put("config", config) }.field("channels")

    suspend fun test(platform: String): String =
        computer.change("chat.test") { put("platform", platform) }.field("message")
}

object ChatBridgeSettingsChanges {
    fun status(event: ServerEvent) = event.name == "chat.changed"
}
