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
