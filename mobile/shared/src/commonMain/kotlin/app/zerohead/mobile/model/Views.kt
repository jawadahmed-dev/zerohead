package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SavedLens(
    val id: String,
    val title: String,
    val description: String? = null,
    val sections: List<LensPart> = emptyList(),
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
data class LensPart(
    val kind: String,
    val status: List<String> = emptyList(),
    @SerialName("team_id") val teamId: String? = null,
    val limit: Int = 8,
    @SerialName("team_ids") val teamIds: List<String>? = null,
    val filter: String = "all",
    @SerialName("include_paused") val includePaused: Boolean = false,
    val days: Int = 7,
)

@Serializable
data class ViewEntity(val kind: String, val id: String)

@Serializable
data class ViewResult(
    val kind: String,
    val title: String? = null,
    val refs: List<ViewEntity> = emptyList(),
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val footnote: String? = null,
)
