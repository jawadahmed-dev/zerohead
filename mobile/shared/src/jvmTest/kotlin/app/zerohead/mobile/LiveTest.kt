package app.zerohead.mobile

import app.zerohead.mobile.connect.ConnectService
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.data.BrowserChanges
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.browser
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.PageInput
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The app's own code against a real service and a real computer. Skipped unless
 * `pnpm --dir connect interop:mobile` started them.
 */
class LiveTest {
    private val url: String? = System.getenv("ZEROHEAD_LIVE_URL")

    private fun live(name: String) = checkNotNull(System.getenv("ZEROHEAD_LIVE_$name"))

    private suspend fun <T : Any> eventually(what: String, look: suspend () -> T?): T = try {
        withTimeout(60.seconds) {
            var found = look()
            while (found == null) {
                delay(200)
                found = look()
            }
            found
        }
    } catch (error: Exception) {
        throw AssertionError("Waiting for $what: $error", error)
    }

    private suspend fun CoroutineScope.connect(service: ConnectService, signIn: SignIn): Pair<RpcClient, () -> Unit> {
        val rpc = RpcClient { service.openChannel(signIn, signIn.computer!!.id) }
        val job = rpc.start(this)
        return rpc to { job.cancel() }
    }

    @Test
    fun aSignedInPhoneDoesWhatTheScreensDo() = runBlocking {
        assumeTrue("no computer to test against", url != null)
        val phone = MemoryPlatform(url!!)
        val service = ConnectService(phone)

        val session = service.signIn(live("EMAIL"), live("PASSWORD"))
        val signIn = session.copy(device = service.registerDevice(session.token), computer = service.computers(session.token).single())
        assertEquals("Studio Mac", signIn.computer?.name)

        val (rpc, disconnect) = connect(service, signIn)
        withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Connected } }
        val computer = Computer(rpc)
        val api = computer.company(computer.companies().single().id)
        rpc.follow(setOf(api.id))
        val agents = api.agents.list().associateBy { it.name }

        // A task whose agent asks first: the request reaches the Inbox, is read and approved.
        val task = api.tasks.create(NewTask("Order the parts", "Three of each.", agents.getValue("Bo").id))
        val item = eventually("the request in the Inbox") { api.inbox.list().items.firstOrNull { it.kind == "approval" && it.needsYou } }
        val approval = api.approvals.get(item.approvalId!!)
        assertEquals("pending", approval.status)
        api.approvals.decide(approval.id, approve = true)
        assertEquals("approved", api.approvals.get(approval.id).status)
        assertTrue(api.tasks.list().any { it.id == task.id })
        api.tasks.comment(task.id, "Take the blue ones.")
        assertTrue(api.tasks.comments(task.id).any { it.author == "user" && it.body == "Take the blue ones." })
        assertTrue(api.runs.list(task.id).isNotEmpty())
        api.tasks.setStatus(task.id, "done")
        assertEquals("done", api.tasks.get(task.id).status)

        // A chat: a message sent twice with one key is there once, and gets an answer.
        assertTrue(api.chats.list().ready)
        val chat = api.chats.open(agents.getValue("Ada").id)
        val key = newKey()
        repeat(2) { api.chats.send(chat.taskId, chat.generation, key, "Good morning, é ✓") }
        val page = eventually("the answer in the chat") { api.chats.entries(chat.taskId).takeIf { page -> page.entries.any { it.kind == "reply" } } }
        assertEquals(1, page.entries.count { it.kind == "owner" })
        assertEquals("Good morning, é ✓", page.entries.first { it.kind == "owner" }.text)
        api.chats.read(chat.taskId, page.chat.lastSeq)

        if (System.getenv("ZEROHEAD_LIVE_BROWSER") != null) usesTheBrowser(rpc, api, agents.getValue("Cy").id)

        // The socket is replaced and everything goes on.
        disconnect()
        val (again, stop) = connect(service, signIn)
        withTimeout(30.seconds) { again.state.first { it is ConnectionState.Connected } }
        stop()

        // A computer that shows another key than the one this phone remembers is not talked to.
        val pin = ConnectService.PIN_PREFIX + signIn.computer!!.id
        val known = phone.secrets.get(pin)!!
        phone.secrets.set(pin, known.reversed())
        val (tampered, stopTampered) = connect(service, signIn)
        val blocked = withTimeout(30.seconds) { tampered.state.first { it is ConnectionState.Blocked } }
        assertEquals(Problem.KEY_CHANGED, assertIs<ConnectionState.Blocked>(blocked).problem)
        stopTampered()
        phone.secrets.set(pin, known)

        // Removed at the service, it cannot come back.
        service.removeDevice(signIn)
        val (removed, stopRemoved) = connect(service, signIn)
        withTimeout(30.seconds) { removed.state.first { it is ConnectionState.Blocked } }
        stopRemoved()
        service.signOut(session.token)
    }

    /** A bot opens a page and asks. The owner sees it, takes over, does his part on it and hands it back. */
    private suspend fun CoroutineScope.usesTheBrowser(rpc: RpcClient, api: CompanyApi, agent: String) {
        api.tasks.create(NewTask("Order at the shop", "", agent))
        val asked = eventually("the bot to ask") { api.browser.sessions().singleOrNull { it.asked } }
        assertTrue("The shop asks for a code" in asked.reason.orEmpty(), asked.reason)
        assertEquals(agent, asked.agentId)
        val item = api.inbox.list().items.single { it.id == asked.inboxItemId }
        assertTrue(item.needsYou)

        val picture = async { rpc.events.mapNotNull { BrowserChanges.frame(it, api.id) }.first() }
        assertEquals(1, api.browser.watch().session.watchers)
        val frame = withTimeout(30.seconds) { picture.await() }
        assertTrue(frame.width > 300 && frame.height > 150, "${frame.width} × ${frame.height}")
        assertTrue(frame.base64.length > 100)

        val field = Offset(200f, 120f)
        assertFails { api.browser.input(PageInput.Click(field)) }
        assertTrue(api.browser.takeOver().mine)
        suspend fun hears(words: String) = eventually("the page to say $words") {
            URI(live("BROWSER") + "said").toURL().readText().takeIf { words in it.lines() }
        }
        api.browser.input(PageInput.Click(field))
        api.browser.input(PageInput.Type("é 4711"))
        hears("typed é 4711")
        api.browser.input(PageInput.Press("Enter"))
        hears("signed in")
        api.browser.input(PageInput.Scroll(field, Offset(0f, 300f)))
        hears("scrolled")
        api.browser.input(PageInput.Turn("back"))
        eventually("the first page again") { api.browser.sessions().single().url.takeIf { it == live("BROWSER") } }

        assertEquals("none", api.browser.handBack("The code is in.").takeover)
        assertFails { api.browser.input(PageInput.Click(field)) }
        api.browser.unwatch()
        api.browser.stop()
        eventually("the browser to close") { api.browser.sessions().isEmpty().takeIf { it } }
    }

    @Test
    fun anAccountFindsItsComputer() = runBlocking {
        assumeTrue("no computer to test against", url != null)
        val service = ConnectService(MemoryPlatform(url!!))
        assertFailsWith<ServiceError> { service.signIn(live("EMAIL"), "not the password") }
        val signIn = service.signIn(live("EMAIL"), live("PASSWORD"))
        val computer = service.computers(signIn.token).single()
        assertTrue(computer.online)
        val device = service.registerDevice(signIn.token)
        assertEquals(device.id, service.registerDevice(signIn.token).id)
        val ready = signIn.copy(device = device, computer = computer)
        val (rpc, disconnect) = connect(service, ready)
        withTimeout(30.seconds) { rpc.state.first { it is ConnectionState.Connected } }
        assertEquals("Acme Robotics", Computer(rpc).companies().single().name)
        disconnect()
        service.removeDevice(ready)
        service.signOut(signIn.token)
        assertEquals(401, assertFailsWith<ServiceError> { service.computers(signIn.token) }.status)
    }
}
