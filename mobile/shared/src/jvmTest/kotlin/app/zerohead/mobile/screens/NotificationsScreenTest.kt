package app.zerohead.mobile.screens

import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.platform.Pressed
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val service get() = MockEngine { respond("{}") }

class NotificationsScreenTest {
    private val answers = SETTINGS_ANSWERS + mapOf(
        "push.subscribe" to """{"live":true}""", "push.unsubscribe" to "{}", "push.set_live" to """{"live":false}""", "push.test" to "{}",
    )

    @Test
    fun theyAreTurnedOnTriedAndTurnedOff() {
        val phone = MemoryNotifications()
        openApp(answers, notifications = phone, service = service) {
            press("More")
            press("Settings")
            press("Notifications & bridge")
            see("Off on this phone.")
            picture("notifications-off")
            press("Turn on notifications")
            see("On for this phone.")
            see("Live status")
            picture("notifications-on")
            press("Send a test")
            sent("push.test")
            press("Live status")
            assertEquals("false", sent("push.set_live").word("live"))
            see("Live status is off for this phone.")
            check("notifications")
            press("Turn off")
            see("Off on this phone.")
            sent("push.unsubscribe")
            assertTrue(!phone.registered)
        }
    }

    @Test
    fun aPressOpensWhatItIsAbout() {
        val phone = MemoryNotifications()
        phone.pressed.value = Pressed("/tasks/t2")
        openApp(notifications = phone, service = service) {
            see("Compare the prices of three suppliers")
            see("Mark as done")
            waitFor("the press to be done") { phone.pressed.value == null }
            phone.pressed.value = Pressed("/approvals/p1")
            see("Please send 30 housings to our workshop.")
            // What is gone leads to the Inbox.
            computer.answers.remove("tasks.get")
            phone.pressed.value = Pressed("/tasks/t99")
            see("need you, ")
        }
    }

    @Test
    fun aPressFindsTheCompanyItIsIn() {
        val phone = MemoryNotifications()
        openApp(ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Acme Robotics"},{"id":"c2","name":"Beta"}]}"""), notifications = phone, service = service) {
            see("needs you")
            phone.pressed.value = Pressed("/", "c2")
            see("Switch company, now Beta")
        }
    }
}
