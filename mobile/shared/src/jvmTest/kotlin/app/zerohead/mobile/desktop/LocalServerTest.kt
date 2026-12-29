package app.zerohead.mobile.desktop

import app.zerohead.mobile.account.SERVICE
import app.zerohead.mobile.account.StandInConnect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class LocalServerTest {
    /** It answers with an empty object, and that is no account. */
    @Test
    fun anOfferIsTakenBackAndTheNextOneHasAnotherKey() = runBlocking {
        withTimeout(30.seconds) {
            val zerohead = LocalZerohead(StandInConnect(), "server-a", "Laptop")
            val server = LocalServer(Place("here", "This computer", here = true) { zerohead.open() })
            val running = launch { server.run() }
            val before = server.account.filterNotNull().first()
            val first = server.offer(SERVICE, "00".repeat(32))
            server.withdraw(SERVICE)
            assertEquals(1, zerohead.withdrawn)
            assertFalse(server.offer(SERVICE, "00".repeat(32)).hostKey.contentEquals(first.hostKey))
            assertEquals(before, server.look())
            assertEquals(emptyList(), zerohead.table.refused.distinct())
            running.cancel()
        }
    }
}
