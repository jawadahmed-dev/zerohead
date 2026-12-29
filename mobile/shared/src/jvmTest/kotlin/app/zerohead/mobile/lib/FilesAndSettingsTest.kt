package app.zerohead.mobile.lib

import app.zerohead.mobile.model.UpdatePhase
import app.zerohead.mobile.model.UpdateStatus
import kotlinx.serialization.json.*
import kotlin.test.*

class FilesAndSettingsTest {
    @Test
    fun documentsNeedSupportAndTheirOwnSizeLimit() {
        for (name in listOf("report.pdf", "report.xlsx", "a.CSV", "a.txt", "a.md", "a.markdown")) {
            assertFails { mediaKind(name, "", 1, false) }
            assertEquals("document", mediaKind(name, "application/octet-stream", 25 * MIB, true))
            assertFails { mediaKind(name, "", 25 * MIB + 1, true) }
        }
        assertEquals("read.exe.txt", fileName("read.exe", "text/plain"))
        assertEquals("document", mediaKind("book.xlsx", "application/zip", 1, true))
        for (name in listOf("picture.svg", "picture.SVGZ")) assertFails { mediaKind(name, "image/png", 1, true) }
        assertFails { mediaKind("file.png", "image/svg+xml", 1) }
        assertFails { mediaKind("file.png", "image/png", 0) }
    }

    @Test
    fun aFolderStartsAtItsComputersRoot() {
        for (value in listOf("/", "  /srv ", "C:\\Users\\me", "D:/repos/app", "\\\\server\\share\\repo")) assertTrue(looksAbsoluteFolder(value))
        for (value in listOf("  ", "relative/path", "x/C:\\a")) assertFalse(looksAbsoluteFolder(value))
        assertEquals(listOf("C:\\", "C:\\Users", "C:\\Users\\me"), folderCrumbs(" c:/Users//me/ ").map { it.path })
        assertEquals(listOf("\\\\server\\share", "\\\\server\\share\\repo"), folderCrumbs("\\\\server\\share\\repo").map { it.path })
        assertEquals(listOf("/", "/srv", "/srv/app"), folderCrumbs(" /srv//app ").map { it.path })
        assertEquals(listOf(FolderCrumb("a/b", "a/b")), folderCrumbs(" a/b "))
        for (bad in listOf("", "../other", "dir/.hidden", "a\\b", "a//b")) assertFails { newMemoryPath("knowledge", bad) }
        assertEquals("Body", withoutMemoryTitle("# Title\r\n\r\nBody", "Title"))
        assertEquals("## Title\nBody", withoutMemoryTitle("## Title\nBody", "Title"))
    }

    @Test
    fun capsAreWholeNumbersAndFalseAndZeroAreDefaults() {
        assertEquals(listOf(0, 6, 60, 0, 7), listOf("0", " 6 ", "60", "00", "007").map(::triggerCap))
        for (bad in listOf("-1", "61", "1.5", "", "6x", "x6", "6 0", "1e1", "+6", "99999999999999999999")) assertNull(triggerCap(bad))
        val fields = triggerFields(Json.parseToJsonElement("""{"include_spam":{"type":"boolean","default":false},
            "min_age":{"type":"integer","default":0},"labelIds":{"type":"array","default":["INBOX"],"required":true}}""").jsonObject)
        assertEquals("labelIds", fields.first().name)
        assertEquals(Json.parseToJsonElement("""{"include_spam":false,"min_age":0,"labelIds":["INBOX"]}"""), buildTriggerFields(fields, emptyMap()))
        assertFails { buildTriggerFields(fields, mapOf("min_age" to "x")) }
        assertFails { buildTriggerFields(fields, mapOf("labelIds" to "")) }
        assertTrue(triggerFields(Json.parseToJsonElement("""{"additionalProperties":{"type":"string"}}""").jsonObject).isEmpty())
    }

    @Test
    fun onlyTheUpdatePhasesThatHoldRunsSaySo() {
        val status = UpdateStatus("auto", "0.1.0", "0.2.0", UpdatePhase("waiting"), runsGoing = 1)
        assertEquals("Holding new runs to update zerohead. 1 run is still going.", holdSentence(status))
        assertEquals("Holding new runs to update zerohead.", holdSentence(status.copy(runsGoing = 0)))
        assertEquals("Holding new runs while zerohead restarts to update.", holdSentence(status.copy(phase = UpdatePhase("restarting"))))
        assertNull(holdSentence(status.copy(phase = UpdatePhase("downloading"))))
        assertNull(holdSentence(null))
    }
}
