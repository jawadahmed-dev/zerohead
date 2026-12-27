package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MemoryGraphPage(
    val path: String,
    val title: String,
    val folder: String,
    @SerialName("changed_at") val changedAt: Long? = null,
    @SerialName("changed_by") val changedBy: MemoryAuthor? = null,
    val role: String? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class MemoryGraphLink(val from: String, val to: String, val kind: String)

@Serializable
data class MemoryGraph(val pages: List<MemoryGraphPage>, val links: List<MemoryGraphLink>)
