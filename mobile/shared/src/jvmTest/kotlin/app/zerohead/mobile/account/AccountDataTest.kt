package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.data.AccountData
import app.zerohead.mobile.screens.data.NotReached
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
        var computerId: String? = null
        var fails = false
        var detached = 0
        override suspend fun offer(service: String, app: String?): HostOffer {
            val id = computerId
            if (id != null && app != null) this.service.vouched[id] = app
            return HostOffer(server, P256.publicKey(ByteArray(32) { 1 }.also { bytes -> server.encodeToByteArray().copyInto(bytes, 1) }), epoch, "Office PC", "linux", id)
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

    /** The zerohead that was here first has its place in the account, and the data from the file takes it. */
    @Test
    fun aComputerFromAFileGivesUpThePlaceItHad() = signedIn { service, beside, account, data ->
        data.letIn(computer)
        val before = assertNotNull(beside.computerId)
        account.member!!.runsOn(before)
        service.maxDevices = 1
        beside.server = "server-from-file"
        beside.epoch = 2
        beside.computerId = null
        data.letIn(computer)
        val list = assertNotNull(service.list)
        assertEquals("server-from-file", list.hosts.single().record.serverId)
        assertEquals(mapOf(before to false), list.removedHosts)
        assertEquals(list.hosts.single().record.computerId, beside.computerId)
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
