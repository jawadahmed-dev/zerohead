package app.zerohead.mobile.data

import app.zerohead.mobile.model.TelemetryStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

val Computer.telemetry get() = TelemetryApi(this)

private val Pretty = Json {
    prettyPrint = true
}

/** Usage statistics (`plan/54`). No event tells of a change, so what changes them keeps the answer. */
class TelemetryApi internal constructor(private val computer: Computer) {
    suspend fun status(): TelemetryStatus = computer.read("telemetry.status").whole()

    suspend fun turn(on: Boolean): TelemetryStatus = computer.change("telemetry.update") { put("enabled", on) }.whole()

    /** [what] is `shown` or `closed`. */
    suspend fun notice(what: String): TelemetryStatus = computer.change("telemetry.update") { put("notice", what) }.whole()

    suspend fun newId(): TelemetryStatus = computer.change("telemetry.update") { put("new_id", true) }.whole()

    /** The message as it would be sent now, to read. */
    suspend fun message(): String {
        val message = computer.read("telemetry.preview").jsonObject["message"]
        return if (message == null || message is JsonNull) "" else Pretty.encodeToString(JsonElement.serializer(), message)
    }
}
