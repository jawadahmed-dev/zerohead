package app.zerohead.mobile.lib

import app.zerohead.mobile.model.LibraryAttachment
import app.zerohead.mobile.model.MediaItem
import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.MemoryPageInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The cases of `web/src/lib/library.test.ts`. */
class LibraryTest {
    private fun page(path: String, at: Long?, by: String? = null) =
        MemoryPageInfo(path = path, title = path, changedAt = at, changedBy = by?.let { MemoryAuthor(it, it) })

    private fun file(id: String, at: Long, agent: String? = null) =
        MediaItem(LibraryAttachment(id = id, title = id, kind = "image", agentId = agent, createdAt = at), sourceKind = "task")

    private fun keys(merged: Pair<List<LibraryItem>, Int>) = merged.first.map { it.key }

    private val pages = listOf(page("old.md", 10), page("new.md", 50), page("undated.md", null), page("mid.md", 30))
    private val files = listOf(file("b", 40), file("a", 20))

    @Test
    fun newestFirstAndAPageWithNoDateLast() {
        val all = mergeLibrary(pages, files, false)
        assertEquals(listOf("page:new.md", "media:b", "page:mid.md", "media:a", "page:old.md", "page:undated.md"), keys(all))
        assertEquals(0, all.second)
    }

    @Test
    fun whatIsOlderThanTheLastFileWaitsWhileMoreAreLeft() {
        val part = mergeLibrary(pages, files, true)
        assertEquals(listOf("page:new.md", "media:b", "page:mid.md", "media:a"), keys(part))
        assertEquals(2, part.second)
        // The next part only adds to the end: nothing comes up above what was shown.
        val next = mergeLibrary(pages, files + file("c", 15), false)
        assertEquals(keys(part), keys(next).take(4))
        assertEquals("media:c", keys(next)[4])
    }

    @Test
    fun nothingWaitsWhenThereIsNoFile() {
        val all = mergeLibrary(pages, emptyList(), true)
        assertEquals(0, all.second)
        assertEquals(4, all.first.size)
    }

    @Test
    fun theSameMomentKeepsItsOrder() {
        val same = listOf(page("b.md", 5), page("a.md", 5))
        assertEquals(keys(mergeLibrary(same, emptyList(), false)), keys(mergeLibrary(same.reversed(), emptyList(), false)))
    }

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
