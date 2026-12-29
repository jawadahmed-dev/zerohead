package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.data.AccountData
import app.zerohead.mobile.screens.data.NotReached
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking

/** What removing zerohead and starting from a file do to an account (`screens/data/`). */
class AccountDataTest {
    /** The zerohead beside the app. After setting up from a file it is another server with another key. */
    private class Beside(private val service: StandInConnect) : ServerBeside {
        var server = "server-a"
        var epoch = 1L

        /** Each place in the list wants a key that was in none before. */
        var turn = 1
        var computerId: String? = null
        var fails = false
        var detached = 0
        override suspend fun offer(service: String, app: String?): HostOffer {
            val id = computerId
            if (id != null && app != null) this.service.vouched[id] = app
            return HostOffer(server, P256.publicKey(ByteArray(32) { 1 }.also { bytes -> server.encodeToByteArray().copyInto(bytes, 1) }.also { it[31] = turn.toByte() }), epoch, "Office PC", "linux", id)
        }
        override suspend fun withdraw(service: String): Unit = error("nothing here ends a request without an answer")
        var trusted: Pair<String, String>? = null
        override suspend fun trust(accountId: String, listId: String) {
            trusted = accountId to listId
        }
        override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
            if (fails) throw app.zerohead.mobile.rpc.LostError("zerohead does not answer.", mayBeSaved = false)
            this.computerId = computerId
        }
        override suspend fun detach(stopAgents: Boolean) {
            detached++
        }
    }

    private fun signedIn(test: suspend (StandInConnect, Beside, Account, AccountData) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val service = StandInConnect()
        val beside = Beside(service)
        val account = Account(MemoryPlatform(SERVICE, service = service.engine, deviceName = "Office PC", system = "linux", beside = beside), scope, Computers(service), now = { service.now() })
        account.signUp("jo@acme.example", "correct horse")
        account.entering().confirmEmail("123456")
        test(service, beside, account, AccountData(account, beside))
        scope.coroutineContext[Job]!!.cancelAndJoin()
    }

    private val computer = Computer(RpcClient { error("nobody asks it") })

    @Test
    fun aComputerFromAFileIsLetInOnce() = signedIn { service, beside, _, data ->
        beside.server = "server-from-file"
        beside.epoch = 2
        beside.fails = true
        assertEquals("zerohead does not answer.", assertFailsWith<AccountProblem> { data.letIn(computer) }.message)
        assertEquals(1, service.list?.hosts?.size)
        beside.fails = false
        data.letIn(computer)
        data.letIn(computer)
        val host = assertNotNull(service.list).hosts.single().record
        assertEquals("server-from-file", host.serverId)
        assertEquals(host.computerId, beside.computerId)
    }

    /** The computer that had the agents last is gone for good, and this one has them again. */
    @Test
    fun theAgentsComeBackToThisComputer() = signedIn { service, beside, account, data ->
        data.letIn(computer)
        val member = assertNotNull(account.member)
        val before = assertNotNull(service.list).hosts.single().record
        val key = P256.publicKey(ByteArray(32) { 9 })
        val laptop = service.register("New laptop", key.toBase64Url(), "server-a")
        member.change("Move") { list -> if (list.host(laptop.id) == null) listOf(Body.Host(HostRecord("server-a", key.toHex(), laptop.id, before.epoch + 1, "New laptop", "linux", null))) else emptyList() }
        assertEquals("New laptop", assertNotNull(service.list).hosts.single().record.name)
        // As the zerohead here says it then: a new key, no place in the list, and the next number.
        beside.turn = 2
        beside.computerId = null
        beside.epoch = before.epoch + 2
        data.letIn(computer)
        val now = assertNotNull(service.list).hosts.single().record
        assertEquals("Office PC", now.name)
        assertEquals(before.epoch + 2, now.epoch)
        assertEquals(now.computerId, beside.computerId)
        assertEquals(before.app, now.app)
        assertTrue(now.computerId !in listOf(before.computerId, laptop.id))
    }

    @Test
    fun leavingTakesTheComputerOff() = signedIn { service, beside, account, data ->
        data.letIn(computer)
        assertEquals("jo@acme.example", data.email)
        assertTrue("recovery code" in data.warning.orEmpty())
        data.leave()
        assertTrue(service.list!!.hosts.isEmpty())
        assertEquals(1, beside.detached)
        assertNull(data.email)
        assertNull(account.member)
        data.leave()
        assertEquals(1, beside.detached)
    }

    @Test
    fun withoutInternetNothingIsForgotten() = signedIn { service, beside, _, data ->
        data.letIn(computer)
        service.down = true
        assertFailsWith<NotReached> { data.leave() }
        assertEquals("jo@acme.example", data.email)
        assertEquals(0, beside.detached)
    }
}
