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
    val adapter: String? = null,
    /** Which of the tool's usage windows is full. */
    val label: String? = null,
    val reasons: List<String> = emptyList(),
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
    @SerialName("reports_to") val reportsTo: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("limited_until") val limitedUntil: Long? = null,
    @SerialName("usage_limited_until") val usageLimitedUntil: Long? = null,
    @SerialName("project_ids") val projectIds: List<String> = emptyList(),
    @SerialName("default_project_id") val defaultProjectId: String? = null,
    val instructions: String = "",
    @SerialName("instructions_author") val instructionsAuthor: String? = null,
    @SerialName("heartbeat_interval_s") val heartbeatInterval: Int? = null,
    @SerialName("can_edit_own_instructions") val canEditOwnInstructions: Boolean? = null,
    @SerialName("use_all_connectors") val useAllConnectors: Boolean? = null,
    @SerialName("full_subagent_control") val fullSubagentControl: Boolean? = null,
    @SerialName("browser_enabled") val browserEnabled: Boolean = false,
    @SerialName("workspace_mode") val workspaceMode: String? = null,
    @SerialName("fallback_mode") val fallbackMode: String? = null,
    @SerialName("fallback_chain") val fallbackChain: List<AgentFallback> = emptyList(),
    @SerialName("archived_at") val archivedAt: Long? = null,
    @SerialName("deleted_at") val deletedAt: Long? = null,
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

@Serializable
data class AgentFallback(val adapter: String, val model: String? = null, val provider: String? = null, val effort: String? = null)

@Serializable
data class AgentBotFiles(
    @SerialName("agent_id") val agentId: String,
    val revision: Long,
    @SerialName("company_read") val companyRead: Boolean = false,
    val files: List<AgentBotFile> = emptyList(),
)

/** [shortened] when [observed] or [diff] was left out. Either of them is enough to see the whole change. */
@Serializable
data class AgentBotFile(
    val path: String,
    val approved: String = "",
    val state: String,
    @SerialName("observed_hash") val observedHash: String? = null,
    val observed: String? = null,
    val diff: String? = null,
    val shortened: Boolean = false,
    @SerialName("review_id") val reviewId: String? = null,
    val proposal: AgentFileProposal? = null,
    val long: Boolean = false,
    val lookalikes: List<String> = emptyList(),
    val problem: String? = null,
)

@Serializable
data class AgentFileProposal(@SerialName("review_id") val reviewId: String, val text: String, val message: String = "")

@Serializable
data class AgentModel(
    val id: String,
    val label: String,
    val description: String? = null,
    @SerialName("resolved_id") val resolvedId: String? = null,
    @SerialName("effort_levels") val effortLevels: List<String> = emptyList(),
    @SerialName("default_effort") val defaultEffort: String? = null,
    @SerialName("is_default") val isDefault: Boolean = false,
    val secondary: Boolean = false,
    @SerialName("context_window") val contextWindow: Long? = null,
    /** Where a level is a model of its own to the tool. */
    @SerialName("effort_model_ids") val effortModelIds: Map<String, String> = emptyMap(),
    @SerialName("subscription_note") val subscriptionNote: String? = null,
)

@Serializable
data class AgentModelCatalog(
    val harness: String,
    val models: List<AgentModel> = emptyList(),
    @SerialName("account_note") val accountNote: String? = null,
    val problem: String? = null,
    /** `discovered`: the tool was asked. */
    val source: String? = null,
    @SerialName("fetched_at") val fetchedAt: Long? = null,
)

@Serializable
data class AgentConnectorGrant(
    @SerialName("connector_id") val connectorId: String,
    val scope: JsonElement,
)

@Serializable
data class AgentConnectorCall(
    val id: String,
    @SerialName("exposed_name") val exposedName: String,
    val status: String,
    @SerialName("started_at") val startedAt: Long,
    @SerialName("duration_ms") val durationMs: Long,
    val approved: Boolean = false,
    val detail: String? = null,
    @SerialName("approval_id") val approvalId: String? = null,
    @SerialName("arguments_summary") val argumentsSummary: String = "",
    @SerialName("result_summary") val resultSummary: String? = null,
)

@Serializable
data class AgentConnectorCalls(
    val calls: List<AgentConnectorCall> = emptyList(),
    @SerialName("next_before") val nextBefore: String? = null,
)
