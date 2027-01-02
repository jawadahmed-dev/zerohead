@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.screens.SETTINGS_ANSWERS
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun update(more: String) = """{"mode":"notify","running":"0.35.0","can_update":true,"runs_going":0,$more}"""

internal val SETTINGS_DESK = SETTINGS_ANSWERS + mapOf(
    "connect.status" to SETTINGS_ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":85"),
    "update.status" to update(""""available":"0.36.0","available_notes":[{"version":"0.36.0","notes":"More room for notes."}],"phase":{"state":"idle"}"""),
    "update.apply" to update(""""available":"0.36.0","phase":{"state":"downloading","version":"0.36.0"}"""),
    "update.check" to update(""""result":"Up to date.","phase":{"state":"idle"}"""),
    "update.set_mode" to """{"mode":"auto","running":"0.35.0","can_update":true,"runs_going":0,"phase":{"state":"idle"}}""",
    "notices.status" to """{"alerts":true,"listening":true}""",
    "notices.listen" to "{}",
    "templates.list" to """{"templates":[]}""",
    "connectors.list" to """{"connectors":[{"id":"k1","kind":"mcp","name":"Linear","enabled":true,"sign_in":{"app_id":"linear","account":"jo@acme.example","needs_sign_in":false}},{"id":"k2","kind":"mcp","name":"Notion","enabled":true,"sign_in":{"app_id":"notion","needs_sign_in":true}}]}""",
    "app_sign_in.apps" to """{"apps":[{"id":"linear","name":"Linear","summary":"Issues and projects.","can":["Read issues."]},{"id":"clickup","name":"ClickUp","summary":"Tasks and docs.","can":["Read tasks."]},{"id":"granola","name":"Granola","summary":"Notes of your meetings.","can":["Read notes."]}]}""",
    "connectors.update" to """{"connector":{"id":"k1","kind":"mcp","name":"Linear","enabled":false}}""",
    "connectors.delete" to "{}",
    "connectors.calls" to """{"calls":[]}""",
    "connectors.grants" to """{"grants":[]}""",
    "connectors.test" to """{"ok":true,"tools":[{"name":"list_issues","description":"Lists issues.","read_only":true},{"name":"create_issue","description":"Writes an issue.","read_only":false}],"skipped_total":0}""",
)

/** A mailbox through Composio, with a trigger that waits for a yes. */
internal val MAIL = SETTINGS_DESK + mapOf(
    "connectors.list" to """{"connectors":[{"id":"k3","kind":"composio","name":"Gmail","enabled":true,"approval":{"type":"all_except","tools":["GMAIL_FETCH"]},"disabled_tools":["GMAIL_DELETE"],"composio":{"toolkit":"gmail","account_status":"active","version":"20251201_00"}}]}""",
    "composio.toolkit_tools" to """{"pinned_version":"20251201_00","skipped_total":1,"skipped":[{"name":"GMAIL ODD NAME","reason":"bad_name"}],"tools":[{"name":"GMAIL_FETCH","description":"Reads mail.","read_only":true},{"name":"GMAIL_SEND","description":"Sends mail.","read_only":false},{"name":"GMAIL_DELETE","description":"","read_only":false}]}""",
    "composio.status" to """{"key":{"set":true},"triggers":{"on":true,"linked":true}}""",
    "composio.accounts" to """{"accounts":[],"calls_this_month":12}""",
    "triggers.list" to """{"triggers":[{"id":"r1","connector_id":"k3","toolkit":"gmail","name":"New message","rule":"create_task","agent_id":"a1","resume":"owner","paused":false,"per_day":5,"tasks_today":5,"last_event_at":${System.currentTimeMillis() - 600_000},"held":{"cap":"day","limit":5,"since":${System.currentTimeMillis() - 900_000}}}]}""",
    "triggers.events" to """{"events":[{"id":"e1","summary":"A letter from the museum","outcome":"held_by_cap","received_at":${System.currentTimeMillis() - 600_000},"payload":{"from":"museum"}}]}""",
    "connectors.calls" to """{"calls":[{"id":"c1","agent_id":"a1","exposed_name":"x_gmail_GMAIL_SEND","started_at":${System.currentTimeMillis() - 60_000},"duration_ms":1240,"status":"ok","approved":true}]}""",
)

class SettingsDeskTest {
    @Test
    fun portableTrialDoesNotOfferUpdates() {
        val system = object : DeskSystem by DeskSystem.None { override val portableTrial = true }
        openDesk(SETTINGS_DESK, system = system) {
            settings()
            see("Runs at once")
            assertFalse(has("zerohead 0.36.0 is available."))
            assertFalse(presses("Check now"))
            assertFalse(presses("Update now"))
        }
    }

    @Test
    fun onlyAutomaticMayBringTheServiceAlong() {
        for (mode in listOf("off", "notify", "auto")) {
            val system = object : DeskSystem by DeskSystem.None {
                override val followsUpdates = true
                override val appUpdate = AppUpdate.Service("0.36.0")
                var heard: Boolean? = null
                override fun service(version: String, automatic: Boolean, oldest: String, oldestName: String): Boolean {
                    heard = automatic
                    return true // Even a mistaken request must not override the owner's choice.
                }
            }
            val status = SETTINGS_DESK.getValue("update.status").replace("notify", mode)
            openDesk(SETTINGS_DESK + ("update.status" to status), system = system) {
                waitFor("the update mode") { system.heard != null }
                assertEquals(mode == "auto", system.heard)
                if (mode == "auto") sent("update.apply") else {
                    see("zerohead 0.36.0 is available.")
                    assertTrue(computer.params("update.apply").isEmpty())
                }
            }
        }
    }

    @Test
    fun theAppUpdateWaitsForUnsentWork() {
        var restarted = false
        val system = object : DeskSystem by DeskSystem.None {
            override val appUpdate = AppUpdate.Ready { restarted = true }
        }
        openDesk(SETTINGS_DESK, system = system) { at ->
            see("The app restarts by itself when you pause.")
            val recording = { true }
            main { at.desk.holds.add(recording) }
            waitFor("recording") { !enabled("Restart now") }
            assertFalse(restarted)
            main { at.desk.holds.remove(recording) }
            waitFor("recording ended") { enabled("Restart now") }
            press("Restart now")
            assertTrue(restarted)
        }
    }

    /** Fetched and tried already, so nobody has to press anything. */
    @Test
    fun theAppRestartsByItselfInAPauseAndLosesNothing() {
        var pause = false
        var restarts = 0
        val system = object : DeskSystem by DeskSystem.None {
            override var appUpdate: AppUpdate? by mutableStateOf(AppUpdate.Preparing("0.44.0"))
        }
        openDesk(SETTINGS_DESK, height = 1100, system = system) { at ->
            settings()
            see("The app is getting its own update to 0.44.0.")
            val recording = { true }
            main {
                at.desk.holds.add(recording)
                system.appUpdate = AppUpdate.Ready({ pause }) { restarts++ }
            }
            see("The app restarts by itself when you pause.")
            main { pause = true }
            ui.mainClock.advanceTimeBy(5_000)
            assertEquals(0, restarts, "while something is recorded")
            main {
                pause = false
                at.desk.holds.remove(recording)
            }
            ui.mainClock.advanceTimeBy(5_000)
            assertEquals(0, restarts, "while somebody types")
            main { pause = true }
            waitFor("the restart") { restarts > 0 }
        }
    }

    /** What is typed here is kept as in a chat, so an update may come at any time, and the words are there again. */
    private fun keptOverTheUpdate(field: String, words: String, name: String, open: TestPhone.() -> Unit) {
        val system = object : DeskSystem by DeskSystem.None {
            override val appUpdate = AppUpdate.Ready { }
        }
        val key = "zerohead.draft.c1/$name"
        openDesk(OFFICE, system = system) { at ->
            see("The app restarts by itself when you pause.")
            open()
            type(field, words)
            waitFor("the words to be kept") { at.platform.settings.get(key) == words }
            assertTrue(enabled("Restart now"))
        }
        openDesk(OFFICE, chosen = mapOf(key to words)) { at ->
            open()
            waitFor("the words again") { written(field) == words }
            type(field, "")
            waitFor("nothing to be kept") { at.platform.settings.get(key) == null }
        }
    }

    @Test
    fun anAnswerThatIsNotSentIsThereAfterTheAppUpdate() = keptOverTheUpdate("Your answer", "Blue, but only for the first thirty", "answer/i2") {
        see("Everybody")
        press("More")
        press("Inbox")
        see("Which colour should the housing be?")
    }

    @Test
    fun aTodoThatIsNotSentIsThereAfterTheAppUpdate() = keptOverTheUpdate("Add a todo for yourself", "Ask the supplier for a second offer", "new-todo") { press("Tasks") }

    @Test
    fun aPackageIsDownloadedOnlyOnAPress() {
        var downloads = 0
        var later = false
        val system = object : DeskSystem by DeskSystem.None {
            override val appUpdate = AppUpdate.Package("0.42.0", { downloads++ }, { later = true })
        }
        openDesk(SETTINGS_DESK, system = system) {
            see("zerohead 0.42.0 is ready to install.")
            assertEquals(0, downloads)
            press("Download")
            assertEquals(1, downloads)
            press("Not now")
            assertTrue(later)
        }
    }

    /** When the app cannot do it, it says why, and where the new version is. */
    @Test
    fun whyTheAppCannotUpdateItselfIsSaid() {
        for ((why, words) in mapOf(
            AppUpdate.Why.FOLDER to "your account may not change the folder it is in", AppUpdate.Why.DISK to "on the disk it is on",
            AppUpdate.Why.COPY to "This copy of the app", AppUpdate.Why.FAILED to "did not work on this computer",
        )) {
            var downloads = 0
            var later = false
            val system = object : DeskSystem by DeskSystem.None {
                override val appUpdate = AppUpdate.ByHand("0.42.0", why, { downloads++ }, { later = true })
            }
            openDesk(SETTINGS_DESK, system = system) {
                see("zerohead 0.42.0")
                see(words)
                check("the update line, $why")
                press("Download")
                assertEquals(1, downloads)
                press("Not now")
                assertTrue(later)
            }
        }
    }

    /** Nothing to download there: the app goes on by itself once the reason is gone. */
    @Test
    fun whatHoldsAnUpdateUpIsSaid() {
        var later = 0
        val put = { later++; Unit }
        for ((update, words) in mapOf(
            AppUpdate.ByHand("0.42.0", AppUpdate.Why.READ_ONLY, { error("nothing to download") }, put) to "Move it to a folder of your own and open it there.",
            AppUpdate.NoRoom("0.42.0", put) to "Look whether the disk is full.",
            AppUpdate.NotPlaced("0.42.0", put) to "could not be put in place when the app was closed",
            AppUpdate.HeldBack("Ubuntu", "0.41.0", put) to "The app waits for Ubuntu, where zerohead is still 0.41.0.",
        )) {
            val before = later
            val system = object : DeskSystem by DeskSystem.None {
                override val appUpdate = update
            }
            openDesk(SETTINGS_DESK, system = system) {
                see(words)
                assertFalse(has("your account") || has("Download"))
                check("the update line, $words")
                press(if (update is AppUpdate.ByHand) "Not now" else "OK")
                assertEquals(before + 1, later)
            }
        }
    }

    @Test
    fun anAppWithAMissingPartSaysSoInSettings() {
        var downloads = 0
        val system = object : DeskSystem by DeskSystem.None {
            override val repairApp = { downloads++; Unit }
        }
        openDesk(SETTINGS_DESK, system = system) {
            settings()
            scrollLast("A part of the app is missing.")
            press("Download")
            assertEquals(1, downloads)
        }
        openDesk(SETTINGS_DESK) {
            settings()
            scrollLast("How zerohead updates")
            assertFalse(has("A part of the app is missing."))
        }
    }

    private fun TestPhone.settings(section: String = "General") {
        see("need you")
        press("Settings")
        see("Search settings")
        if (section != "General") press(section)
    }

    @Test
    fun theSectionsStandBesideWhatIsInThem() {
        for ((section, words) in listOf("General" to "Runs at once", "Your team’s rules" to "Export company…", "Apps and tools" to "OpenRouter", "Notifications" to "Show notifications", "Account and devices" to "Remote access")) {
            everyWindow("settings-${section.substringBefore(' ').lowercase()}", SETTINGS_DESK) { settings(section); scrollLast(words) }
        }
        openDesk(SETTINGS_DESK) {
            settings()
            type("Search settings", "notifications")
            see("Notifications on this computer")
            press("Notifications on this computer")
            see("Show notifications")
        }
    }

    @Test
    fun theFirstStartFitsTheWindow() = everyWindow("first-start", SETTINGS_DESK + ("companies.list" to """{"companies":[]}""")) { see("Start with one bot") }

    @Test
    fun zeroheadIsUpdatedFromHere() = openDesk(SETTINGS_DESK, height = 1100) { at ->
        see("zerohead 0.36.0 is available.")
        settings()
        press("Automatic")
        assertEquals("auto", sent("update.set_mode").word("mode"))
        press("Check now")
        sent("update.check")
        computer.event("update.changed")
        press("Update now")
        see("More room for notes.")
        picture("settings-update")
        check("the question")
        press("Update now")
        sent("update.apply")
        see("Downloading 0.36.0.")
        assertEquals(0, at.desk.keys.dialogs)
    }

    @Test
    fun theLineAtTheTopIsPutAway() = openDesk(SETTINGS_DESK) { at ->
        press("Put away the notice for 0.36.0")
        gone("zerohead 0.36.0 is available.")
        assertEquals("0.36.0", at.platform.settings.get("zerohead.update_notice_dismissed"))
    }

    @Test
    fun aCompanyIsWrittenToAFileAndReadFromOne() = openDesk(SETTINGS_DESK) { at ->
        at.files.path = "/home/jo/acme.zerohead.tar.gz"
        settings("Your team’s rules")
        scrollLast("Export company…")
        press("Export company…")
        press("Save the file…")
        waitFor("the export") { computer.params("companies.export").any { it.word("dry_run") == "false" } }
        assertEquals("/home/jo/acme.zerohead.tar.gz", computer.params("companies.export").last().word("out_path"))
        see("Saved /home/jo/acme.zerohead.tar.gz.")
    }

    @Test
    fun anAppSaysWhatItsBotsMayDoAndWhatItsTriggersDid() {
        val open: TestPhone.() -> Unit = { see("need you"); press("More"); press("Connectors"); press("Gmail"); see("What your bots may do") }
        everyWindow("app-page", MAIL) { open() }
        everyWindow("app-page-triggers", MAIL) { open(); scrollLast("creates no task until you let it") }
        openDesk(MAIL) {
            open()
            see("Everything needs your approval except: GMAIL_FETCH.")
            scrollLast("2 of 3 tools can be used.")
            scrollLast("GMAIL ODD NAME (bad name)")
            scrollLast("Done, ran on your approval")
        }
    }

    @Test
    fun connectorsStandBesideTheirPage() {
        everyWindow("connectors", SETTINGS_DESK) { see("need you"); press("More"); press("Connectors"); see("Connect an app") }
        everyWindow("connectors-page", SETTINGS_DESK) {
            see("need you"); press("More"); press("Connectors"); press("Linear")
            press("Test connection")
            see("create_issue")
        }
        openDesk(SETTINGS_DESK) {
            see("need you"); press("More"); press("Connectors"); see("Connect an app")
            // These words are only for who opens Advanced.
            for (word in listOf("API key", "token", "webhook", "MCP")) assertFalse(has(word), word)
            press("Linear")
            press("Turn off")
            assertEquals("k1", sent("connectors.update").word("connector_id"))
            assertTrue(has("Connect an app"), "the list is still there")
        }
    }

    @Test
    fun aFolderComesFromTheSystem() = openDesk(SETTINGS_DESK + mapOf("personal_skills.sources.list" to """{"sources":[]}""", "personal_skills.list" to """{"skills":[]}""", "skills.list" to """{"skills":[]}""")) { at ->
        at.files.folder = "/home/jo/skills"
        see("need you")
        press("Library")
        press("Skills")
        press("Import / Link folder")
        press("Link folder")
        press("Choose folder…")
        see("/home/jo/skills")
        assertTrue(computer.params("fs.list_dirs").isEmpty())
    }
}
