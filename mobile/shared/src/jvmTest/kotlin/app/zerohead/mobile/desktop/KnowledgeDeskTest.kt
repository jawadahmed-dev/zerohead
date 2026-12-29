@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val now = System.currentTimeMillis()

/** A made-up photograph, so that a tile shows something. */
private val photo: String = run {
    val image = BufferedImage(640, 420, BufferedImage.TYPE_INT_RGB)
    val pen = image.createGraphics()
    pen.paint = GradientPaint(0f, 0f, Color(0x2f, 0x4a, 0x58), 640f, 420f, Color(0xd8, 0xa4, 0x6a))
    pen.fillRect(0, 0, 640, 420)
    pen.paint = Color(0xf4, 0xee, 0xe2)
    pen.fillRoundRect(170, 70, 300, 280, 18, 18)
    pen.dispose()
    val out = ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    val bytes = out.toByteArray()
    """{"data_base64":"${Base64.getEncoder().encodeToString(bytes)}","mime_type":"image/png","offset":0,"bytes_read":${bytes.size},"total_bytes":${bytes.size},"done":true}"""
}

private fun page(path: String, title: String, ago: Long, by: String, name: String) =
    """{"path":"$path","title":"$title","changed_at":${now - ago * 60_000},"changed_by":{"id":"$by","name":"$name"}}"""

private fun file(id: String, title: String, kind: String, mime: String?, bytes: Long, more: String = "") =
    """{"source_kind":"task","task_number":41,"task_title":"Launch the notebook","agent_name":"Ada","attachment":{"id":"$id","title":"$title","kind":"$kind","mime_type":${mime?.let { "\"$it\"" }},"bytes":$bytes,"task_id":"t1","agent_id":"a1","created_at":${now - 7_200_000}$more}}"""

private const val TEXT = "# Prices for the notebook\\n\\nWe sell it for **24 euros**, as [[Paper for the notebook|the paper]] costs more now.\\n\\n## Why\\n\\n- Three shops asked for a round number.\\n- See [what the shops said](../notes/shops.md).\\n\\n> Ada checked this with the printer.\\n"

internal val KNOWLEDGE = ANSWERS + mapOf(
    "memory.list" to """{"pages":[
        ${page("decisions/prices.md", "Prices for the notebook", 12, "agent:a1", "Ada")},
        ${page("decisions/paper.md", "Paper for the notebook", 90, "user", "You")},
        ${page("notes/shops.md", "What the shops said", 1500, "agent:a1", "Ada")},
        ${page("people/mara-voss.md", "Mara Voss", 4000, "user", "You")},
        ${page("knowledge/printing.md", "How the printer works with us", 9000, "agent:a2", "Kit")}]}""",
    "memory.read" to """{"page":{"path":"decisions/prices.md","title":"Prices for the notebook","content":"$TEXT","revision":"r1","changed_at":${now - 720_000},"changed_by":{"id":"agent:a1","name":"Ada"}}}""",
    "memory.changes" to """{"changes":[
        {"id":"ch2","message":"Round the price to 24 euros","author_id":"agent:a1","author_name":"Ada","changed_at":${now - 720_000},"changed":true,"paths":[{"path":"decisions/prices.md","action":"modified"}]},
        {"id":"ch1","message":"Write down the prices","author_id":"user","author_name":"You","changed_at":${now - 90_000_000},"changed":true,"paths":[{"path":"decisions/prices.md","action":"added"}]}]}""",
    "memory.change_diff" to """{"diff":"diff --git a/decisions/prices.md b/decisions/prices.md\nindex 1..2 100644\n--- a/decisions/prices.md\n+++ b/decisions/prices.md\n@@ -1,4 +1,4 @@\n # Prices for the notebook\n \n-We sell it for 23.50 euros.\n+We sell it for 24 euros, as the paper costs more now.\n"}""",
    "memory.graph" to """{"pages":[{"path":"decisions/prices.md","title":"Prices for the notebook","folder":"decisions"},{"path":"decisions/paper.md","title":"Paper for the notebook","folder":"decisions"},{"path":"notes/shops.md","title":"What the shops said","folder":"notes"},{"path":"people/mara-voss.md","title":"Mara Voss","folder":"people","role":"Printer"}],
        "links":[{"from":"decisions/prices.md","to":"decisions/paper.md","kind":"references"},{"from":"decisions/prices.md","to":"notes/shops.md","kind":"references"},{"from":"notes/shops.md","to":"people/mara-voss.md","kind":"mentions"}]}""",
    "memory.search" to """{"hits":[{"path":"decisions/prices.md","title":"Prices for the notebook","snippet":[{"text":"We sell it for "},{"text":"24","matched":true},{"text":" euros"}]}]}""",
    "memory.write" to "{}",
    "memory.undo" to "{}",
    "attachments.list_company" to """{"total_count":5,"items":[
        ${file("f1", "The cover in cream", "image", "image/png", 48_211)},
        ${file("f2", "Price list", "document", "text/csv", 2_140)},
        ${file("f3", "Walk through the shop", "video", "video/mp4", 8_400_000)},
        ${file("f4", "The printer's page", "link", null, 0, ""","url":"https://printer.example/paper"""")},
        ${file("f5", "The back in cream", "image", "image/png", 51_002)}]}""",
    "attachments.read" to photo,
    "attachments.delete" to "{}",
    "skills.list" to """{"skills":[{"path":"skills/weekly.md","slug":"weekly","scope":"company","name":"Weekly letter","description":"Review the week."}]}""",
    "personal_skills.list" to """{"skills":[]}""",
    "skills.save" to "{}",
    "skills.get" to """{"skill":{"summary":{"path":"skills/weekly.md","slug":"weekly","scope":"company","name":"Weekly letter"},"frontmatter":{"name":"Weekly letter"},"body":"Look at what was done.","raw":"Look at what was done.","revision":"s1","changes":[],"uses":[],"feedback":[]}}""",
)

internal fun TestPhone.place(name: String) {
    see("need you")
    press(name)
}

class KnowledgeDeskTest {
    @Test
    fun theLibraryIsTilesAndAPageOpensBesideThem() {
        everyWindow("library", KNOWLEDGE) {
            place("Library")
            see("Paper for the notebook")
            waitFor("the picture") { has("Open image: The cover in cream") }
        }
        everyWindow("library-page", KNOWLEDGE) {
            place("Library")
            press("Prices for the notebook")
            see("Three shops asked")
            see("Links to")
        }
    }

    @Test
    fun aFileIsOpenedAndTheArrowsGoOn() = openDesk(KNOWLEDGE) { at ->
        place("Library")
        press("Open image: The cover in cream")
        see("1 of 4")
        waitFor("the bytes") { computer.params("attachments.read").isNotEmpty() }
        picture("library-viewer")
        check("the viewer")
        key(at, Key.DirectionRight)
        see("2 of 4")
        key(at, Key.DirectionLeft)
        key(at, Key.DirectionLeft)
        see("4 of 4")
        escape()
        gone("4 of 4")
        assertEquals(0, at.desk.keys.dialogs)
    }

    @Test
    fun aRightClickOffersWhatCanBeDone() = openDesk(KNOWLEDGE) { at ->
        place("Library")
        see("The cover in cream")
        button("Open image: The cover in cream").performMouseInput { click(Offset(60f, 60f), MouseButton.Secondary) }
        see("Save a copy")
        assertFalse(has("1 of 4"), "the tile was not opened")
        picture("library-menu")
        press("Copy")
        waitFor("the file on the clipboard") { at.files.given.isNotEmpty() }
        press("More for The cover in cream")
        press("Delete")
        see("Delete attachment?")
        press("Delete")
        assertEquals("f1", sent("attachments.delete").word("attachment_id"))
    }

    @Test
    fun aPageIsWrittenAndReadSideBySide() {
        everyWindow("memory-write", KNOWLEDGE) {
            place("Library")
            press("Prices for the notebook")
            press("Edit")
            see("Change note")
            type("Markdown content", "# Prices for the notebook\n\nWe sell it for **25 euros**.\n\n- Mara agreed.")
            see("Mara agreed.")
        }
        openDesk(KNOWLEDGE) { at ->
            place("Library")
            press("Prices for the notebook")
            press("Edit")
            // The list is away while a page is written, and comes back after it.
            gone("What the shops said, ")
            type("Markdown content", "Twenty-five euros.")
            key(at, Key.S, control = true)
            val write = sent("memory.write")
            assertEquals("r1", write.word("base_revision"))
            assertEquals("Twenty-five euros.", write.word("content"))
            see("Hide the list")
        }
    }

    @Test
    fun whatWasNotSavedIsStillThere() = openDesk(KNOWLEDGE) {
        place("Library")
        press("Prices for the notebook")
        press("Edit")
        type("Markdown content", "Half a sentence")
        press("Tasks")
        press("Library")
        press("Cancel")
        see("Discard unsaved changes?")
        press("Keep editing")
        press("Cancel")
        press("Discard changes")
        see("Three shops asked")
        assertFalse(has("did not save it"))
    }

    @Test
    fun aConflictShowsTheOtherVersionBesideTheText() = openDesk(KNOWLEDGE) {
        place("Library")
        press("Prices for the notebook")
        press("Edit")
        type("Markdown content", "Mine")
        computer.answers["memory.write"] = "{}"
        computer.answers["memory.read"] = """{"page":{"path":"decisions/prices.md","title":"Prices for the notebook","content":"What Ada wrote meanwhile","revision":"r2"}}"""
        computer.event("memory.changed", """{"change":{"id":"ch3","message":"m","author_id":"agent:a1","author_name":"Ada","changed_at":$now,"changed":true,"paths":[{"path":"decisions/prices.md","action":"modified"}]}}""")
        see("This page changed while you were editing.")
        see("What Ada wrote meanwhile")
        assertFalse(enabled("Save page"))
        picture("memory-conflict")
        check("a conflict")
        press("Save anyway")
        assertEquals("r2", sent("memory.write").word("base_revision"))
    }

    @Test
    fun aChangeShowsWhatItDidAndIsUndone() = openDesk(KNOWLEDGE) {
        place("Library")
        press("Prices for the notebook")
        scrollLast("Round the price")
        press("Show changes") // The one on the last row.
        see("Removed: We sell it for 23.50 euros.")
        see("Added: We sell it for 24 euros")
        picture("memory-diff")
        press("Undo")
        see("Undo this change?")
        press("Undo")
        assertEquals("ch1", sent("memory.undo").word("change_id"))
    }

    @Test
    fun theOtherPlacesOfTheLibraryFit() {
        everyWindow("library-pages", KNOWLEDGE) { place("Library"); press("Pages"); see("Five pages in memory.") }
        everyWindow("library-files", KNOWLEDGE) { place("Library"); press("All files"); see("5 items") }
        everyWindow("library-skills", KNOWLEDGE) { place("Library"); press("Skills"); see("Weekly letter"); press("New skill"); see("Create skill") }
    }

    /** The page beside the list is the last thing that scrolls. */
    private fun TestPhone.scrollLast(text: String) = waitFor("“$text” in the page") {
        val lists = ui.onAllNodes(hasScrollToNodeAction())
        try {
            lists[lists.fetchSemanticsNodes().lastIndex].performScroll(text)
            has(text)
        } catch (_: AssertionError) {
            false
        }
    }

    private fun SemanticsNodeInteraction.performScroll(text: String) {
        val _ = performScrollToNode(hasText(text, substring = true))
    }
}
