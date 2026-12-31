package app.zerohead.mobile.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.Retry
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString

/**
 * The companies of each computer as it said them last, so that the switcher has them at once, and also
 * while a computer is off. Only their names and IDs. Signing out forgets them.
 */
internal class KnownCompanies(private val settings: SettingsStore) {
    fun all(): Map<String, List<Company>> =
        settings.get(KEY)?.let { said -> runCatching { WireJson.decodeFromString<Map<String, List<Company>>>(said) }.getOrNull() }.orEmpty()

    fun keep(computer: String, companies: List<Company>) {
        val before = all()
        if (before[computer] != companies) write(before + (computer to companies))
    }

    /** Forgets every computer that is not one of [computers] any more. */
    fun only(computers: Set<String>) {
        val before = all()
        if (!computers.containsAll(before.keys)) write(before.filterKeys { it in computers })
    }

    private fun write(all: Map<String, List<Company>>) = settings.set(KEY, WireJson.encodeToString(all))

    companion object {
        private const val KEY = "zerohead.known_companies"

        fun forget(settings: SettingsStore) = settings.set(KEY, null)
    }
}

/** The company that was pressed under the name of another computer, until that computer shows it. */
@Stable
internal class WantedCompany {
    class At(val computer: String, val company: String)

    var at by mutableStateOf<At?>(null)

    fun of(computer: String, company: String?) {
        at = company?.let { At(computer, it) }
    }
}

/** What a computer said about its companies: the list, or in a word or two why there is none. */
internal class AskedCompanies(val companies: List<Company>?, val why: String? = null)

/** Asks a computer that is not open, over a connection for this question alone. */
internal suspend fun askCompanies(open: suspend () -> MessageChannel): AskedCompanies = coroutineScope {
    val rpc = RpcClient(open = open)
    val running = rpc.start(this)
    try {
        withTimeoutOrNull(15.seconds) {
            // The first connection can end only to give the computer the newest list of devices, so a short wait is no answer.
            val state = rpc.state.first {
                it is ConnectionState.Connected || it is ConnectionState.Blocked || (it is ConnectionState.Waiting && (it.problem.retry != Retry.NORMAL))
            }
            when (state) {
                is ConnectionState.Connected -> AskedCompanies(Computer(rpc).companies())
                is ConnectionState.Waiting if (state.problem == Problem.COMPUTER_OFFLINE || state.problem == Problem.NOT_RUNNING) -> AskedCompanies(null, "Offline")
                else -> AskedCompanies(null, "Can’t connect")
            }
        } ?: AskedCompanies(null, "Can’t connect")
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        AskedCompanies(null, "Can’t connect")
    } finally {
        running.cancel()
    }
}
