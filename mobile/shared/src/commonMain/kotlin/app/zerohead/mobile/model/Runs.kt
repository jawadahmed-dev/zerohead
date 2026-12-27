package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Run(
    val id: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("task_id") val taskId: String? = null,
    val status: String,
    val error: String? = null,
    /** `chat`, `summary` or `work`. Older runs say nothing. */
    val purpose: String? = null,
    @SerialName("cost_e7") val costE7: Long? = null,
    @SerialName("estimated_cost_e7") val estimatedCostE7: Long? = null,
    @SerialName("seen_at") val seenAt: Long? = null,
    @SerialName("result_text") val resultText: String? = null,
    @SerialName("started_at") val startedAt: Long? = null,
    @SerialName("finished_at") val finishedAt: Long? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long = 0,
)
