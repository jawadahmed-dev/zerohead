package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Money is counted in units of $0.0000001 (`_e7`), whole numbers. */
@Serializable
data class Budget(
    val id: String,
    /** `company`, `team` or `agent`. */
    val scope: String,
    @SerialName("agent_id") val agentId: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("limit_e7") val limitE7: Long,
    @SerialName("warn_percent") val warnPercent: Int = 80,
    @SerialName("hard_stop") val hardStop: Boolean = true,
    @SerialName("reservation_e7") val reservationE7: Long = 0,
)

/** Spend that could not be recorded: nothing starts until the owner acknowledges it. */
@Serializable
data class SpendFault(@SerialName("raised_at") val raisedAt: Long, val detail: String = "")

@Serializable
data class Budgets(val budgets: List<Budget> = emptyList(), val fault: SpendFault? = null)

@Serializable
data class CostRow(
    @SerialName("agent_id") val agentId: String? = null,
    val day: String? = null,
    @SerialName("cost_e7") val costE7: Long,
    @SerialName("estimated_cost_e7") val estimatedCostE7: Long = 0,
    /** Used, with a price nobody knows. Never said as $0. */
    @SerialName("unpriced_input_tokens") val unpricedInputTokens: Long = 0,
    @SerialName("unpriced_output_tokens") val unpricedOutputTokens: Long = 0,
)
