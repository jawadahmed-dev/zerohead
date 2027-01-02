package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.lib.ChatLiveText
import app.zerohead.mobile.model.BotLivePart
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

@Composable
internal fun ChatPresence(here: Here, task: String, visible: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(here.computer, here.company.id, task, visible, lifecycle) {
        if (!visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            here.computer.rpc.state.map { it is ConnectionState.Connected }.distinctUntilChanged().collectLatest { connected ->
                if (!connected) return@collectLatest
                val api = here.api.chats
                val claim = api.claimLooking()
                try {
                    while (api.ownPresence(claim)) {
                        bestEffort { withTimeoutOrNull(5_000) { api.looking(task) } }
                        delay(25_000)
                    }
                } finally {
                    if (api.ownPresence(claim) && here.computer.rpc.state.value is ConnectionState.Connected) {
                        withContext(NonCancellable) {
                            bestEffort { withTimeoutOrNull(2_000) { if (api.ownPresence(claim)) api.looking() } }
                        }
                    }
                }
            }
        }
    }
}

/** Only this row observes the streamed text. Headers, message rows and the composer don't read it. */
@Composable
internal fun ChatLiveWords(here: Here, task: String, generation: Long, run: String?, finished: Set<String>) {
    var previous by remember(here.computer, here.company.id, task, generation) { mutableStateOf<String?>(null) }
    var words by remember(here.computer, here.company.id, task, generation) { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(here.computer, here.company.id, task, generation, run, lifecycle) {
        if (run == null) {
            delay(5_000)
            words = ""
            previous = null
        } else {
            previous = run
            words = ""
            val buffer = ChatLiveText()
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                here.computer.rpc.state.map { it is ConnectionState.Connected }.distinctUntilChanged().collectLatest { connected ->
                    if (connected) stream(here, task, run, buffer) { words = it }
                }
            }
        }
    }
    if (words.isNotEmpty() && previous !in finished && (run == null || run == previous)) {
        Column { ChatBubble(owner = false) { MarkdownText(words, chat = true) } }
    }
}

private suspend fun stream(here: Here, task: String, run: String, buffer: ChatLiveText, draw: (String) -> Unit) = coroutineScope {
    val deltas = Channel<BotLivePart>(capacity = 256, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val changed = Channel<Unit>(Channel.CONFLATED)
    launch(start = CoroutineStart.UNDISPATCHED) {
        here.computer.rpc.events.collect { event ->
            if (event.name != "bot_chat.delta" || event.companyId != here.company.id) return@collect
            fun word(name: String) = (event.data[name] as? JsonPrimitive)?.content
            if (word("task_id") != task || word("run_id") != run) return@collect
            val seq = (event.data["seq"] as? JsonPrimitive)?.longOrNull ?: return@collect
            val text = word("text") ?: return@collect
            deltas.trySend(BotLivePart(text, seq, false))
        }
    }
    launch {
        for (update in changed) {
            val text = buffer.text
            draw(text)
            delay((90L + text.length / 80).coerceAtMost(600))
        }
    }
    suspend fun catchUp(target: Long = 0) = bestEffort {
        var retried = false
        while (true) {
            val before = buffer.offset
            val part = here.api.chats.live(task, run, before)
            if (!buffer.append(part) || buffer.offset == before) {
                // One more read covers a delta that passed the first read in flight.
                if (target <= before || retried) break
                retried = true
                continue
            }
            retried = false
            changed.trySend(Unit)
            if (!part.more && buffer.offset >= target) break
        }
    }
    catchUp()
    for (delta in deltas) {
        val before = buffer.offset
        if (!buffer.append(delta)) {
            catchUp(delta.seq)
            buffer.append(delta)
        }
        if (buffer.offset > before) changed.trySend(Unit)
    }
}

private suspend inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The finished entry or a reconnect reconciles the display.
    }
}
