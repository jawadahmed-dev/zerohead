package app.zerohead.mobile.data

import app.zerohead.mobile.model.AgentRunUsage
import app.zerohead.mobile.model.InstanceSettings
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val Computer.settings get() = SettingsApi(this)

class SettingsApi internal constructor(private val computer: Computer) {
    suspend fun limits(): InstanceSettings = computer.read("instance.settings").field("settings")

    suspend fun usage(): List<AgentRunUsage> = computer.read("instance.run_usage").field("agents")

    suspend fun saveLimit(field: String, value: Int): InstanceSettings =
        computer.change("instance.update_settings") { put(field, value) }.field("settings")

    suspend fun continueByItself(on: Boolean): InstanceSettings =
        computer.change("instance.update_settings") { put("continue_after_time_limit", on) }.field("settings")

    suspend fun chooseTimeZone(name: String?): InstanceSettings =
        computer.change("instance.update_settings") { put("time_zone", name) }.field("settings")

    internal suspend fun desktopTimeZone(name: String) {
        computer.change("instance.update_settings") { put("desktop_time_zone", name) }
    }

    suspend fun hasOldChats(): Boolean =
        computer.read("standalone_chat.list") { put("include_archived", true) }
            .field<List<JsonObject>>("chats").isNotEmpty()
}

object SettingsChanges {
    fun usage(event: ServerEvent) = event.name == "run.updated" || InstallChanges.settings(event)

    fun oldChats(event: ServerEvent) = event.name.startsWith("standalone_chat.")
}
