package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatsTest {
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
        "standalone_chat.ui_blocks" to """[{"kind":"snapshot","turn_id":"msg","payload":{"title":"The paper"}}]""",
        "standalone_chat.delete" to """{"deleted":true}""",
        "bot_chats.create_thread" to """{"chat":{"task_id":"ch2","agent_id":"a1","generation":1,"state":"not_sent"}}""",
        "bot_chats.search" to """{"hits":[{"task_id":"ch1","bot":"Ada","seq":2,"text":"Nordic Parts"}]}""",
        "slash.catalog" to """{"entries":[{"kind":"skill","label":"Compare prices","name":"prices","qualified_name":"company:prices"}]}""",
        "bot_chats.settings" to "{}",
        "bot_files.get" to """{"revision":4,"company_read":true,"files":[{"path":"soul.md","approved":"Find prices","state":"saved"}]}""",
        "routines.list" to """{"routines":[]}""",
    )
    private val running = answers + ("bot_chats.entries" to ANSWERS.getValue("bot_chats.entries"))

    @Test
    fun theBots() = everyLook("chats", answers) {
        press("Chats, 1 with something new")
        see("Supplier prices")
    }

    @Test
    fun theConversation() = everyLook("chat", running) {
        press("Chats, 1 with something new")
        press("Ada")
        see("And with shipping?")
        see("Ada is working on an answer.")
    }

    @Test
    fun sendsAMessageOnce() = openApp(running) {
        press("Chats, 1 with something new")
        press("Ada")
        type("Message Ada", "Thanks")
        press("Send")
        val sent = sent("bot_chats.send")
        assertEquals("Thanks", sent.word("body"))
        assertEquals("4", sent.word("generation"))
    }

    @Test
    fun streamsOnlyTheActiveReply() = openApp(running) {
        press("Chats, 1 with something new")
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
        press("Chats, 1 with something new")
        press("New bot")
        see("What should it do?")
    }

    @Test
    fun menu() = everyLook("chat-menu", answers) {
        press("Chats, 1 with something new")
        press("Ada")
        press("More for Ada")
        see("Find in this chat")
    }

    @Test
    fun startFreshAsksFirst() = everyLook("start-fresh", answers) {
        press("Chats, 1 with something new")
        press("Ada")
        press("More for Ada")
        press("Start fresh")
        see("Start fresh with Ada?")
        assertTrue(computer.params("bot_chats.start_fresh").isEmpty())
    }

    @Test
    fun newThread() = everyLook("new-thread", answers) {
        press("Chats, 1 with something new")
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
        press("Chats, 1 with something new")
        press("Ada")
        press("Open Ada’s panel")
        see("Files and memory")
    }

    @Test
    fun character() = everyLook("bot-character", answers) {
        press("Chats, 1 with something new")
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
        press("Chats, 1 with something new")
        press("Ada")
        press("More for Ada")
        press("Tool and model")
        see("How Ada answers in this chat")
    }

    @Test
    fun oldChats() = everyLook("old-chats", answers) {
        press("Chats, 1 with something new")
        press("Menu")
        press("Old chats")
        see("Launch notes")
        assertTrue(!has("Another company's chat"))
    }

    @Test
    fun oldConversation() = everyLook("old-conversation", answers) {
        press("Chats, 1 with something new")
        press("Menu")
        press("Old chats")
        press("Launch notes")
        see("Which paper?")
        see("Open it in zerohead on your computer")
    }

    @Test
    fun carriesAnOldChatIntoAThreadWithoutSending() = openApp(answers) {
        press("Chats, 1 with something new")
        press("Menu")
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
}
