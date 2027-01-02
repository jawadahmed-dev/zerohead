package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.KNOWLEDGE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnowledgeScreensTest {
    private val answers = ANSWERS + mapOf(
        "app_sign_in.apps" to """{"apps":[{"id":"linear","name":"Linear","summary":"Your team’s issues and projects.","can":["Read issues."]}]}""",
        "companies.settings" to """{"settings":{"granular_connector_access":false}}""",
        "composio.status" to """{"key":{"set":false}}""",
        "composio.cli_status" to """{"phase":"signed_out"}""",
        "connectors.list" to """{"connectors":[{"id":"k1","kind":"mcp","name":"Print shop","enabled":true}]}""",
        "connectors.calls" to """{"calls":[]}""",
        "memory.list" to """{"pages":[{"path":"decisions/paper.md","title":"Paper for the notebook","changed_at":$NOW}]}""",
        "memory.read" to """{"page":{"path":"decisions/paper.md","title":"Paper for the notebook","content":"# Paper for the notebook\n\nUse cream stock.","revision":"revision-one"}}""",
        "memory.changes" to """{"changes":[]}""",
        "memory.graph" to """{"pages":[{"path":"decisions/paper.md","title":"Paper for the notebook","folder":"decisions"}],"links":[]}""",
        "memory.search" to """{"hits":[]}""",
        "skills.list" to """{"skills":[{"path":"skills/weekly.md","slug":"weekly","scope":"company","name":"Weekly letter","description":"Review the week."}]}""",
        "personal_skills.list" to """{"skills":[]}""",
        "skills.get" to """{"skill":{"summary":{"path":"skills/weekly.md","slug":"weekly","scope":"company","name":"Weekly letter"},"frontmatter":{"name":"Weekly letter"},"body":"Review the week.","raw":"Review the week.","revision":"r1"}}""",
        "lenses.list" to """[{"id":"v1","title":"Workshop this week","description":"A saved view","sections":[{"kind":"agent_roster","filter":"all"}]}]""",
        "lenses.evaluate" to """[{"kind":"metric_table","title":"Team budgets","columns":["Spent"],"rows":[["$5.00"]]}]""",
        "attachments.list_company" to """{"items":[],"total_count":0}""",
        "bot_chats.search" to """{"hits":[]}""",
        "routines.list" to """{"routines":[]}""",
        "operator.config_get" to """{"config":{"enabled":true,"adapter":"pi","model":"openrouter/vendor/model"}}""",
        "people.resolve" to """{"results":[]}""",
        "capture.create" to """{"note_path":"notes/saved.md"}""",
    )

    private fun TestPhone.section(name: String) {
        press("More")
        press(name)
    }

    private fun TestPhone.library(part: String) {
        press("Library")
        press(part)
    }

    @Test
    fun connectors() = everyLook("knowledge-connectors", answers) {
        section("Connectors")
        see("The apps your bots can use.")
        see("Connect an app")
    }

    @Test
    fun signInCompletesWithoutSavingAddress() = openApp(answers + mapOf(
        // Only a connection from before still signs in to its app without Composio.
        "connectors.list" to """{"connectors":[{"id":"k1","kind":"mcp","name":"Linear","enabled":true,"sign_in":{"app_id":"linear","needs_sign_in":true}}]}""",
        "app_sign_in.start" to """{"sign_in":{"id":"s1","state":"waiting"}}""",
        "app_sign_in.get" to """{"sign_in":{"id":"s1","state":"waiting"}}""",
    )) {
        section("Connectors")
        press("Linear")
        press("Sign in again")
        see("Read issues.")
        picture("knowledge-sign-in")
        press("Sign in to Linear")
        assertEquals("k1", sent("app_sign_in.start").word("connector_id"))
        computer.answers["app_sign_in.get"] = """{"sign_in":{"id":"s1","state":"connected","connector_id":"k1"}}"""
        computer.event("app_sign_in.changed", """{"sign_in_id":"s1"}""")
        see("Linear is connected.")
        see("Your bots ask you before everything they do in it.")
        press("Done")
        picture("knowledge-connector-detail")
    }

    @Test
    fun aConnectorSaysWhatItsBotsMayDoAndWhatTheyDid() = openApp(answers + mapOf(
        "connectors.list" to """{"connectors":[{"id":"k1","kind":"mcp","name":"Print shop","enabled":true,"approval":{"type":"only","tools":["order_paper"]}}]}""",
        "connectors.test" to """{"ok":false,"error":{"kind":"unauthorized","stage":"list","detail":"Status 401."},"tools":[],"skipped":[],"skipped_total":0}""",
        "connectors.calls" to """{"calls":[{"id":"c1","agent_id":"a1","exposed_name":"x_print_order_paper","started_at":$NOW,"duration_ms":240,"status":"denied","detail":"The owner said no.","approved":false,"approval_id":"p9"}]}""",
    )) {
        section("Connectors")
        press("Print shop")
        see("Only these need your approval: order_paper.")
        press("Test connection")
        see("Print shop did not accept the sign-in or key it was given. Status 401.")
        scrollTo("x_print_order_paper")
        see("Refused")
        press("x_print_order_paper")
        see("240 ms")
        see("See the approval")
    }

    @Test
    fun memory() = everyLook("knowledge-memory", answers) {
        library("Pages")
        see("One page in memory.")
        press("Search and filter")
        see("Search memory")
    }

    @Test
    fun memoryEditKeepsItsRevision() = openApp(answers + ("memory.write" to "{}")) {
        library("Pages")
        scrollTo("Paper for the notebook")
        press("Paper for the notebook")
        see("Use cream stock.")
        picture("knowledge-memory-page")
        press("Edit")
        type("Markdown content", "Use warm white stock.")
        scrollTo("Save page")
        picture("knowledge-memory-edit")
        press("Save page")
        val write = sent("memory.write")
        assertEquals("revision-one", write.word("base_revision"))
        assertEquals("Use warm white stock.", write.word("content"))
    }

    @Test
    fun skills() = everyLook("knowledge-skills", answers) {
        library("Skills")
        see("New skill")
        see("Weekly letter")
    }

    @Test
    fun graph() = everyLook("knowledge-graph", answers) {
        section("Graph")
        see("Acme Robotics has three agents.")
        see("Search the graph")
    }

    @Test
    fun views() = everyLook("knowledge-views", answers) {
        section("Views")
        see("Workshop this week")
        press("Workshop this week")
        see("Team budgets")
    }

    @Test
    fun media() = everyLook("knowledge-media", answers) {
        library("All files")
        see("No media in this company yet")
    }

    @Test
    fun everythingIsInOneListAndCanBeNarrowed() = everyLook("library", answers + mapOf(
        "memory.list" to """{"pages":[{"path":"decisions/paper.md","title":"Paper for the notebook","changed_at":${NOW - 60_000},"changed_by":{"id":"agent:a1","name":"Ada"}}]}""",
        "attachments.list_company" to """{"total_count":1,"items":[{"source_kind":"task","task_title":"Launch","attachment":{"id":"f1","title":"The launch page","kind":"link","url":"https://nordic.example","agent_id":"a2","created_at":${NOW - 120_000}}}]}""",
    )) {
        press("Library")
        see("Paper for the notebook")
        see("The launch page")
        press("Search and filter")
        press("Made by, Made by anyone")
        press("Ada")
        see("Paper for the notebook")
        see("Made by, Ada")
    }

    private val full = KNOWLEDGE + ("memory.proposals" to """{"proposals":[
        {"id":"m1","path":"knowledge/suppliers.md","content":"# Paper suppliers\n\nThree of them.","author":{"id":"agent:a2","name":"Bo"},"created_at":$NOW},
        {"id":"m2","path":"decisions/prices.md","content":"# Prices for the notebook\n\n25 euros.","author":{"id":"agent:a1","name":"Ada"},"created_at":$NOW}]}""")

    @Test
    fun whatWaitsIsFirstThenPagesThenFiles() = everyLook("library-full", full, height = 1200) {
        press("Library")
        see("Bo wrote it")
        see("1 more waits for your review")
        see("Prices for the notebook")
    }

    @Test
    fun whatWaitsIsReadFromTheLibrary() = openApp(full) {
        press("Library")
        press("Read it")
        see("Waiting for review")
        press("knowledge/suppliers.md")
        see("Three of them.")
        picture("library-review")
    }

    @Test
    fun theLibraryInPhotocopy() {
        for (look in TestLook.entries) openApp(full, look, height = 1000, chosen = mapOf("zerohead.design" to "photocopy")) {
            press("Library")
            see("Bo wrote it")
            waitFor("the pictures") { computer.params("attachments.read").size >= 2 }
            picture("library-photocopy-${look.file}")
        }
    }

    @Test
    fun aFileOpensWithWhatCanBeDoneWithIt() = everyLook("library-file", full) {
        press("Library")
        press("Pictures")
        see("5 items")
        press("The cover in cream")
        see("#41 Launch the notebook")
        press("Delete attachment")
        see("Delete attachment?")
        press("Go back")
        press("The cover in cream")
        see("Delete attachment")
    }

    @Test
    fun thePagesSayWhatWaits() = everyLook("library-pages-phone", full) {
        press("Library")
        press("Pages")
        see("Five pages in memory.")
        see("A change waits for your review")
        scrollTo("See all changes")
        press("See all changes")
        see("Round the price to 24 euros")
        press("Memory")
        see("See all changes")
        scrollTo("Library", exact = true)
        press("Search and filter")
        see("Search memory")
    }

    @Test
    fun search() = everyLook("knowledge-search", answers) {
        press("Search workspace")
        type("Search workspace", "Compare the prices")
        see("#2 Compare the prices of three suppliers")
    }

    @Test
    fun searchListsNothingUntilWordsAndThenAFewAtATime() = openApp(answers + mapOf(
        "routines.list" to (1..8).joinToString(",", """{"routines":[""", "]}") { """{"id":"r$it","title":"Paper check $it","paused":false}""" },
    )) {
        press("Search workspace")
        see("Type to find a screen")
        assertTrue(!presses("Switch theme"), "the hint only names it")
        type("Search workspace", "Paper check")
        see("Paper check 6")
        assertTrue(!has("Paper check 7"))
        press("Show more routines")
        see("Paper check 8")
        assertTrue(!has("Show more routines"))
    }

    @Test
    fun capture() = everyLook("knowledge-capture", answers) {
        press("Capture")
        see("Quick Capture")
        type("Note", "Try a paper cover.")
        assertTrue(enabled("Save"))
    }

    @Test
    fun noteIsSavedOnce() = openApp(answers) {
        press("Capture")
        type("Note", "Try a paper cover.")
        press("Save")
        see("Note saved")
        val request = sent("capture.create")
        assertEquals("Try a paper cover.", request.word("text"))
        assertEquals("c1", request.word("company_id"))
    }
}
