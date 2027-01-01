@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The screens of the work and the team as the owner of a computer uses them. */
class WorkScreensTest {
    private fun TestPhone.place(name: String) {
        see("Spent this month")
        press("More")
        press(name)
    }

    private fun shot(name: String, width: Int = 1280, height: Int = 800, look: TestLook = TestLook.DARK, design: String = "ashfall", open: TestPhone.(TestDesk) -> Unit) =
        openDesk(OFFICE, look, width, height, chosen = mapOf("zerohead.design" to design)) { open(it); picture("$name-$width"); check("$name at $width") }

    private val screens: Map<String, TestPhone.(TestDesk) -> Unit> = mapOf(
        "inbox" to { place("Inbox"); see("Which colour should the housing be?") },
        "inbox-item" to { place("Inbox"); see("Which colour"); scroll("The price comparison is ready"); press("The price comparison is ready"); see("Alpine") },
        "approvals" to { place("Approvals"); see("Delete the old test data") },
        "approval" to { place("Approvals"); press("Send the order to the supplier"); see("Please send 30 housings to our workshop.") },
        "runs" to { place("Runs"); see("The first page has its text") },
        "run" to { place("Runs"); press("Nia on Write the text of the first page"); see("Two pictures are still missing.") },
        "team" to { see("Spent this month"); press("Team"); see("New agent") },
        "agent" to { see("Spent this month"); press("Team"); see("New agent"); press("Bo"); see("Talk to") },
        "week" to { press("Tasks"); scroll("Every week, 5"); press("Every week, 5"); scroll("Add something regular"); scroll("Look at the shop") },
        "routines" to { place("Routines"); see("Friday numbers") },
        "routine" to { place("Routines"); press("Morning brief"); see("Tasks it made") },
        "projects" to { place("Projects"); see("Housing drawings") },
        "views" to { place("Views"); see("The week") },
        "view" to { place("Views"); press("The week"); see("Agent spend") },
        "activity" to { place("Activity"); see("created the task") },
        "budgets" to { place("Spending"); see("Who spent it") },
        "costs" to { place("Spending"); press("Day by day"); see("By day") },
        "usage" to { place("Spending"); press("Subscriptions"); see("Five-hour window") },
    )

    /**
     * Each of [names] in three sizes. `ZEROHEAD_LOOKS=all` draws them in both looks, light and dark, for
     * whoever looks at the pictures. A few in a test, because the check on GitHub stops one that takes minutes.
     */
    private fun fits(vararg names: String) {
        val wrong = mutableListOf<String>()
        val all = System.getenv("ZEROHEAD_LOOKS") == "all"
        fun look(name: String, width: Int, height: Int, look: TestLook = TestLook.DARK, design: String = "ashfall") = try {
            shot(if (look == TestLook.DARK && design == "ashfall") name else "$name-$design-${look.file}", width, height, look, design, screens.getValue(name))
        } catch (problem: Throwable) {
            wrong += "$name at $width, $design ${look.file}: ${problem.message?.take(600)}"
        }
        for (name in names) {
            for ((width, height) in listOf(1280 to 800, 1000 to 700, 1920 to 1080)) look(name, width, height)
            if (all) for ((which, design) in listOf(TestLook.LIGHT to "ashfall", TestLook.DARK to "photocopy", TestLook.LIGHT to "photocopy")) look(name, 1280, 800, which, design)
        }
        assertEquals(emptyList(), wrong)
    }

    @Test fun inboxFits() = fits("inbox", "inbox-item")
    @Test fun approvalsFit() = fits("approvals", "approval")
    @Test fun runsFit() = fits("runs", "run")
    @Test fun teamFits() = fits("team", "agent")
    @Test fun routinesFit() = fits("week", "routines", "routine")
    @Test fun projectsAndActivityFit() = fits("projects", "activity")
    @Test fun viewsFit() = fits("views", "view")
    @Test fun spendingFits() = fits("budgets", "costs", "usage")

    @Test
    fun noScreenIsLeftOut() {
        val text = java.io.File("src/jvmTest/kotlin/app/zerohead/mobile/desktop/WorkScreensTest.kt").readText()
        val tried = Regex("""= fits\((.*)\)""").findAll(text).flatMap { Regex("\"([a-z-]+)\"").findAll(it.value) }.map { it.groupValues[1] }.toSet()
        assertEquals(screens.keys, tried)
    }

    private fun TestPhone.box(name: String) = button(name).fetchSemanticsNode().boundsInRoot

    private fun TestPhone.focus(name: String) {
        button(name).requestFocus()
        ui.waitForIdle()
    }

    private fun TestPhone.focused(): String = ui.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { it.config.toString() }

    /** Enter on what has the focus. A test's keys are not on the main thread, and going to a screen has to be. */
    private fun TestPhone.enter() {
        ui.onAllNodes(isFocused()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    /** Scrolls the screen, not the sidebar beside it. */
    private fun TestPhone.scroll(text: String) {
        if (has(text)) return
        ui.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true))
        ui.waitForIdle()
    }

    private fun TestPhone.team() {
        see("Spent this month")
        press("Team")
        see("New agent")
    }

    @Test
    fun theTeamIsATreeInEveryLook() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(OFFICE, look, 1440, 900, chosen = mapOf("zerohead.design" to design)) {
            team()
            see("On their own, 1")
            picture("team-tree-$design-${look.file}")
            check("the team, $design, ${look.file}")
            press("Delegation flow")
            see("Draw the poster")
            picture("team-flow-$design-${look.file}")
            check("what they gave each other, $design, ${look.file}")
            press("Ada")
            see("Recent runs")
            picture("team-agent-$design-${look.file}")
            check("an agent, $design, ${look.file}")
        }
    }

    private fun order(from: JsonObject) = from.getValue("agent_ids").jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun anAgentIsDraggedToAnotherPlace() = openDesk(OFFICE) {
        team()
        val from = box("Bo").center
        val to = box("Kit").bottomCenter - Offset(0f, 6f)
        ui.onRoot().performMouseInput {
            moveTo(from); press(); moveTo(from + Offset(0f, 20f)); moveTo(to)
        }
        ui.waitForIdle()
        picture("team-drag")
        ui.onRoot().performMouseInput { release() }
        assertEquals(listOf("a1", "a3", "a2", "a6", "a4", "a5"), order(sent("agents.arrange")))
        see("Bo is now 2 of 2.")
    }

    @Test
    fun anAgentIsMovedWithTheKeys() = openDesk(OFFICE) { at ->
        team()
        focus("Bo")
        key(at, Key.DirectionDown, alt = true)
        assertEquals(listOf("a1", "a3", "a2", "a6", "a4", "a5"), order(sent("agents.arrange")))
        see("Bo is now 2 of 2.")
    }

    @Test
    fun aTeamIsAskedForBeforeAnAgentGoesThere() = openDesk(OFFICE) {
        team()
        val from = box("Bo").center
        val to = box("Mo").center + Offset(0f, 8f)
        ui.onRoot().performMouseInput {
            moveTo(from); press(); moveTo(from + Offset(0f, 20f)); moveTo(to); release()
        }
        see("Move")
        assertTrue(computer.params("agents.update").isEmpty(), "nothing is sent before the question is answered")
        picture("team-move")
        press("Move")
        val sent = sent("agents.update")
        assertEquals("g1", sent.word("team_id"))
        assertEquals("a2", sent.word("agent_id"))
    }

    @Test
    fun aRowHasItsActionsUnderTheRightButtonAndAKey() = openDesk(OFFICE) { at ->
        team()
        val row = box("Bo").center
        ui.onRoot().performMouseInput { moveTo(row); press(MouseButton.Secondary); release(MouseButton.Secondary) }
        see("Move to Design")
        picture("team-menu")
        escape()
        gone("Move to Design")
        focus("Bo")
        key(at, Key.F10, shift = true)
        see("Move to Design")
        escape()
        gone("Move to Design")
        assertTrue("Bo" in focused(), "the row has the focus again: ${focused()}")
    }

    @Test
    fun theArrowsGoFromRowToRowAndEscComesBack() = openDesk(OFFICE) { at ->
        place("Runs")
        see("The first page has its text")
        val row = "Nia on Write the text of the first page"
        focus(row)
        key(at, Key.DirectionDown)
        assertFalse(row in focused(), "the next row has the focus")
        key(at, Key.DirectionUp)
        assertTrue(row in focused(), "and the first one again: ${focused()}")
        enter()
        see("Two pictures are still missing.")
        escape()
        gone("Hide the list")
        assertTrue(row in focused(), "the row it was opened from has the focus: ${focused()}")
    }

    @Test
    fun aLongFileIsReadInTheWindowInBothLooks() {
        val text = List(350) { "Rule ${it + 1}." }.joinToString("\\n")
        val waits = OFFICE + ("bot_files.get" to """{"agent_id":"a1","revision":3,"company_read":false,"files":[{"path":"memory.md","approved":"Be kind.","state":"changed","review_id":"v1","observed_hash":"h1","observed":"$text"}]}""")
        for (design in listOf("ashfall", "photocopy")) for (look in listOf(TestLook.DARK, TestLook.LIGHT)) {
            openDesk(waits, look, 1000, 700, chosen = mapOf("zerohead.design" to design)) {
                team()
                press("Ada")
                see("Talk to")
                scrollLast("Look at memory.md")
                press("Look at memory.md")
                see("Part 1 of 2")
                assertFalse(enabled("Use it"))
                picture("agent-file-$design-${look.file}")
                check("a long file in $design ${look.file}")
                press("Go on reading")
                see("Part 2 of 2")
                bring("This is the end.")
                waitFor("the end to count") { enabled("Use it") }
                check("its end in $design ${look.file}")
            }
        }
    }

    @Test
    fun runNowStartsOneRunForOnePress() = openDesk(OFFICE) {
        team()
        press("Bo")
        see("Talk to")
        assertTrue(computer.params("agents.run_now").isEmpty(), "opening it starts nothing")
        press("Run now")
        sent("agents.run_now")
        see("Wakeup queued")
    }

    @Test
    fun aRequestIsAnsweredWhenAllOfItIsThere() = openDesk(OFFICE) {
        place("Approvals")
        press("Send the order to the supplier")
        see("Please send 30 housings to our workshop.")
        press("Approve")
        assertTrue(computer.params("approvals.decide").isEmpty(), "it is asked once more")
        picture("approve")
    }

    @Test
    fun aProjectOpenedFromActivityHasTheFocus() = openDesk(OFFICE) { at ->
        place("Activity")
        // With only the mouse in use nothing takes the focus.
        focus("Website")
        key(at, Key.DirectionRight)
        enter()
        see("/home/jo/work/website")
        waitFor("the project to have the focus") { "Website" in focused() }
        enter()
        see("Edit Website")
    }

    @Test
    fun spendingSaysWhatHoldsAnAgent() {
        val held = OFFICE.getValue("agents.list").replaceFirst("\"id\":\"a1\"", "\"id\":\"a1\",\"holds\":[{\"type\":\"budget_reached\",\"scope\":\"agent\"}]")
        openDesk(OFFICE + ("agents.list" to held)) {
            place("Spending")
            see("Held by this agent's monthly budget. No new run starts for this agent. This ends when the month rolls over")
        }
    }
}
