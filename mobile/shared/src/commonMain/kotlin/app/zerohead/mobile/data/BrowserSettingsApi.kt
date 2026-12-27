package app.zerohead.mobile.data

import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

val Computer.browserSettings get() = BrowserRuntimeSettingsApi(this)
val CompanyApi.browserSettings get() = BrowserCompanySettingsApi(this)

class BrowserRuntimeSettingsApi internal constructor(private val computer: Computer) {
    suspend fun status(): JsonObject = computer.read("browser.status").whole()

    suspend fun save(path: String, pages: Int, idle: Int) {
        computer.change("browser.config_set") {
            put("binary_path", path)
            put("max_concurrent_pages", pages)
            put("idle_shutdown_secs", idle)
        }
    }
}

class BrowserCompanySettingsApi internal constructor(private val company: CompanyApi) {
    suspend fun policy(): JsonObject = company.read("browser.policy_get").field("policy")

    suspend fun savePolicy(approval: String, localhost: Boolean, allowed: List<String>, blocked: List<String>): JsonObject =
        company.change("browser.policy_set") {
            put("approval_policy", approval)
            put("allow_localhost", localhost)
            put("allowed_domains", JsonArray(allowed.map(::JsonPrimitive)))
            put("blocked_domains", JsonArray(blocked.map(::JsonPrimitive)))
        }.field("policy")

    suspend fun reset(): Boolean = company.change("browser.profile_reset").field("removed")
}

object BrowserSettingsChanges {
    fun status(event: ServerEvent) = event.name == "browser.session_changed"
}
