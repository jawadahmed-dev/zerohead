package app.zerohead.mobile.lib

import app.zerohead.mobile.model.LibraryAttachment
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.MemoryPageInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LibraryTest {
    private fun page(path: String, at: Long?, by: String? = null) =
        MemoryPageInfo(path = path, title = path, changedAt = at, changedBy = by?.let { MemoryAuthor(it, it) })

    private fun file(id: String, at: Long, agent: String? = null) =
        MediaItem(LibraryAttachment(id = id, title = id, kind = "image", agentId = agent, createdAt = at), sourceKind = "task")

    @Test
    fun whoMadeIt() {
        fun ofPage(by: String?) = LibraryItem.Page(page("p.md", 1, by)).maker
        assertEquals("owner", ofPage("user"))
        assertEquals("agent-1", ofPage("agent:agent-1"))
        assertNull(ofPage("system"))
        assertNull(ofPage(null))
        assertEquals("agent-1", LibraryItem.File(file("f", 1, "agent-1")).maker)
        assertEquals("owner", LibraryItem.File(file("f", 1)).maker)
    }
}
