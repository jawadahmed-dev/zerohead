@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.word
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MIN = 60_000L

private fun thread(id: String, title: String, state: String, more: String = "") = """{"task_id":"$id","title":"$title","state":"$state","unread":0,"last_at":${NOW - id.last().digitToInt() * MIN}$more}"""

private val THREADS = listOf(
    thread("th1", "Supplier prices", "done", ""","by_bot":true"""), thread("th2", "Launch letter", "working"), thread("th3", "The new label", "needs"),
    thread("th4", "Shipping to Norway", "stopped"), thread("th5", "Empty one", "not_sent"),
).joinToString(",")

private val ASKS = """
    {"seq":4,"kind":"handoff","at":$NOW,"handoff":{"id":"h1","asked_by":"a1","bot":"a2","what":"Order the labels","reply":"result","state":"done","sent_at":${NOW - 9 * MIN},"ended_at":${NOW - 3 * MIN},"cost_e7":3500000,"task":{"id":"t1","title":"Order the labels","kind":"work"}}},
    {"seq":5,"kind":"handoff","at":$NOW,"handoff":{"id":"h2","asked_by":"a1","bot":"a3","what":"Test the box","reply":"result","state":"working","step":"running","sent_at":${NOW - 4 * MIN}}},
    {"seq":6,"kind":"reply","at":$NOW,"text":"I asked both. Kit needs the budget first."},
    {"seq":7,"kind":"handoff","at":$NOW,"handoff":{"id":"h3","asked_by":"a1","bot":"a3","what":"Write to the printer","reply":"result","state":"asking","approval_id":"p9","sent_at":$NOW}}"""

internal val CHAT = ANSWERS + mapOf(
    "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":89"),
    "agents.arrange" to """{"agent_ids":[]}""",
    "bot_chats.list" to ANSWERS.getValue("bot_chats.list").replace(Regex("\"threads\":\\[\\{.*?}]"), "\"threads\":[$THREADS],\"archived_threads\":1"),
    "bot_chats.entries" to """{"has_before":false,"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":4,"last_seq":7,"last_read_seq":7,"state":"done","asks":[],"wait":{"why":"run_limit","root":{"id":"ro1","revision":2,"used":12}}},
        "entries":[{"seq":1,"kind":"owner","at":$NOW,"text":"Get the launch ready"},{"seq":2,"kind":"reply","at":$NOW,"text":"I start with the labels."},$ASKS]}""",
    "bot_chats.entries task_id=th2" to """{"has_before":false,"chat":{"task_id":"th2","agent_id":"a1","title":"Launch letter","is_main":false,"generation":1,"last_seq":2,"last_read_seq":2,"state":"working","asks":[],"returns_by_itself":true},
        "entries":[{"seq":1,"kind":"owner","at":$NOW,"text":"Write the letter"},{"seq":2,"kind":"reply","at":$NOW,"text":"Here it is."}]}""",
    "bot_chats.looking" to "{}",
    "bot_chats.settings" to "{}",
    "bot_chats.stop" to "{}",
    "bot_chats.archive" to """{"archived":false,"open":{"running":1,"waiting":0,"asks":2}}""",
    "bot_chats.archive confirm=true" to """{"archived":true}""",
    "bot_chats.results" to """{"items":[{"kind":"work","at":$NOW,"title":"Order the parts","task_id":"th1","thread":"Supplier prices","seq":3,"task":{"id":"t1","title":"Order the parts","kind":"work"}},{"kind":"star","at":$NOW,"title":"Nordic is cheapest","task_id":"ch1","seq":2}]}""",
    "bot_chats.archived_threads" to """{"threads":[${thread("th9", "Old names", "done")}]}""",
    "bot_chats.restore" to "{}",
    "bot_chats.delete" to "{}",
    "roots.continue" to "{}",
    "handoffs.stop" to "{}",
    "handoffs.decide" to "{}",
    "handoffs.get" to """{"handoff":{"id":"h2","asked_by":"a1","bot":"a3","what":"Test the box","reply":"result","state":"working","step":"running","sent_at":${NOW - 4 * MIN},"task":{"id":"t3","title":"Test the box","kind":"work"}},
        "brief":"Drop the box from one metre, three times.\n\nWrite down what breaks.","done_when":"There is a list of what broke.","files":[],"runs":[{"id":"r8","status":"running"}],
        "asked":[{"id":"h8","asked_by":"a3","bot":"a2","what":"Buy another box","reply":"result","state":"working","sent_at":$NOW}],"above":[{"by":{"is":"owner"},"bot":"a1","task":{"id":"ch1","title":"Ada","kind":"chat"}}]}""",
    "approvals.get" to """{"approval":{"id":"p9","kind":"ask_bot","title":"Ask Kit","agent_id":"a1","status":"pending","created_at":$NOW,"ask":{"handoff_id":"h3","bot_id":"a3","bot_name":"Kit","brief":"Tell the printer that we need 40 posters by Friday, and that we pay on delivery.","done_when":"The printer said yes.","because":"other_team","can_always":true}}}""",
)

/** A morning with Ada: words, two threads, a task and a letter that waits for his yes. */
private val MORNING = CHAT + mapOf(
    "bot_chats.list" to CHAT.getValue("bot_chats.list").replaceFirst("\"state\":\"working\"", "\"state\":\"needs\"").replace("\"title\":\"Writes\"", "\"title\":\"Support\"").replace(Regex("\"doing\":\\{[^}]*\\},"), ""),
    "approvals.list" to """{"approvals":[{"id":"p1","kind":"external_action","title":"Send this reply to Marta?","agent_id":"a1","task_id":"ch1","status":"pending","created_at":${NOW - 4 * MIN},
        "external":{"connector_id":"k1","connector_name":"Gmail","tool":"send_email","arguments_summary":"to: marta@example.com"}}]}""",
    "approvals.payload" to """{"parts":[{"label":"To","text":"marta@example.com"},{"label":"Message","text":"Hi Marta, sorry about the bent corner. A new notebook leaves today, and you can keep the first one."}],"more":false,"hidden":false}""",
    "inbox.list" to """{"unread_count":1,"needs_count":1,"items":[{"id":"i1","kind":"approval","title":"Send this reply to Marta?","body":"","agent_id":"a1","approval_id":"p1","task_id":"ch1","created_at":${NOW - 4 * MIN}}]}""",
    "bot_chats.entries" to """{"has_before":false,"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":4,"last_seq":5,"last_read_seq":5,"state":"needs","asks":[]},"entries":[
        {"seq":1,"kind":"owner","at":${NOW - 9 * MIN},"text":"Anything urgent in the inbox?"},
        {"seq":2,"kind":"reply","at":${NOW - 8 * MIN},"text":"One. Marta’s notebook arrived with a bent corner, and she needs it for Friday.\n\nTwo others were about shipping. I answered those in threads.","run":{"id":"r4","status":"succeeded","started_at":${NOW - 9 * MIN},"finished_at":${NOW - 8 * MIN}}},
        {"seq":3,"kind":"work","at":${NOW - 8 * MIN},"work":[{"id":"w1","thread":{"task_id":"th4","title":"Shipping to Norway"},"state":"done","answer":"brought"},{"id":"w2","thread":{"task_id":"th1","title":"Late parcel, order 1182"},"state":"done","held":true},{"id":"w3","thread":{"task_id":"th2","title":"Launch letter"},"state":"working"}]},
        {"seq":5,"kind":"request","at":${NOW - 4 * MIN},"approval_id":"p1"}]}""",
)

/** What an app that starts again finds of the last one. */
private fun TestDesk.kept(): Map<String, String> = listOf("zerohead.draft.c1/chat/ch1", "zerohead.draft_quote.c1/chat/ch1", "zerohead.draft_files.c1/chat/ch1", "zerohead.outbox.here")
    .mapNotNull { name -> platform.settings.get(name)?.let { name to it } }.toMap()

class ChatDeskTest {
    private fun TestPhone.everybody() = press(labels().first { it.startsWith("Everybody,") })

    @Test
    fun threadsStandUnderTheirBot() = openDesk(CHAT) { at ->
        openAda()
        everybody()
        see("The new label, thread with Ada, Needs you")
        assertTrue(top("The new label, thread with Ada, Needs you") < top("Launch letter, thread with Ada, Working"), "what needs him is first")
        assertEquals(0, count("Supplier prices, thread with Ada, Done"))
        assertFalse(has("Empty one"), "an empty thread leaves nothing behind")
        press("1 more, threads of Ada")
        see("Supplier prices, thread with Ada, Done")
        press("Launch letter, thread with Ada, Working")
        see("Write in this thread")
        see("The final answer goes to the main chat by itself.")
        press("Turn off")
        assertEquals("ask", sent("bot_chats.settings").word("threads_return"))
        // What can be done with it is a right click or a key away.
        everybody()
        val row = ui.onAllNodes(SemanticsMatcher("the open thread") { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() == "Launch letter, thread with Ada, Working" && SemanticsActions.RequestFocus in node.config })
            .fetchSemanticsNodes().first()
        main { assertTrue(row.config[SemanticsActions.RequestFocus].action!!()) }
        ui.waitForIdle()
        key(at, Key.F10, shift = true)
        press("Archive thread")
        see("It still has 1 answer or piece of work going and 2 questions for you.")
        press("Stop and archive")
        waitFor("the thread to be archived") { computer.params("bot_chats.archive").size == 2 }
        see("Message Ada")
    }

    @Test
    fun aMessageIsThereAtOnceAndGoesOnWithoutItsChat() = openDesk(CHAT) { at ->
        openAda()
        computer.stop()
        waitFor("the connection to be gone") { has("onnect") }
        type("Message Ada", "And the shipping?")
        key(at, Key.Enter)
        see("Waiting for the connection")
        assertEquals("", written("Message Ada"))
        picture("desk-chat-offline")
        press("Tasks")
        see("Order the parts")
        computer.start()
        assertEquals("And the shipping?", sent("bot_chats.send").word("body"))
    }

    @Test
    fun aLostAnswerIsNotSentAgainByItselfAfterARestart() {
        var kept = emptyMap<String, String>()
        openDesk(CHAT + ("bot_chats.send" to "?")) { at ->
            openAda()
            type("Message Ada", "Only once")
            key(at, Key.Enter)
            see("Sending")
            sent("bot_chats.send")
            kept = at.kept()
        }
        openDesk(CHAT, chosen = kept) { at ->
            openAda()
            see("Only once")
            see("This may not have been sent.")
            assertTrue(computer.params("bot_chats.send").isEmpty())
            picture("desk-chat-not-sent")
            press("Send again")
            val key = checkNotNull(kept["zerohead.outbox.here"]).substringAfter("\"key\":\"").substringBefore('"')
            assertEquals(key, sent("bot_chats.send").word("key"), "the key of the first try")
            waitFor("nothing to wait") { at.platform.settings.get("zerohead.outbox.here") == null }
        }
    }

    @Test
    fun aRefusedMessageComesBackIntoTheBox() = openDesk(CHAT + ("bot_chats.send" to "!Ada was archived.")) { at ->
        openAda()
        type("Message Ada", "Hello?")
        key(at, Key.Enter)
        see("Ada was archived.")
        assertEquals("Hello?", written("Message Ada"))
        assertEquals(1, computer.params("bot_chats.send").size)
    }

    @Test
    fun aDraftWithAQuoteAndAFileIsThereAfterARestart() {
        val waiting = InMemory()
        var kept = emptyMap<String, String>()
        openDesk(CHAT, height = 1000, waiting = waiting) { at ->
            openAda()
            pressFirst("More for this reply")
            press("Reply")
            see("Replying to “")
            type("Message Ada", "This one")
            at.files.copied = listOf(PhoneFile("Label.png", "image/png", ByteArray(20)))
            key(at, Key.V, control = true)
            see("Label.png")
            waitFor("all of it to be kept") { at.kept().size == 3 }
            press("Tasks")
            see("Order the parts")
            kept = at.kept()
            assertEquals(3, kept.size)
            assertTrue(computer.params("attachments.upload_start").isEmpty(), "it goes to the computer with the message")
        }
        openDesk(CHAT + mapOf("attachments.upload_start" to """{"upload_id":"u1","chunk_size":524288}""", "attachments.upload_chunk" to """{"received_bytes":20}"""), chosen = kept, waiting = waiting) { at ->
            openAda()
            assertEquals("This one", written("Message Ada"))
            see("Replying to “")
            see("Label.png")
            picture("desk-chat-draft")
            key(at, Key.Enter)
            val message = sent("bot_chats.send")
            assertEquals("[\"u1\"]", message.getValue("staged_upload_ids").jsonArray.toString())
            assertTrue("reply_to_seq" in message)
            waitFor("nothing to be kept") { at.kept().isEmpty() }
        }
    }

    @Test
    fun whatBotsAskedEachOtherIsLiveAndReadBeforeAYes() = openDesk(CHAT, height = 1000) { at ->
        openAda()
        see("Ada worked 12 times on one message, which is the limit. Continue allows 12 more.")
        press("Continue, Ada")
        assertEquals("ro1", sent("roots.continue").word("root_id"))
        // Every word of it before a yes, and what Always means.
        see("Tell the printer that we need 40 posters by Friday, and that we pay on delivery.")
        see("The printer said yes.")
        see("not the other way round")
        press("Always allow")
        assertEquals("always", sent("handoffs.decide").word("decision"))
        // Its line opens beside the chat, and Esc gives the focus back.
        press(labels().first { it.startsWith("Open Test the box, for Kit. Working") && it.endsWith("Running a command") })
        see("Drop the box from one metre, three times.")
        see("There is a list of what broke.")
        see("You asked Ada")
        picture("desk-chat-work")
        escape()
        gone("Drop the box from one metre")
        see("Message Ada")
        press("More for the work of Kit")
        press("Stop the work of Kit")
        see("Kit asked Bo for help, and that work stops too.")
        press("Stop the work")
        assertEquals("h2", sent("handoffs.stop").word("handoff_id"))
        assertTrue(at.desk.keys.dialogs == 0)
    }

    @Test
    fun thePanelHasThreadsAndResults() = openDesk(CHAT, width = 1500, height = 1000) {
        openAda()
        press("Hide the list")
        see("What Ada is on")
        scrollPanelTo("Archived threads · 1")
        press("Archived threads · 1")
        see("Old names")
        press("Delete Old names")
        see("What was said in it and its notes are gone for good.")
        press("Delete thread")
        assertEquals("th9", sent("bot_chats.delete").word("task_id"))
        press("Restore Old names")
        assertEquals("th9", sent("bot_chats.restore").word("task_id"))
        see("In the thread Supplier prices")
    }

    /** The panel is a list of its own, so what is far down in it may not be drawn yet. */
    private fun TestPhone.scrollPanelTo(text: String) {
        if (!has(text)) scrollTo(text)
    }

    @Test
    fun inEveryLook() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) openDesk(CHAT, look, 1500, 1000, chosen = mapOf("zerohead.design" to design)) {
            openAda()
            press("Hide the list")
            see("What Ada is on")
            see("Ada wants to ask Kit")
            picture("desk-chat-$design-${look.file}")
            check("a chat in $design, ${look.file}")
        }
    }

    /** As in the picture the owner approved: the bot in the middle, open words, work on its line, and the request. */
    @Test
    fun aMorningInTheWindow() {
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) {
            val chosen = mapOf("zerohead.design" to design)
            openDesk(MORNING, look, 1440, 900, chosen) {
                see("needs you")
                press(labels().first { it.startsWith("Ada, ") })
                see("Hi Marta, sorry about the bent corner.")
                assertTrue(enabled("Approve"))
                picture("chat-today-$design-${look.file}")
                check("a chat beside Today, $design, ${look.file}")
            }
            openDesk(MORNING, look, 1440, 900, chosen) {
                openAda()
                press("Hide the list")
                see("Hi Marta, sorry about the bent corner.")
                see("What Ada is on")
                picture("chat-team-panel-$design-${look.file}")
                check("a chat with its panel, $design, ${look.file}")
                press("Close Ada’s panel")
                gone("What Ada is on")
                picture("chat-team-$design-${look.file}")
                check("a chat alone, $design, ${look.file}")
            }
        }
    }

    @Test
    fun itFitsEveryWidth() {
        for ((width, height) in listOf(700 to 600, 1000 to 700, 1076 to 800, 2000 to 1100)) openDesk(MORNING, width = width, height = height) { at ->
            see("needs you")
            press(labels().first { it.startsWith("Ada, ") })
            see("Message Ada")
            picture("chat-at-$width")
            check("a chat at $width")
            key(at, Key.F, control = true)
            see("Find in this chat")
            check("finding at $width")
            press("More for Ada")
            see("Tool and model")
            check("its menu at $width")
        }
    }

    /** There the path is hidden while a chat is open. */
    @Test
    fun aNarrowWindowHasAWayBackToToday() = openDesk(MORNING, width = 700) {
        see("needs you")
        press(labels().first { it.startsWith("Ada, ") })
        see("Message Ada")
        press("Back")
        gone("Message Ada")
        see("One thing needs you.")
    }

    /** Nothing that had a button in the head is gone. */
    @Test
    fun whatLeftTheHeadIsUnderMore() = openDesk(CHAT + mapOf("bot_chats.options" to "{}")) {
        openAda()
        press("More for Ada")
        see("Default model")
        press("Answer only")
        assertEquals("true", sent("bot_chats.options").word("answer_only"))
        press("More for Ada")
        see("New thread")
    }

    /** The key belongs to the chat that is open, and does nothing anywhere else. */
    @Test
    fun aTaskIsCreatedWithTheKeysAndItsFilesGoAlong() {
        val waiting = InMemory()
        openDesk(CHAT + mapOf(
            "connect.status" to CHAT.getValue("connect.status").replace("\"api_level\":89", "\"api_level\":90"), "agents.hold_status" to """{"held":false}""",
            "attachments.upload_start" to """{"upload_id":"u1","chunk_size":524288}""", "attachments.upload_chunk" to """{"received_bytes":20}""",
        ), height = 1000, waiting = waiting) { at ->
            see("need you")
            key(at, Key.N, control = true)
            assertFalse(has("New task for"))
            openAda()
            type("Message Ada", "Print this label")
            at.files.copied = listOf(PhoneFile("Label.png", "image/png", ByteArray(20)))
            key(at, Key.V, control = true)
            see("Label.png")
            key(at, Key.N, control = true)
            see("New task for Ada")
            waitFor("the title to have the keys") {
                ui.onAllNodes(isFocused()).fetchSemanticsNodes().any { SemanticsProperties.EditableText in it.config && it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Title") }
            }
            picture("desk-create-task")
            check("the dialog for a task in a window")
            assertTrue(computer.params("attachments.upload_start").isEmpty(), "nothing goes to the computer before the yes")
            key(at, Key.Enter, control = true)
            val made = sent("tasks.create")
            assertEquals("[\"u1\"]", made.getValue("staged_upload_ids").jsonArray.toString())
            assertEquals("ch1", made.word("chat_task_id"))
            gone("New task for Ada")
            gone("Label.png")
            assertEquals("", written("Message Ada"))
            waitFor("nothing to be kept") { at.kept().isEmpty() }
        }
    }
}
