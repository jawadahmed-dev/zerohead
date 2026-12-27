package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** [id] is `user`, `system` or `agent:<id>`. */
@Serializable
data class MemoryAuthor(val id: String, val name: String = "")

@Serializable
data class MemoryProposal(
    val id: String,
    val path: String,
    val content: String,
    val author: MemoryAuthor,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class MemoryPageInfo(
    val path: String,
    val title: String,
    @SerialName("changed_at") val changedAt: Long? = null,
    @SerialName("changed_by") val changedBy: MemoryAuthor? = null,
)

@Serializable
data class MemoryPage(
    val path: String,
    val title: String,
    val content: String,
    val revision: String,
    @SerialName("changed_at") val changedAt: Long? = null,
    @SerialName("changed_by") val changedBy: MemoryAuthor? = null,
)

@Serializable
data class MemorySnippet(val text: String, val matched: Boolean = false)

@Serializable
data class MemoryHit(
    val path: String,
    val title: String,
    val snippet: List<MemorySnippet> = emptyList(),
    val scope: String? = null,
)

@Serializable
data class MemoryChangedPath(val path: String, val action: String)

@Serializable
data class MemoryChange(
    val id: String,
    val message: String,
    @SerialName("author_name") val authorName: String,
    @SerialName("changed_at") val changedAt: Long,
    val paths: List<MemoryChangedPath>,
)

@Serializable
data class MemoryChangePage(val changes: List<MemoryChange>, @SerialName("next_before") val older: String? = null)
