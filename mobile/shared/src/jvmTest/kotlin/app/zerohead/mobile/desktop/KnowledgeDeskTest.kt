@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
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

/** A cover somebody drew: a fern, or hills. */
private fun cover(paper: Color, ink: Color, hills: Boolean): String {
    val image = BufferedImage(440, 400, BufferedImage.TYPE_INT_RGB)
    val pen = image.createGraphics()
    pen.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
    pen.paint = paper
    pen.fillRect(0, 0, 440, 400)
    for (at in 0..8) {
        pen.paint = if (hills) Color(ink.red - at * 12, ink.green - at * 12, ink.blue - at * 12) else ink
        if (hills) pen.fillPolygon(intArrayOf(0, 90 + at * 22, 200, 320 - at * 14, 440, 440, 0), intArrayOf(210 + at * 22, 150 + at * 26, 220 + at * 20, 130 + at * 28, 200 + at * 22, 400, 400), 7)
        else for (side in listOf(-1, 1)) pen.rotate(side * 0.9, 220.0, 80.0 + at * 30).also { pen.fillOval(220 - 9, 80 + at * 30 - 60 - at * 6, 18, 66 + at * 6) }.also { pen.rotate(side * -0.9, 220.0, 80.0 + at * 30) }
    }
    pen.dispose()
    val out = ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    val bytes = out.toByteArray()
    return """{"data_base64":"${Base64.getEncoder().encodeToString(bytes)}","mime_type":"image/png","offset":0,"bytes_read":${bytes.size},"total_bytes":${bytes.size},"done":true}"""
}

private const val DAY = 1440L
private const val LETTERS = "# How we write to customers\\n\\nWrite as you would to somebody who visits the shop.\\n\\n## Start with the answer\\n\\nSay first what happens now. The reason can follow, in one sentence.\\n\\n## When something went wrong\\n\\nSay sorry once. Then say what the customer gets, and when it leaves.\\n\\n## Never\\n\\nNo “unfortunately”, and no promise about a day the post decides.\\n"

/** The library of a small shop, as large as one is after some weeks. */
private val SHOP = KNOWLEDGE + mapOf(
    "companies.list" to """{"companies":[{"id":"c1","name":"Fieldnotes"}]}""",
    "memory.list" to """{"pages":[
        ${page("decisions/letters.md", "How we write to customers", DAY, "agent:a1", "Ada")},
        ${page("knowledge/shipping.md", "Shipping times", 90, "agent:a1", "Ada")},
        ${page("notes/spring.md", "The spring notebook", 4 * DAY, "agent:a3", "Kit")},
        ${page("people/readers.md", "Who our readers are", 9 * DAY, "user", "You")},
        ${page("knowledge/printing.md", "How the printer works with us", 12 * DAY, "agent:a2", "Bo")},
        ${page("notes/fair.md", "What we learned at the book fair", 20 * DAY, "agent:a2", "Bo")},
        ${page("decisions/paper.md", "Paper for the notebook", 31 * DAY, "user", "You")}]}""",
    "memory.read" to """{"page":{"path":"decisions/letters.md","title":"How we write to customers","content":"$LETTERS","revision":"r1","changed_at":${now - DAY * 60_000},"changed_by":{"id":"agent:a1","name":"Ada"}}}""",
    "memory.proposals" to """{"proposals":[{"id":"m1","path":"knowledge/suppliers.md","content":"# Paper suppliers\n\nThree of them.","author":{"id":"agent:a3","name":"Kit"},"created_at":$now}]}""",
    "attachments.list_company" to """{"total_count":7,"items":[
        ${file("f1", "Fern cover", "image", "image/png", 48_211)},
        ${file("f2", "Slate cover", "image", "image/png", 44_100)},
        ${file("f3", "Price list", "document", "text/csv", 2_140)},
        ${file("f4", "Walk through the shop", "video", "video/mp4", 8_400_000)},
        ${file("f5", "The printer’s page", "link", null, 0, ""","url":"https://printer.example/paper"""")},
        ${file("f6", "Letter to the museum", "document", "application/pdf", 51_002)},
        ${file("f7", "The desk in the morning", "image", "image/png", 51_002)}]}""",
    "attachments.read attachment_id=f1" to cover(Color(0x43, 0x58, 0x10), Color(0xf3, 0xf0, 0xec), false),
    "attachments.read attachment_id=f2" to cover(Color(0x28, 0x24, 0x21), Color(0xd9, 0xcf, 0xc5), true),
)

class KnowledgeDeskTest {
    @Test
    fun theLibraryIsRowsAndPicturesAndAPageOpensBesideThem() {
        everyWindow("library", KNOWLEDGE) {
            place("Library")
            see("Paper for the notebook")
            waitFor("the picture") { has("Open image: The cover in cream") }
        }
        everyWindow("library-page", KNOWLEDGE) {
            place("Library")
            press("Prices for the notebook")
            see("Three shops asked")
            scrollLast("This page links to")
        }
    }

    @Test
    fun theLibraryOfAShop() {
        for (look in app.zerohead.mobile.screens.TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(SHOP, look, 1440, 900, chosen = mapOf("zerohead.design" to design)) {
            val name = "$design-${look.file}"
            place("Library")
            see("Kit wrote it. It waits for your review.")
            waitFor("the pictures") { computer.params("attachments.read").size >= 3 }
            picture("desk-library-$name")
            check("the Library, $name")
            press("How we write to customers")
            see("Start with the answer")
            picture("desk-library-page-$name")
            check("the Library with a page, $name")
            assertTrue(presses("Shipping times"), "the list is still there")
        }
        for (width in listOf(700, 2000)) openDesk(SHOP, width = width, height = 900) {
            place("Library")
            see("Kit wrote it. It waits for your review.")
            picture("desk-library-$width")
            check("the Library at $width")
            for (part in listOf("Pages", "All files", "Skills")) {
                press(part)
                check("$part at $width")
            }
        }
    }

    /** Each kind draws the row of kinds anew. */
    @Test
    fun theKeyboardGoesFromOneKindToTheNext() = openDesk(SHOP) { at ->
        place("Library")
        see("Shipping times")
        fun focused() = ui.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }?.joinToString { it.text }
        main { assertTrue(button("Pages").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.RequestFocus].action!!()) }
        ui.waitForIdle()
        key(at, Key.Enter)
        see("Seven pages in memory.")
        waitFor("the kind to have the keys") { focused() == "Pages" }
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
    fun aSmallTableIsReadHere() {
        val words = "Shop,Price,What they said\nThe corner shop,24,\"Yes, in cream\"\nPaper & Co,22,Asks for thirty at once\nThe museum,26,\"Wants a second look, in spring\"\n"
        val bytes = Base64.getEncoder().encodeToString(words.encodeToByteArray())
        everyWindow("library-table", KNOWLEDGE + ("attachments.read" to """{"data_base64":"$bytes","mime_type":"text/csv","offset":0,"bytes_read":${words.length},"total_bytes":${words.length},"done":true}""")) {
            place("Library")
            press("Open document: Price list")
            see("Showing 4 rows.")
            see("Yes, in cream")
        }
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
            press("Change it")
            see("Change note")
            type("Markdown content", "# Prices for the notebook\n\nWe sell it for **25 euros**.\n\n- Mara agreed.")
            see("Mara agreed.")
        }
        openDesk(KNOWLEDGE) { at ->
            place("Library")
            press("Prices for the notebook")
            press("Change it")
            // The list is away while a page is written, and comes back after it.
            gone("Company memory, what everybody knows")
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
        press("Change it")
        type("Markdown content", "Half a sentence")
        press("Tasks")
        press("Library")
        picture("memory-again")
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
        press("Change it")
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
        press("Earlier versions")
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
}
