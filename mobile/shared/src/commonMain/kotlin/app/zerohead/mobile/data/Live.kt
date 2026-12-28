package app.zerohead.mobile.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlin.time.Duration

/** Something read from the computer and kept current while it is on the screen. */
@Stable
class Live<T : Any> internal constructor(initial: T?) {
    var value by mutableStateOf(initial)
        internal set

    /** Why it could not be read, in words. What was there before stays in [value]. */
    var error by mutableStateOf<String?>(null)
        internal set

    /** The computer's word for [error], such as `not_found`. */
    internal var code by mutableStateOf<String?>(null)

    internal val again = Channel<Unit>(Channel.CONFLATED)

    /** There is an answer, or there will be none for now. */
    val settled: Boolean get() = value != null || error != null

    fun refresh() {
        again.trySend(Unit)
    }
}

/**
 * Reads [load] now, after every reconnect, and shortly after an event that [on] says changes it.
 * [key] names it: the same key later starts with what was read last, so it holds the company and
 * the ID it is about (`here.key("task/$id")`). With [ask] off nothing is asked. [every] is for what
 * no event tells.
 */
@Composable
fun <T : Any> rememberLive(
    computer: Computer,
    key: String,
    on: (ServerEvent) -> Boolean,
    ask: Boolean = true,
    every: Duration? = null,
    load: suspend () -> T,
): Live<T> {
    @Suppress("UNCHECKED_CAST")
    val live = remember(computer, key) { Live(computer.kept[key] as T?) }
    val currentLoad by rememberUpdatedState(load)
    val currentOn by rememberUpdatedState(on)
    if (ask) LaunchedEffect(live) {
        launch { computer.rpc.events.collect { if (currentOn(it)) live.refresh() } }
        launch { computer.rpc.state.collect { if (it is ConnectionState.Connected) live.refresh() } }
        if (every != null) {
            launch {
                while (true) {
                    delay(every)
                    if (computer.rpc.state.value is ConnectionState.Connected) live.refresh()
                }
            }
        }
        for (request in live.again) {
            try {
                val value = currentLoad()
                live.value = value
                live.error = null
                live.code = null
                computer.kept[key] = value
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                live.code = (error as? ApiError)?.code
                // What was deleted is not shown as if it were only out of date.
                if (live.code == "not_found") {
                    live.value = null
                    computer.kept.remove(key)
                }
                live.error = error.words()
            }
            // Several events for one change become one more request.
            delay(300)
        }
    }
    return live
}

/** An error as a sentence for the owner, in the words of `web/src/lib/errors.ts`. */
fun Throwable.words(fallback: String = "Something went wrong. Try again."): String {
    val detail = message?.trim().orEmpty()
    return when (this) {
        is ApiError -> when (code) {
            "forbidden" -> if (detail.isEmpty()) "You do not have permission to perform this action." else "Action not allowed: $detail"
            "budget_exceeded" -> if (detail.isEmpty()) "Budget limit reached. Increase the budget before continuing." else "Budget limit reached: $detail"
            "not_found" -> detail.ifEmpty { "The requested item could not be found." }
            "conflict" -> detail.ifEmpty { "This item changed or is in a conflicting state. Refresh and try again." }
            "invalid" -> detail.ifEmpty { "Please check your input and try again." }
            else -> detail.ifEmpty { fallback }
        }
        is SerializationException, is NoSuchElementException -> "The computer sent something this app does not understand. Update the app."
        else -> detail.ifEmpty { fallback }
    }
}
