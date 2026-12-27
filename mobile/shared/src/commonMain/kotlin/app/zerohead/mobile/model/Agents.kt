package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** Why an agent starts nothing right now. Which of the others is there depends on [type]. */
@Serializable
data class AgentHold(
    val type: String,
    /** Of a budget: `company`, `team` or `agent`. */
    val scope: String? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    @SerialName("resets_at") val resetsAt: Long? = null,
    @SerialName("earliest_retry_at") val earliestRetryAt: Long? = null,
)

@Serializable
data class Agent(
    val id: String,
    val name: String,
    val title: String = "",
    val status: String = "active",
    val adapter: String = "",
    /** The tool's own settings, with `{"set": true}` in place of every secret. */
    @SerialName("adapter_config") val adapterConfig: JsonElement = JsonNull,
    val trust: String = "",
    val holds: List<AgentHold> = emptyList(),
    val independent: Boolean = false,
    @SerialName("full_subagent_control") val fullSubagentControl: Boolean? = null,
    @SerialName("reports_to") val reportsTo: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("limited_until") val limitedUntil: Long? = null,
    @SerialName("usage_limited_until") val usageLimitedUntil: Long? = null,
    @SerialName("project_ids") val projectIds: List<String> = emptyList(),
    @SerialName("default_project_id") val defaultProjectId: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class Team(
    val id: String,
    val name: String,
    @SerialName("parent_agent_id") val parentAgentId: String? = null,
    @SerialName("parent_team_id") val parentTeamId: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)
