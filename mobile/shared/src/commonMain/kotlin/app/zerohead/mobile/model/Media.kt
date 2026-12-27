package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LibraryAttachment(
    val id: String,
    val title: String,
    val kind: String,
    val caption: String? = null,
    val url: String? = null,
    val bytes: Long? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("run_id") val runId: String? = null,
    @SerialName("comment_id") val commentId: String? = null,
    @SerialName("message_id") val messageId: String? = null,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("chat_id") val chatId: String? = null,
    @SerialName("agent_id") val agentId: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class MediaItem(
    val attachment: LibraryAttachment,
    @SerialName("source_kind") val sourceKind: String,
    @SerialName("assistant_id") val assistantId: String? = null,
    @SerialName("task_number") val taskNumber: Long? = null,
    @SerialName("task_title") val taskTitle: String? = null,
    @SerialName("agent_name") val agentName: String? = null,
    @SerialName("chat_title") val chatTitle: String? = null,
)

@Serializable
data class MediaPageResult(
    val items: List<MediaItem>,
    @SerialName("next_cursor") val next: String? = null,
    @SerialName("total_count") val total: Int,
)
