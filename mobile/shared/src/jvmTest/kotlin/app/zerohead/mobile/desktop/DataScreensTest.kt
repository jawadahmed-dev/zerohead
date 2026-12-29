@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performMouseInput
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.model.AgentsHold
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.SETTINGS_ANSWERS
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.data.ChosenFile
import app.zerohead.mobile.screens.data.DataAccount
import app.zerohead.mobile.screens.data.NotReached
import app.zerohead.mobile.screens.data.Removal
import app.zerohead.mobile.screens.data.RemoveFailed
import app.zerohead.mobile.screens.data.Removed
import app.zerohead.mobile.screens.data.ThisComputer
import app.zerohead.mobile.screens.data.askToRemove
import app.zerohead.mobile.screens.data.dateWords
import app.zerohead.mobile.screens.data.holdWords
import app.zerohead.mobile.screens.data.leftOut
import app.zerohead.mobile.screens.data.leftWords
import app.zerohead.mobile.screens.data.sizeWords
import app.zerohead.mobile.screens.openApp
import app.zerohead.mobile.screens.word
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The system's dialogs and the removal, as a test says. Nothing real is asked or removed. */
internal class GivenComputer : ThisComputer {
    var target: ChosenFile? = ChosenFile("/media/usb/zerohead 2026-12-29.zerohead", "/media/usb/zerohead 2026-12-29.zerohead", free = 64_000_000_000)
    var source: ChosenFile? = ChosenFile("/media/usb/office.zerohead", "/media/usb/office.zerohead", there = true)
    var fails: String? = null
    var left: List<String> = emptyList()
    val removed = mutableListOf<Boolean>()
    val places = mutableListOf<String>()
    val forgot = mutableListOf<Boolean>()
    var quits = 0
    var keysGone: Boolean? = null
    override suspend fun target(place: String, name: String) = target
    override suspend fun source(place: String) = source
    override suspend fun home(place: String) = "/home/jo/.local/share/zerohead"
    override suspend fun remove(place: String, data: Boolean): Removed {
        fails?.let { throw RemoveFailed(it) }
        removed += data
        places += place
        return Removed("/home/jo/.local/share/zerohead", left)
    }
    override fun forget(place: String, data: Boolean, keys: Boolean) {
        forgot += data
        keysGone = keys
    }
    override val lastStep = "To remove this app too, quit it and remove zerohead in your system's software program."
    override fun quit() {
        quits++
    }
}

private class GivenAccount(override val email: String? = "jo@acme.example") : DataAccount {
    var fails: Exception? = null
    var let = 0
    var left = 0
    override suspend fun letIn(computer: Computer) {
        fails?.let { throw it }
        let++
    }
    override suspend fun leave() {
        fails?.let { throw it }
        left++
    }
}

private class GateWith(override val data: DataAccount) : AccountGate {
    override val others: List<Place> = emptyList()

    @Composable
    override fun Gate(here: Place?, app: @Composable () -> Unit) = app()
}

private const val LEVEL_90 = """{"server":{"version":"0.42.0","api_level":90,"min_app_level":1}}"""
private const val NO_LIST = """{"previous":[],"computer":"","held":false}"""

private fun report(date: String = "2026-12-29T13:05:00Z", more: String = "") = """{"companies":["Acme Robotics"],"computer":"Office PC","date":"$date",
    "folders_outside":[{"project":"Workshop site","path":"/home/jo/code/workshop"}],"linked_skills":["/home/jo/skills"],"replaces":[],"server_id":"s1","epoch":1,
    "version":"0.42.0","system":"linux","bytes":3802355206,"excluded":["access.json","logs","companies/c1/browser","companies/c1/agents/a1/site/node_modules","companies/c1/agents/a1/notes/locked.txt"],
    "renamed":[{"original":"aux.md","saved_as":"aux_.md"}],"uncommitted":[{"task_id":"t2","title":"Compare the prices","project":"Workshop site","patch":"patches/c1/t2.patch","bundle":null}]$more}"""

private fun status(phase: String, bytes: Long = 0, total: Long = 0, message: String = "", report: String? = null) =
    """{"phase":"$phase","bytes":$bytes,"total_bytes":$total,"message":"$message"${report?.let { ",\"report\":$it" }.orEmpty()}}"""

private val CHECKLIST = """{"previous":[{"name":"before-restore-2026-12-29","bytes":12000000,"files":40}],"problem":null,"programs":["Kit: /usr/local/bin/label"],"addresses":[],"environment_names":[],
    "waiting_tasks":2,"routines":["Weekly prices"],"chat_bridges":["telegram"],"linked_skills":[],"computer":"Office PC","held":true,"server_id":"s1","epoch":1,"ai_tools":["claude_code","codex"],
    "project_folders":[{"project":"Workshop site","path":"C:\\code\\workshop"}],"apps":["Linear"],"triggers":["New email"],"whatsapp":false,"whisper":false,"browser":true,"renamed":[],"uncommitted":[]}"""

private val DATA = SETTINGS_ANSWERS + mapOf(
    "connect.status" to LEVEL_90,
    "telemetry.status" to """{"enabled":true,"notice":false}""",
    "agents.hold_status" to """{"holds":[]}""",
    "restore.checklist" to NO_LIST,
    "backup.status" to status("idle"),
    "backup.cancel" to status("idle"),
    "backup.plan" to """{"companies":["Acme Robotics"],"linked_skills":[],"bytes":3500000000,"parts":[],"excluded":[],"folders_outside":[],"renamed":[],"uncommitted":[]}""",
    "backup.suggest_password" to """{"password":"abcd-efgh-jkmn-pqrs-tuvw-xyz2"}""",
    "backup.start" to status("waiting_for_runs", message = "Waiting for running work to finish…"),
)
private const val PASSWORD = "a long password"

class DataScreensTest {
    private fun inEveryLook(answers: Map<String, String>, local: () -> GivenComputer = ::GivenComputer, gate: () -> AccountGate = { NoAccountYet }, test: TestPhone.(TestDesk, GivenComputer, (String) -> Unit) -> Unit) {
        // The windows of `everyWindow`, which knows of one picture for each and not of a whole way through.
        fun one(width: Int, height: Int, look: TestLook, design: String) {
            val computer = local()
            openDesk(answers, look, width, height, mapOf("zerohead.design" to design), local = computer, gate = gate()) { at ->
                test(at, computer) { name ->
                    val words = "$name-$width-$design-${look.file}"
                    picture(words)
                    check(words)
                }
            }
        }
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) one(1280, 800, look, design)
        one(1000, 700, TestLook.LIGHT, "ashfall")
        one(1920, 1080, TestLook.DARK, "photocopy")
    }

    private fun TestPhone.openYourData() {
        press("Settings")
        see("Theme, run limits")
        scrollLast("Remove zerohead from this computer…")
    }

    private fun TestPhone.openSave() {
        openYourData()
        press("Save everything to a file…")
        see("3.5 GB")
    }

    private fun TestPhone.fill() {
        press("Choose a place…")
        see("/media/usb/zerohead 2026-12-29.zerohead")
        type("Password", PASSWORD)
        type("Password again", PASSWORD)
    }

    /** What the computer says about the file from now on, with the event that says so. */
    private fun TestPhone.now(status: String) {
        computer.answers["backup.status"] = status
        computer.event("backup.changed", """{"status":$status}""")
        ui.waitForIdle()
    }

    @Test
    fun everythingIsSavedToAFile() = inEveryLook(DATA) { _, _, show ->
        openSave()
        see("We cannot open this file without the password. If you forget it, the file is lost.")
        show("save-form")
        fill()
        computer.answers["backup.status"] = computer.answers.getValue("backup.start")
        press("Save")
        see("Waiting for running work")
        val sent = sent("backup.start")
        assertEquals("/media/usb/zerohead 2026-12-29.zerohead", sent.word("path"))
        assertEquals(PASSWORD, sent.word("password"))
        assertEquals("false", sent.word("stop_runs"))
        see("Ada in Acme Robotics, ")
        show("save-waits")
        now(status("copying", 1_200_000_000, 3_500_000_000))
        see("1.2 GB of 3.5 GB")
        show("save-copies")
        now(status("checking", 3_000_000_000, 3_800_000_000))
        see("Reading the file back")
        now(status("done", report = report()))
        see("Everything is saved")
        see("notes/locked.txt")
        see("Workshop site")
        see("Sign in to Claude Code.")
        show("save-done")
        press("Done")
        gone("Everything is saved")
        see("Saved to /media/usb/zerohead 2026-12-29.zerohead.")
        show("your-data")
    }

    @Test
    fun nothingStartsWithAWrongPlaceOrPassword() {
        val local = GivenComputer().apply { target = null }
        openDesk(DATA, local = local) {
            openSave()
            press("Save")
            see("Choose where to save it.")
            see("Choose at least 12 characters.")
            press("Choose a place…")
            see("Choose where to save it.")
            local.target = ChosenFile("/media/usb/old.zerohead", "/media/usb/old.zerohead", 64_000_000_000, there = true)
            press("Choose a place…")
            see("There is a file with this name already")
            local.target = ChosenFile("/media/small/a.zerohead", "/media/small/a.zerohead", 900_000_000)
            press("Choose another place…")
            see("the file needs about 3.5 GB, and 900 MB are free")
            picture("save-no-room")
            type("Password", PASSWORD)
            type("Password again", "a long passwort")
            press("Save")
            see("The two are not the same.")
            assertTrue(computer.params("backup.start").isEmpty())
            press("Suggest one")
            see("abcd-efgh-jkmn-pqrs-tuvw-xyz2")
            gone("The two are not the same.")
        }
    }

    @Test
    fun aNoOfTheComputerIsSaidAndNothingLooksSaved() = openDesk(DATA + ("backup.start" to "!There is not enough space for /media/usb. Choose another disk or free up space."), local = GivenComputer()) {
        openSave()
        fill()
        press("Save")
        see("There is not enough space for /media/usb.")
        assertFalse(has("Everything is saved"))
        computer.answers["backup.start"] = status("waiting_for_runs")
        press("Save")
        see("Waiting for running work")
        now(status("failed", message = "Could not read or write a file. Check the folder, permissions and free space."))
        see("Could not read or write a file.")
        see("Nothing was saved.")
        assertFalse(has("Everything is saved"))
        press("Cancel")
        see("Could not read or write a file.")
        picture("save-failed")
    }

    @Test
    fun theWorkIsStoppedAndItSavesAtOnce() = openDesk(DATA, local = GivenComputer()) {
        openSave()
        fill()
        computer.answers["backup.status"] = status("waiting_for_runs")
        press("Save")
        see("Waiting for running work")
        waitFor("the button") { enabled("Stop the work and save now") }
        computer.onAsk = { method ->
            if (method == "backup.cancel") computer.answers["backup.status"] = status("cancelled", message = "Cancelled.")
            if (method == "backup.start") computer.answers["backup.status"] = status("copying", 500_000_000, 3_500_000_000)
        }
        press("Stop the work and save now")
        waitFor("a second start") { computer.params("backup.start").size == 2 }
        assertEquals(listOf("false", "true"), computer.params("backup.start").map { it.word("stop_runs") })
        assertEquals(PASSWORD, computer.params("backup.start").last().word("password"))
        see("Saving everything")
        computer.onAsk = { method -> if (method == "backup.cancel") computer.answers["backup.status"] = status("cancelled") }
        press("Stop saving")
        see("You stopped it. Nothing was saved.")
        assertEquals(2, computer.params("backup.cancel").size)
    }

    @Test
    fun aLostConnectionIsSaidAndTheEndIsAskedFor() = openDesk(DATA, local = GivenComputer()) {
        openSave()
        fill()
        computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
        press("Save")
        see("1 GB of 3.5 GB")
        computer.stop()
        see("zerohead does not answer for the moment.")
        picture("save-lost")
        computer.answers["backup.status"] = status("copying", 2_000_000_000, 3_500_000_000)
        computer.start()
        see("2 GB of 3.5 GB")
        gone("zerohead does not answer for the moment.")
        computer.stop()
        see("zerohead does not answer for the moment.")
        // It was started again, so it knows of no file any more.
        computer.answers["backup.status"] = status("idle")
        computer.start()
        see("zerohead stopped before the file was finished. Nothing was saved. Try again.")
        assertFalse(has("Everything is saved"))
        assertEquals(1, computer.params("backup.start").size)
    }

    @Test
    fun aSaveThatIsLostAtItsStartIsNotTakenForAnOlderOne() = openDesk(DATA + ("backup.status" to status("done", report = report())), local = GivenComputer()) {
        openSave()
        fill()
        computer.answers["backup.start"] = "?"
        press("Save")
        waitFor("it to be sent") { computer.params("backup.start").isNotEmpty() }
        computer.stop()
        computer.start()
        see("zerohead did not start. Nothing was saved.")
        assertFalse(has("Everything is saved"))
    }

    @Test
    fun closingWhileItCountsStopsThat() = openDesk(DATA + ("backup.plan" to "?"), local = GivenComputer()) {
        openYourData()
        press("Save everything to a file…")
        see("Counting what there is.")
        press("Cancel")
        waitFor("it to be stopped") { computer.params("backup.cancel").isNotEmpty() }
    }

    @Test
    fun anOlderZeroheadSaysWhatToDo() = openDesk(DATA + ("connect.status" to """{"server":{"version":"0.41.0","api_level":89,"min_app_level":1}}"""), local = GivenComputer()) {
        openYourData()
        see("too old to save everything to a file")
        assertFalse(presses("Save everything to a file…"))
        assertTrue(computer.params("agents.hold_status").isEmpty() && computer.params("restore.checklist").isEmpty())
        press("Remove zerohead from this computer…")
        see("too old for that")
        assertTrue(presses("Remove"))
    }

    @Test
    fun theSearchInSettingsKnowsIt() = openDesk(DATA, local = GivenComputer()) {
        press("Settings")
        see("Theme, run limits")
        type("Search settings", "backup")
        press("Save everything to a file")
        see("All your companies in one locked file")
    }

    private val empty = DATA + mapOf("companies.list" to """{"companies":[]}""", "restore.check" to report(), "restore.start" to status("restoring", message = "Setting up your data…"))

    private fun TestPhone.openFile() {
        press("Set up from a saved file")
        press("Choose the file…")
        see("/media/usb/office.zerohead")
        type("Its password", PASSWORD)
        press("Open the file")
    }

    @Test
    fun aComputerIsSetUpFromAFile() = inEveryLook(empty) { _, _, show ->
        openFile()
        see("Office PC")
        see("3.8 GB")
        show("set-up-check")
        computer.answers["backup.status"] = status("restoring", 900_000_000, 3_800_000_000)
        press("Set up this computer")
        see("900 MB of 3.8 GB")
        assertEquals("false", sent("restore.start").word("replace"))
        show("set-up-goes-on")
        now(status("restart_needed"))
        see("zerohead starts again now")
        computer.stop()
        computer.answers += mapOf(
            "backup.status" to status("idle"), "restore.checklist" to CHECKLIST, "companies.list" to ANSWERS.getValue("companies.list"),
            "agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}""",
        )
        computer.start()
        see("Your companies are here. Your agents wait for you.")
        see("Your companies came from a saved file.")
        see("AI tools to connect")
        see("Then 2 tasks go on at once, and 1 routine runs at its times again.")
        show("checklist")
        press("Start my agents here…")
        see("Is zerohead still running on Office PC? Then the same work would be done, and paid for, twice.")
        show("start-here")
        assertTrue(computer.params("restore.start_here").isEmpty())
        val started = CHECKLIST.replace("\"held\":true", "\"held\":false")
        computer.answers += mapOf("restore.start_here" to started, "restore.checklist" to started, "agents.hold_status" to """{"holds":[]}""")
        press("It is off there. Start here")
        see("Your agents work here.")
        assertEquals("true", sent("restore.start_here").word("confirmed"))
        computer.event("account.changed")
        gone("Your companies came from a saved file.")
    }

    @Test
    fun aWrongPasswordIsSaidAtItsField() = openDesk(empty + ("restore.check" to "!That password did not open this file. Check it and try again."), local = GivenComputer()) {
        openFile()
        see("That password did not open this file.")
        picture("set-up-wrong-password")
        check("a wrong password")
        assertTrue(computer.params("restore.start").isEmpty())
        computer.answers["restore.check"] = "!This file is damaged or incomplete. Choose another copy."
        press("Open the file")
        see("This file is damaged or incomplete.")
        gone("That password did not open this file.")
    }

    @Test
    fun whatIsHereMakesRoomOnlyWithAYes() = openDesk(empty + ("restore.check" to report().replace("\"replaces\":[]", "\"replaces\":[{\"name\":\"skills\",\"bytes\":12000000,\"files\":4}]")), local = GivenComputer()) {
        openFile()
        see("(12 MB)")
        assertFalse(enabled("Set up this computer"))
        press("Make room for the file")
        picture("set-up-makes-room")
        computer.answers["backup.status"] = status("restoring")
        press("Set up this computer")
        assertEquals("true", sent("restore.start").word("replace"))
    }

    @Test
    fun aRestoreThatFailedLeavesTheOldDataAndSaysSo() = openDesk(empty, local = GivenComputer()) {
        openFile()
        computer.answers["backup.status"] = status("restoring")
        press("Set up this computer")
        see("Putting everything in its place.")
        computer.stop()
        computer.answers += mapOf("backup.status" to status("idle"), "restore.checklist" to """{"previous":[],"problem":"Restore did not finish. Your previous data is back in place.","computer":"","held":false}""")
        computer.start()
        see("Setting up did not finish. What was here before is back in its place.")
        assertFalse(has("Your companies are here"))
        picture("set-up-failed")
    }

    @Test
    fun theAccountIsAskedBeforeAgentsStartHere() {
        val account = GivenAccount().apply { fails = NotReached() }
        val held = DATA + mapOf("restore.checklist" to CHECKLIST, "restore.start_here" to CHECKLIST.replace("\"held\":true", "\"held\":false"), "agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}""")
        openDesk(held, local = GivenComputer(), gate = GateWith(account)) {
            press("What is left to do")
            press("Start my agents here…")
            press("It is off there. Start here")
            see("Your account could not be reached.")
            assertTrue(computer.params("restore.start_here").isEmpty())
            account.fails = null
            press("It is off there. Start here")
            sent("restore.start_here")
            assertEquals(1, account.let)
        }
    }

    @Test
    fun aHoldIsOverEveryScreenAndAPersonMayEndSome() = inEveryLook(DATA + ("agents.hold_status" to """{"holds":[{"reason":"signed_out","since":1,"detail":null},{"reason":"elsewhere","since":1,"detail":"New laptop"}]}""")) { _, _, show ->
        see("this computer was signed out of your account")
        see("your companies now run on New laptop")
        assertEquals(1, count("Let them work…"))
        show("hold")
        press("Let them work…")
        see("Work that waits goes on at once, unless something else still holds it.")
        assertTrue(computer.params("agents.release_hold").isEmpty())
        val left = """{"holds":[{"reason":"elsewhere","since":1,"detail":"New laptop"}]}"""
        computer.answers += mapOf("agents.release_hold" to left, "agents.hold_status" to left)
        press("Let them work")
        gone("this computer was signed out of your account")
        assertEquals("signed_out", sent("agents.release_hold").word("reason"))
    }

    @Test
    fun aPhoneOnlySaysIt() {
        for (look in TestLook.entries) openApp(DATA + ("agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}"""), look) {
            see("Your companies came from a saved file.")
            see("until you start them in zerohead on that computer.")
            assertFalse(presses("What is left to do"))
            picture("hold-phone-${look.file}")
            check("the hold on a phone")
        }
    }

    private fun TestPhone.openRemove() {
        openYourData()
        press("Remove zerohead from this computer…")
        see("Your companies stay on this computer, in /home/jo/.local/share/zerohead.")
    }

    @Test
    fun removingKeepsTheCompanies() = inEveryLook(DATA) { _, local, show ->
        openRemove()
        see("Save everything to a file first?")
        show("remove-ask")
        press("Remove")
        see("zerohead is removed")
        see("Your companies are still in /home/jo/.local/share/zerohead.")
        show("remove-done")
        assertEquals(listOf(false), local.removed)
        assertEquals(listOf(false), local.forgot)
        press("Quit")
        assertEquals(1, local.quits)
    }

    @Test
    fun nothingIsDeletedWithoutTheSecondYes() = inEveryLook(DATA, { GivenComputer().apply { left = listOf("my notes.txt") } }) { _, local, show ->
        openRemove()
        press("Also delete my companies from this computer")
        press("Go on…")
        see("Delete Acme Robotics for good?")
        see("You did not save everything to a file.")
        show("remove-sure")
        assertTrue(local.removed.isEmpty())
        press("Go back")
        see("Remove zerohead from this computer?")
        press("Keep it")
        gone("Remove zerohead from this computer?")
        assertTrue(local.removed.isEmpty())
        press("Remove zerohead from this computer…")
        see("Save everything to a file first?")
        assertTrue(presses("Remove"), "it is not ticked again by itself")
        press("Also delete my companies from this computer")
        press("Go on…")
        press("Delete and remove")
        see("Your companies were deleted from this computer.")
        see("my notes.txt")
        show("remove-deleted")
        assertEquals(listOf(true), local.removed)
        assertEquals(listOf(true), local.forgot)
    }

    @Test
    fun aFailedRemovalIsSaid() {
        val local = GivenComputer().apply { fails = "The service could not be stopped." }
        openDesk(DATA, local = local) {
            openRemove()
            press("Remove")
            see("The service could not be stopped.")
            assertFalse(has("zerohead is removed"))
            assertTrue(local.forgot.isEmpty())
            picture("remove-failed")
            local.fails = null
            press("Remove")
            see("zerohead is removed")
        }
    }

    @Test
    fun theAccountHearsOfItOnce() {
        val account = GivenAccount()
        val local = GivenComputer().apply { fails = "The service could not be stopped." }
        openDesk(DATA, local = local, gate = GateWith(account)) {
            openRemove()
            see("taken off your account, jo@acme.example")
            press("Remove")
            see("The service could not be stopped.")
            local.fails = null
            press("Remove")
            see("zerohead is removed")
            assertEquals(1, account.left)
        }
    }

    @Test
    fun withoutInternetItGoesAndSaysWhatStays() {
        val account = GivenAccount().apply { fails = NotReached() }
        val offline = GivenComputer()
        openDesk(DATA, local = offline, gate = GateWith(account)) {
            openRemove()
            press("Remove")
            see("Your account jo@acme.example still names this computer")
            assertEquals(false, offline.keysGone, "the account still knows this app by them")
        }
        account.fails = IllegalStateException("Someone may be interfering.")
        val local = GivenComputer()
        openDesk(DATA, local = local, gate = GateWith(account)) {
            openRemove()
            press("Remove")
            see("Someone may be interfering.")
            picture("remove-account")
            assertTrue(local.removed.isEmpty())
            press("Remove it anyway")
            see("zerohead is removed")
        }
    }

    @Test
    fun oneInLinuxGoesAloneAndTheAccountIsNamed() {
        val account = GivenAccount()
        val local = GivenComputer()
        val linux = Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { error("it does not run") }
        openDesk(DATA, local = local, gate = GateWith(account), more = listOf(linux), chosen = mapOf("zerohead.computer" to "here")) { at ->
            see("need you")
            main { at.desk.data.removal = Removal("wsl/Ubuntu", bySystem = false) }
            see("Remove zerohead from this computer?")
            assertFalse(has("taken off your account"), "this app cannot do that for it")
            waitFor("the button") { presses("Remove") && enabled("Remove") }
            press("Remove")
            see("zerohead is removed")
            see("If your account jo@acme.example names this one too")
            picture("remove-linux")
            check("one in Linux is removed")
            assertEquals(listOf("wsl/Ubuntu"), local.places)
            assertEquals(0, account.left)
            press("Close")
            gone("zerohead is removed")
            assertEquals(0, local.quits)
        }
    }

    @Test
    fun ctrlEnterSavesWhatIsWrittenNow() = openDesk(DATA, local = GivenComputer()) { at ->
        openSave()
        fill()
        computer.answers["backup.status"] = computer.answers.getValue("backup.start")
        key(at, Key.Enter, control = true)
        see("Waiting for running work")
        assertEquals("/media/usb/zerohead 2026-12-29.zerohead", sent("backup.start").word("path"))
        // Still held: neither "Stop saving" nor stopping the work is pressed by it.
        key(at, Key.Enter, control = true)
        assertTrue(computer.params("backup.cancel").isEmpty())
        assertEquals(1, computer.params("backup.start").size)
    }

    @Test
    fun anUninstallerIsToldHowItEnded() {
        val said = mutableListOf<Boolean>()
        openDesk(DATA, local = GivenComputer()) { at ->
            see("need you")
            main { at.desk.askToRemove { said += it } }
            see("Save everything to a file first?")
            press("Keep it")
            assertEquals(listOf(false), said)
            main { at.desk.askToRemove { said += it } }
            see("Save everything to a file first?")
            press("Remove")
            see("The app itself goes next.")
            assertEquals(listOf(false, true), said)
        }
    }

    @Test
    fun itCanBeRemovedWhenItDoesNotRun() {
        val local = GivenComputer()
        openDesk(DATA, local = local) { at ->
            see("need you")
            computer.stop()
            main { at.desk.askToRemove {} }
            see("zerohead does not run, so nothing can be saved to a file now.")
            press("Remove")
            see("zerohead is removed")
            assertEquals(listOf(false), local.removed)
        }
    }

    @Test
    fun aFileIsSavedBeforeItIsRemoved() = openDesk(DATA, local = GivenComputer()) {
        openRemove()
        press("Save everything first…")
        see("3.5 GB")
        fill()
        computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
        press("Save")
        see("1 GB of 3.5 GB")
        press("Close")
        see("You can remove zerohead as soon as the file is finished.")
        assertFalse(enabled("Remove"))
        now(status("done", report = report()))
        see("/media/usb/zerohead 2026-12-29.zerohead")
        waitFor("the button") { enabled("Remove") }
        press("Also delete my companies from this computer")
        press("Go on…")
        see("except from the file you saved")
        assertFalse(has("You did not save everything to a file."))
    }

    /** The app stays open in the tray for weeks, and the agents went on after that file was written. */
    @Test
    fun aFileFromWeeksAgoIsNotCalledEverything() {
        val local = GivenComputer().apply { target = ChosenFile("/media/usb/office.zerohead", "/media/usb/office.zerohead", free = 64_000_000_000) }
        openDesk(DATA, local = local) {
            openSave()
            press("Choose a place…")
            see("/media/usb/office.zerohead")
            type("Password", PASSWORD)
            type("Password again", PASSWORD)
            computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
            press("Save")
            see("1 GB of 3.5 GB")
            now(status("done", report = report(date = "2026-11-20T12:00:00Z")))
            see("Everything is saved")
            press("Done")
            gone("Everything is saved")
            // Weeks later, in the same window.
            press("Remove zerohead from this computer…")
            see("Also delete my companies from this computer")
            waitFor("the button") { enabled("Remove") }
            val said = has("20 November 2026")
            val offered = presses("Save everything first…")
            press("Also delete my companies from this computer")
            press("Go on…")
            see("for good?")
            assertTrue(said || offered || has("20 November 2026"), "neither how old the file is, nor a way to save what was done since")
        }
    }

    /** The dialog of the save was closed while it went on, as it says one may. */
    @Test
    fun whatTheFileDoesNotHaveIsReadBeforeItIsDeleted() = openDesk(DATA, local = GivenComputer()) {
        openRemove()
        press("Save everything first…")
        see("3.5 GB")
        fill()
        computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
        press("Save")
        see("1 GB of 3.5 GB")
        press("Close")
        see("You can remove zerohead as soon as the file is finished.")
        now(status("done", report = report()))
        see("Everything is saved")
        var said = has("notes/locked.txt")
        waitFor("the button") { enabled("Remove") }
        press("Also delete my companies from this computer")
        press("Go on…")
        see("except from the file you saved")
        said = said || has("notes/locked.txt")
        assertTrue(said, "notes/locked.txt is not in the file, is deleted now, and nobody was told")
    }

    /** Many people press everything twice, and the second dialog is as high as the names of the companies make it. */
    @Test
    fun aDoubleClickIsNotTheSecondYes() {
        val deleted = mutableListOf<String>()
        val names = listOf("Acme Robotics", "Workshop and Repair", "Sunday Bakery", "Novak Translations", "Hill Street Books", "Garden Rooms by Jo")
        for (many in 1..6) for (saved in listOf(false, true)) {
            val companies = names.take(many).mapIndexed { at, name -> """{"id":"c${at + 1}","name":"$name","created_at":1,"updated_at":1}""" }.joinToString(",")
            val local = GivenComputer()
            openDesk(DATA + ("companies.list" to """{"companies":[$companies]}"""), TestLook.LIGHT, local = local, chosen = mapOf("zerohead.company.here" to "c1")) { at ->
                waitFor("a window") { presses("Settings") || has(names.first()) }
                main { at.desk.data.removal = Removal("here", bySystem = false) }
                see("Save everything to a file first?")
                if (saved) {
                    press("Save everything first…")
                    see("3.5 GB")
                    fill()
                    computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
                    press("Save")
                    see("1 GB of 3.5 GB")
                    press("Close")
                    now(status("done", report = report()))
                    waitFor("the button") { enabled("Remove") }
                }
                press("Also delete my companies from this computer")
                val first = button("Go on…").fetchSemanticsNode().boundsInRoot
                press("Go on…")
                see("for good?")
                val second = button("Delete and remove").fetchSemanticsNode().boundsInRoot
                val apart = first.top - second.bottom
                println("$many companies, saved: $saved: $apart apart")
                // The second press comes at once, where the first one was.
                val here = Offset(first.center.x, first.top + 2)
                if (second.contains(here)) {
                    ui.onAllNodes(isRoot()).onLast().performMouseInput { click(here) }
                    ui.waitForIdle()
                    if (local.removed.isNotEmpty()) deleted += "$many companies, saved: $saved"
                }
            }
        }
        assertEquals(emptyList(), deleted, "a double click on “Go on…” deleted the companies")
    }

    /** Closing the app leaves its agents at work, and its own menu says so. */
    @Test
    fun theOtherComputerIsNotStoppedByClosingTheApp() {
        val held = DATA + mapOf("restore.checklist" to CHECKLIST, "agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}""")
        openDesk(held, local = GivenComputer()) {
            press("What is left to do")
            press("Start my agents here…")
            see("Is zerohead still running on Office PC?")
            assertFalse(has("Close it there first"), "“Quit (your agents keep working)”: then both work, and both are paid for")
        }
    }

    /** The computer names each part, and afterwards none of it is in the app any more: skills, old chats, keys of apps. */
    @Test
    fun whatMakesRoomIsNamedBeforeTheYes() {
        val replaces = """"replaces":[{"name":"Settings, saved connections and chat history","bytes":9000000,"files":1},{"name":"Personal skills","bytes":3000000,"files":4}]"""
        openDesk(empty + ("restore.check" to report().replace("\"replaces\":[]", replaces)), local = GivenComputer()) {
            openFile()
            see("(12 MB)")
            assertTrue(has("Personal skills") && has("chat history"), "only a size is said")
        }
    }

    /** The server writes it where the app is (`app_place`), so every save on a Mac or Linux has it on its list. */
    @Test
    fun whatIsOnlyAboutThisComputerIsNoLoss() {
        assertEquals(emptyList(), leftOut(listOf("app.json", "app-seen.json"), emptyMap()).unexpected)
    }

    @Test
    fun theWords() {
        assertEquals(listOf("1 byte", "999 bytes", "1 kB", "1.5 MB", "81 MB", "900 MB", "3.5 GB", "3.8 GB", "120 GB"),
            listOf(1L, 999, 1_000, 1_540_000, 81_000_000, 900_000_000, 3_500_000_000, 3_802_355_206, 120_400_000_000).map(::sizeWords))
        assertEquals("29 December 2026, 13:05", dateWords("2026-12-29T13:05:00Z", TimeZone.UTC))
        assertEquals("not a date", dateWords("not a date"))
        assertEquals(listOf("Less than a minute left", "About a minute left", "About 4 minutes left", "About 2 hours left"), listOf(20.seconds, 70.seconds, 4.minutes, 118.minutes).map(::leftWords))
        assertEquals("Your agents are on hold. Update this app to see why.", holdWords(AgentsHold("something_new", NOW)))
        val out = leftOut(
            listOf("server.lock", "instance.sqlite-wal", "before-restore-2026-12-01", "mine.txt", "companies/c1/memory-index.sqlite", "companies/c1/agents/a1/target", "companies/c1/agents/a1/x/locked"),
            mapOf("c1" to "Acme"),
        )
        assertEquals(listOf("mine.txt", "Acme/agents/a1/x/locked"), out.unexpected)
        assertEquals(1, out.madeAgain)
        assertTrue(out.ofThisComputer)
        assertEquals(7, out.all.size)
    }
}
