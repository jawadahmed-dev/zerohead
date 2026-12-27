package app.zerohead.mobile.data

import app.zerohead.mobile.model.LensPart
import app.zerohead.mobile.model.SavedLens
import app.zerohead.mobile.model.ViewResult
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.*

val CompanyApi.views get() = ViewsApi(this)

class ViewsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<SavedLens> = company.read("lenses.list").whole()

    suspend fun evaluate(id: String): List<ViewResult> =
        company.read("lenses.evaluate") { put("lens_id", id) }.whole()

    suspend fun save(id: String?, title: String, description: String, parts: List<LensPart>): SavedLens =
        company.change(if (id == null) "lenses.create" else "lenses.update") {
            id?.let { put("lens_id", it) }
            put("title", title.trim())
            put("description", description.trim().takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
            putJsonArray("sections") {
                parts.forEach { part ->
                    addJsonObject {
                        put("kind", part.kind)
                        when (part.kind) {
                            "filtered_tasks" -> {
                                put("status", JsonArray(part.status.map(::JsonPrimitive)))
                                put("team_id", part.teamId?.let(::JsonPrimitive) ?: JsonNull)
                                put("limit", part.limit)
                            }
                            "team_budget_summary" -> put("team_ids", part.teamIds?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
                            "agent_roster" -> put("filter", part.filter)
                            "routine_schedule" -> put("include_paused", part.includePaused)
                            "spend_comparison" -> put("days", part.days)
                        }
                    }
                }
            }
        }.whole()

    suspend fun delete(id: String) {
        company.change("lenses.delete") { put("lens_id", id) }
    }
}

object ViewChanges {
    fun list(event: ServerEvent) = event.name == "company.updated"
}
