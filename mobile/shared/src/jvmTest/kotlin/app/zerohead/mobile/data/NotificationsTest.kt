package app.zerohead.mobile.data

import app.zerohead.mobile.MemoryKeys
import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.PushExample
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.lib.unreadableNotice
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.word
import app.zerohead.mobile.sealWebPush
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val CONNECTED = """{"server":{"version":"0.36.0","api_level":80,"min_app_level":1}}"""

class NotificationsTest {
    private val signIn = SignIn("token", "jo@acme.example", ConnectDevice("d1", "Phone", "k"), ConnectComputer("c1", "Studio Mac"))

    private class Setup(val computer: TableComputer, val api: Computer, val phone: MemoryNotifications, val platform: MemoryPlatform, val service: List<String>) {
        val notifications = Notifications(platform, phone) { ConnectService(platform) }
    }

    /** [refuse]: the service has no way to reach the app. */
    private fun with(answers: Map<String, String> = emptyMap(), refuse: Boolean = false, test: suspend Setup.() -> Unit) = runBlocking {
        val asked = mutableListOf<String>()
        val engine = MockEngine { request ->
            asked += "${request.method.value} ${request.url.encodedPath} ${request.body.toByteArray().decodeToString()}".trim()
            if (refuse) respond("""{"error":{"code":"app_push_unavailable","message":"no"}}""", HttpStatusCode.ServiceUnavailable) else respond("{}")
        }
        val table = TableComputer(
            mapOf("connect.status" to CONNECTED, "push.subscribe" to """{"live":true}""", "push.unsubscribe" to "{}", "push.set_live" to """{"live":false}""") + answers,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val rpc = RpcClient { table }
        rpc.start(scope)
        val phone = MemoryNotifications()
        val platform = MemoryPlatform(notifications = phone, service = engine)
        platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(signIn))
        try {
            Setup(table, Computer(rpc), phone, platform, asked).test()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun theServiceGetsTheAddressAndTheComputerTheKeys() = with {
        assertFalse(notifications.isOn(signIn))
        assertTrue(notifications.turnOn(signIn, api))
        assertTrue(notifications.isOn(signIn))
        assertEquals(listOf("""PUT /v1/devices/d1/push-subscription {"fid":"${phone.address}"}"""), service)

        val sent = computer.params("push.subscribe").single()
        assertEquals("true", sent.word("live"))
        val subscription = sent.getValue("subscription").jsonObject
        assertEquals("https://connect.invalid/v1/devices/d1", subscription.word("endpoint"))
        assertEquals(phone.key.loadOrCreate().publicKey.toBase64Url(), subscription.getValue("keys").jsonObject.word("p256dh"))
        assertFalse(phone.address in sent.toString())
    }

    @Test
    fun aComputerThatRefusesLeavesNothingAtTheService() = with(mapOf("push.subscribe" to "{}")) {
        assertFails { notifications.turnOn(signIn, api) }
        assertFalse(notifications.isOn(signIn))
        assertEquals(listOf("PUT", "DELETE"), service.map { it.substringBefore(' ') })
        assertFalse(phone.registered)
    }

    @Test
    fun aServiceWithoutGoogleSaysSo() = with(refuse = true) {
        val problem = runCatching { notifications.turnOn(signIn, api) }.exceptionOrNull()
        assertEquals("zerohead Connect cannot send notifications to this app yet.", problem?.notificationWords())
        assertTrue(computer.params("push.subscribe").isEmpty())
    }

    @Test
    fun itIsSaidAgainWithoutChangingTheLiveStatus() = with {
        assertNull(notifications.repeat(signIn, api))
        notifications.turnOn(signIn, api)
        phone.address = "installation-2-abcdef"
        notifications.repeat(signIn, api)
        val (first, again) = computer.params("push.subscribe")
        assertEquals(first.getValue("subscription"), again.getValue("subscription"))
        assertNull(again.word("live"))
        assertTrue("installation-2-abcdef" in service.last())
        notifications.moved("installation-3-abcdef")
        assertTrue("installation-3-abcdef" in service.last())
    }

    @Test
    fun turningOffStopsThemAlsoWithoutTheComputer() = with {
        notifications.turnOn(signIn, api)
        computer.answers.remove("push.unsubscribe")
        assertFalse(notifications.turnOff(signIn, api))
        assertFalse(notifications.isOn(signIn))
        assertFalse(phone.registered)
        assertTrue(service.last().startsWith("DELETE"))
        val asked = service.size
        notifications.moved("installation-9-abcdef")
        assertEquals(asked, service.size)
    }

    @Test
    fun anotherComputerKeepsItsOwn() = with {
        notifications.turnOn(signIn, api)
        val other = signIn.copy(computer = ConnectComputer("c2", "Laptop"))
        assertFalse(notifications.isOn(other))
        notifications.turnOn(other, api)
        assertTrue(notifications.turnOff(other, api))
        assertTrue(notifications.isOn(signIn))
        assertTrue(phone.registered)
        assertTrue(service.none { it.startsWith("DELETE") })
    }

    /** What the computer of the last `push.subscribe` would send. */
    private suspend fun Setup.sealed(auth: String = computer.params("push.subscribe").last().getValue("subscription").jsonObject.getValue("keys").jsonObject.word("auth")!!) =
        sealWebPush("""{"notification":{"title":"Question","body":"Which colour?","navigate":"/tasks/t2"}}""", phone.key.loadOrCreate().publicKey, auth.fromBase64Url())

    @Test
    fun aMessageSaysWhichComputerSealedIt() = with {
        notifications.turnOn(signIn, api)
        val first = sealed()
        notifications.turnOn(signIn.copy(computer = ConnectComputer("c2", "Laptop")), api)
        val second = sealed()
        assertEquals("c1", notifications.open(first)?.computer)
        assertEquals("c2", notifications.open(second)?.computer)
        assertEquals("/tasks/t2", notifications.open(second)?.path)
        assertTrue(notifications.sharing().isEmpty())
    }

    @Test
    fun computersFromBeforeGetASecretOfTheirOwn() = with {
        val old = ByteArray(16) { 7 }.toBase64Url()
        platform.secrets.set("push", """{"auth":"$old","computers":["c1","c2"]}""")
        // Both have it, so nobody can tell.
        assertEquals("Question", notifications.open(sealed(old))?.title)
        assertNull(notifications.open(sealed(old))?.computer)
        assertEquals(setOf("c1", "c2"), notifications.sharing())

        val answer = computer.answers.remove("push.subscribe")!!
        assertFails { notifications.repeat(signIn, api) }
        assertEquals(setOf("c1", "c2"), notifications.sharing())
        computer.answers["push.subscribe"] = answer
        notifications.repeat(signIn, api)
        assertEquals("c1", notifications.open(sealed())?.computer)
        assertEquals(setOf("c2"), notifications.sharing())
        // One that was on its way still opens.
        assertEquals("Question", notifications.open(sealed(old))?.title)
    }

    @Test
    fun messagesAreOpenedOnlyWhileTheyAreOn() = runBlocking {
        val phone = MemoryNotifications(MemoryKeys(PushExample.key))
        val platform = MemoryPlatform(notifications = phone)
        val notifications = Notifications(platform, phone) { error("not needed") }
        assertNull(notifications.open(PushExample.MESSAGE))
        platform.secrets.set("push", """{"auth":"${PushExample.auth.toBase64Url()}","computers":["c1"]}""")
        // The example of the standard opens, and is no notification of zerohead.
        assertSame(unreadableNotice, notifications.open(PushExample.MESSAGE))
        assertSame(unreadableNotice, notifications.open("not sealed"))
        assertSame(unreadableNotice, notifications.open(null))
        notifications.forget()
        assertNull(notifications.open(PushExample.MESSAGE))
        assertEquals(1, phone.cleared)
    }
}
