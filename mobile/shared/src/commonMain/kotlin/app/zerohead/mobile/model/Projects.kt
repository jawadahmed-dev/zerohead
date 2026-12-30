package app.zerohead.mobile.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

@Serializable
data class Project(
    val id: String,
    val name: String,
    val path: String = "",
    @SerialName("workspace_mode") val workspaceMode: String? = null,
    @SerialName("base_branch") val baseBranch: String? = null,
    @SerialName("sandbox_mode") val sandboxMode: String? = null,
    @SerialName("environment_config") val environmentConfig: JsonObject? = null,
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
data class ProjectGit(
    @SerialName("is_git_repo") val isGitRepo: Boolean,
    @SerialName("default_branch") val defaultBranch: String? = null,
)

@Serializable
data class EnvironmentCheck(val ok: Boolean, val detail: String)

@Serializable
data class WorkSettings(
    @SerialName("default_workspace_mode") val defaultWorkspaceMode: String? = null,
    @SerialName("agents_edit_own_instructions") val agentsCanEditOwnInstructions: Boolean = false,
    @SerialName("agents_full_subagent_control") val agentsFullSubagentControl: Boolean = false,
    @SerialName("granular_connector_access") val granularConnectorAccess: Boolean = false,
    @SerialName("agents_use_all_connectors") val agentsUseAllConnectors: Boolean = false,
    @SerialName("outside_calls_need_approval") val outsideCallsNeedApproval: Boolean? = null,
    @SerialName("default_fallback_chain") val defaultFallbackChain: List<AgentFallback> = emptyList(),
)

@Serializable
data class Routine(
    val id: String,
    val title: String,
    val instructions: String = "",
    @SerialName("agent_id") val agentId: String,
    val schedule: RoutineSchedule,
    @SerialName("time_zone") val timeZone: String = "UTC",
    val paused: Boolean = false,
    val notify: String = "each_time",
    @SerialName("next_due_at") val nextDueAt: Long? = null,
    @SerialName("last_note") val lastNote: String? = null,
    @SerialName("last_at") val lastAt: Long? = null,
    /** `created`, `skipped` or `paused`: what came of the last due time. */
    @SerialName("last_outcome") val lastOutcome: String? = null,
    /** The task it made that is still open. */
    @SerialName("open_task_id") val openTaskId: String? = null,
    /** What follows its task, from level 89. */
    val steps: List<NextStep> = emptyList(),
    @SerialName("last_occasion") val lastOccasion: Occasion? = null,
)

@Serializable
data class RoutineSchedule(
    val kind: String, val at: String? = null, val days: List<String> = emptyList(), val hours: Int? = null,
    val also: List<String> = emptyList(),
) {
    val times get() = listOfNotNull(at) + also
}

@Serializable
data class ActivityEntry(
    val id: String,
    val actor: String,
    val action: String,
    @SerialName("entity_type") val entityType: String,
    @SerialName("entity_id") val entityId: String,
    val details: JsonElement = JsonNull,
    @SerialName("created_at") val createdAt: Long,
)
