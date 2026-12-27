package app.zerohead.mobile.model

import kotlinx.serialization.Serializable

/*
 * What the app reads from the computer, a file for each group: only the fields it uses. The Rust
 * types are the source, and the group's contract test checks every name against the TypeScript
 * generated from them. States and kinds stay text, so a new one from a newer computer is shown
 * plainly and breaks nothing.
 */

@Serializable
data class Company(val id: String, val name: String)

@Serializable
data class TemplateSummary(
    val id: String,
    val name: String,
    val description: String,
    @kotlinx.serialization.SerialName("team_count") val teams: Int,
    @kotlinx.serialization.SerialName("agent_count") val agents: Int,
    @kotlinx.serialization.SerialName("routine_count") val routines: Int,
    @kotlinx.serialization.SerialName("memory_page_count") val memoryPages: Int,
)

@Serializable
data class BundlePreview(
    @kotlinx.serialization.SerialName("company_name") val name: String,
    val teams: List<kotlinx.serialization.json.JsonObject>,
    val agents: List<kotlinx.serialization.json.JsonObject>,
    val routines: List<kotlinx.serialization.json.JsonObject>,
    val budgets: List<kotlinx.serialization.json.JsonObject>,
    @kotlinx.serialization.SerialName("memory_page_count") val memoryPages: Int,
)

@Serializable
data class AgentHarnessMapping(
    @kotlinx.serialization.SerialName("agent_slug") val id: String,
    @kotlinx.serialization.SerialName("agent_name") val name: String,
    @kotlinx.serialization.SerialName("recommended_adapter") val recommended: String,
    @kotlinx.serialization.SerialName("target_adapter") val target: String,
    val connected: Boolean,
    val remapped: Boolean,
)

@Serializable
data class ImportPreview(
    val preview: BundlePreview,
    val agents: List<AgentHarnessMapping>,
    @kotlinx.serialization.SerialName("connected_harnesses") val connectedHarnesses: List<String>,
    val warnings: List<String>,
)
