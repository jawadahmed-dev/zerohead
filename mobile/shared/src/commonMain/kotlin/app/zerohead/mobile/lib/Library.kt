package app.zerohead.mobile.lib

import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryPageInfo


/** What the Library holds: a page the team wrote, or a file it made or was given. */
sealed interface LibraryItem {
    val key: String
    val at: Long

    /** "owner", an agent's ID, or null when the computer cannot say. */
    val maker: String?

    data class Page(val page: MemoryPageInfo) : LibraryItem {
        override val key get() = "page:${page.path}"
        override val at get() = page.changedAt ?: 0
        override val maker get() = when (val id = page.changedBy?.id) {
            null, "", "system" -> null
            "user" -> "owner"
            else -> id.removePrefix("agent:")
        }
    }

    data class File(val media: MediaItem) : LibraryItem {
        override val key get() = "media:${media.attachment.id}"
        override val at get() = media.attachment.createdAt
        override val maker get() = media.attachment.agentId ?: "owner"
    }
}
