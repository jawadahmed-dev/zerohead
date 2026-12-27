package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TrackerWrite(
    @SerialName("integration_id") val integrationId: String,
    @SerialName("integration_name") val integrationName: String,
    val kind: String,
    @SerialName("task_id") val taskId: String,
    @SerialName("task_number") val taskNumber: Long,
    @SerialName("external_id") val externalId: String,
    @SerialName("external_key") val externalKey: String,
    @SerialName("external_url") val externalUrl: String,
    val actor: String,
    val action: TrackerWriteAction,
)

@Serializable
data class TrackerWriteAction(
    val type: String,
    @SerialName("from_status") val fromStatus: String? = null,
    @SerialName("to_status") val toStatus: String? = null,
    @SerialName("external_state_id") val externalStateId: String? = null,
    @SerialName("external_state_name") val externalStateName: String? = null,
    @SerialName("comment_id") val commentId: String? = null,
    val body: String? = null,
)
