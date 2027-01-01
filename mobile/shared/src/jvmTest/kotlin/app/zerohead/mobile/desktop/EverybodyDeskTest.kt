@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.WORKING
import app.zerohead.mobile.screens.agentJson
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val SHAPES = listOf("bear", "cat", "puff", "bunny", "cloud", "ghost", "loaf", "drop")
private val FURS = listOf("honey", "coral", "sky", "moss", "violet", "pink", "cream", "ash")

/** Who works in the shop: a name, what for, and the team. */
private val CREW = listOf(
    Triple("Ada", "Newsletter", "g1"), Triple("Bo", "Order page", "g1"), Triple("Fay", "Shop photos", "g1"), Triple("Gus", "Couriers", "g1"),
    Triple("Cy", "Covers", "g2"), Triple("Hal", "Posters", "g2"), Triple("Ida", "Labels", "g2"),
    Triple("Dee", "Letters", "g3"), Triple("Eli", "Price lists", "g3"), Triple("Jo", "Surveys", "g3"), Triple("Kit", "Archive", "g3"),
)

private fun id(name: String) = name.lowercase()

private fun asks(vararg names: String) = names.joinToString(",", """{"unread_count":0,"needs_count":${names.size},"items":[""", "]}") { name ->
    """{"id":"q-${id(name)}","kind":"question","title":"${if (name == "Cy") "Fern or Slate for the cover?" else "Can I send this to Marta?"}","body":"It is ready.","agent_id":"${id(name)}","created_at":$NOW}"""
}

internal val CROWD = WORKING + mapOf(
    "connect.status" to WORKING.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":86"),
    "companies.list" to """{"companies":[{"id":"c1","name":"Fieldnotes"}]}""",
    "agents.list" to """{"agents":[${CREW.joinToString(",") { (name, role, team) -> agentJson(id(name), name, role, ""","team_id":"$team"""") }}]}""",
    "teams.list" to """{"teams":[{"id":"g1","name":"Shop","created_at":1},{"id":"g2","name":"Design","created_at":2},{"id":"g3","name":"Research","created_at":3}]}""",
    "agents.arrange" to """{"agent_ids":[]}""",
    "runs.list" to """{"runs":[{"id":"r1","agent_id":"ada","task_id":"t2","status":"running","started_at":${NOW - 20_000},"created_at":${NOW - 20_000}}]}""",
    "tasks.list" to """{"tasks":[]}""",
    "bot_chats.list" to CREW.withIndex().joinToString(",", """{"ready":true,"bots":[""", "]}") { (at, one) ->
        val threads = if (one.first == "Cy") """{"task_id":"th1","title":"Spring covers","state":"waiting","unread":0,"last_at":$NOW}""" else ""
        """{"agent_id":"${id(one.first)}","name":"${one.first}","title":"${one.second}","state":"${if (one.first in listOf("Cy", "Dee")) "needs" else "idle"}","task_id":"ch-${id(one.first)}","look":{"shape":"${SHAPES[at % 8]}","color":"${FURS[at % 8]}"},"unread":0,"threads":[$threads]}"""
    },
    "inbox.list" to asks("Cy", "Dee"),
)

/** Everybody behind the last button of the bar, in a team that does not fit into it. */
class EverybodyDeskTest {
    private fun TestPhone.rows(name: String) = ui.onAllNodes(hasContentDescription("$name,", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        .fetchSemanticsNodes().filter { node -> node.boundsInRoot.width > 250 && node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("$name,") } }.map { it.boundsInRoot }

    private fun TestPhone.y(name: String) = rows(name).single().center.y

    private fun TestPhone.mouse(to: Offset) {
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(to) }
        ui.waitForIdle()
    }

    @Test
    fun whoNeedsTheOwnerStandsFirstAndOnlyOnce() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(CROWD, look, 1440, 900, chosen = mapOf("zerohead.design" to design)) {
            press(labels().first { it.startsWith("Everybody,") })
            see("Need you")
            assertTrue(y("Cy") < y("Dee") && y("Dee") < y("Ada"), "they stand over everybody else")
            for ((name) in CREW.take(9)) assertEquals(1, rows(name).size, name)
            see("Spring covers")
            picture("desk-crowd-$design-${look.file}")
            check("a large team")
        }
    }

    @Test
    fun aSmallTeamStaysAsItIs() = openDesk(CROWD + ("agents.list" to """{"agents":[${CREW.take(7).joinToString(",") { (name, role, team) -> agentJson(id(name), name, role, ""","team_id":"$team"""") }}]}""")) {
            press(labels().first { it.startsWith("Everybody,") })
        see("Ada,")
        waitFor("the one who asks") { "1 thing needs you" in labels().first { it.startsWith("Cy, ") } }
        assertEquals(0, count("Need you"))
        assertTrue(y("Ada") < y("Cy"))
    }

    @Test
    fun nobodyMovesUnderTheMouse() = openDesk(CROWD, width = 1440, height = 900) {
            press(labels().first { it.startsWith("Everybody,") })
        see("Need you")
        val ada = y("Ada")
        mouse(rows("Ada").single().center)
        computer.answers["inbox.list"] = asks("Cy", "Dee", "Gus")
        computer.event("inbox.updated")
        waitFor("Gus to ask") { "1 thing needs you" in labels().first { it.startsWith("Gus, ") } }
        assertEquals(ada, y("Ada"), "the row that somebody points at stays")
        assertTrue(y("Gus") > ada)
        mouse(Offset(900f, 500f))
        waitFor("Gus to stand first") { y("Gus") < y("Ada") }
        assertEquals(1, rows("Gus").size)
        // And back again when it is answered.
        computer.answers["inbox.list"] = asks("Cy", "Dee")
        computer.event("inbox.updated")
        waitFor("Gus to be in the shop") { y("Gus") > y("Ada") }
    }

    /** By itself a list goes along with its first row, and Kit would take the whole list to the top. */
    @Test
    fun theListStaysWhereItIsRead() = openDesk(CROWD, width = 1440, height = 560) {
            press(labels().first { it.startsWith("Everybody,") })
        see("Need you")
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(Offset(120f, 300f)); scroll(40f) }
        ui.waitForIdle()
        mouse(Offset(900f, 400f))
        waitFor("the end of the list") { rows("Kit").size == 1 && rows("Kit").single().height > 20f }
        val eli = y("Eli")
        computer.answers["inbox.list"] = asks("Cy", "Dee", "Kit")
        computer.event("inbox.updated")
        waitFor("Kit to stand first") { rows("Kit").isEmpty() }
        assertTrue(rows("Eli").size == 1, "what was read is still there, from $eli")
        assertTrue(rows("Cy").isEmpty(), "the list did not jump to its start")
    }

    @Test
    fun theOrderIsOfTheWholeTeam() = openDesk(CROWD, width = 1440, height = 900) {
            press(labels().first { it.startsWith("Everybody,") })
        see("Need you")
        val from = rows("Ida").single().center
        val to = rows("Hal").single().center - Offset(0f, 12f)
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(from); press(); moveTo(from + Offset(3f, 20f)); moveTo(from + (to - from) / 2f); moveTo(to - Offset(1f, 0f)); moveTo(to) }
        ui.waitForIdle()
        ui.onAllNodes(isRoot()).onFirst().performMouseInput { release() }
        ui.waitForIdle()
        // Cy is not in Design now, and keeps its place there.
        assertEquals("""["ada","bo","fay","gus","cy","ida","hal","dee","eli","jo","kit"]""", sent("agents.arrange").getValue("agent_ids").toString())
    }

    @Test
    fun aThreadOfSomebodyWhoStandsFirstOpens() = openDesk(CROWD, width = 1440, height = 900) {
            press(labels().first { it.startsWith("Everybody,") })
        see("Need you")
        press("Spring covers, thread with Cy, ${labels().first { it.startsWith("Spring covers, thread with Cy, ") }.substringAfterLast(", ")}")
        waitFor("the thread to be asked for") { computer.params("bot_chats.entries").any { it.word("task_id") == "th1" } }
    }
}
