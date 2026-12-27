package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Task(
    val id: String,
    val number: Long,
    val title: String,
    val description: String = "",
    val status: String,
    val kind: String = "work",
    val priority: String = "medium",
    @SerialName("assignee_agent_id") val assigneeAgentId: String? = null,
    @SerialName("assignee_team_id") val assigneeTeamId: String? = null,
    @SerialName("asked_agent_id") val askedAgentId: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("updated_at") val updatedAt: Long = 0,
) {
    val open: Boolean get() = status != "done" && status != "cancelled"
}

@Serializable
data class TaskComment(
    val id: String,
    /** `user`, `system` or `agent:<id>`. */
    val author: String,
    val body: String,
    @SerialName("created_at") val createdAt: Long,
)
