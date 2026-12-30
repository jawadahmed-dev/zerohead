package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class UiBlock(
    val id: String,
    @SerialName("company_id") val companyId: String? = null,
    @SerialName("agent_id") val agentId: String? = null,
    @SerialName("run_id") val runId: String? = null,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("comment_id") val commentId: String? = null,
    @SerialName("assistant_message_id") val assistantMessageId: String? = null,
    @SerialName("inbox_item_id") val inboxItemId: String? = null,
    val kind: String,
    val status: String,
    val payload: JsonObject,
    val resolution: JsonObject? = null,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("resolved_at") val resolvedAt: Long? = null,
)
