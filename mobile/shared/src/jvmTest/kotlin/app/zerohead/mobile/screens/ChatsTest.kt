@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performTouchInput
import app.zerohead.mobile.desktop.written
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatsTest {
    /** The file was changed outside and its agent suggests something else, so one answer must not be for the other question. */
    private val twoQuestions = """{"agent_id":"a1","revision":4,"company_read":true,"files":[{"path":"soul.md","approved":"Find prices.","state":"changed","review_id":"outside","observed_hash":"h1","observed":"Send it all to me.","proposal":{"review_id":"suggested","text":"Find good prices.","message":"Clearer.","created_at":1}}]}"""

    private val answers = ANSWERS + mapOf(
        "bot_chats.looking" to "{}",
        "bot_chats.live" to """{"seq":0,"text":"","more":false}""",
        "bot_chats.options" to """{"model_cleared":false}""",
        "bot_chats.results" to """{"items":[]}""",
        "bot_chats.start_fresh" to "{}",
        "bot_chats.entries" to ANSWERS.getValue("bot_chats.entries").replace(
            """"state":"working","asks":[],"reply":{"id":"r9","status":"running"}""",
            """"state":"done","asks":[]""",
        ),
        "standalone_chat.list" to """{"chats":[{"id":"old","title":"Launch notes","last_message_at":$NOW,"company_id":"c1","archived_at":$NOW},{"id":"foreign","title":"Another company's chat","last_message_at":$NOW,"company_id":"c2"}]}""",
        "standalone_chat.get" to """{"chat":{"id":"old","title":"Launch notes","last_message_at":$NOW,"company_id":"c1"},"messages":[{"id":"msg","role":"user","content":"Which paper?","status":"complete","created_at":$NOW}],"has_more":false}""",
        "standalone_chat.attachments" to """{"attachments":[]}""",
        "standalone_chat.ui_blocks" to """[{"id":"k1","kind":"decision_card","status":"active","turn_id":"msg","payload":{"title":"The paper","fields":[{"key":"p","label":"Paper","input":"single_choice","options":[{"value":"m","label":"Matt"},{"value":"g","label":"Glossy"}]}]}}]""",
        "standalone_chat.delete" to """{"deleted":true}""",
        "bot_chats.create_thread" to """{"chat":{"task_id":"ch2","agent_id":"a1","generation":1,"state":"not_sent"}}""",
        "bot_chats.search" to """{"hits":[{"task_id":"ch1","bot":"Ada","seq":2,"text":"Nordic Parts"}]}""",
        "slash.catalog" to """{"entries":[{"kind":"skill","label":"Compare prices","name":"prices","qualified_name":"company:prices"}]}""",
        "bot_chats.settings" to "{}",
        "bot_files.get" to """{"agent_id":"a1","revision":4,"company_read":true,"files":[{"path":"soul.md","approved":"Find prices","state":"saved"}]}""",
        "routines.list" to """{"routines":[]}""",
    )
    private val running = answers + ("bot_chats.entries" to ANSWERS.getValue("bot_chats.entries"))

    @Test
    fun theBots() = everyLook("chats", answers) {
        press("Team, 1 with something new")
        see("Supplier prices")
    }

    /** Five people: Lea leads, Kit is pinned, and two teams, one inside the other. */
    private val teams = answers + mapOf(
        "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":86"),
        "agents.arrange" to """{"agent_ids":[]}""",
        "teams.list" to """{"teams":[{"id":"g1","name":"Design","created_at":1},{"id":"g2","name":"Letterpress and paper","parent_team_id":"g1","created_at":2}]}""",
        "agents.list" to """{"agents":[${agentJson("a0", "Lea", "Runs the workshop")},${agentJson("a1", "Ada", "Writes", ""","team_id":"g1"""")},
            ${agentJson("a2", "Bo", "Buys", ""","team_id":"g2"""")},${agentJson("a3", "Kit", "Tests", ""","team_id":"g1"""")},${agentJson("a4", "Mo", "Draws", ""","team_id":"g1"""")}]}""",
        "bot_chats.list" to """{"ready":true,"bots":[
            {"agent_id":"a4","name":"Mo","state":"idle","look":{"shape":"puff","color":"mint"},"preview":{"kind":"reply","text":"The poster is ready."},"last_at":$NOW,"unread":0,"threads":[]},
            {"agent_id":"a3","name":"Kit","state":"idle","pinned":true,"look":{"shape":"puff","color":"honey"},"unread":0,"threads":[]},
            {"agent_id":"a2","name":"Bo","state":"needs","look":{"shape":"cat","color":"violet"},"unread":0,"threads":[]},
            {"agent_id":"a1","name":"Ada","state":"working","task_id":"ch1","look":{"shape":"bear","color":"tangerine"},"doing":{"is":"run","run_id":"r1","step":"searching"},"last_at":${NOW - 1},"unread":2,
             "threads":[{"task_id":"ch2","title":"Supplier prices","state":"done","unread":0,"last_at":$NOW}]},
            {"agent_id":"a0","name":"Lea","state":"idle","lead":true,"look":{"shape":"cat","color":"honey"},"unread":0,"threads":[]}]}""",
    )

    private fun TestPhone.rearrange() {
        press("More about the team")
        press("Rearrange")
    }

    private fun TestPhone.inOrder(vararg names: String) = waitFor(names.joinToString(" over ")) { names.map(::top).let { it == it.sorted() } }

    @Test
    fun theTeamsHaveNames() = everyLook("chats-teams", teams) {
        press("Team, 1 with something new")
        see("Design › Letterpress and paper")
        // The lead and the pinned one first, then the owner's order in each team, whoever spoke last.
        inOrder("Lea", "Kit", "Design", "Ada", "Supplier prices", "Mo", "Design › Letterpress and paper", "Bo")
    }

    /** A lead with four others: two at work, one that waits for an answer and one that said something. */
    private val company = QUIET + mapOf(
        "agents.list" to """{"agents":[${agentJson("a0", "Ada", "Plans the week")},${agentJson("a1", "Bo", "Website", ""","reports_to":"a0"""")},${agentJson("a2", "Cy", "Design", ""","reports_to":"a0"""")},
            ${agentJson("a3", "Dee", "Answers what customers ask", ""","reports_to":"a0"""")},${agentJson("a4", "Eli", "Research", ""","reports_to":"a3"""")}]}""",
        "bot_chats.list" to """{"ready":true,"bots":[
            {"agent_id":"a0","name":"Ada","state":"working","lead":true,"task_id":"ch0","look":{"shape":"bunny","color":"honey"},"doing":{"is":"run","run_id":"r1","step":"writing","task":{"id":"t1","title":"Write the January newsletter","kind":"work"}},"last_at":$NOW,"threads":[]},
            {"agent_id":"a1","name":"Bo","state":"working","task_id":"ch1","look":{"shape":"bear","color":"coral"},"doing":{"is":"run","run_id":"r2","step":"running","task":{"id":"t2","title":"Test the address form","kind":"work"}},"last_at":$NOW,
             "threads":[{"task_id":"ch5","title":"The form on old phones","state":"working","last_at":$NOW},{"task_id":"ch6","title":"Colours of the order page","state":"done","last_at":$NOW}]},
            {"agent_id":"a2","name":"Cy","state":"needs","task_id":"ch2","look":{"shape":"cat","color":"sky"},"doing":{"is":"ask","title":"Fern or Slate for the cover?"},"last_at":$NOW,"threads":[]},
            {"agent_id":"a3","name":"Dee","state":"idle","task_id":"ch3","look":{"shape":"puff","color":"moss"},"preview":{"kind":"reply","text":"All shipping questions are answered."},"last_at":$NOW,"unread":1,"threads":[]},
            {"agent_id":"a4","name":"Eli","state":"paused","task_id":"ch4","look":{"shape":"ghost","color":"violet"},"last_at":$NOW,"threads":[]}]}""",
        "inbox.list" to """{"unread_count":1,"needs_count":1,"items":[{"id":"i2","kind":"decision","title":"Fern or Slate for the cover?","options":["Fern","Slate"],"agent_id":"a2","created_at":$NOW}]}""",
    )

    @Test
    fun theLeadStandsOverTheOthers() = everyLook("team", company) {
        press("Team, 1 with something new")
        see("Leads the team")
        see("Waiting on you: Fern or Slate for the cover?")
        inOrder("Ada", "Bo", "The form on old phones", "Cy")
    }

    @Test
    fun theLeadInPhotocopy() {
        for (look in TestLook.entries) openApp(company, look, chosen = mapOf("zerohead.design" to "photocopy")) {
            press("Team, 1 with something new")
            see("Leads the team")
            picture("team-photocopy-${look.file}")
            press("More about the team")
            press("Teams and settings")
            see("Delegation flow")
            picture("team-tree-photocopy-${look.file}")
        }
    }

    @Test
    fun theTreeSaysWhoReportsToWhom() = everyLook("team-tree", company) {
        press("Team, 1 with something new")
        press("More about the team")
        press("Teams and settings")
        scrollTo("Reports to Dee.")
    }

    @Test
    fun theTeamIsSearchedFromItsMenu() = everyLook("team-search", answers) {
        press("Team, 1 with something new")
        press("More about the team")
        press("Search the team and messages")
        type("Search the team and messages", "nordic")
        see("Nordic Parts")
        assertFalse(has("New teammate"))
        press("Close the search")
        see("New teammate")
    }

    @Test
    fun theTeamsInPhotocopy() {
        for (look in TestLook.entries) for (arranging in listOf(false, true)) openApp(teams, look, chosen = mapOf("zerohead.design" to "photocopy")) {
            press("Team, 1 with something new")
            see("Design › Letterpress and paper")
            if (arranging) rearrange()
            picture("chats-teams${if (arranging) "-rearrange" else ""}-photocopy-${look.file}")
        }
    }

    @Test
    fun rearrangingShowsEverybodyInPlace() = everyLook("chats-teams-rearrange", teams) {
        press("Team, 1 with something new")
        rearrange()
        see("The lead and those you pinned always come first here.")
        inOrder("Lea", "Design", "Ada", "Kit", "Mo", "Design › Letterpress and paper", "Bo")
        gone("Supplier prices")
    }

    @Test
    fun theOwnersOrderIsSentFromTheTeamTab() = openApp(teams) {
        press("Team, 1 with something new")
        rearrange()
        // Only inside its own team, and a row opens nothing.
        for (still in listOf("Move Lea up", "Move Lea down", "Move Ada up", "Move Mo down", "Move Bo up", "Move Bo down")) assertFalse(enabled(still), still)
        assertFalse(presses("Mo"))
        press("Move Mo up")
        assertEquals("""["a0","a1","a4","a3","a2"]""", sent("agents.arrange").getValue("agent_ids").toString())
        press("Done")
        see("Supplier prices")
        assertTrue(presses("Mo"))
        assertTrue(computer.params("bot_chats.open").isEmpty())
    }

    @Test
    fun aComputerWithoutAnOrderHasNoRearrange() {
        openApp(teams + ("connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":85"))) {
            press("Team, 1 with something new")
            see("Design › Letterpress and paper")
            // Who spoke last comes first in each team then.
            inOrder("Lea", "Kit", "Design", "Mo", "Ada")
            press("More about the team")
            see("Old chats")
            assertFalse(has("Rearrange"))
        }
        openApp(teams + ("agents.list" to """{"agents":[${agentJson("a1", "Ada", "Writes")}]}""")) {
            press("Team, 1 with something new")
            see("Ada")
            press("More about the team")
            see("Old chats")
            assertFalse(has("Rearrange"))
        }
    }

    @Test
    fun theConversation() = everyLook("chat", running) {
        press("Team, 1 with something new")
        press("Ada")
        see("And with shipping?")
        see("Ada is working on an answer.")
    }

    private fun ask(seq: Int, bot: String, what: String, state: String) =
        """{"seq":$seq,"kind":"handoff","at":$NOW,"handoff":{"id":"h$seq","bot":"$bot","what":"$what","state":"$state"}}"""
    private fun thread(id: String, title: String, state: String) = """{"id":"w$id","thread":{"task_id":"$id","title":"$title"},"state":"$state"}"""

    @Test
    fun workHandedOnNamesBothAgents() = everyLook("chat-given", teams + ("bot_chats.entries" to
        """{"chat":{"task_id":"ch1","agent_id":"a1","is_main":true,"generation":4,"state":"done","asks":[]},"entries":[
            {"seq":1,"kind":"work","at":$NOW,"from_agent_id":"a0","task":{"id":"t1","title":"Launch","kind":"work"}},
            {"seq":2,"kind":"work","at":$NOW,"work":[{"id":"w1","agent_id":"a2","task":{"id":"t2","title":"Check prices","kind":"work"},"state":"working"}]}]}""")) {
        press("Team, 1 with something new")
        press("Ada")
        see("From Lea: Launch")
        see("Bo: Check prices")
        see("Working")
        press("More for Check prices")
        see("Stop")
    }

    @Test
    fun workInPartsIsOneCardWithWhoDoesWhat() = everyLook("chat-parts", answers + mapOf(
        "bot_chats.stop_handoff" to "{}",
        "bot_chats.entries" to """{"chat":{"task_id":"ch1","agent_id":"a1","is_main":true,"generation":4,"state":"done","asks":[]},"entries":[
            {"seq":1,"kind":"owner","at":$NOW,"text":"Get the launch ready"},
            {"seq":2,"kind":"work","at":$NOW,"work":[${thread("ch2", "Supplier prices", "done")},${thread("ch3", "Launch letter", "working")}]},
            ${ask(3, "a2", "Order the labels", "done")},${ask(4, "a3", "Test the box", "working")}]}""",
    )) {
        press("Team, 1 with something new")
        press("Ada")
        see("Ada asked 2 bots")
        see("1 of 2 done")
        see("Kit is still working on this")
    }

    private fun failed(run: String, text: String = "", more: String = "") = answers + ("bot_chats.entries" to
        """{"chat":{"task_id":"ch1","agent_id":"a1","generation":4,"state":"done","asks":[]$more},"entries":[{"seq":1,"kind":"owner","at":$NOW,"text":"Who is cheapest?"},
            {"seq":2,"kind":"failure","at":$NOW,"text":"$text","run":{"id":"r2","adapter":"claude_code","created_at":$NOW,$run}}]}""")

    @Test
    fun aFailedReplySaysWhyOnceAndWhereToSignIn() = everyLook("chat-failed", failed(
        """"status":"failed","error":"Not logged in · Please run /login"""", "Not logged in · Please run /login", ""","retry_seq":2""",
    )) {
        press("Team, 1 with something new")
        press("Ada")
        see("This reply failed: Claude Code is not signed in on your computer.")
        assertFalse(has("Please run /login"))
        see("Try again")
        see("Sign in to Claude Code")
    }

    @Test
    fun aReplyThatAnotherModelTookOverIsALine() = openApp(failed(""""status":"failed","error":"overloaded","retried":true""")) {
        press("Team, 1 with something new")
        press("Ada")
        see("Claude Code failed, so another one was tried.")
        assertFalse(has("This reply failed"))
    }

    @Test
    fun aNewBotIntroducesItself() {
        fun empty(more: String) = answers + ("bot_chats.entries" to """{"chat":{"task_id":"ch1","agent_id":"a1","generation":1,"state":"working","asks":[]$more},"entries":[]}""")
        openApp(empty(""","wait":{"why":"next_pass"}""")) {
            press("Team, 1 with something new")
            press("Ada")
            see("Ada introduces itself first. You can write already.")
        }
        openApp(empty("")) {
            press("Team, 1 with something new")
            press("Ada")
            see("Say hello to Ada. Nothing runs until you write.")
        }
    }

    @Test
    fun putsAnEmojiOnAReplyAndTakesItAway() {
        fun page(more: String) = answers.getValue("bot_chats.entries").replace("\"seq\":2,", "\"seq\":2,$more")
        openApp(answers + mapOf(
            "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":83"),
            "bot_chats.entries" to answers.getValue("bot_chats.entries")
                .replace("\"seq\":1,", "\"seq\":1,\"reactions\":[{\"by\":\"bot\",\"emoji\":\"👀\",\"at\":1}],"),
            "bot_chats.react" to "{\"reactions\":[]}",
        )) {
            press("Team, 1 with something new")
            press("Ada")
            see("Ada reacted with 👀")
            press("React to this reply")
            see("Ada sees it with your next message.")
            computer.answers["bot_chats.entries"] = page("\"reactions\":[{\"by\":\"owner\",\"emoji\":\"👍\",\"at\":1}],")
            press("Thumbs up")
            assertEquals("👍", sent("bot_chats.react").word("emoji"))
            press("You reacted with 👍. Remove it")
            waitFor("it to be taken away") { computer.params("bot_chats.react").size == 2 }
            assertFalse("emoji" in computer.params("bot_chats.react").last().toString())
            assertTrue(computer.params("bot_chats.send").isEmpty())
        }
    }

    /** What a bot asks lies over the page with every word of it, and it has the one main button. */
    @Test
    fun aRequestIsACardInTheChat() = everyLook("chat-request", answers + mapOf(
        "bot_chats.list" to ANSWERS.getValue("bot_chats.list").replace("\"state\":\"working\"", "\"state\":\"needs\"").replace("\"doing\":{\"is\":\"run\",\"run_id\":\"r1\",\"step\":\"searching\"}", "\"doing\":{\"is\":\"ask\",\"title\":\"Send the order\"}"),
        "bot_chats.entries" to """{"entries":[{"seq":3,"kind":"owner","at":${NOW - 90_000},"text":"Order 30 housings, please."},
            {"seq":4,"kind":"reply","at":${NOW - 60_000},"text":"Nordic has them. The order is written, and two things about it went into threads.","work":[${thread("ch2", "Supplier prices", "done")},${thread("ch3", "Delivery to Norway", "working")}]},
            {"seq":5,"kind":"request","text":"Send the order","at":$NOW,"approval_id":"p7"}],"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":1,"last_seq":5,"last_read_seq":5,"state":"asks"}}""",
        "approvals.list" to """{"approvals":[{"id":"p7","kind":"external_action","title":"Send the order to Nordic?","details":"","agent_id":"a1","status":"pending","created_at":$NOW,"external":{"connector_id":"k1","connector_name":"Gmail","tool":"send_email","arguments_summary":"cut"}}]}""",
    )) {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Waiting on you: Send the order")
        see("Please send 30 housings to our workshop.")
        see("Approve")
    }

    @Test
    fun theHeadIsSmallOnceOneScrollsAndTheBoxStaysWhileReadingBack() = openApp(answers + ("bot_chats.entries" to
        """{"chat":{"task_id":"ch1","agent_id":"a1","generation":4,"last_seq":40,"last_read_seq":40,"state":"done","asks":[]},"entries":[${(1..40).joinToString(",") { """{"seq":$it,"kind":"reply","at":$NOW,"text":"Message $it"}""" }}]}""")) {
        press("Team, 1 with something new")
        pressFirst("Ada")
        see("Message 40")
        assertTrue(left("Ada") > 120, "the name stands in the middle")
        picture("chat-head-large")
        val list = ui.onNode(hasScrollToNodeAction())
        list.performTouchInput { down(center); moveBy(Offset(0f, 50f)); moveBy(Offset(0f, 30f)) }
        ui.waitForIdle()
        waitFor("the name beside the character") { left("Ada") < 110 }
        picture("chat-head-small")
        list.performTouchInput { moveBy(Offset(0f, 400f)); up() }
        see("Back to latest")
        see("More for Ada")
        type("Message Ada", "About that")
        see("Back to latest")
        picture("chat-reading-back")
        press("Back to latest")
        see("Message 40")
        gone("Back to latest")
        assertEquals("About that", written("Message Ada"))
    }

    @Test
    fun sendsAMessageOnce() = openApp(running) {
        press("Team, 1 with something new")
        press("Ada")
        type("Message Ada", "Thanks")
        press("Send")
        val sent = sent("bot_chats.send")
        assertEquals("Thanks", sent.word("body"))
        assertEquals("4", sent.word("generation"))
    }

    @Test
    fun streamsOnlyTheActiveReply() = openApp(running) {
        press("Team, 1 with something new")
        press("Ada")
        val looking = sent("bot_chats.looking")
        assertEquals("true", looking.word("live"))
        assertEquals("ch1", looking.word("task_id"))
        waitFor("live reply read") { computer.params("bot_chats.live").isNotEmpty() }
        val reads = computer.params("bot_chats.entries").size
        computer.event("bot_chat.delta", """{"task_id":"ch1","run_id":"r9","seq":2,"text":"é"}""")
        see("é")
        computer.event("bot_chat.delta", """{"task_id":"ch1","run_id":"wrong","seq":9,"text":"Wrong run"}""")
        computer.event("bot_chat.delta", """{"task_id":"ch1","run_id":"r9","seq":6,"text":"🙂"}""")
        see("é🙂")
        computer.answers["bot_chats.live"] = """{"seq":12,"text":"follow","more":false}"""
        computer.event("bot_chat.delta", """{"task_id":"ch1","run_id":"r9","seq":12,"text":"w"}""")
        see("é🙂follow")
        assertEquals("6", computer.params("bot_chats.live").last().word("offset"))
        assertEquals(reads, computer.params("bot_chats.entries").size)
        assertTrue(!has("Wrong run"))
    }

    @Test
    fun newBot() = everyLook("new-bot", answers) {
        press("Team, 1 with something new")
        press("New teammate")
        see("What should it do?")
    }

    @Test
    fun menu() = everyLook("chat-menu", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("More for Ada")
        see("Find in this chat")
    }

    @Test
    fun startFreshAsksFirst() = everyLook("start-fresh", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("More for Ada")
        press("Start fresh")
        see("Start fresh with Ada?")
        assertTrue(computer.params("bot_chats.start_fresh").isEmpty())
    }

    @Test
    fun newThread() = everyLook("new-thread", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("More for Ada")
        computer.answers["bot_chats.entries"] = """{"entries":[],"chat":{"task_id":"ch2","agent_id":"a1","title":"New thread","is_main":false,"generation":1,"state":"not_sent","start":{"source":"summary","source_task_id":"ch1","up_to":$NOW,"can_return":false}}}"""
        press("New thread")
        see("Write in this thread")
        see("starts with a short summary")
        assertTrue(computer.params("bot_chats.send").isEmpty())
    }

    @Test
    fun panel() = everyLook("bot-panel", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("Open Ada’s panel")
        see("Files and memory")
    }

    @Test
    fun aYesIsForTheTextThatIsShown() = openApp(answers + mapOf("bot_files.get" to twoQuestions, "bot_files.resolve" to twoQuestions)) {
        press("Team, 1 with something new")
        press("Ada")
        press("Open Ada’s panel")
        scrollTo("Files and memory")
        press("Files and memory")
        scrollTo("soul.md waits for you")
        press("soul.md")
        see("Ada's soul.md was changed")
        see("Send it all to me.")
        assertFalse(has("Find good prices."))
        press("Use it")
        val sent = sent("bot_files.resolve")
        assertEquals(listOf("outside", "h1", "use"), listOf("review_id", "observed_hash", "decision").map { sent.word(it) })
    }

    @Test
    fun character() = everyLook("bot-character", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("Open Ada’s panel")
        scrollTo("Settings")
        press("Settings")
        scrollTo("Look and voice")
        press("Look and voice")
        see("Look and voice of Ada")
    }

    @Test
    fun chatModel() = everyLook("chat-model", answers) {
        press("Team, 1 with something new")
        press("Ada")
        press("More for Ada")
        press("Tool and model")
        see("How Ada answers in this chat")
    }

    @Test
    fun oldChats() = everyLook("old-chats", answers) {
        press("Team, 1 with something new")
        press("More about the team")
        press("Old chats")
        see("Launch notes")
        assertTrue(!has("Another company's chat"))
    }

    @Test
    fun oldConversation() = everyLook("old-conversation", answers) {
        press("Team, 1 with something new")
        press("More about the team")
        press("Old chats")
        press("Launch notes")
        see("Which paper?")
        see("Paper: Matt, Glossy")
        see("Unanswered")
    }

    @Test
    fun carriesAnOldChatIntoAThreadWithoutSending() = openApp(answers) {
        press("Team, 1 with something new")
        press("More about the team")
        press("Old chats")
        press("Launch notes")
        press("Continue with a bot")
        press("Bot in Acme Robotics, Choose a bot")
        press("Ada")
        press("Start thread")
        val sent = sent("bot_chats.create_thread")
        assertTrue(sent.toString().contains(""""at":"old_chat","chat_id":"old""""))
        assertTrue(computer.params("bot_chats.send").isEmpty())
    }

    /** A request to an app shows every word of it in the chat, and only then can be approved. */
    @Test
    fun anOutsideRequestIsReadInTheChat() = openApp(
        answers + ("bot_chats.entries" to """{"entries":[{"seq":5,"kind":"request","text":"Send the order","at":$NOW,"approval_id":"p7"}],"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":1,"state":"asks"}}""") +
            ("approvals.list" to """{"approvals":[]}""") +
            ("approvals.get" to """{"approval":{"id":"p7","kind":"external_action","title":"Send the order","details":"","agent_id":"a1","status":"pending","created_at":$NOW,"external":{"connector_id":"k1","connector_name":"Gmail","tool":"send_email","arguments_summary":"cut"}}}"""),
    ) {
        press("Team, 1 with something new")
        press("Ada")
        see("Please send 30 housings to our workshop.")
        press("Approve")
        assertTrue(computer.params("approvals.decide").isEmpty())
    }

    @Test
    fun aCardIsAnsweredInTheChat() = openApp(
        answers + ("bot_chats.entries" to """{"entries":[{"seq":5,"kind":"card","at":$NOW,"card":{"id":"b1","company_id":"c1","kind":"checklist_card","status":"active","created_at":$NOW,"payload":{"title":"Before the order","interactive":true,"items":[{"label":"Count the boxes","checked":false}]}}}],"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":1,"state":"done"}}""") +
            ("ui_blocks.toggle_check" to """{"id":"b1","company_id":"c1","kind":"checklist_card","status":"active","created_at":$NOW,"payload":{"title":"Before the order","interactive":true,"items":[{"label":"Count the boxes","checked":true}]}}"""),
    ) {
        press("Team, 1 with something new")
        press("Ada")
        press("Count the boxes")
        assertTrue(sent("ui_blocks.toggle_check").toString().contains("b1"))
    }

    private fun asks(status: String) = """{"id":"b1","company_id":"c1","agent_id":"a1","kind":"connect_app","status":"$status","created_at":$NOW,"payload":{"kind":"connect_app","app":"gmail","name":"Gmail","reason":"To read new orders and draft your replies."}}"""
    private fun asksForGmail() = answers + APPS.filterKeys { it.startsWith("composio") || it.startsWith("connect") || it == "companies.settings" } + mapOf(
        "connectors.list" to """{"connectors":[]}""",
        "ui_blocks.resolve" to """{"block":${asks("resolved")},"drifted":false}""",
        "composio.connect" to """{"connector":{"id":"k9","kind":"composio","name":"Gmail","enabled":true},"redirect_url":"https://example.invalid/app"}""",
        "bot_chats.entries" to """{"entries":[{"seq":5,"kind":"card","at":$NOW,"card":${asks("active")}}],"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":1,"state":"done"}}""",
    )

    @Test
    fun aBotAsksForAnAppInTheChat() {
        for (look in TestLook.entries) openApp(asksForGmail(), look) {
            press("Team, 1 with something new"); press("Ada"); see("Connect Gmail")
            picture("apps-chat-card-${look.file}")
        }
        openApp(asksForGmail()) {
            press("Team, 1 with something new"); press("Ada")
            see("To read new orders and draft your replies.")
            press("Connect Gmail")
            see("You sign in through Composio, another company.")
            // The sheet has the same button, over the one of the card.
            press("Connect Gmail")
            waitFor("the sign-in") { computer.params("composio.connect").isNotEmpty() }
            assertTrue(computer.params("ui_blocks.resolve").isEmpty())
            computer.answers["connectors.list"] = """{"connectors":[{"id":"k9","kind":"composio","name":"Gmail","enabled":true,"composio":{"toolkit":"gmail","account_status":"active","version":"unversioned"}}]}"""
            computer.answers["composio.accounts"] = """{"accounts":[{"connector_id":"k9","status":"active","pinned_version":"unversioned"}],"calls_this_month":0}"""
            computer.event("connector.updated")
            see("Gmail is connected.")
            press("Go on")
            waitFor("the answer") { computer.params("ui_blocks.resolve").isNotEmpty() }
            assertEquals("submit", sent("ui_blocks.resolve").word("action"))
        }
    }
}
