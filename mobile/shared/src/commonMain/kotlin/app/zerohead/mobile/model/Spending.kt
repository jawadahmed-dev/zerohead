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
data class SpendFault(
    @SerialName("raised_at") val raisedAt: Long,
    val detail: String = "",
    @SerialName("run_id") val runId: String? = null,
)

@Serializable
data class Budgets(val budgets: List<Budget> = emptyList(), val fault: SpendFault? = null)

@Serializable
data class CostRow(
    @SerialName("agent_id") val agentId: String? = null,
    val day: String? = null,
    val source: String? = null,
    @SerialName("cost_e7") val costE7: Long,
    @SerialName("estimated_cost_e7") val estimatedCostE7: Long = 0,
    /** Used, with a price nobody knows. Never said as $0. */
    @SerialName("unpriced_input_tokens") val unpricedInputTokens: Long = 0,
    @SerialName("unpriced_output_tokens") val unpricedOutputTokens: Long = 0,
)

@Serializable
data class BudgetIncident(
    val id: String,
    @SerialName("budget_scope") val budgetScope: String,
    @SerialName("budget_agent_id") val budgetAgentId: String? = null,
    @SerialName("budget_team_id") val budgetTeamId: String? = null,
    @SerialName("agent_id") val agentId: String? = null,
    val kind: String,
    val month: String,
    @SerialName("spend_e7") val spendE7: Long,
    @SerialName("limit_e7") val limitE7: Long,
    @SerialName("reservation_e7") val reservationE7: Long,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class IncidentPage(
    val incidents: List<BudgetIncident> = emptyList(),
    @SerialName("next_before") val nextBefore: String? = null,
)

@Serializable
data class UsageWindow(
    val adapter: String,
    val label: String,
    @SerialName("used_pct") val usedPercent: Double,
    @SerialName("resets_at") val resetsAt: Long? = null,
    @SerialName("observed_at") val observedAt: Long,
)

@Serializable
data class AdapterCooldown(
    val adapter: String,
    @SerialName("model_key") val modelKey: String = "",
    val reason: String,
    @SerialName("until_at") val untilAt: Long,
)
