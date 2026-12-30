package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

@Serializable
data class ExternalAction(
    @SerialName("connector_id") val connectorId: String,
    @SerialName("connector_name") val connectorName: String,
    val tool: String,
    @SerialName("arguments_summary") val argumentsSummary: String,
    @SerialName("used_at") val usedAt: Long? = null,
    @SerialName("expires_at") val expiresAt: Long? = null,
    @SerialName("source_note_path") val sourceNotePath: String? = null,
)

@Serializable
data class DeleteRequest(val name: String, val title: String = "")

@Serializable
data class AskRequest(
    @SerialName("bot_name") val botName: String,
    val brief: String,
    @SerialName("done_when") val doneWhen: String? = null,
    /** Kept whole: everything that is sent of a file is shown. */
    val files: List<JsonObject> = emptyList(),
    val because: String = "",
    val reply: String? = null,
    val answer: String? = null,
    @SerialName("can_always") val canAlways: Boolean = false,
)

@Serializable
data class ApprovalAsker(val name: String)

@Serializable
data class ApprovalHandoff(
    @SerialName("asked_by") val askedBy: List<ApprovalAsker> = emptyList(),
    @SerialName("task_number") val taskNumber: Long,
    @SerialName("task_title") val taskTitle: String,
    val destination: String? = null,
)

@Serializable
data class Approval(
    val id: String,
    val kind: String,
    val title: String,
    val details: String = "",
    @SerialName("agent_id") val agentId: String = "",
    @SerialName("run_id") val runId: String? = null,
    @SerialName("task_id") val taskId: String? = null,
    val status: String,
    val reason: String? = null,
    val external: ExternalAction? = null,
    /** Kept whole, so a setting this app has no words for is still shown. */
    val hire: JsonObject? = null,
    val delete: DeleteRequest? = null,
    val handoff: ApprovalHandoff? = null,
    val ask: AskRequest? = null,
    @SerialName("routine_times") val routineTimes: String? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("decided_by") val decidedBy: String? = null,
    @SerialName("decided_at") val decidedAt: Long? = null,
    /** What a newer computer says about it and this app has no words for. */
    @Transient val unknown: Set<String> = emptySet(),
)

@Serializable
data class ApprovalPayloadPart(val label: String? = null, val text: String)

@Serializable
data class ApprovalPayload(
    val parts: List<ApprovalPayloadPart>,
    val more: Boolean = false,
    val hidden: Boolean = false,
    /** What the agent's own tool did not say, in one sentence. Then this is not everything. */
    val missing: String? = null,
    /** It can only be rejected, because of what is missing. */
    @SerialName("only_no") val onlyNo: Boolean = false,
)
