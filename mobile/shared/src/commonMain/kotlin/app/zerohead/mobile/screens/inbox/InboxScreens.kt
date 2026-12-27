package app.zerohead.mobile.screens.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.lib.inboxNote
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.model.toRead
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.CancellationException

@Composable
fun InboxScreen(here: Here) = Screen {
    live(here.all.inbox) { inbox ->
        val needs = inbox.items.filter { it.needsYou }
        val toRead = inbox.items.filter { it.toRead }
        val earlier = inbox.items.filter { !it.needsYou && !it.toRead }
        item {
            Say(
                "Inbox",
                listOfNotNull(
                    "${needs.size} ${if (needs.size == 1) "needs" else "need"} you".takeIf { needs.isNotEmpty() },
                    "${toRead.size} to read".takeIf { toRead.isNotEmpty() },
                ).joinToString(", ").ifEmpty { "You are all caught up" } + ".",
            )
        }
        for ((name, items) in listOf("Needs you" to needs, "To read" to toRead, "Earlier" to earlier)) {
            if (items.isEmpty()) continue
            item(key = name) { Label(name) }
            items(items, { it.id }) { InboxRow(here, it) }
        }
    }
}

@Composable
fun InboxRow(here: Here, item: InboxItem) = ListRow(
    item.title, inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now),
    onClick = { here.go(item.approvalId?.takeIf { item.needsYou }?.let(::ApprovalRoute) ?: ItemRoute(item.id)) },
    leading = if (item.needsYou) ({ Dot(Tone.YOU) }) else null,
)

private val ANSWERED = setOf("question", "action_needed", "decision", "approval", "run_limit", "team_task", "skill_proposal", "bot_file")

/** One Inbox item, with the answer it takes. */
@Composable
fun ItemScreen(here: Here, id: String) {
    val inbox = here.all.inbox
    val item = inbox.value?.items?.firstOrNull { it.id == id }
    val work = rememberWork()
    var answer by rememberSaveable { mutableStateOf("") }
    var choice by rememberSaveable { mutableStateOf<String?>(null) }

    // Opening something that is only to read is reading it.
    LaunchedEffect(item?.id, item?.toRead) {
        if (item?.toRead == true) {
            try {
                here.api.inbox.markRead(item.id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // It stays unread, which is true as far as the computer knows.
            }
        }
    }

    suspend fun send(item: InboxItem, choice: String?, body: String?) {
        here.api.inbox.answer(item.id, choice, body)
        inbox.refresh()
        here.back()
    }

    Screen(here.onBack) {
        if (item == null) {
            live(inbox) { item { Note("This is not in the Inbox any more.") } }
            return@Screen
        }
        item { Say(item.title, inboxNote(item, item.agentId?.let(here.all::nameOf), here.all.now)) }
        item {
            Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(14.dp)) {
                if (item.body.isNotBlank() && item.body != item.title) MarkdownText(item.body)
                val busy = work.busy
                when {
                    !item.needsYou -> if (item.doneAt != null && item.kind in ANSWERED) Note("This is settled.")
                    item.kind == "decision" -> for (option in item.options) OutlineButton(option, Modifier.fillMaxWidth(), !busy) { choice = option }
                    item.kind == "question" || item.kind == "action_needed" -> {
                        Input(answer, { answer = it }, "Your answer", placeholder = "Your answer", enabled = !busy, rows = 3)
                        MainButton("Send", Modifier.fillMaxWidth(), answer.isNotBlank() && !busy) { work.run { send(item, null, answer.trim()) } }
                    }
                    item.kind == "run_limit" && item.rootId != null && item.rootRevision != null -> {
                        Note("Continue lets it go on for a few more runs. Each run uses your subscription or budget.")
                        MainButton("Continue", Modifier.fillMaxWidth(), !busy) {
                            work.run {
                                here.api.inbox.continueRuns(item.rootId, item.rootRevision)
                                inbox.refresh()
                                here.back()
                            }
                        }
                    }
                    else -> Note("Answer this one in zerohead on your computer. This app does not show all of it yet.")
                }
                Trouble(work.error)
                item.taskId?.let { task -> OutlineButton("Look at the work", Modifier.fillMaxWidth()) { here.go(TaskRoute(task)) } }
            }
        }
    }

    val picked = choice
    if (item != null && picked != null) {
        ConfirmSheet("Answer “$picked”?", item.title, "Answer", { choice = null }) {
            send(item, picked, null)
            choice = null
        }
    }
}
