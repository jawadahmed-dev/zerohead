package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.OutPorts
import app.zerohead.mobile.desktop.OutState
import app.zerohead.mobile.desktop.Outbox
import app.zerohead.mobile.desktop.Outgoing
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** One open computer, as the outbox needs it. A message says itself which company it is for. */
private class OverRpc(private val computer: Computer) : OutPorts {
    override val connected get() = computer.rpc.state.value is ConnectionState.Connected

    override suspend fun send(message: Outgoing, uploads: List<String>) =
        computer.company(message.company).chats.send(message.task, message.generation, message.key, message.body, message.quote?.seq, uploads)

    override suspend fun stage(message: Outgoing, file: PhoneFile, progress: (Int) -> Unit) = ChatMediaApi(computer.company(message.company)).stage(file, progress = progress)

    override suspend fun unstage(message: Outgoing, upload: String) = ChatMediaApi(computer.company(message.company)).abortAttachment(upload)
}

/** The messages on their way to this computer. Null on a phone, which waits for each one. */
@Composable
internal fun rememberOutbox(here: Here): Outbox? = LocalDesk.current?.outbox(here.phone.stage.computer.id)

/** Keeps the outbox going while any screen of the computer is open, and not only the chat. */
@Composable
internal fun KeepSending(here: Here) {
    val outbox = rememberOutbox(here) ?: return
    LaunchedEffect(outbox, here.computer) {
        outbox.use(OverRpc(here.computer))
        here.computer.rpc.state.map { it is ConnectionState.Connected }.distinctUntilChanged().collect { if (it) outbox.resume() }
    }
}

/** A message of the owner before it is among the others, with what became of it. */
@Composable
internal fun SentMessage(message: Outgoing, percent: Int?, onCancel: () -> Unit, onAgain: () -> Unit, onEdit: () -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.End) {
        ChatBubble(owner = true) {
            message.quote?.let { Text("Reply to “${it.text}”", style = Zh.type.small, color = Zh.colors.textSecondary) }
            if (message.body.isNotBlank()) SelectionContainer { Text(message.body) }
            if (message.files.isNotEmpty()) Note(message.files.joinToString(", ") { it.name })
            Row(Modifier.align(Alignment.End), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Text(
                    when (message.state) {
                        OutState.SENDING -> if (percent != null) "Sending $percent%" else "Sending"
                        OutState.OFFLINE -> "Waiting for the connection"
                        OutState.FAILED -> "Not sent"
                        OutState.SENT -> "Sent"
                    },
                    style = Zh.type.small,
                )
                if (message.state == OutState.SENDING && percent != null) PlainButton("Cancel", onClick = onCancel)
            }
        }
        if (message.state == OutState.FAILED) {
            Note(message.error ?: "It could not be sent.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Zh.colors.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainButton("Send again", onClick = onAgain)
                PlainButton("Edit", onClick = onEdit)
            }
        }
    }
