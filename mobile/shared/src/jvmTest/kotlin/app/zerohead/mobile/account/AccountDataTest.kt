package app.zerohead.mobile.account

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.platform.HostOffer
import app.zerohead.mobile.platform.OwnPlace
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

        /** Where its data folder stands in the account, by the last list it was given. A restore does not change that. */
        var place: String? = null
        override suspend fun ownPlace(accountId: String, listId: String) = place?.takeIf { accountId == this.service.accountId && listId == this.service.list?.id }?.let { OwnPlace(it, server) }

        /** Its data comes from a file, so it is another server, and stands nowhere yet. */
        fun restore(from: String) {
            server = from
            epoch = 2
            computerId = null
        }

        /** Another data folder on the same computer. */
        fun other(server: String) {
            this.server = server
            epoch = 1
            computerId = null
            place = null
        }
        override suspend fun serverId() = server
        override suspend fun offer(service: String, app: String?, anew: Boolean): HostOffer {
            val id = computerId
            if (id != null && app != null) this.service.vouched[id] = app
            return HostOffer(server, P256.publicKey(ByteArray(32) { 1 }.also { bytes -> server.encodeToByteArray().copyInto(bytes, 1) }), epoch, "Office PC", "linux", id)
        }
        override suspend fun withdraw(service: String, anew: Boolean): Unit = error("nothing here ends a request without an answer")
        var trusted: Pair<String, String>? = null
        override suspend fun trust(accountId: String, listId: String) {
            trusted = accountId to listId
        }
        override suspend fun attach(service: String, accountId: String, email: String, computerId: String, credential: String, entries: List<String>) {
            if (fails) throw app.zerohead.mobile.rpc.LostError("zerohead does not answer.", mayBeSaved = false)
            this.computerId = computerId
            place = computerId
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
        // Also where there is room: nothing runs at that place any more.
        for (most in listOf(1, 3)) {
            service.maxDevices = most
            data.letIn(computer)
            val before = assertNotNull(beside.computerId)
            assertNull(data.placeBefore())
            beside.restore("server-from-file-$most")
            assertEquals("Office PC", data.placeBefore())
            data.letIn(computer)
            val list = assertNotNull(service.list)
            assertEquals("server-from-file-$most", list.hosts.single().record.serverId)
            assertEquals(false, list.removedHosts[before])
            assertEquals(list.hosts.single().record.computerId, beside.computerId)
            assertNull(data.placeBefore())
        }
        assertEquals(2, service.list!!.removedHosts.size)
        assertEquals(1, account.member!!.state.value.installations.size)
    }

    /** Windows and a Linux inside it each have a zerohead of their own, and one app stands beside both. */
    @Test
    fun aSecondOneOnTheSameComputerTakesNoPlaceAway() = signedIn { service, beside, account, data ->
        data.letIn(computer)
        val windows = assertNotNull(beside.computerId)
        account.member!!.runsOn(windows)
        beside.other("server-in-linux")
        assertNull(data.placeBefore())
        data.letIn(computer)
        val linux = assertNotNull(beside.computerId)
        assertEquals(setOf(windows, linux), service.list!!.hosts.map { it.record.computerId }.toSet())
        // A file for the one in Linux takes only the place of that one.
        beside.restore("server-from-file")
        data.letIn(computer)
        val list = assertNotNull(service.list)
        assertEquals(setOf("server-a", "server-from-file"), list.hosts.map { it.record.serverId }.toSet())
        assertEquals(setOf(linux), list.removedHosts.keys)
    }

    /** It arrived, and nobody heard of it. The second try finishes it and takes nothing else away. */
    @Test
    fun aSecondTryAfterALostAnswerFinishesIt() = signedIn { service, beside, _, data ->
        data.letIn(computer)
        val before = assertNotNull(beside.computerId)
        service.maxDevices = 1
        beside.restore("server-from-file")
        // The network goes with the answer, or the app reads the list again and is done at once.
        service.lie = { path, answer ->
            if (path == "POST /v1/trust/entries") {
                service.down = true
                throw java.io.IOException("the answer was lost")
            }
            answer
        }
        assertFailsWith<NotReached> { data.letIn(computer) }
        assertEquals(setOf(before), service.list!!.removedHosts.keys)
        assertNull(beside.computerId)
        service.lie = null
        service.down = false
        data.letIn(computer)
        val host = assertNotNull(service.list).hosts.single().record
        assertEquals("server-from-file", host.serverId)
        assertEquals(host.computerId, beside.computerId)
        assertEquals(false, service.list!!.removedHosts[before])
        // It was registered once, or the credential of the one in the list would be lost.
        assertEquals(listOf(host.computerId), service.computers.map { it.id })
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
