package app.zerohead.mobile.lib

import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryPageInfo

/* A port of `web/src/lib/library.ts`. */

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

/**
 * Pages and files in one list, newest first, and how many are held back. The computer gives files in
 * parts, so what is older than the last file it gave waits until the next part is there: else a file
 * would come up above it later.
 */
fun mergeLibrary(pages: List<MemoryPageInfo>, media: List<MediaItem>, moreMedia: Boolean): Pair<List<LibraryItem>, Int> {
    val all = (pages.map(LibraryItem::Page) + media.map(LibraryItem::File)).sortedWith(compareByDescending<LibraryItem> { it.at }.thenBy { it.key })
    val last = if (moreMedia) media.lastOrNull()?.attachment?.createdAt else null
    val items = if (last == null) all else all.filter { it.at >= last }
    return items to all.size - items.size
}
