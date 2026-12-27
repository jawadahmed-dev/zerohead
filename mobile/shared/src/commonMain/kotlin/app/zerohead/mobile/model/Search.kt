package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class SearchRoutine(val id: String, val title: String, val paused: Boolean)

@Serializable
data class BotSearchHit(
    val bot: String,
    @SerialName("task_id") val taskId: String,
    val thread: String? = null,
    val kind: String,
    val text: String,
    val seq: Long,
)

@Serializable
data class BotSearchPage(val hits: List<BotSearchHit>, val next: String? = null)

@Serializable
data class PersonCandidate(val path: String, val name: String, val email: String? = null, val role: String? = null)

@Serializable
data class PeopleMatch(
    val query: String,
    val candidates: List<PersonCandidate>,
    @SerialName("requires_disambiguation") val ambiguous: Boolean,
)

@Serializable
data class CapturePerson(val name: String, val email: String? = null, val role: String? = null)

@Serializable
data class SavedCapture(
    @SerialName("note_path") val path: String,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("handoff_error") val handoffError: String? = null,
)

@Serializable
data class OperatorConfig(
    val enabled: Boolean,
    val adapter: String? = null,
    val model: String? = null,
) {
    val configured get() = enabled && adapter == "pi" && !model.isNullOrBlank()
}

@Serializable
data class OperatorTurnId(@SerialName("session_id") val session: String, @SerialName("turn_id") val turn: String)

@Serializable
data class OperatorBlock(val id: String, val kind: String, val status: String, val payload: JsonObject, val resolution: JsonObject? = null)

@Serializable
data class OperatorApply(val block: OperatorBlock, val drifted: Boolean, val drift: JsonObject? = null)
