package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class Run(
    val id: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("task_id") val taskId: String? = null,
    val status: String,
    val error: String? = null,
    /** Its time was over, and its work goes on by itself in the next run. */
    val continues: Boolean = false,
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
    @SerialName("effective_adapter") val effectiveAdapter: String? = null,
    @SerialName("effective_model") val effectiveModel: String? = null,
    @SerialName("effective_effort") val effectiveEffort: String? = null,
    @SerialName("model_source") val modelSource: String? = null,
    @SerialName("fallback_reason") val fallbackReason: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("exit_code") val exitCode: Int? = null,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("worktree_branch") val worktreeBranch: String? = null,
)

/** It ended before it was done, and nothing goes on by itself. */
val Run.fell: Boolean get() = status == "failed" || status == "timed_out" && !continues

@Serializable
data class RunLogEntry(val seq: Long, val at: Long, val event: JsonObject)
