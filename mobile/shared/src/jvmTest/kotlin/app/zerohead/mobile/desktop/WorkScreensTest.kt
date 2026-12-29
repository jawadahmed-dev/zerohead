package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import kotlin.test.Test

/** The screens of the work and the team as the owner of a computer uses them. */
class WorkScreensTest {
    private fun TestPhone.place(name: String) {
        see("Spent this month")
        press("More")
        press(name)
    }

    private fun shot(name: String, width: Int = 1280, height: Int = 800, look: TestLook = TestLook.DARK, open: TestPhone.(TestDesk) -> Unit) =
        openDesk(OFFICE, look, width, height) { open(it); picture("$name-$width"); check("$name at $width") }

    private val screens: Map<String, TestPhone.(TestDesk) -> Unit> = mapOf(
        "inbox" to { place("Inbox"); see("Which colour should the housing be?") },
        "inbox-item" to { place("Inbox"); press("The price comparison is ready"); see("Alpine") },
        "approvals" to { place("Approvals"); see("Delete the old test data") },
        "approval" to { place("Approvals"); press("Send the order to the supplier"); see("Please send 30 housings to our workshop.") },
        "runs" to { place("Runs"); see("The first page has its text") },
        "run" to { place("Runs"); press("Nia on Write the text of the first page"); see("Two pictures are still missing.") },
        "team" to { press("Teams and settings"); see("New agent") },
        "agent" to { press("Teams and settings"); see("New agent"); press("Bo"); see("Talk to") },
        "week" to { press("Tasks"); press("Every week"); see("Next up") },
        "routines" to { place("Routines"); see("Friday numbers") },
        "routine" to { place("Routines"); press("Morning brief"); see("Tasks it made") },
        "projects" to { place("Projects"); see("Housing drawings") },
        "views" to { place("Views"); see("The week") },
        "view" to { place("Views"); press("The week"); see("Agent spend") },
        "activity" to { place("Activity"); see("created the task") },
        "budgets" to { place("Spending"); see("Company, this month") },
        "costs" to { place("Spending"); press("Costs"); see("Priced total") },
        "usage" to { place("Spending"); press("Usage"); see("Five-hour window") },
    )

    @Test
    fun lookRound() {
        val wrong = mutableListOf<String>()
        for ((name, open) in screens) for (width in listOf(1280)) try {
            shot(name, width, open = open)
        } catch (problem: Throwable) {
            wrong += "$name at $width: ${problem.message?.take(600)}"
        }
        kotlin.test.assertEquals(emptyList<String>(), wrong)
    }
}
