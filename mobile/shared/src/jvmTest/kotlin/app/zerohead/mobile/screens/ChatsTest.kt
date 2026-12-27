package app.zerohead.mobile.screens

import kotlin.test.Test
import kotlin.test.assertEquals

class ChatsTest {
    @Test
    fun theBots() = everyLook("chats") {
        press("Chats, 1 with something new")
        see("Supplier prices")
    }

    @Test
    fun aChat() = openApp {
        press("Chats, 1 with something new")
        press("Ada")
        see("And with shipping?")
        see("Ada is working on an answer.")
        picture("chat")
        check("chat")
        type("Message Ada", "Thanks")
        press("Send")
        val sent = sent("bot_chats.send")
        assertEquals("Thanks", sent.word("body"))
        assertEquals("4", sent.word("generation"))
    }
}
