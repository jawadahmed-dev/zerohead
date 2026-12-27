package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One of the programs agents run with, and whether it is connected. */
@Serializable
data class HarnessInfo(val harness: String, val label: String, val state: String, val version: String? = null, val missing: Boolean = false)

/** Wake-ups that wait for an agent's tool or key. */
@Serializable
data class WaitingRuns(@SerialName("agent_id") val agentId: String, val runs: Int)

@Serializable
data class OpenRouterKeyState(val set: Boolean)

@Serializable
data class OpenRouterStatus(val key: OpenRouterKeyState)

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
    @SerialName("installed_notes") val installedNotes: List<ReleaseNoteEntry> = emptyList(),
    @SerialName("whats_new_unseen") val whatsNewUnseen: Boolean = false,
)
