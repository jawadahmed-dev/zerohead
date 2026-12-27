package app.zerohead.mobile.data

import app.zerohead.mobile.model.SettingsHarnessModels
import app.zerohead.mobile.model.SettingsHarnessResult
import app.zerohead.mobile.model.SettingsModelOption
import kotlinx.serialization.json.put

val Computer.agentTools get() = AgentToolsSettingsApi(this)

class AgentToolsSettingsApi internal constructor(private val computer: Computer) {
    suspend fun check(id: String): SettingsHarnessResult =
        computer.read("harness.check") { put("harness", id) }.whole()

    suspend fun connect(id: String, path: String? = null): SettingsHarnessResult =
        computer.change("harness.connect") {
            put("harness", id)
            path?.let { put("path", it) }
        }.whole()

    suspend fun install(id: String, command: String): SettingsHarnessResult =
        computer.change("harness.install") { put("harness", id); put("confirm", command) }.whole()

    suspend fun disconnect(id: String): SettingsHarnessResult =
        computer.change("harness.disconnect") { put("harness", id) }.whole()

    suspend fun models(id: String, refresh: Boolean = false): List<SettingsHarnessModels> =
        computer.read("harness.models") { put("harness", id); if (refresh) put("refresh", true) }.field("catalogs")

    suspend fun openRouterModels(): List<SettingsModelOption> =
        computer.read("openrouter.models").field("models")
}
