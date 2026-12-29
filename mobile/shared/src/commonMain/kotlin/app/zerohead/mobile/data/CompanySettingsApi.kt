package app.zerohead.mobile.data

import app.zerohead.mobile.model.CompanyExport
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.model.FallbackTarget
import app.zerohead.mobile.model.HandoffPair
import app.zerohead.mobile.model.HandoffSettings
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

val CompanyApi.settings get() = CompanySettingsApi(this)

class CompanySettingsApi internal constructor(private val company: CompanyApi) {
    suspend fun policies(): CompanySettings = company.read("companies.settings").field("settings")

    suspend fun save(patch: JsonObjectBuilder.() -> Unit): CompanySettings =
        company.change("companies.update_settings", patch).field("settings")

    suspend fun saveFallback(chain: List<FallbackTarget>): CompanySettings =
        save { put("default_fallback_chain", WireJson.encodeToJsonElement(chain)) }

    suspend fun export(dryRun: Boolean, handoffs: Boolean, templates: Boolean, strict: Boolean, /** Where the computer writes it. Only for an app on that computer. */ to: String? = null): CompanyExport =
        company.read("companies.export") {
            put("dry_run", dryRun)
            put("include_handoffs", handoffs)
            put("include_task_templates", templates)
            put("strict", strict)
            to?.let { put("out_path", it) }
        }.whole()

    suspend fun handoffs(): HandoffSettings = company.read("handoffs.settings").whole()

    suspend fun configureHandoffs(revision: Long, mode: String? = null, paused: Boolean? = null): HandoffSettings =
        company.change("handoffs.configure") {
            put("expected_revision", revision)
            mode?.let { put("mode", it) }
            paused?.let { put("paused", it) }
        }.whole()

    suspend fun revokeHandoff(revision: Long, pair: HandoffPair): HandoffSettings =
        company.change("handoffs.revoke") {
            put("expected_revision", revision)
            put("from_id", pair.fromId)
            put("to_id", pair.toId)
        }.whole()
}

object CompanySettingsChanges {
    fun policies(event: ServerEvent) = event.name == "company.settings_updated"

    fun handoffs(event: ServerEvent) = event.name == "handoffs.settings_changed"
}
