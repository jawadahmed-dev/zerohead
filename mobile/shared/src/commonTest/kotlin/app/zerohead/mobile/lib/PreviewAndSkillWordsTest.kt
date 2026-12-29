package app.zerohead.mobile.lib

import app.zerohead.mobile.model.SkillArgument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreviewAndSkillWordsTest {
    @Test
    fun aTableKeepsWhatStandsInQuotes() {
        val table = csvTable("Item,Price\r\n\"Notebook, cream\",24\n\"Says \"\"hello\"\"\nand goes on\",=1+1")
        assertEquals(listOf(listOf("Item", "Price"), listOf("Notebook, cream", "24"), listOf("Says \"hello\"\nand goes on", "=1+1")), table.rows)
        assertFalse(table.clipped)
        assertEquals(listOf(listOf("a", "")), csvTable("a,").rows)
        assertEquals(emptyList(), csvTable("").rows)
    }

    @Test
    fun aLongTableIsCut() {
        assertEquals(100, csvTable("a,b\n".repeat(200)).rows.size)
        assertTrue(csvTable("a,b\n".repeat(200)).clipped)
        val wide = csvTable(List(60) { "x" }.joinToString(","))
        assertEquals(40, wide.rows.single().size)
        assertTrue(wide.clipped)
    }

    @Test
    fun aLongTextIsCutBetweenLetters() {
        val text = previewText(("a".repeat(PREVIEW_BYTES - 1) + "é and more").encodeToByteArray())
        assertEquals(PREVIEW_BYTES - 1, text.length)
        assertEquals("Item", previewText("\uFEFFItem".encodeToByteArray()))
    }

    @Test
    fun aCommandName() {
        assertNull(slashProblem(""))
        assertNull(slashProblem("weekly-letter_2"))
        assertNotNull(slashProblem("Weekly"))
        assertNotNull(slashProblem("-weekly"))
        assertNotNull(slashProblem("a".repeat(49)))
        assertNotNull(slashNote("model", true, emptySet()))
        assertNotNull(slashNote("note", false, emptySet()))
        assertNull(slashNote("note", false, setOf("tasks")))
        assertNull(slashNote("note", true, emptySet()))
    }

    @Test
    fun whatARunGets() {
        val arguments = listOf(SkillArgument("who"), SkillArgument("tone", default = "warm"))
        assertEquals("Write to Mara Voss in a warm tone.", skillPreview("Write to {{who}} in a {{tone}} tone.", "\"Mara Voss\"", arguments))
        assertEquals("First Mara, all of it: Mara kindly", skillPreview("First $1, all of it: \$ARGUMENTS", "Mara kindly", arguments))
        assertEquals("Keep {{this}}.\n\n## User request\n\nMara", skillPreview("Keep {{this}}.", "Mara", arguments))
        assertEquals("Keep it.", skillPreview("Keep it.", " ", arguments))
    }
}
