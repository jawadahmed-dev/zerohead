package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One step after the first: who does what. */
@Serializable
data class NextStep(@SerialName("agent_id") val agentId: String, val instructions: String = "")

@Serializable
data class OccasionStep(
    @SerialName("agent_id") val agentId: String,
    val instructions: String = "",
    val state: String,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("task_number") val taskNumber: Long? = null,
    @SerialName("task_status") val taskStatus: String? = null,
)

/** One time a routine was due, or one event of a trigger, with the steps it goes through. */
@Serializable
data class Occasion(
    val id: String,
    val title: String,
    val state: String,
    val steps: List<OccasionStep>,
    /** The step it is at, counted from 0. */
    val position: Int,
    val why: String? = null,
    @SerialName("can_go_on") val canGoOn: Boolean = false,
    /** The agent of the next step is gone, so going on needs another one. */
    @SerialName("needs_agent") val needsAgent: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long = 0,
)

/** Empty for a task that is no step. */
@Serializable
data class StepsOfTask(val occasion: Occasion? = null)
