package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/* Saving everything to a file, setting up from one, and why all agents wait (`plan/61` §5 and §11). */

@Serializable
data class OutsideFolder(val project: String, val path: String)

@Serializable
data class BackupPart(val name: String, val bytes: Long, val files: Int)

@Serializable
data class BackupRename(val original: String, @SerialName("saved_as") val savedAs: String)

/** Work in a task that no commit has yet. It travels beside the companies and is not put back by itself. */
@Serializable
data class TaskPatchFile(val title: String, val project: String, val patch: String? = null, val bundle: String? = null)

/** How large the file will be. */
@Serializable
data class BackupPlan(
    val companies: List<String>,
    val bytes: Long,
    @SerialName("folders_outside") val foldersOutside: List<OutsideFolder>,
)

/** What is in a file: what `restore.check` finds, and what was written when a save is done. */
@Serializable
data class RestoreCheck(
    val companies: List<String>,
    val computer: String,
    /** When it was written, as in "2026-12-29T13:05:00Z". */
    val date: String,
    @SerialName("folders_outside") val foldersOutside: List<OutsideFolder>,
    @SerialName("linked_skills") val linkedSkills: List<String>,
    /** What is on this computer now and would make room. */
    val replaces: List<BackupPart>,
    val version: String,
    val system: String,
    val bytes: Long,
    /** What stayed behind, by zerohead's own names. */
    val excluded: List<String>,
    val renamed: List<BackupRename>,
    val uncommitted: List<TaskPatchFile>,
)

@Serializable
data class BackupStatus(
    val phase: String,
    val bytes: Long = 0,
    @SerialName("total_bytes") val totalBytes: Long = 0,
    val message: String = "",
    val report: RestoreCheck? = null,
    /** Which job it is about, as whoever began it chose. Empty when zerohead knows of none. */
    val id: String = "",
    /** `save`, `restore`, or `look` for what only counts or reads. */
    val kind: String = "",
)

/** What is left to do after setting up from a file. */
@Serializable
data class RestoreChecklist(
    /** What was here before. It was kept. */
    val previous: List<BackupPart> = emptyList(),
    /** Why the last try left everything as it was. */
    val problem: String? = null,
    val programs: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
    @SerialName("environment_names") val environmentNames: List<String> = emptyList(),
    @SerialName("waiting_tasks") val waitingTasks: Int = 0,
    val routines: List<String> = emptyList(),
    @SerialName("chat_bridges") val chatBridges: List<String> = emptyList(),
    @SerialName("linked_skills") val linkedSkills: List<String> = emptyList(),
    /** The one the file came from. Empty when this data never came from a file. */
    val computer: String = "",
    val held: Boolean = false,
    @SerialName("ai_tools") val aiTools: List<String> = emptyList(),
    @SerialName("project_folders") val projectFolders: List<OutsideFolder> = emptyList(),
    val apps: List<String> = emptyList(),
    val triggers: List<String> = emptyList(),
    val whatsapp: Boolean = false,
    val whisper: Boolean = false,
    val browser: Boolean = false,
    val renamed: List<BackupRename> = emptyList(),
    val uncommitted: List<TaskPatchFile> = emptyList(),
)

/** One reason why no agent of this computer starts. [detail] is the name of the other computer, where there is one. */
@Serializable
data class AgentsHold(val reason: String, val since: Long, val detail: String? = null)

@Serializable
data class AgentsHoldStatus(val holds: List<AgentsHold>)

/** No `toString` of its own fields: this is a password. */
@Serializable
data class SuggestedPassword(val password: String) {
    override fun toString() = "SuggestedPassword"
}
