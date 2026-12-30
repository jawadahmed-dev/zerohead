package app.zerohead.mobile.desktop

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Words that are typed and not sent, when the app is quit, updated or signed out. */
class UnsentTest {
    private fun kept(at: TestDesk, name: String) = at.platform.settings.get("zerohead.draft.c1/$name")

    @Test
    fun whatIsSentIsNotKept() = openDesk(OFFICE) { at ->
        see("Spent this month")
        press("More")
        press("Inbox")
        see("Which colour should the housing be?")
        type("Your answer", "Blue")
        waitFor("the words to be kept") { kept(at, "answer/i2") == "Blue" }
        press("Send")
        assertEquals("i2", sent("inbox.answer").word("item_id") ?: sent("inbox.answer").word("id"))
        waitFor("nothing to be kept") { kept(at, "answer/i2") == null }
    }

    private fun TestPhone.weekly() {
        place("Library")
        press("Skills")
        press("Weekly letter")
        see("Look at what was done.")
    }

    @Test
    fun aSkillThatIsNotSavedIsThereAgain() {
        val skill = "skill//skills/weekly.md"
        val kept = mutableMapOf<String, String>()
        openDesk(KNOWLEDGE) { at ->
            weekly()
            press("Edit")
            type("Instructions", "Look at what was done, and thank everybody.")
            type("Description", "Every Friday")
            waitFor("the words to be kept") { kept(at, "$skill/instructions") != null && kept(at, "$skill/description") == "Every Friday" && kept(at, "$skill/from") == "s1" }
            assertNull(kept(at, "$skill/name"), "only what was changed")
            for (field in listOf("instructions", "description", "from")) kept["zerohead.draft.c1/$skill/$field"] = kept(at, "$skill/$field")!!
        }
        // Somebody saved the skill meanwhile. The computer refuses to overwrite that, because it is told what this was written on.
        val changed = KNOWLEDGE + ("skills.get" to KNOWLEDGE.getValue("skills.get").replace("\"revision\":\"s1\"", "\"revision\":\"s2\""))
        openDesk(changed, chosen = kept) { at ->
            weekly()
            see("You changed this skill and did not save it.")
            press("Go on writing")
            waitFor("the words again") { written("Instructions") == "Look at what was done, and thank everybody." }
            assertEquals("Every Friday", written("Description"))
            press("Save")
            assertEquals("s1", sent("skills.save").word("base_revision"))
            waitFor("nothing to be kept") { kept(at, "$skill/instructions") == null && kept(at, "$skill/from") == null }
            see("Look at what was done.")
            assertFalse(has("You changed this skill"))
        }
        openDesk(KNOWLEDGE, chosen = kept) { at ->
            weekly()
            press("Discard it")
            see("Edit")
            assertNull(kept(at, "$skill/instructions"))
        }
    }

    /** To take words away is a change like any other, and the app says that there is one. */
    @Test
    fun aFieldThatWasEmptiedIsStillEmptyAfterARestart() {
        val skill = "skill//skills/weekly.md"
        val kept = mutableMapOf<String, String>()
        openDesk(KNOWLEDGE) { at ->
            weekly()
            press("Edit")
            type("Instructions", "")
            waitFor("the change to be kept") { kept(at, "$skill/from") == "s1" }
            assertTrue(at.desk.finished, "an update does not wait for it")
            for (field in listOf("instructions", "from")) kept(at, "$skill/$field")?.let { kept["zerohead.draft.c1/$skill/$field"] = it }
        }
        openDesk(KNOWLEDGE, chosen = kept) {
            weekly()
            see("You changed this skill and did not save it.")
            press("Go on writing")
            see("Edit skill")
            assertEquals("", written("Instructions"), "what was taken away is back")
        }
    }

    /** What cannot be kept is not lost without a word either. */
    @Test
    fun quitAsksOnceWhenSomethingWouldBeLost() = openDesk(OFFICE) { at ->
        var quits = 0
        var shown = 0
        fun quit() = main { at.desk.quitOrAsk({ shown++ }) { quits++ } }
        see("Spent this month")
        quit()
        assertEquals(1 to 0, quits to shown)
        openAda()
        press("Add files or a task")
        press("Create task")
        type("Title", "Ask the supplier for a second offer")
        quit()
        see("Quit zerohead?")
        assertEquals(1 to 1, quits to shown)
        press("Go back")
        gone("Quit zerohead?")
        quit()
        see("Quit zerohead?")
        press("Quit")
        waitFor("the end") { quits == 2 }
        // Whoever presses it again in the tray has read the question.
        quit()
        assertEquals(3 to 2, quits to shown)
    }

    /** A key is never written to the disk, so the update waits for it, and only for as long as it stands there. */
    @Test
    fun anUpdateWaitsForAKeyThatIsTyped() = openDesk(OFFICE + ("openrouter.status" to """{"key":{"set":false}}""")) { at ->
        see("Spent this month")
        press("Settings")
        press("Apps and tools")
        scrollLast("Save and test key")
        assertTrue(at.desk.finished)
        type("OpenRouter key", "typed by a test")
        waitFor("the update to wait") { !at.desk.finished }
        type("OpenRouter key", "")
        waitFor("it to go on") { at.desk.finished }
    }

    /** Signing in again as the same person keeps everything, also what has not arrived. Another one finds nothing of it. */
    @Test
    fun anotherAccountFindsNothingOfTheOneBefore() = openDesk(OFFICE) { at ->
        val settings = at.platform.settings
        val files = at.desk.waiting
        val outbox = at.desk.outbox("there")
        fun signIn(account: String) = main { runBlocking { at.desk.wordsBelongTo(account) } }
        signIn("one")
        settings.set("zerohead.draft.c1/chat/ch1", "Half a thought")
        val plan = runBlocking { files.put(PhoneFile("plan.png", "image/png", ByteArray(3))) }
        main { outbox.add(Outgoing("k1", "c1/chat/ch1", "c1", "ch1", 4, "Order the parts", 1, 3)) }
        signIn("one")
        assertEquals("Half a thought", settings.get("zerohead.draft.c1/chat/ch1"))
        assertEquals("k1", outbox.messages.single().key)
        signIn("two")
        assertNull(settings.get("zerohead.draft.c1/chat/ch1"))
        assertNull(runBlocking { files.get(plan) })
        assertTrue(outbox.messages.isEmpty(), "it would be written down again with the next message")
        assertNull(settings.get("zerohead.outbox.there"))
    }

    @Test
    fun onlyWhatWasWrittenIsForgotten() {
        val platform = MemoryPlatform(chosen = mapOf("zerohead.draft.c1/chat/ch1" to "Half a thought", "zerohead.outbox.here" to "[]", "zerohead.theme" to "dark"))
        platform.settings.forgetUnsent()
        assertNull(platform.settings.get("zerohead.draft.c1/chat/ch1"))
        assertNull(platform.settings.get("zerohead.outbox.here"))
        assertTrue(platform.settings.get("zerohead.theme") == "dark")
    }
}
