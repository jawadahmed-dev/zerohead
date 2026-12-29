package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class ConnectorComposio(val toolkit: String, @SerialName("account_status") val accountStatus: String, val version: String = "")

@Serializable
data class ConnectorSignIn(@SerialName("app_id") val appId: String, val account: String? = null, @SerialName("needs_sign_in") val needsSignIn: Boolean,
    /** Only for an app that limits the calls of a day. */
    @SerialName("calls_last_day") val callsLastDay: Int? = null, @SerialName("free_calls_per_day") val freeCallsPerDay: Int? = null,
)

@Serializable
data class Connector(
    val id: String,
    val kind: String,
    val name: String,
    val enabled: Boolean,
    val composio: ConnectorComposio? = null,
    @SerialName("sign_in") val signIn: ConnectorSignIn? = null,
    val slug: String = "",
    val url: String = "",
    val approval: ConnectorRule = ConnectorRule("always"),
    val auth: ConnectorAuth = ConnectorAuth(),
    val headers: Map<String, String> = emptyMap(),
    val preset: String? = null,
    @SerialName("disabled_tools") val disabledTools: List<String> = emptyList(),
    @SerialName("credential_set") val credentialSet: Boolean = false,
)

@Serializable
data class TriggerHold(val cap: String, val limit: Int, val since: Long = 0)

@Serializable
data class Trigger(
    val id: String,
    @SerialName("connector_id") val connectorId: String,
    val toolkit: String,
    val name: String,
    val rule: String,
    val resume: String,
    val paused: Boolean,
    val held: TriggerHold? = null,
    val config: JsonObject = JsonObject(emptyMap()),
    @SerialName("agent_id") val agentId: String? = null,
    val template: String? = null,
    @SerialName("per_hour") val perHour: Int = 1,
    @SerialName("per_day") val perDay: Int = 5,
    @SerialName("open_task_id") val openTaskId: String? = null,
    @SerialName("tasks_today") val tasksToday: Int = 0,
    @SerialName("last_event_at") val lastEventAt: Long? = null,
    /** What follows a task it makes, from level 89. */
    val steps: List<NextStep> = emptyList(),
    @SerialName("last_occasion") val lastOccasion: Occasion? = null,
)

@Serializable
data class ConnectorRule(val type: String, val tools: List<String> = emptyList()) {
    fun asks(tool: String) = when (type) {
        "never" -> false
        "only" -> tool in tools
        "all_except" -> tool !in tools
        else -> true
    }
}

@Serializable
data class ConnectorAuth(val type: String = "none", val name: String? = null)

@Serializable
data class ConnectorGrant(
    @SerialName("agent_id") val agentId: String,
    val scope: ConnectorRule,
)

@Serializable
data class ConnectorToolInfo(
    val name: String,
    val description: String = "",
    @SerialName("needs_approval") val needsApproval: Boolean = true,
    @SerialName("read_only") val readOnly: Boolean = false,
)

@Serializable
data class ConnectorToolList(
    val ok: Boolean = true,
    val tools: List<ConnectorToolInfo> = emptyList(),
    @SerialName("skipped_total") val skippedTotal: Int = 0,
    val error: ConnectorTestError? = null,
    /** The first of those that are not passed on. */
    val skipped: List<ConnectorSkippedTool> = emptyList(),
)

@Serializable
data class ConnectorTestError(val kind: String, val detail: String = "")

@Serializable
data class ConnectorSkippedTool(val name: String, val reason: String = "")

@Serializable
data class ComposioTools(
    val tools: List<ConnectorToolInfo>,
    @SerialName("skipped_total") val skippedTotal: Int = 0,
    @SerialName("pinned_version") val pinnedVersion: String,
    @SerialName("latest_version") val latestVersion: String? = null,
    val skipped: List<ConnectorSkippedTool> = emptyList(),
)

@Serializable
data class ConnectorCall(
    val id: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("exposed_name") val exposedName: String,
    @SerialName("started_at") val startedAt: Long,
    val status: String,
    val detail: String? = null,
    @SerialName("arguments_summary") val argumentsSummary: String = "",
    @SerialName("result_summary") val resultSummary: String? = null,
    @SerialName("duration_ms") val durationMs: Long = 0,
    /** It ran on the owner's yes. */
    val approved: Boolean = false,
    @SerialName("approval_id") val approvalId: String? = null,
)

@Serializable
data class ConnectorCallPage(val calls: List<ConnectorCall>, @SerialName("next_before") val older: String? = null)

@Serializable
data class SignInApp(
    val id: String,
    val name: String,
    val summary: String,
    val can: List<String> = emptyList(),
    val note: String? = null,
    @SerialName("sign_in") val waiting: AppSignIn? = null,
)

/** Only the status is retained. The sign-in address is passed straight to the phone browser. */
@Serializable
data class AppSignIn(
    val id: String,
    val state: String,
    @SerialName("connector_id") val connectorId: String? = null,
    @SerialName("only_on_computer") val onlyOnComputer: Boolean = false,
)

@Serializable
data class AppSignInCatalog(val apps: List<SignInApp>, val unavailable: String? = null)

@Serializable
data class ComposioToolkit(
    val slug: String,
    val name: String,
    val description: String = "",
    @SerialName("auth_schemes") val authSchemes: List<String> = emptyList(),
    @SerialName("managed_auth_schemes") val managed: List<String> = emptyList(),
) {
    val needsKey get() = managed.none { it.equals("oauth2", true) || it.equals("oauth1", true) } && authSchemes.any { it.equals("api_key", true) }
}

@Serializable
data class ComposioAccount(
    @SerialName("connector_id") val connectorId: String,
    val status: String,
    @SerialName("pinned_version") val pinnedVersion: String,
    @SerialName("latest_version") val latestVersion: String? = null,
)

@Serializable
data class ComposioAccounts(
    val accounts: List<ComposioAccount>,
    @SerialName("calls_this_month") val callsThisMonth: Int = 0,
)

@Serializable
data class TriggerType(val slug: String, val name: String, val description: String = "", val config: JsonObject = JsonObject(emptyMap()))

@Serializable
data class TriggerEvent(
    val id: String,
    val summary: String,
    val outcome: String,
    val detail: String? = null,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("received_at") val receivedAt: Long = 0,
    val payload: JsonElement? = null,
)

@Serializable
data class ConnectorPreset(
    val id: String,
    val name: String,
    val auth: ConnectorAuth,
    val servers: List<ConnectorPresetServer>,
    @SerialName("status_note") val statusNote: String,
    val credential: String,
)

@Serializable
data class ConnectorPresetServer(val slug: String, val name: String)

@Serializable
data class ComposioCliView(
    val phase: String,
    val offered: Boolean = false,
    val calls: String = "none",
    val install: ComposioInstaller = ComposioInstaller(),
)

@Serializable
data class ComposioInstaller(val command: String? = null, val error: String? = null)

@Serializable
data class TriggerDelivery(val on: Boolean, val linked: Boolean)
