package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SkillSummary(
    val path: String, val slug: String, val scope: String, val name: String,
    val description: String = "",
    @SerialName("when_to_use") val whenToUse: String = "",
    val slash: String = "",
    val triggers: List<String> = emptyList(),
    @SerialName("read_only") val readOnly: Boolean = false,
    @SerialName("frontmatter_error") val frontmatterError: String? = null,
    @SerialName("source_name") val sourceName: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("applies_to") val appliesTo: SkillAppliesTo = SkillAppliesTo(),
    val stats: SkillStats = SkillStats(),
)

@Serializable
data class SkillStats(
    val uses: Int = 0,
    @SerialName("thumbs_up") val up: Int = 0,
    @SerialName("thumbs_down") val down: Int = 0,
)

@Serializable
data class SkillAppliesTo(val teams: List<String> = emptyList(), val agents: List<String> = emptyList())

@Serializable
data class SkillArgument(val name: String, val description: String? = null, val required: Boolean = false, val default: String? = null)

@Serializable
data class SkillFrontmatter(
    val name: String? = null,
    val description: String? = null,
    @SerialName("when_to_use") val whenToUse: String? = null,
    val triggers: List<String> = emptyList(),
    @SerialName("applies_to") val appliesTo: SkillAppliesTo = SkillAppliesTo(),
    @SerialName("required_connectors") val requiredConnectors: List<String> = emptyList(),
    val slash: String? = null,
    @SerialName("user_invocable") val userInvocable: Boolean? = null,
    @SerialName("argument_hint") val argumentHint: String? = null,
    val arguments: List<SkillArgument> = emptyList(),
    val surfaces: List<String> = emptyList(),
    @SerialName("default_model") val defaultModel: String? = null,
    @SerialName("default_effort") val defaultEffort: String? = null,
)

@Serializable
data class SkillDetail(
    val summary: SkillSummary,
    val frontmatter: SkillFrontmatter,
    val body: String,
    val raw: String,
    val revision: String,
    @SerialName("recent_changes") val changes: List<MemoryChange> = emptyList(),
    @SerialName("recent_uses") val uses: List<SkillUse> = emptyList(),
    @SerialName("recent_feedback") val feedback: List<SkillFeedback> = emptyList(),
)

@Serializable
data class SkillUse(
    val id: String,
    @SerialName("run_id") val runId: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class SkillFeedback(val id: String, val rating: String, val note: String, @SerialName("run_id") val runId: String)

@Serializable
data class SkillSource(
    val id: String,
    val name: String,
    val path: String,
    @SerialName("skill_count") val count: Int,
    @SerialName("last_error") val lastError: String? = null,
)

@Serializable
data class SkillScanEntry(
    val slug: String, val name: String, val exists: Boolean,
    @SerialName("when_to_use") val whenToUse: String = "",
)

@Serializable
data class SlashEntry(
    val name: String, val label: String, val description: String, val kind: String,
    @SerialName("skill_path") val skillPath: String? = null,
    @SerialName("skill_scope") val skillScope: String? = null,
    @SerialName("qualified_name") val qualifiedName: String = "",
    @SerialName("requires_qualification") val requiresQualification: Boolean = false,
    @SerialName("argument_hint") val argumentHint: String? = null,
    @SerialName("runs_without_args") val runsWithoutArgs: Boolean = false,
) {
    val command get() = if (requiresQualification) qualifiedName else name
}
