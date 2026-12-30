package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the system around the window was asked for. */
internal class GivenSystem : DeskSystem {
    val alerts = mutableListOf<Triple<String, String, () -> Unit>>()
    var board: BoardWords? = null
    var opened = 0
    override fun say(board: BoardWords) {
        this.board = board
    }
    override fun alert(title: String, body: String, onPress: () -> Unit) {
        alerts += Triple(title, body, onPress)
    }
    override var startsAtLogin: Boolean? = false
    override fun open() {
        opened++
    }
    override val notificationSettings = "Windows Settings"
}

class NoticesTest {
    private val answers = ANSWERS + mapOf(
        "connect.status" to """{"server":{"version":"0.41.0","api_level":89,"min_app_level":1}}""",
        "telemetry.status" to """{"on":false,"notice_seen":true}""",
        "notices.listen" to "{}",
        "notices.status" to """{"alerts":true,"listening":true}""",
        "notices.update" to """{"alerts":false,"listening":true}""",
        "notices.test" to "{}",
    )

    @Test
    fun aPressedNoticeOpensItsPlace() {
        val system = GivenSystem()
        openDesk(answers, system = system) {
            see("need you")
            waitFor("the app to listen") { computer.params("notices.listen").isNotEmpty() }
            computer.event("notice.posted", """{"kind":"alert","title":"Ada asks","body":"May it go out?","navigate":"/approvals/p1"}""")
            waitFor("the notification") { system.alerts.isNotEmpty() }
            assertEquals("Ada asks", system.alerts.single().first)
            main { system.alerts.single().third() }
            waitFor("the request to be asked for") { computer.params("approvals.get").isNotEmpty() }
            assertEquals(1, system.opened)
        }
    }

    /** With one zerohead in Windows and one in Linux the app must not get newer than the older of the two. */
    @Test
    fun theAppHearsWhatTheOtherZeroheadRuns() {
        val older = TableComputer(answers)
        val system = object : DeskSystem by DeskSystem.None {
            override val followsUpdates = true
            var heard: Triple<String, String, String>? = null
            override fun service(version: String, automatic: Boolean, oldest: String, oldestName: String): Boolean {
                heard = Triple(version, oldest, oldestName)
                return false
            }
        }
        val newer = answers + mapOf(
            "connect.status" to answers.getValue("connect.status").replace("0.41.0", "0.43.0"),
            "update.status" to """{"mode":"notify","running":"0.43.0","can_update":true,"runs_going":0,"phase":{"state":"idle"}}""",
        )
        val linux = Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { older.again() }
        openDesk(newer, system = system, more = listOf(linux), chosen = mapOf("zerohead.computer" to "here")) {
            waitFor("both versions") { system.heard == Triple("0.43.0", "0.41.0", "Ubuntu") }
        }
    }

    @Test
    fun theIconSaysWhatMattersMost() {
        fun live(company: String, state: String, title: String) = NoticePosted("live", title, navigate = "/inbox", company = company, state = state)
        val board = Board()
        assertEquals("Nothing needs you", board.words().sentence)
        board.set(live("c1", "working", "Ada is working"))
        assertEquals("Ada is working", board.words().sentence)
        assertFalse(board.words().needs)
        board.set(live("c2", "needs", "Two things need you"))
        board.set(live("c3", "needs", ""))
        assertEquals("Two things need you, and one more company needs you", board.words().sentence)
        assertTrue(board.words().needs)
        board.set(live("c3", "quiet", ""))
        board.set(live("c2", "quiet", ""))
        assertEquals("Ada is working", board.words().sentence)
    }

    @Test
    fun itsCardTurnsAlertsAndTheStartAtLogin() {
        val system = GivenSystem()
        openDesk(answers, system = system) {
            see("need you")
            press("Settings")
            press("Notifications")
            see("Show notifications")
            press("Show notifications")
            assertEquals("false", sent("notices.update").word("alerts"))
            see("the zerohead icon is marked")
            press("Start at login")
            assertEquals(true, system.startsAtLogin)
            picture("desk-notices")
            check("its card")
        }
    }
}
