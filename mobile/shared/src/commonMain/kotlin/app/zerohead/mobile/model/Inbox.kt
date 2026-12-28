package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class InboxItem(
    val id: String,
    val kind: String,
    val title: String,
    val body: String = "",
    val options: List<String> = emptyList(),
    @SerialName("agent_id") val agentId: String? = null,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("approval_id") val approvalId: String? = null,
    @SerialName("run_id") val runId: String? = null,
    @SerialName("connector_id") val connectorId: String? = null,
    @SerialName("routine_id") val routineId: String? = null,
    @SerialName("proposal_id") val proposalId: String? = null,
    /** `soul.md` or `memory.md`, for a question about an agent's own file. */
    @SerialName("bot_file_path") val botFilePath: String? = null,
    @SerialName("root_id") val rootId: String? = null,
    @SerialName("root_revision") val rootRevision: Long? = null,
    @SerialName("read_at") val readAt: Long? = null,
    @SerialName("done_at") val doneAt: Long? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long? = null,
)

@Serializable
data class Inbox(
    val items: List<InboxItem>,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("needs_count") val needsCount: Int = 0,
)

/** The kinds that wait for the owner. Everything else in the Inbox is only to read. */
private val NEEDS_ANSWER = setOf(
    "question", "action_needed", "decision", "approval", "run_limit", "team_task", "skill_proposal", "bot_file", "time_limit",
)

val InboxItem.needsYou: Boolean get() = doneAt == null && kind in NEEDS_ANSWER
val InboxItem.toRead: Boolean get() = doneAt == null && kind !in NEEDS_ANSWER && readAt == null
