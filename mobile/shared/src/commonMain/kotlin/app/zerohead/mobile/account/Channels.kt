package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.Hello
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.connect.Relay
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.connect.closeOf
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.keys
import app.zerohead.mobile.trust.fromHex
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Opens computers of an account with a trust list (PROTOCOL.md §17.6). The computer's key comes from the
 * list and from nowhere else. A computer that does not know this device or the newest entry is given the
 * whole list, once.
 */
internal class Channels(private val platform: Platform, private val member: Member, private val relay: Relay) {
    private val behind = mutableSetOf<String>()

    suspend fun open(computerId: String): MessageChannel = open(computerId, whole = computerId in behind)

    private suspend fun open(computerId: String, whole: Boolean): MessageChannel {
        val state = member.state.value
        if (state.standing == Standing.REMOVED || state.standing == Standing.CLOSED) throw ChannelClosed(ChannelClosed.DEVICE_NOT_FOUND)
        val host = state.list.host(computerId)?.record ?: throw ChannelClosed(ChannelClosed.COMPUTER_NOT_FOUND)
        val pass = try {
            member.service.accessPass(member.credential, state.saved.deviceId, computerId)
        } catch (error: ServiceError) {
            throw closeOf(error)
        }
        val hello = Hello(pass, state.list.head, state.saved.entries.takeIf { whole })
        val channel = relay.open(member.credential, state.saved.deviceId, computerId, platform.keys(state.saved.spare).agree.loadOrCreate(), host.hostKey.fromHex(), hello)
        return object : MessageChannel by channel {
            override suspend fun receive(onMessage: suspend (String) -> Unit): ChannelClosed {
                val closed = channel.receive {
                    // It spoke, so it knows this device.
                    behind -= computerId
                    onMessage(it)
                }
                if (closed.reason != "trust_behind") return closed
                // Once more with the entries, and not again after that.
                return if (whole) ChannelClosed(closed.code, "device_not_approved").also { behind -= computerId } else closed.also { behind += computerId }
            }
        }
    }

    /** Gives the list to every other computer that can be reached, so that a removal counts there at once. */
    suspend fun tellAll(except: String?) = coroutineScope {
        for (host in member.state.value.list.hosts) if (host.record.computerId != except) launch {
            try {
                tell(host.record.computerId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // It learns of it from the service, or from the next device that opens it.
            }
        }
    }

    private suspend fun tell(computerId: String) = coroutineScope {
        val channel = open(computerId, whole = true)
        val answered = CompletableDeferred<Unit>()
        val reading = launch {
            channel.receive { answered.complete(Unit) }
            answered.complete(Unit)
        }
        channel.send(
            buildJsonObject {
                put("id", "1")
                put("method", "trust.follow")
                putJsonObject("params") { putJsonArray("entries") { member.state.value.saved.entries.forEach { add(it) } } }
            }.toString(),
        )
        withTimeoutOrNull(10.seconds) { answered.await() }
        channel.close()
        reading.cancel()
    }
}
