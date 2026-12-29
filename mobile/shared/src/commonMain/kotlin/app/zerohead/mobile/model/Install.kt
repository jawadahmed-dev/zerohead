package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One of the programs agents run with, and whether it is connected. */
@Serializable
data class HarnessInfo(
    val harness: String,
    val label: String,
    val state: String,
    val version: String? = null,
    val missing: Boolean = false,
    val program: String = "",
    val path: String? = null,
    @SerialName("settings_file") val settingsFile: String? = null,
    val check: HarnessCheck? = null,
    val install: HarnessInstall? = null,
    @SerialName("can_sign_in") val canSignIn: Boolean = false,
    @SerialName("signing_in") val signingIn: HarnessSignIn? = null,
    /** What it needs and cannot do, to be read before it is chosen. */
    val notes: List<String> = emptyList(),
    val abilities: ToolAbilities? = null,
)

/** What a tool said it can do. */
@Serializable
data class ToolAbilities(
    val pictures: Boolean,
    @SerialName("goes_on") val goesOn: Boolean,
)

/** Wake-ups that wait for an agent's tool or key. */
@Serializable
data class WaitingRuns(@SerialName("agent_id") val agentId: String, val runs: Int)

@Serializable
data class OpenRouterKeyState(val set: Boolean)

@Serializable
data class OpenRouterStatus(
    val key: OpenRouterKeyState,
    @SerialName("verified_at") val verifiedAt: Long? = null,
    val error: String? = null,
)

@Serializable
data class UpdatePhase(val state: String, val version: String? = null)

@Serializable
data class ReleaseNoteEntry(val version: String, val date: String? = null, val notes: String)

@Serializable
data class UpdateStatus(
    val mode: String,
    val running: String,
    val available: String? = null,
    val phase: UpdatePhase,
    @SerialName("runs_going") val runsGoing: Int = 0,
    @SerialName("available_notes") val availableNotes: List<ReleaseNoteEntry> = emptyList(),
    @SerialName("installed_notes") val installedNotes: List<ReleaseNoteEntry> = emptyList(),
    @SerialName("whats_new_unseen") val whatsNewUnseen: Boolean = false,
    @SerialName("checked_at") val checkedAt: Long? = null,
    @SerialName("finished_at") val finishedAt: Long? = null,
    @SerialName("last_error") val lastError: String? = null,
    val result: String? = null,
    val detail: String? = null,
    @SerialName("can_update") val canUpdate: Boolean = false,
    @SerialName("why_not") val whyNot: String? = null,
)
