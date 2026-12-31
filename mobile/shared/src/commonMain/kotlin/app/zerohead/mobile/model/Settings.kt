package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class InstanceSettings(
    @SerialName("max_runs") val maxRuns: Int,
    @SerialName("default_max_runs") val defaultMaxRuns: Int,
    @SerialName("min_max_runs") val minMaxRuns: Int,
    @SerialName("max_max_runs") val maxMaxRuns: Int,
    @SerialName("max_runs_source") val maxRunsSource: String,
    @SerialName("runs_per_hour") val runsPerHour: Int = 12,
    @SerialName("default_runs_per_hour") val defaultRunsPerHour: Int = 12,
    @SerialName("min_runs_per_hour") val minRunsPerHour: Int = 1,
    @SerialName("max_runs_per_hour") val maxRunsPerHour: Int = 240,
    @SerialName("runs_per_hour_source") val runsPerHourSource: String = "default",
    @SerialName("run_minutes") val runMinutes: Int = 30,
    @SerialName("default_run_minutes") val defaultRunMinutes: Int = 30,
    @SerialName("min_run_minutes") val minRunMinutes: Int = 5,
    @SerialName("max_run_minutes") val maxRunMinutes: Int = 240,
    @SerialName("run_minutes_source") val runMinutesSource: String = "default",
    @SerialName("continue_after_time_limit") val continueAfterTimeLimit: Boolean = false,
    @SerialName("time_zone") val timeZone: String = "",
    @SerialName("time_zone_source") val timeZoneSource: String = "automatic",
    @SerialName("automatic_time_zone") val automaticTimeZone: String = "",
)

@Serializable
data class AgentRunUsage(
    @SerialName("company_id") val companyId: String,
    @SerialName("company_name") val companyName: String,
    @SerialName("agent_name") val agentName: String,
    val runs: Int,
    @SerialName("next_start_at") val nextStartAt: Long? = null,
)

@Serializable
data class FsDirEntry(
    val name: String,
    val path: String,
    @SerialName("is_git_repo") val isGitRepo: Boolean = false,
    @SerialName("has_children") val hasChildren: Boolean = false,
)

@Serializable
data class FsListDirsResult(
    val current: String,
    val parent: String? = null,
    val home: String,
    val roots: List<String>,
    @SerialName("current_is_git_repo") val currentIsGitRepo: Boolean,
    val entries: List<FsDirEntry>,
    val truncated: Boolean,
)

@Serializable
data class CompanySettings(
    @SerialName("agents_edit_own_instructions") val editInstructions: Boolean = false,
    @SerialName("agents_hire_without_approval") val hire: Boolean = false,
    @SerialName("agents_delete_without_approval") val delete: Boolean = false,
    @SerialName("company_skills_need_approval") val skillsApproval: Boolean = false,
    @SerialName("agents_full_subagent_control") val subagentControl: Boolean = false,
    @SerialName("granular_connector_access") val granular: Boolean = false,
    @SerialName("agents_use_all_connectors") val allConnectors: Boolean = false,
    @SerialName("outside_calls_need_approval") val outsideApproval: Boolean = true,
    @SerialName("default_workspace_mode") val workspaceMode: String = "worktree",
    @SerialName("low_trust_requires_sandbox") val lowTrustSandbox: Boolean = false,
    @SerialName("default_fallback_chain") val fallback: List<FallbackTarget> = emptyList(),
)

@Serializable
data class FallbackTarget(val adapter: String, val model: String? = null, val provider: String? = null, val effort: String? = null)

@Serializable
data class HandoffSettings(val mode: String, val paused: Boolean, val pairs: List<HandoffPair>, val revision: Long, val held: Int)

@Serializable
data class HandoffPair(@SerialName("from_id") val fromId: String, @SerialName("to_id") val toId: String)

@Serializable
data class ConnectStatus(
    val linked: Boolean,
    @SerialName("service_url") val serviceUrl: String? = null,
    @SerialName("computer_id") val computerId: String? = null,
    val account: ConnectAccount? = null,
    val relay: String,
    val detail: String? = null,
    @SerialName("retry_at") val retryAt: Long? = null,
    val devices: List<RemoteDevice> = emptyList(),
)

@Serializable
data class ConnectAccount(val email: String, val name: String)

@Serializable
data class RemoteDevice(
    @SerialName("connect_device_id") val connectId: String,
    val name: String,
    val refused: Boolean,
    val sessions: Int,
    @SerialName("last_seen_at") val lastSeenAt: Long? = null,
)

@Serializable
data class PairedDevice(
    val id: String,
    val name: String,
    @SerialName("connect_device_id") val connectId: String? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("last_seen_at") val lastSeenAt: Long? = null,
)

@Serializable
data class HarnessCheck(
    @SerialName("sign_in") val signIn: String,
    val note: String? = null,
    val problem: String? = null,
)

/** A sign-in to a tool that is going, or how the last one failed. */
@Serializable
data class HarnessSignIn(
    val state: String,
    val url: String? = null,
    val code: String? = null,
    @SerialName("takes_code") val takesCode: Boolean,
    /** Its page opens in the browser of the computer, and there is no address to give. */
    @SerialName("on_computer") val onComputer: Boolean = false,
    val error: String? = null,
)

@Serializable
data class HarnessInstall(
    val supported: Boolean,
    val command: String,
    @SerialName("vendor_url") val vendorUrl: String,
    val run: HarnessInstallRun? = null,
)

@Serializable
data class HarnessInstallRun(val state: String, val output: List<String>, val error: String? = null)

@Serializable
data class SettingsHarnessModels(
    val harness: String,
    @SerialName("account_note") val accountNote: String? = null,
    val models: List<SettingsModelOption>,
    val problem: String? = null,
)

@Serializable
data class SettingsModelOption(
    val id: String,
    val label: String,
    val secondary: Boolean = false,
    @SerialName("effort_levels") val effortLevels: List<String> = emptyList(),
)

@Serializable
data class SettingsHarnessResult(val harness: HarnessInfo, val notice: String? = null)

@Serializable
data class CompanyExport(
    val filename: String,
    @SerialName("archive_base64") val archive: String? = null,
    val preview: CompanyBundlePreview,
    val warnings: List<BundleSecretWarning>,
    @SerialName("stripped_counts") val stripped: BundleStrippedCounts,
)

@Serializable
data class CompanyBundlePreview(
    @SerialName("company_name") val companyName: String,
    val teams: List<kotlinx.serialization.json.JsonObject>,
    val agents: List<kotlinx.serialization.json.JsonObject>,
    val routines: List<kotlinx.serialization.json.JsonObject>,
    val budgets: List<kotlinx.serialization.json.JsonObject>,
    @SerialName("memory_page_count") val memoryPages: Int,
)

@Serializable
data class BundleSecretWarning(val path: String, val line: Long, val kind: String)

@Serializable
data class BundleStrippedCounts(
    @SerialName("secrets_stripped") val secrets: Int,
    @SerialName("connectors_stripped") val connectors: Int,
    @SerialName("archived_agents_stripped") val archived: Int,
    @SerialName("runtime_rows_stripped") val runtime: Int,
)

@Serializable
data class ChatBridgeChannel(
    val platform: String,
    val state: String,
    @SerialName("token_set") val tokenSet: Boolean,
    @SerialName("bot_label") val botLabel: String? = null,
    val paired: Boolean,
    @SerialName("paired_label") val pairedLabel: String? = null,
    @SerialName("pairing_expires_at") val expiresAt: Long? = null,
    val config: kotlinx.serialization.json.JsonObject,
    @SerialName("last_connected_at") val lastConnectedAt: Long? = null,
    @SerialName("last_error") val lastError: String? = null,
    @SerialName("hook_url") val hookUrl: String? = null,
)

@Serializable
data class ChatBridgePair(val platform: String, val code: String, @SerialName("expires_at") val expiresAt: Long)
