package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.openAda
import app.zerohead.mobile.desktop.openDesk
import app.zerohead.mobile.lib.TaskStates
import app.zerohead.mobile.model.BotTask
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskCardsTest {
    private val task = taskJson("t2", 2, "Compare the prices", "in_progress", "a1")
    private val child = taskJson("t22", 22, "Check delivery", "in_progress", "a2")
    private val done = taskJson("t21", 21, "Ask for samples", "done", "a2")
    private val question = """{"id":"i7","kind":"question","title":"May I spend 40 euros on samples?","agent_id":"a2","task_id":"t24","created_at":$NOW}"""
    private val parts = """"parts_count":3,"parts_done":1,"parts_need":1,"parts":[
        {"task":$done,"agent_id":"a2","state":"done","ended":"done"},
        {"task":$child,"agent_id":"a2","state":"working","run_id":"r6","step":"reading"},
        {"task":${taskJson("t23", 23, "Test the housing", "in_progress", "a3")},"agent_id":"a3","state":"waiting","parts_count":1,"parts":[
            {"task":${taskJson("t24", 24, "Buy one of each", "blocked", "a2")},"agent_id":"a2","state":"needs","ask":$question}]}]"""
    private fun entry(fields: String, seq: Int = 1, task: String = this.task, result: String? = null) =
        """{"seq":$seq,"kind":"${if (result == null) "work" else "result"}","at":$NOW,"task":$task,"task_card":{"newest":true,"cost_e7":3200000,"unpriced":false,$fields}${result.orEmpty()}}"""
    private val running = entry(""""state":"working","step":"searching","run_id":"r5",$parts""")
    private val finished = entry(""""state":"done","ended":"done","parts_count":1,"parts_done":1,"parts":[{"task":$done,"agent_id":"a2","state":"done"}]""",
        2, task.replace("in_progress", "done"), ""","text":"**Nordic** can deliver by Friday.","more":true,"run":{"id":"r9","status":"succeeded","started_at":${NOW - 240000},"finished_at":$NOW},"attachments":[{"id":"f9","kind":"link","title":"The quote","url":"https://example.org/quote"}]""")
    private val failed = entry(""""state":"failed","ended":"failed","failed":{"id":"r8","status":"failed","error":"The printer is offline."}""", result = "")
    private val routine = entry(""""state":"done","ended":"done","routine":{"id":"rt","title":"Morning prices"},"earlier_count":3,"earlier_from":1,"earlier":[${listOf("review", "failed", "done").mapIndexed { i, end -> """{"task":$done,"ended":"$end","at":${NOW - (i + 1) * 86400000L}}""" }.joinToString(",")}]""",
        4, done, ""","text":"No change since yesterday."""")
    private val request = entry(""""state":"needs","asks":[{"id":"i1","kind":"approval","title":"Send the order","approval_id":"p1","created_at":$NOW}]""")
    private val given = entry(""""state":"done","given_away":true,"given_to":"a2"""")
    private val received = entry(""""state":"working","run_id":"r5","step":"writing","from_agent_id":"a3","part_of":${taskJson("t20", 20, "Launch page", "in_progress", "a3")}""")
    private val block = """{"id":"b1","company_id":"c1","task_id":"t2","run_id":"r9","kind":"checklist_card","status":"active","payload":{"title":"Packing list","items":[{"label":"Count the boxes","checked":false}]}}"""
    private fun page(entries: String, last: Int = 1, read: Int = last, unread: Int = 0) =
        """{"chat":{"task_id":"ch1","agent_id":"a1","generation":4,"last_seq":$last,"last_read_seq":$read,"unread":$unread,"state":"done"},"entries":[$entries]}"""
    private fun answers(entries: String, source: Map<String, String> = QUIET) = source + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
        "agents.hold_status" to """{"held":false}""", "agents.run_now" to "{}", "bot_chats.looking" to "{}",
        "bot_chats.list" to ANSWERS.getValue("bot_chats.list").replace("\"agent_id\":\"a2\"", "\"agent_id\":\"a2\",\"task_id\":\"ch3\""),
        "bot_chats.entries" to page(entries, Regex("\"seq\":(\\d+)").findAll(entries).last().groupValues[1].toInt()), "bot_chats.results" to """{"items":[]}""",
        "bot_chats.content" to """{"text":"**Nordic** can deliver by Friday. Shipping is included."}""",
        "ui_blocks.list" to "[$block,${block.replace("r9", "r8").replace("Packing list", "Older list").replace("b1", "b2")}]",
        "tasks.update" to PARTS.getValue("tasks.get"),
    )

    private fun TestPhone.phoneChat() {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Message Ada")
    }

    @Test
    fun aPartAndTheWholeSayTheSameInTheChatAndInTasks() {
        val whole = Task("w", 1, "Launch", status = "in_progress")
        val (kit, working, failed, done) = listOf("kit", "running", "failed", "done").map { whole.copy(id = it, parentTaskId = "w", status = if (it == "done") "done" else "in_progress") }
        val leaf = whole.copy(id = "leaf", parentTaskId = kit.id)
        val states = TaskStates(listOf(whole, kit, leaf, working, failed, done), emptyList(), listOf(
            Run("r1", "a2", working.id, "running", createdAt = NOW), Run("r2", "a3", failed.id, "failed", createdAt = NOW),
        ), emptyList(), emptyList(), listOf(InboxItem("i", "question", "Which size?", taskId = leaf.id, createdAt = NOW)), NOW)
        for ((task, live) in listOf(whole to "needs", kit to "waiting", working to "working", failed to "failed", done to "done")) {
            assertEquals(states(task), states.card(BotTask(task.id, task.title, task.kind, task.status), null, live))
        }
        assertEquals("Waiting on you", states(kit).text)
        assertEquals("Waiting on you", states(whole).text)
        assertTrue(states(working).text.startsWith("Running"))
        assertTrue(states(failed).failed)
        assertEquals("Done", states(done).text)
    }

    @Test
    fun partsOpenAndAnswerWhereTheyWereAsked() = openApp(answers(running, PARTS)) {
        phoneChat()
        see("1 of 3 done")
        see("Waiting on you")
        see("Reading")
        assertFalse(presses("Buy one of each"))
        press("Parts of Test the housing")
        assertTrue(presses("Buy one of each"))
        type("Your answer", "Yes, up to 40.")
        press("Answer")
        assertEquals("i7", sent("inbox.answer").word("item_id"))
    }

    @Test
    fun stopAsksAboutTheParts() = openApp(answers(running, PARTS)) {
        phoneChat()
        press("Stop")
        see("Stop Ada only")
        assertTrue(computer.params("tasks.update").isEmpty())
        press("Stop all of it")
        assertEquals("true", sent("tasks.update").word("include_subtasks"))
        assertTrue(computer.params("runs.cancel").isEmpty())
    }

    @Test
    fun theResultKeepsItsOwnFilesCardsAndQuote() = openApp(answers(finished)) {
        phoneChat()
        see("Packing list")
        see("The quote")
        assertFalse(has("Older list"))
        press("Show all")
        see("Shipping is included.")
        press("1 of 1 done")
        see("Ask for samples")
        press("Reply")
        type("Message Ada", "How many?")
        press("Send")
        assertEquals("2", sent("bot_chats.send").word("reply_to_seq"))
        assertTrue(computer.params("tasks.comment").isEmpty())
    }

    @Test
    fun aRetryRunsThisTask() = openApp(answers(failed)) {
        phoneChat()
        see("printer is offline")
        press("Try again")
        assertEquals("t2", sent("agents.run_now").word("task_id"))
        see("Asked Ada to try again")
        assertFalse(presses("Try again"))
    }

    @Test
    fun aRequestShowsTheWholeBeforeAYes() = openApp(answers(request) + ("approvals.payload" to "?")) {
        phoneChat()
        see("Send the order to the supplier")
        assertFalse(presses("Approve"))
        assertTrue(computer.params("approvals.decide").isEmpty())
    }

    @Test
    fun earlierResultsOpenInPlace() = openApp(answers(routine)) {
        phoneChat()
        press("3 earlier")
        see("Yesterday")
        see("Failed")
        press("Morning prices")
        assertTrue(computer.params("bot_chats.send").isEmpty())
    }

    @Test
    fun cardsInBothLooks() {
        val scenes = mapOf("parts" to answers(running, PARTS), "result" to answers(finished), "routine" to answers(routine), "failed" to answers(failed),
            "approval" to answers(request), "given" to answers("$given,${received.replace("\"seq\":1", "\"seq\":2")}"))
        for (look in TestLook.entries) for (design in listOf("ashfall", "photocopy")) {
            val chosen = mapOf("zerohead.design" to design)
            fun TestPhone.cards(width: String) {
                for ((name, fixture) in scenes) {
                    computer.answers.putAll(fixture)
                    computer.event("bot_chat.changed", """{"task_id":"ch1"}""")
                    when (name) {
                        "parts" -> see("May I spend")
                        "result" -> see("Packing list")
                        "routine" -> { see("3 earlier"); press("3 earlier") }
                        "failed" -> see("printer is offline")
                        "approval" -> see("Please send 30 housings")
                        "given" -> see("From Kit, for Launch page")
                    }
                    val file = "task-card-$name-$width-$design-${look.file}"
                    picture(file)
                    check(file)
                }
            }
            for (width in listOf(360, 412)) for (size in listOf(1f, 1.6f)) openApp(scenes.getValue("parts"), look, width, 1100, size, chosen = chosen) {
                phoneChat()
                cards("$width-x$size")
            }
            openDesk(scenes.getValue("parts") + ("inbox.list" to ANSWERS.getValue("inbox.list")), look, 1440, 1000, chosen) { openAda(); cards("window") }
        }
    }
}
