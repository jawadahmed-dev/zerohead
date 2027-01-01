@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.model.AgentsHold
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.SETTINGS_ANSWERS
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.data.ChosenFile
import app.zerohead.mobile.screens.data.DATA_NAMES
import app.zerohead.mobile.screens.data.DataAccount
import app.zerohead.mobile.screens.data.NotReached
import app.zerohead.mobile.screens.data.Removal
import app.zerohead.mobile.screens.data.RemoveFailed
import app.zerohead.mobile.screens.data.Removed
import app.zerohead.mobile.screens.data.Saving
import app.zerohead.mobile.screens.data.ThisComputer
import app.zerohead.mobile.screens.data.askToRemove
import app.zerohead.mobile.screens.data.dateWords
import app.zerohead.mobile.screens.data.holdWords
import app.zerohead.mobile.screens.data.isStillEverything
import app.zerohead.mobile.screens.data.leftOut
import app.zerohead.mobile.screens.data.leftWords
import app.zerohead.mobile.screens.data.sizeWords
import app.zerohead.mobile.screens.data.stayedWords
import app.zerohead.mobile.screens.data.toLookAt
import app.zerohead.mobile.screens.openApp
import app.zerohead.mobile.screens.word
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The system's dialogs and the removal, as a test says. Nothing real is asked or removed. */
internal class GivenComputer : ThisComputer {
    var target: ChosenFile? = ChosenFile("/media/usb/zerohead 2026-12-29.zerohead", "/media/usb/zerohead 2026-12-29.zerohead", free = 64_000_000_000)
    var source: ChosenFile? = ChosenFile("/media/usb/office.zerohead", "/media/usb/office.zerohead", there = true)
    var fails: String? = null
    var left: List<String> = emptyList()
    val removed = mutableListOf<Boolean>()
    val places = mutableListOf<String>()

    /** The folder each removal was for. */
    val folders = mutableListOf<String?>()
    var home = "/home/jo/.local/share/zerohead"
    val forgot = mutableListOf<Boolean>()
    var quits = 0
    var keysGone: Boolean? = null
    override suspend fun target(place: String, name: String) = target
    override suspend fun source(place: String) = source
    override suspend fun home(place: String) = home
    override suspend fun remove(place: String, data: Boolean, home: String?): Removed {
        folders += home
        fails?.let { throw RemoveFailed(it) }
        removed += data
        places += place
        return Removed(home, left)
    }
    /** What is there of what was left. Null is "nobody can say". */
    var there: (List<String>) -> List<String>? = { it }
    val opened = mutableListOf<String>()
    var opensNot: String? = null
    override suspend fun stillThere(home: String, names: List<String>) = there(names)
    override suspend fun openFolder(home: String) {
        opensNot?.let { throw RemoveFailed(it) }
        opened += home
    }
    var onForget: () -> Unit = {}
    override fun forget(place: String, data: Boolean, keys: Boolean) {
        onForget()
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
    var before: String? = null
    override suspend fun placeBefore() = before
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

private fun report(date: String = Clock.System.now().toString(), more: String = "") = """{"companies":["Acme Robotics"],"computer":"Office PC","date":"$date",
    "folders_outside":[{"project":"Workshop site","path":"/home/jo/code/workshop"}],"linked_skills":["/home/jo/skills"],"replaces":[],"server_id":"s1","epoch":1,
    "version":"0.42.0","system":"linux","bytes":3802355206,"excluded":["access.json","logs","companies/c1/browser","companies/c1/agents/a1/site/node_modules","companies/c1/agents/a1/notes/locked.txt"],
    "renamed":[{"original":"aux.md","saved_as":"aux_.md"}],"uncommitted":[{"task_id":"t2","title":"Compare the prices","project":"Workshop site","patch":"patches/c1/t2.patch","bundle":null}]$more}"""

/** About the one that is asked for, as a computer says it that knows it. One that was started again gives no [id]. */
private fun status(phase: String, bytes: Long = 0, total: Long = 0, message: String = "", report: String? = null, id: String = "<id>", kind: String = "save") =
    """{"id":"$id","kind":"$kind","phase":"$phase","bytes":$bytes,"total_bytes":$total,"message":"$message"${report?.let { ",\"report\":$it" }.orEmpty()}}"""

private fun readStatus(text: String): BackupStatus = WireJson.decodeFromString(text)

private val CHECKLIST = """{"previous":[{"name":"before-restore-2026-12-29","bytes":12000000,"files":40}],"problem":null,"programs":["Kit: /usr/local/bin/label"],"addresses":[],"environment_names":[],
    "waiting_tasks":2,"routines":["Weekly prices"],"chat_bridges":["telegram"],"linked_skills":[],"computer":"Office PC","held":true,"server_id":"s1","epoch":1,"ai_tools":["claude_code","codex"],
    "project_folders":[{"project":"Workshop site","path":"C:\\code\\workshop"}],"apps":["Linear"],"triggers":["New email"],"whatsapp":false,"whisper":false,"browser":true,"renamed":[],"uncommitted":[]}"""

private val DATA = SETTINGS_ANSWERS + mapOf(
    "connect.status" to LEVEL_90,
    "telemetry.status" to """{"enabled":true,"notice":false}""",
    "agents.hold_status" to """{"holds":[]}""",
    "restore.checklist" to NO_LIST,
    "backup.status" to status("idle", id = "", kind = "none"),
    "backup.cancel" to status("cancelled"),
    "backup.plan" to """{"companies":["Acme Robotics"],"linked_skills":[],"bytes":3500000000,"parts":[],"excluded":[],"folders_outside":[],"renamed":[],"uncommitted":[]}""",
    "backup.suggest_password" to """{"password":"abcd-efgh-jkmn-pqrs-tuvw-xyz2"}""",
    "backup.start" to status("waiting_for_runs", message = "Waiting for running work to finish…"),
    "activity.list" to """{"activity":[]}""",
)
private const val LEFT = "zerohead.left_behind"
private const val NOBODY = """{"runs":[]}"""
private const val PASSWORD = "a long password"

class DataScreensTest {
    private fun inEveryLook(answers: Map<String, String>, local: () -> GivenComputer = ::GivenComputer, gate: () -> AccountGate = { NoAccountYet }, chosen: Map<String, String> = emptyMap(), test: TestPhone.(TestDesk, GivenComputer, (String) -> Unit) -> Unit) {
        // The windows of `everyWindow`, which knows of one picture for each and not of a whole way through.
        fun one(width: Int, height: Int, look: TestLook, design: String) {
            val computer = local()
            openDesk(answers, look, width, height, chosen + ("zerohead.design" to design), local = computer, gate = gate()) { at ->
                test(at, computer) { name ->
                    val words = "$name-$width-$design-${look.file}"
                    picture(words)
                    check(words)
                    // The checklist is long, and what is pressed next would be scrolled away. `KeyboardTest` has it.
                    if (name != "checklist" && width == 1280 && look == TestLook.DARK && design == "ashfall") stops(words, at.desk)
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

    /** Presses what can only be pressed a moment after its dialog came. */
    private fun TestPhone.pressReady(name: String) {
        waitFor("“$name” to be ready") { presses(name) && enabled(name) }
        press(name)
    }

    /** The second question, once its first moment is over. */
    private fun TestPhone.second() {
        see("for good?")
        waitFor("the second question to be ready") { enabled("Delete and remove") }
    }

    /** What the computer says about the file from now on, with the event that says so. */
    private fun TestPhone.now(status: String) {
        computer.answers["backup.status"] = status
        // It waited for whoever was at work, and new work waits.
        if ("\"done\"" in status) computer.answers["runs.list"] = NOBODY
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
        now(status("copying", message = "Counting files…"))
        see("Counting files…")
        assertFalse(has("Nothing was saved"))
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
        see(" to /media/usb/zerohead 2026-12-29.zerohead. Work since then is not in it.")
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
        // It says so before it has stopped, and is asked again until it has.
        computer.answers["backup.cancel"] = status("waiting_for_runs")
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
        computer.answers["backup.status"] = status("idle", id = "", kind = "none")
        computer.start()
        see("zerohead stopped before the file was finished. Nothing was saved. Try again.")
        assertFalse(has("Everything is saved"))
        assertEquals(1, computer.params("backup.start").size)
    }

    @Test
    fun aSaveThatIsLostAtItsStartIsNotTakenForAnOlderOne() = openDesk(DATA + ("backup.status" to status("done", report = report(), id = "earlier")), local = GivenComputer()) {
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
        // Only what this form began itself.
        assertEquals(computer.params("backup.plan").single().word("id"), computer.params("backup.cancel").single().word("id"))
    }

    /** With a lot of data the files are counted for minutes, and the app asks many times meanwhile. */
    @Test
    fun aSaveGoesOnUntilTheComputerSaysThatItEnded() = openDesk(DATA, local = GivenComputer()) {
        openSave()
        fill()
        computer.answers["backup.status"] = status("copying", message = "Counting files…")
        press("Save")
        see("Counting files…")
        fun questions() = computer.params("backup.status").count { "id" in it }
        // One that is earlier than a save, one that this app has never heard of, and one that says nothing.
        for (phase in listOf("copying", "planning", "packing", "idle")) repeat(3) {
            val asked = questions()
            now(status(phase, message = "Counting files…"))
            waitFor("one more question") { questions() > asked }
            see("Counting files…")
            assertFalse(has("Nothing was saved"), phase)
            assertFalse(has("already in progress"), phase)
        }
        see("Still saving.")
        now(status("copying", 1_200_000_000, 3_500_000_000))
        see("1.2 GB of 3.5 GB")
        now(status("done", report = report()))
        see("Everything is saved")
        val saved = computer.params("backup.start").single().word("id")
        assertEquals(setOf(saved), computer.params("backup.status").mapNotNull { it.word("id") }.toSet())
        assertTrue(computer.params("backup.cancel").isEmpty())
    }

    /** It begins right after this form asked whether one goes on, or while the person fills it in. */
    @Test
    fun theSaveOfSomebodyElseIsShownAndNotStopped() {
        for (late in listOf(false, true)) openDesk(DATA, local = GivenComputer()) {
            val refused = if (late) "backup.start" else "backup.plan"
            if (late) {
                openSave()
                fill()
            } else openYourData()
            computer.answers[refused] = "!A copy is already in progress."
            computer.onAsk = { method -> if (method == refused) computer.answers["backup.status"] = status("copying", 1_200_000_000, 3_500_000_000, id = "theirs") }
            press(if (late) "Save" else "Save everything to a file…")
            see("1.2 GB of 3.5 GB")
            assertFalse(has("already in progress"))
            press("Close")
            press("See how far it is")
            see("Writing the file.")
            assertTrue(computer.params("backup.cancel").isEmpty())
            press("Stop saving")
            waitFor("it to be stopped") { computer.params("backup.cancel").isNotEmpty() }
            assertEquals("theirs", computer.params("backup.cancel").single().word("id"))
        }
    }

    /** The question whether to stop it cannot be asked just then. That says nothing about the save. */
    @Test
    fun aStopThatDoesNotWorkLeavesTheSaveAlone() = openDesk(DATA + ("backup.cancel" to "!Not now."), local = GivenComputer()) {
        openSave()
        fill()
        computer.answers["backup.status"] = status("waiting_for_runs")
        press("Save")
        see("Waiting for running work")
        waitFor("the button") { enabled("Stop the work and save now") }
        press("Stop the work and save now")
        see("Not now.")
        assertFalse(has("othing was saved"))
        now(status("done", report = report()))
        see("Everything is saved")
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

    private val empty = DATA + mapOf("companies.list" to """{"companies":[]}""", "restore.check" to report(), "restore.start" to status("restoring", message = "Setting up your data…", kind = "restore"))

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
        computer.answers["backup.status"] = status("restoring", 900_000_000, 3_800_000_000, kind = "restore")
        press("Set up this computer")
        see("900 MB of 3.8 GB")
        assertEquals("false", sent("restore.start").word("replace"))
        show("set-up-goes-on")
        now(status("restart_needed", kind = "restore"))
        see("zerohead starts again now")
        computer.stop()
        computer.answers += mapOf(
            "backup.status" to status("idle", id = "", kind = "none"), "restore.checklist" to CHECKLIST, "companies.list" to ANSWERS.getValue("companies.list"),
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

    private val replaced = empty + ("restore.check" to report().replace("\"replaces\":[]", """"replaces":[{"name":"Settings, saved connections and chat history","bytes":9000000,"files":1},{"name":"Personal skills","bytes":3000000,"files":4},{"name":"Something newer","bytes":1000,"files":1}]"""))

    @Test
    fun whatIsHereMakesRoomOnlyWithAYes() = inEveryLook(replaced) { _, _, show ->
        openFile()
        see("(12 MB)")
        see("Personal skills, 3 MB")
        see("Something newer, 1 kB")
        assertFalse(enabled("Set up this computer"))
        press("Make room for the file")
        show("set-up-makes-room")
        computer.answers["backup.status"] = status("restoring", kind = "restore")
        press("Set up this computer")
        assertEquals("true", sent("restore.start").word("replace"))
    }

    @Test
    fun aRestoreThatFailedLeavesTheOldDataAndSaysSo() = openDesk(empty, local = GivenComputer()) {
        openFile()
        computer.answers["backup.status"] = status("restoring", kind = "restore")
        press("Set up this computer")
        see("Putting everything in its place.")
        computer.stop()
        computer.answers += mapOf("backup.status" to status("idle", id = "", kind = "none"), "restore.checklist" to """{"previous":[],"problem":"Restore did not finish. Your previous data is back in place.","computer":"","held":false}""")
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
            see("Remove zerohead there, or switch that computer off.")
            assertFalse(has("leaves your account"))
            press("Not yet")
            account.before = "Laptop"
            press("Start my agents here…")
            see("The zerohead that was here before the file leaves your account, where it is called Laptop.")
            see("on here at once")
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
        see("If New laptop is gone for good, sign in here again to run them on this computer.")
        assertFalse(presses("Run them here again…"), "nobody is signed in who could")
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

    private val elsewhere = """{"holds":[{"reason":"elsewhere","since":1,"detail":"New laptop"}]}"""

    /** The computer that has the agents now can break too. */
    @Test
    fun theAgentsAreTakenBackFromAComputerThatIsGone() = inEveryLook(DATA + ("agents.hold_status" to elsewhere), gate = { GateWith(GivenAccount()) }) { at, _, show ->
        val account = at.desk.data.account as GivenAccount
        see("If New laptop is gone for good, you can run them here again.")
        show("hold-elsewhere")
        press("Run them here again…")
        see("Is zerohead still running on New laptop? Then the same work would be done, and paid for, twice.")
        see("What was done on New laptop since then is not here.")
        show("take-back")
        press("Not yet")
        assertEquals(0, account.let)
        press("Run them here again…")
        account.fails = NotReached()
        press("It is off there. Run them here")
        see("Your account could not be reached.")
        see("your companies now run on New laptop")
        account.fails = null
        computer.answers["agents.hold_status"] = """{"holds":[]}"""
        press("It is off there. Run them here")
        gone("your companies now run on New laptop")
        gone("Run your agents here again?")
        assertEquals(1, account.let)
        assertTrue(computer.params("agents.release_hold").isEmpty(), "only the account ends this one")
    }

    @Test
    fun aPhoneOnlySaysIt() {
        for (look in TestLook.entries) openApp(DATA + ("agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}"""), look) {
            see("Your companies came from a saved file.")
            see("until you start them in zerohead on that computer.")
            assertFalse(presses("What is left to do"))
            picture("hold-phone-${look.file}")
            check("the hold on a phone")
            computer.answers["agents.hold_status"] = elsewhere
            computer.event("account.changed")
            see("If New laptop is gone for good, open zerohead on this computer itself to let them work again.")
            assertFalse(presses("Run them here again…"))
            picture("hold-elsewhere-phone-${look.file}")
            check("the other hold on a phone")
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
        waitFor("the button") { enabled("Remove") }
        show("remove-ask")
        pressReady("Remove")
        see("zerohead is removed")
        see("Your companies are still in /home/jo/.local/share/zerohead.")
        show("remove-done")
        assertEquals(listOf(false), local.removed)
        assertEquals(listOf(false), local.forgot)
        pressReady("Quit")
        assertEquals(1, local.quits)
    }

    @Test
    fun nothingIsDeletedWithoutTheSecondYes() = inEveryLook(DATA, { GivenComputer().apply { left = listOf(".DS_Store", "chats", "logs", "my notes.txt", "updates") } }) { _, local, show ->
        openRemove()
        press("Also delete my companies from this computer")
        pressReady("Go on…")
        see("Delete Acme Robotics for good?")
        see("You did not save everything to a file.")
        see("It is in /home/jo/.local/share/zerohead.")
        second()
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
        pressReady("Go on…")
        pressReady("Delete and remove")
        see("Your companies were deleted from this computer.")
        see("These were left, because other things are in this folder and they may be yours. Look through them and delete what you do not need.")
        for (line in listOf("chats: old conversations and their files", "logs: what zerohead wrote down about how it ran", "updates: copies from before an update, with chats and tasks of your companies", "my notes.txt")) see(line)
        assertFalse(has("none of zerohead's") || has(".DS_Store"))
        show("remove-deleted")
        press("Open the folder")
        assertEquals(listOf("/home/jo/.local/share/zerohead"), local.opened)
        local.opensNot = "This computer could not show the folder."
        press("Open the folder")
        see("This computer could not show the folder.")
        assertEquals(listOf(true), local.removed)
        assertEquals(listOf<String?>("/home/jo/.local/share/zerohead"), local.folders, "it is told which folder the person saw")
        assertEquals(listOf(true), local.forgot)
    }

    @Test
    fun aFailedRemovalIsSaid() {
        val local = GivenComputer().apply { fails = "The service could not be stopped." }
        var cancelled = 0
        val system = object : DeskSystem by DeskSystem.None {
            override fun cancelAppUpdate() { cancelled++ }
        }
        openDesk(DATA, local = local, system = system) {
            openRemove()
            pressReady("Remove")
            see("The service could not be stopped.")
            assertFalse(has("zerohead is removed"))
            assertTrue(local.forgot.isEmpty())
            assertEquals(0, cancelled)
            picture("remove-failed")
            local.fails = null
            pressReady("Remove")
            see("zerohead is removed")
            assertEquals(1, cancelled, "the update must stop even when removal began in Settings")
        }
    }

    @Test
    fun theAccountHearsOfItOnce() {
        val account = GivenAccount()
        val local = GivenComputer().apply { fails = "The service could not be stopped." }
        openDesk(DATA, local = local, gate = GateWith(account)) {
            openRemove()
            see("taken off your account, jo@acme.example")
            pressReady("Remove")
            see("The service could not be stopped.")
            local.fails = null
            pressReady("Remove")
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
            pressReady("Remove")
            see("Your account jo@acme.example still names this computer")
            assertEquals(false, offline.keysGone, "the account still knows this app by them")
        }
        account.fails = IllegalStateException("Someone may be interfering.")
        val local = GivenComputer()
        openDesk(DATA, local = local, gate = GateWith(account)) {
            openRemove()
            pressReady("Remove")
            see("Someone may be interfering.")
            picture("remove-account")
            assertTrue(local.removed.isEmpty())
            pressReady("Remove it anyway")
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
            pressReady("Remove")
            see("zerohead is removed")
            see("If your account jo@acme.example names this one too")
            picture("remove-linux")
            check("one in Linux is removed")
            assertEquals(listOf("wsl/Ubuntu"), local.places)
            assertEquals(0, account.left)
            pressReady("Close")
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
            pressReady("Remove")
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
            pressReady("Remove")
            see("zerohead is removed")
            assertEquals(listOf(false), local.removed)
        }
    }

    /**
     * The keys of `Answer` in `scripts/test-desktop-windows.ps1`, which cannot see the dialog. The focus is on "Keep it" when
     * that was there first, and else on the checkbox. From both this ends on "Remove", with the checkbox as it was.
     */
    @Test
    fun theKeysOfTheInstallersTestRemoveIt() {
        val local = GivenComputer()
        openDesk(DATA, local = local) { at ->
            see("need you")
            computer.stop()
            main { at.desk.askToRemove {} }
            waitFor("the button") { presses("Remove") && enabled("Remove") }
            key(at, Key.Enter, control = true)
            assertTrue(local.removed.isEmpty(), "Ctrl+Enter alone removes nothing")
            key(at, Key.Tab, shift = true)
            repeat(2) { key(at, Key.Enter) }
            key(at, Key.Tab, shift = true)
            key(at, Key.Enter)
            see("zerohead is removed")
            waitFor("the last button") { local.quits == 1 || presses("Finish") && enabled("Finish") }
            if (local.quits == 0) key(at, Key.Enter, control = true)
            assertEquals(1, local.quits)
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
        pressReady("Go on…")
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
            see("Saved on 20 November 2026")
            see("Work since then is not in it.")
            assertFalse(has("Everything is saved"))
            assertTrue(presses("Save everything again…"))
            press("Also delete my companies from this computer")
            pressReady("Go on…")
            second()
            see("Saved on 20 November 2026")
            see("What was done here since then is deleted too, and is in no file.")
            assertFalse(has("Everything is saved"))
            // From here too, and then the first question is asked again.
            press("Save everything again…")
            see("3.5 GB")
            assertTrue(enabled("Choose a place…"), "it is a new file and not the old one again")
            local.target = GivenComputer().target
            fill()
            computer.answers["backup.status"] = status("copying", 1_000_000_000, 3_500_000_000)
            press("Save")
            see("1 GB of 3.5 GB")
            now(status("done", report = report()))
            see("Everything is saved")
            press("Done")
            see("Remove zerohead from this computer?")
            see("Everything is saved")
            assertFalse(has("20 November 2026"))
            assertTrue(local.removed.isEmpty())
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
        pressReady("Go on…")
        see("except from the file you saved")
        said = said || has("notes/locked.txt")
        assertTrue(said, "notes/locked.txt is not in the file, is deleted now, and nobody was told")
    }

    /** Many people press everything twice, and the second dialog is as high as the names of the companies make it. */
    @Test
    fun aDoubleClickIsNotTheSecondYes() {
        val wrong = mutableListOf<String>()
        val names = listOf("Acme Robotics", "Workshop and Repair", "Sunday Bakery", "Novak Translations", "Hill Street Books", "Garden Rooms by Jo")
        val files = mapOf(
            "no file" to null, "a file" to report(), "an old file" to report("2026-11-20T12:00:00Z"),
            "nothing missing" to report().replace(Regex("\"excluded\":\\[[^\\]]*\\]"), "\"excluded\":[]"),
        )
        for ((width, height) in listOf(1280 to 800, 640 to 480)) for (many in listOf(1, 4, 6)) for ((file, report) in files) {
            if (height == 480 && many == 4) continue
            val at = "$many companies, $file, $width by $height"
            val companies = names.take(many).mapIndexed { index, name -> """{"id":"c${index + 1}","name":"$name","created_at":1,"updated_at":1}""" }.joinToString(",")
            val local = GivenComputer()
            openDesk(DATA + ("companies.list" to """{"companies":[$companies]}"""), TestLook.LIGHT, width, height, local = local, chosen = mapOf("zerohead.company.here" to "c1")) { window ->
                waitFor("a window") { window.state.local.isNotEmpty() && !has("Opening zerohead") }
                main {
                    window.desk.data.removal = Removal("here", bySystem = false)
                    if (report != null) window.desk.data.of("here").saving = Saving(ChosenFile("/media/usb/a.zerohead", "/media/usb/a.zerohead"), first = readStatus(status("done", report = report)))
                    computer.answers["runs.list"] = NOBODY
                }
                see("Remove zerohead from this computer?")
                ui.onAllNodes(isRoot()).onLast().performMouseInput { click(Offset(3f, 3f)) }
                see("Also delete my companies from this computer")
                waitFor("the first question to be ready") { presses("Remove") && enabled("Remove") }
                press("Also delete my companies from this computer")
                waitFor("“Go on…” to be ready") { enabled("Go on…") }
                val go = button("Go on…")
                val first = go.fetchSemanticsNode().boundsInRoot
                // The second press comes at once, where the first one was. So the clock goes on by hand.
                ui.mainClock.autoAdvance = false
                go.performSemanticsAction(SemanticsActions.OnClick)
                var frames = 0
                while (!has("for good?") && frames++ < 20) ui.mainClock.advanceTimeByFrame()
                for (place in listOf(first.center, Offset(first.center.x, first.top + 2), Offset(first.center.x, first.bottom - 2))) {
                    ui.onAllNodes(isRoot()).onLast().performMouseInput { click(place) }
                    ui.mainClock.advanceTimeBy(80)
                }
                if (local.removed.isNotEmpty()) wrong += "$at: it deleted the companies"
                if (!has("for good?")) wrong += "$at: it went back"
                ui.mainClock.autoAdvance = true
                second()
                if (button("Delete and remove").fetchSemanticsNode().boundsInRoot.overlaps(first)) wrong += "$at: one lies over the other"
                // Nor when somebody waits for it, or holds the keys.
                key(window, Key.Enter, control = true)
                if (local.removed.isNotEmpty()) wrong += "$at: the keys deleted the companies"
                // After that moment a click beside it is a way back again.
                if (!has("for good?")) pressReady("Go on…")
                second()
                ui.onAllNodes(isRoot()).onLast().performMouseInput { click(Offset(3f, 3f)) }
                gone("for good?")
                see("Remove zerohead from this computer?")
            }
        }
        assertEquals(emptyList(), wrong)
    }

    /** Closing the app leaves its agents at work, and its own menu says so. */
    @Test
    fun theOtherComputerIsNotStoppedByClosingTheApp() {
        val held = DATA + mapOf("restore.checklist" to CHECKLIST, "agents.hold_status" to """{"holds":[{"reason":"restored","since":1,"detail":null}]}""")
        openDesk(held, local = GivenComputer()) {
            press("What is left to do")
            press("Start my agents here…")
            see("Is zerohead still running on Office PC?")
            see("Remove zerohead there, or switch that computer off.")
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

    /** Both questions, with a file that is new and one that is not, and with names that this app does not know. */
    @Test
    fun whatIsReadBeforeEverythingGoes() {
        val more = """"companies/c1/agents/a1/notes/locked.txt","Previous data: before-restore-2025-12-01-101500 (12000000 bytes)","Workshop site / Compare the prices (/home/jo/task): .env is ignored by Git""""
        val written = { date: String -> report(date).replace("\"companies/c1/agents/a1/notes/locked.txt\"", more) }
        inEveryLook(DATA) { at, local, show ->
            see("need you")
            main {
                at.desk.data.of("here").saving = Saving(ChosenFile("/media/usb/office.zerohead", "/media/usb/office.zerohead"), first = readStatus(status("done", report = written("2026-11-20T12:00:00Z"))))
                at.desk.data.removal = Removal("here", bySystem = false)
            }
            waitFor("the button") { presses("Remove") && enabled("Remove") }
            see("Saved on 20 November 2026")
            show("remove-ask-old")
            press("Also delete my companies from this computer")
            pressReady("Go on…")
            second()
            for (words in listOf("/media/usb/office.zerohead", "Acme Robotics/agents/a1/notes/locked.txt", "What was here before you opened a saved file on 1 December 2025, 12 MB", ".env is ignored by Git")) see(words)
            show("remove-sure-old")
            press("Go back")
            // Another file, and nothing was done since.
            computer.answers["runs.list"] = NOBODY
            main { at.desk.data.of("here").saving = Saving(ChosenFile("/media/usb/new.zerohead", "/media/usb/new.zerohead"), first = readStatus(status("done", report = written(Clock.System.now().toString())))) }
            see("Everything is saved")
            show("remove-ask-new")
            pressReady("Go on…")
            second()
            see("Everything is saved")
            see("Acme Robotics/agents/a1/notes/locked.txt")
            assertFalse(has("is in no file"))
            show("remove-sure-new")
            assertTrue(local.removed.isEmpty())
        }
    }

    /** A minute after the save an agent does something, or the person does. */
    @Test
    fun workAfterTheSaveIsNotInTheFile() {
        for ((what, answer) in listOf(
            "runs.list" to """{"runs":[{"id":"r8","agent_id":"a1","task_id":"t2","status":"succeeded","started_at":${NOW + 3_600_000},"finished_at":${NOW + 3_600_000},"created_at":${NOW + 3_600_000}}]}""",
            "runs.list" to ANSWERS.getValue("runs.list"),
            "activity.list" to """{"activity":[{"id":"ac1","actor":"user","action":"task.created","entity_type":"task","entity_id":"t2","details":{},"created_at":${NOW + 3_600_000}}]}""",
            // Nobody knows.
            "activity.list" to "!It is busy.",
        )) openDesk(DATA + ("runs.list" to NOBODY), local = GivenComputer()) { at ->
            see("need you")
            main {
                at.desk.data.of("here").saving = Saving(ChosenFile("/media/usb/a.zerohead", "/media/usb/a.zerohead"), first = readStatus(status("done", report = report())))
                at.desk.data.removal = Removal("here", bySystem = false)
            }
            see("Everything is saved")
            computer.answers[what] = answer
            computer.event("run.finished", """{"run_id":"r8"}""")
            gone("Everything is saved")
            see("Work since then is not in it.")
            assertTrue(presses("Save everything again…"))
        }
    }

    /** A second save that fails takes nothing from the first, and both are said. */
    @Test
    fun aSaveThatFailedIsSaidBesideTheOneBefore() = openDesk(DATA, local = GivenComputer()) { at ->
        see("need you")
        main {
            val mine = at.desk.data.of("here")
            mine.saving = Saving(ChosenFile("/media/usb/a.zerohead", "/media/usb/a.zerohead"), first = readStatus(status("done", report = report("2026-11-20T12:00:00Z"))))
            mine.saving = Saving(ChosenFile("/media/usb/b.zerohead", "/media/usb/b.zerohead"), first = readStatus(status("failed", message = "The disk is full.")))
            at.desk.data.removal = Removal("here", bySystem = false)
        }
        see("The disk is full. Nothing was saved.")
        see("Saved on 20 November 2026")
        see("/media/usb/a.zerohead")
        assertFalse(has("/media/usb/b.zerohead"))
    }

    /** The app was closed, or it stopped, before anybody looked through what was left. */
    @Test
    fun whatWasLeftIsSaidAgainAfterARestart() {
        var kept: String? = null
        val local = GivenComputer().apply { left = listOf("chats", "my notes.txt", "skills") }
        openDesk(DATA, local = local) { at ->
            // As the real one does: everything that this app kept is forgotten with the companies.
            local.onForget = { assertEquals(null, at.platform.settings.get(LEFT), "it is written after that") }
            openRemove()
            press("Also delete my companies from this computer")
            pressReady("Go on…")
            pressReady("Delete and remove")
            see("skills: your own skills")
            kept = at.platform.settings.get(LEFT)
        }
        val note = mapOf(LEFT to checkNotNull(kept))
        inEveryLook(DATA, { GivenComputer().apply { there = { it - "skills" } } }, chosen = note) { at, again, show ->
            see("Some things were left here")
            see("chats: old conversations and their files")
            see("my notes.txt")
            assertFalse(has("your own skills"), "somebody deleted that one")
            show("left-again")
            press("Open the folder")
            assertEquals(listOf("/home/jo/.local/share/zerohead"), again.opened)
            // An uninstaller asks about the zerohead that is here now, and this says nothing about that one.
            val said = mutableListOf<Boolean>()
            main { at.desk.askToRemove { said += it } }
            see("Remove zerohead from this computer?")
            assertTrue(said.isEmpty())
            press("Keep it")
            waitFor("the answer") { said == listOf(false) }
            assertEquals(note[LEFT], at.platform.settings.get(LEFT))
        }
        for ((there, stays) in listOf<Pair<List<String>?, Boolean>>(emptyList<String>() to false, null to true)) {
            openDesk(DATA, local = GivenComputer().apply { this.there = { there } }, chosen = note) { at ->
                see("need you")
                waitFor("the note") { (at.platform.settings.get(LEFT) != null) == stays }
                assertFalse(has("Some things were left here"))
            }
        }
        openDesk(DATA, local = GivenComputer(), chosen = note) { at ->
            press("Later")
            gone("Some things were left here")
            assertEquals(note[LEFT], at.platform.settings.get(LEFT), "it is said at the next start")
        }
        openDesk(DATA, local = GivenComputer(), chosen = note) { at ->
            press("I have looked through them")
            gone("Some things were left here")
            assertEquals(null, at.platform.settings.get(LEFT))
        }
    }

    /** The app goes next, so nobody would read a note, and the uninstaller would leave it behind. */
    @Test
    fun anUninstallerLeavesNoNote() = openDesk(DATA, local = GivenComputer().apply { left = listOf("chats") }) { at ->
        see("need you")
        main { at.desk.askToRemove {} }
        waitFor("the button") { presses("Remove") && enabled("Remove") }
        press("Also delete my companies from this computer")
        pressReady("Go on…")
        pressReady("Delete and remove")
        see("chats: old conversations and their files")
        assertEquals(null, at.platform.settings.get(LEFT))
    }

    /** The last page about one in Linux is open when Windows removes this app. */
    @Test
    fun oneInLinuxIsNotTakenForTheOneThatIsAskedFor() {
        val local = GivenComputer()
        val linux = Place("wsl/Ubuntu", "Ubuntu", "Linux on this computer") { error("it does not run") }
        openDesk(DATA, local = local, more = listOf(linux), chosen = mapOf("zerohead.computer" to "here")) { at ->
            see("need you")
            main { at.desk.data.removal = Removal("wsl/Ubuntu", bySystem = false) }
            pressReady("Remove")
            see("zerohead is removed")
            val said = mutableListOf<Boolean>()
            main { at.desk.askToRemove { said += it } }
            see("Remove zerohead from this computer?")
            assertTrue(said.isEmpty(), "it was told that this one is removed")
            see("Save everything to a file first?")
            pressReady("Remove")
            waitFor("the answer") { said == listOf(true) }
            assertEquals(listOf("wsl/Ubuntu", "here"), local.places)
        }
    }

    /** The service was set up with another folder after the dialog came. */
    @Test
    fun anotherFolderIsRefusedAndThenShown() {
        val local = GivenComputer().apply { fails = "The service zerohead keeps its data in /srv/zerohead, not in /home/jo/.local/share/zerohead. Nothing was changed." }
        openDesk(DATA, local = local) {
            openRemove()
            press("Also delete my companies from this computer")
            pressReady("Go on…")
            see("It is in /home/jo/.local/share/zerohead.")
            local.home = "/srv/zerohead"
            pressReady("Delete and remove")
            see("Nothing was changed.")
            pressReady("Go on…")
            see("It is in /srv/zerohead.")
            local.fails = null
            pressReady("Delete and remove")
            see("Your companies were deleted from this computer.")
            assertEquals(listOf<String?>("/home/jo/.local/share/zerohead", "/srv/zerohead"), local.folders)
        }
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
            listOf("server.lock", "cli-device.lock", "app-seen.json", "instance.sqlite-wal", "Previous data: before-restore-2026-12-12-101500 (1200000000 bytes)", "mine.txt", "index of prices.sqlite", "companies/c1/memory-index.sqlite", "companies/c1/agents/a1/target", "companies/c1/agents/a1/x/locked"),
            mapOf("c1" to "Acme"), Instant.parse("2026-12-29T12:00:00Z"), TimeZone.UTC,
        )
        assertEquals(listOf("What was here before you opened a saved file on 12 December, 1.2 GB", "mine.txt", "index of prices.sqlite", "Acme/agents/a1/x/locked"), out.unexpected)
        assertEquals(1, out.madeAgain)
        assertTrue(out.ofThisComputer)
        assertEquals(10, out.all.size)
        assertTrue("Previous data: before-restore-2026-12-12-101500 (1200000000 bytes)" in out.all, "with it the folder can be found")
        // The name is in UTC, and the person's day can be another one.
        fun before(name: String, zone: String = "UTC", now: String = "2027-01-02T12:00:00Z") = leftOut(listOf(name), emptyMap(), Instant.parse(now), TimeZoneContext.System.get(zone)).unexpected.single()
        assertEquals("What was here before you opened a saved file on 13 December 2026", before("before-restore-2026-12-12-223000-1798538100000", "Asia/Tokyo"))
        assertEquals("What came from a saved file that was not opened to its end, 2 kB", before("Previous data: before-restore-recovery-0197f0c2-3333-7abc-8def-001122334455 (2000 bytes)"))
        assertEquals("What was here before you opened a saved file", before("Previous data: before-restore-2026-99-99-999999 (size unknown)"))
        assertEquals("before my trip.txt", before("before my trip.txt"))
        val common = DATA_NAMES.lines().map { it.split(' ') }.filter { it.getOrNull(1).orEmpty().startsWith("common-") }.flatMap { it.drop(3) }
        assertTrue("chats" in common && common.size > 6, "$common")
        assertEquals(emptyList(), common.filter { stayedWords(it) == null }, "what is left by these names has no words")
        assertEquals(listOf("chats", "skills", "a.txt"), toLookAt(listOf("a.txt", "chats", "Thumbs.db", "skills")))
        val saved = Instant.parse("2026-12-29T13:05:00Z")
        assertEquals(listOf(true, true, true, false, false), listOf(0.minutes, 60.minutes, (-1).minutes, 61.minutes, (-6).minutes).map { isStillEverything(saved, saved + it) })
    }
}
