package app.zerohead.mobile.lib

import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.AgentBotFiles
import app.zerohead.mobile.model.AgentFileProposal
import app.zerohead.mobile.rpc.ApiError
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotFilesTest {
    @Test
    fun aLongChangeComesInPartsAndLosesNothing() {
        fun parts(text: String) = diffParts(diffLines(textDiff("", text)))
        assertEquals(1, parts(List(200) { "line $it" }.joinToString("\n")).size)
        val many = List(450) { "line $it" }
        val three = parts(many.joinToString("\n"))
        assertEquals(listOf(200, 200, 50), three.map { it.size })
        assertEquals(many, three.flatten().map { it.text })
        // One line without an end, with a sign of two halves where it would be cut.
        val endless = "a".repeat(11_999) + "😀" + "b".repeat(20_000)
        val pieces = parts(endless)
        assertEquals(endless, pieces.flatten().joinToString("") { it.text })
        assertTrue(pieces.size == 3 && pieces.none { it.last().text.last().isHighSurrogate() })
        assertEquals(emptyList(), diffParts(emptyList()))
    }

    private val file = AgentBotFile(SOUL_FILE, "Be brief.", "saved")

    @Test
    fun aDifferenceKeepsAFewLinesAroundEachChange() {
        val before = (1..12).joinToString("\n") { "line $it" }
        val after = before.replace("line 6", "line six").replace("line 12", "line 12\nline 13")
        assertEquals(
            listOf("@@", " line 3", " line 4", " line 5", "-line 6", "+line six", " line 7", " line 8", " line 9", " line 10", " line 11", " line 12", "+line 13"),
            textDiff(before, after).lines(),
        )
        assertEquals("", textDiff(before, before + "\n"))
        assertEquals("@@\n+new", textDiff("", "new"))
        assertEquals("@@\n-old", textDiff("old\n", ""))
        // Too much to compare is one text in place of the other, and nothing is left out.
        val many = (1..1100).joinToString("\n") { "a$it" }
        assertEquals(2201, textDiff(many, many.replace("a", "b")).lines().size)
    }

    @Test
    fun aFileSaysWhichTextIsUsed() {
        assertEquals("Saved on the computer.", fileStateWords(file, "Ada", false))
        assertEquals("The file was changed outside zerohead. Ada keeps using this text until you decide.", fileStateWords(file.copy(state = "changed"), "Ada", false))
        assertEquals("The file was deleted outside zerohead. Restore Ada to decide about it.", fileStateWords(file.copy(state = "deleted"), "Ada", true))
        assertEquals("It is not text.", unusableWords(file.copy(problem = "It is not text. The approved text is used.")))
        assertNull(lookalikeWords(file))
        assertEquals("There is also Soul.md and ѕoul.md in the folder. Only soul.md is used.", lookalikeWords(file.copy(lookalikes = listOf("Soul.md", "ѕoul.md"))))
        assertNull(longWords(SOUL_FILE, "\uD83D\uDE00".repeat(8_000)))
        assertContains(assertNotNull(longWords(SOUL_FILE, "a".repeat(8_001))), "This has 8,001 characters")
        assertContains(assertNotNull(longWords(NOTES_FILE, "a".repeat(8_001))), "Only the first 4,000")
    }

    @Test
    fun onlyWhatCanBeAnsweredIsAQuestion() {
        val files = AgentBotFiles("a", 1, files = listOf(file.copy(state = "changed", reviewId = "r"), AgentBotFile(NOTES_FILE, state = "changed", proposal = AgentFileProposal("p", "x")), file.copy(state = "waiting", reviewId = "r")))
        assertEquals(listOf(FileQuestion(SOUL_FILE, FileQuestionKind.CHANGED), FileQuestion(NOTES_FILE, FileQuestionKind.SUGGESTED)), fileQuestions(files))
        assertEquals(emptyList(), fileQuestions(null))
    }

    @Test
    fun aRefusedRunSaysWhatEndsIt() {
        val now = 1_798_600_000_000
        assertEquals("Try again.", runRefusal(ApiError("conflict", "Try again."), now))
        assertContains(runRefusal(ApiError("budget_exceeded", ""), now), "A monthly budget holds this agent. It stays held until the month rolls over (2027-01-01 00:00 UTC)")
        assertContains(runRefusal(ApiError("budget_fault", "x"), now), "acknowledge it")
    }
}
