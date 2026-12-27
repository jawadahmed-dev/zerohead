package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here

/** One request of an agent, with everything it would allow. */
@Composable
fun ApprovalScreen(here: Here, id: String) {
    val approval = rememberLive(here.computer, here.key("approval/$id"), { ApprovalChanges.one(it, id) }) { here.api.approvals.get(id) }
    var deciding by remember { mutableStateOf<Boolean?>(null) }
    var decided by remember { mutableStateOf<String?>(null) }
    Screen(here.onBack, "Back") {
        live(approval) { request ->
            val bot = here.all.nameOf(request.agentId)
            item {
                Say(request.title, kindLine(request, bot) + ".") {
                    decided?.let { Note(it) }
                }
            }
            item {
                Raised(Modifier.padding(top = 16.dp)) {
                    if (request.kind in ON_THE_WEB) Note("Answer this one in zerohead on your computer, or at connect.zerohead.app in the browser. This app does not show all of it.")
                    else {
                        ApprovalBody(request, bot, here.all.task(request.taskId), here.all.now, rememberExact(here, request))
                        when {
                            request.status != "pending" -> Note(if (request.status == "approved") "You approved this." else request.reason ?: "This was not approved.")
                            request.ask != null -> AskAnswers(here, request, bot) { decided = it }
                            else -> Actions {
                                MainButton("Approve") { deciding = true }
                                OutlineButton("Reject") { deciding = false }
                            }
                        }
                    }
                }
            }
        }
    }
    val request = approval.value
    if (request != null) deciding?.let { yes ->
        ApproveSheet(here, request, yes, { deciding = null }) {
            decided = it
            deciding = null
            approval.refresh()
        }
    }
}

/** The three answers to whether [bot] may ask another one. Each is sent once for a press. */
@Composable
fun AskAnswers(here: Here, approval: Approval, bot: String, onAnswered: (String) -> Unit) {
    val ask = approval.ask ?: return
    val work = rememberWork()
    fun answer(decision: String, words: String) = work.run {
        try {
            here.api.approvals.decideAsk(approval.id, decision)
            onAnswered(words)
        } finally {
            here.all.approvals.refresh()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Actions {
            MainButton("Allow once", enabled = !work.busy) { answer("once", "$bot may ask ${ask.botName} this once.") }
            if (ask.canAlways) OutlineButton("Always allow", enabled = !work.busy) { answer("always", "$bot may ask ${ask.botName} from now on.") }
            PlainButton("No", enabled = !work.busy) { answer("no", "$bot may not ask ${ask.botName} this.") }
        }
        Trouble(work.error)
    }
}
