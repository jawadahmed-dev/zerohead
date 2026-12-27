package app.zerohead.mobile.data

import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val Computer.composioSettings get() = ComposioSettingsApi(this)

class ComposioSettingsApi internal constructor(private val computer: Computer) {
    suspend fun status(): JsonObject = computer.read("composio.status").whole()

    suspend fun cli(): JsonObject = computer.read("composio.cli_status").whole()

    suspend fun login(): JsonObject = computer.change("composio.cli_login").whole()

    suspend fun logout(): JsonObject = computer.change("composio.cli_logout").whole()

    suspend fun install(command: String): JsonObject =
        computer.change("composio.cli_install") { put("confirm", command) }.whole()

    suspend fun saveKey(value: String): JsonObject =
        computer.change("composio.set_key") { put("api_key", value) }.field("status")

    suspend fun removeKey(): JsonObject = computer.change("composio.remove_key").whole()

    suspend fun testKey(): JsonObject = computer.read("composio.test_key").whole()

    suspend fun triggers(on: Boolean): JsonObject =
        computer.change("composio.set_triggers") { put("on", on) }.whole()

    suspend fun importAccounts(company: String): JsonObject =
        computer.change("composio.import") { if (company.isNotEmpty()) put("company_id", company) }.whole()
}

object ComposioSettingsChanges {
    fun status(event: ServerEvent) = event.name == "composio.changed" || event.name == "connect.changed"
}
