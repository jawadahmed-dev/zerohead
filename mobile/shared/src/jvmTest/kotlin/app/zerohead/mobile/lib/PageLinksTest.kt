package app.zerohead.mobile.lib

import app.zerohead.mobile.model.MemoryPageInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PageLinksTest {
    private val pages = listOf(MemoryPageInfo("decisions/prices.md", "Prices"), MemoryPageInfo("notes/shops & fairs.md", "What the shops said"), MemoryPageInfo("people/mara-voss.md", "Mara Voss"))

    private fun follow(text: String, from: String = "decisions/prices.md"): String? {
        val link = Regex("""]\((.*)\)""").find(withPageLinks(text))?.groupValues?.get(1) ?: return null
        return pageOf(link, from, pages)
    }

    @Test
    fun aNameInDoubleBracketsIsFollowed() {
        assertEquals("notes/shops & fairs.md", follow("See [[What the shops said]]."))
        assertEquals("notes/shops & fairs.md", follow("See [[notes/shops & fairs|the notes]]."))
        assertEquals("people/mara-voss.md", follow("Ask [[mara-voss#phone]]."))
        assertEquals("[the notes]", Regex("""\[[^]]*]""").find(withPageLinks("[[Prices|the notes]]"))?.value)
        assertNull(follow("See [[Nobody]]."))
    }

    @Test
    fun codeAndPicturesStayAsTheyAre() {
        for (text in listOf("`[[Prices]]`", "```\n[[Prices]]\n```", "![[Prices]]")) assertEquals(text, withPageLinks(text))
    }

    @Test
    fun aPathIsFoundFromThePageItStandsIn() {
        assertEquals("people/mara-voss.md", pageOf("../people/mara-voss.md#who", "decisions/prices.md", pages))
        assertEquals("notes/shops & fairs.md", pageOf("/notes/shops%20%26%20fairs.md", "decisions/prices.md", pages))
        assertEquals("decisions/prices.md", pageOf("prices.md", "decisions/paper.md", pages))
        for (other in listOf("https://zerohead.app/notes", "mailto:mara@example.com", "#top", "../../etc/passwd", "gone.md")) assertNull(pageOf(other, "decisions/prices.md", pages), other)
    }

    @Test
    fun aDiffHasNothingOfGitInIt() {
        val lines = diffLines("diff --git a/x b/x\nindex 1..2\n--- a/x\n+++ b/x\n@@ -1,2 +1,2 @@\n same\n-- old\n+- new\n\\ No newline at end of file\n@@ -9 +9 @@\n end\n")
        assertEquals(
            listOf(DiffKind.SAME to "same", DiffKind.REMOVED to "- old", DiffKind.ADDED to "- new", DiffKind.GAP to "", DiffKind.SAME to "end"),
            lines.map { it.kind to it.text },
        )
        assertEquals(0, diffLines("").size)
    }
}
