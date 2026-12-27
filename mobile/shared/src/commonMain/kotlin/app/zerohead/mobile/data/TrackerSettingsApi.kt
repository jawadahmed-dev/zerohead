package app.zerohead.mobile.data

import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

val CompanyApi.trackerSettings get() = TrackerSettingsApi(this)

class TrackerSettingsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<JsonObject> = company.read("trackers.list").field("integrations")

    suspend fun create(kind: String, auth: String, credential: String, name: String): JsonObject =
        company.change("trackers.create") {
            put("kind", kind)
            put("auth_kind", auth)
            put("credential", credential)
            if (name.isNotEmpty()) put("name", name)
        }.whole()

    suspend fun update(id: String, fields: JsonObjectBuilder.() -> Unit): JsonObject =
        company.change("trackers.update") { put("integration_id", id); fields() }.whole()

    suspend fun delete(id: String) {
        company.change("trackers.delete") { put("integration_id", id) }
    }

    suspend fun testNew(kind: String, auth: String, credential: String): JsonObject =
        company.change("trackers.test") {
            put("kind", kind)
            put("auth_kind", auth)
            put("credential", credential)
        }.whole()

    suspend fun testSaved(id: String): JsonObject =
        company.change("trackers.test") { put("integration_id", id) }.whole()

    suspend fun discover(id: String): List<JsonObject> =
        company.read("trackers.discover") { put("integration_id", id) }.whole()

    suspend fun sync(id: String): JsonObject =
        company.change("trackers.sync_now") { put("integration_id", id) }.whole()
}

object TrackerSettingsChanges {
    fun list(event: ServerEvent) = event.name.startsWith("tracker.")
}
