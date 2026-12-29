package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.words
import app.zerohead.mobile.lib.TOOL_ACTION
import app.zerohead.mobile.lib.decidedWords
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.SheetTone
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.shell.Here

private const val MAX_REASON = 2000

/** Why a decision was not saved. A conflict means that another device was first. */
private fun Throwable.decideWords(tracker: Boolean): String = when ((this as? ApiError)?.code) {
    "conflict" if message.orEmpty().contains("tracker write failed or is no longer applicable", ignoreCase = true) ->
        "Your approval was recorded, but the update could not be sent to the tracker. The task and Settings → Project trackers say why."
    "conflict" if tracker -> "This tracker update was already decided, maybe from another device. The task says what became of it."
    "conflict" -> "This approval was already decided, maybe from another device. Nothing was changed."
    "not_found" -> "This approval no longer exists. Nothing was changed."
    null -> words()
    else -> "The server refused the decision: ${message.orEmpty()}"
}

/**
 * The app's one confirmation for a request: all of it, and the only place it is decided. It opens at
 * the answer the owner pressed. A question whether one bot may ask another is not for this.
 */
@Composable
fun ApproveSheet(here: Here, approval: Approval, approve: Boolean = true, onClose: () -> Unit, onDecided: (String) -> Unit) {
    val bot = approvalActor(approval, here.all::nameOf)
    val tracker = trackerWrite(approval)
    val exact = rememberExact(here, approval)
    var yes by remember { mutableStateOf<Boolean?>(approve) }
    var reason by remember { mutableStateOf("") }
    val work = rememberWork { it.decideWords(approval.kind == "tracker_write") }
    // What would be sent has to be on the screen first.
    val unread = !canApprove(approval, exact)
    val deletes = approval.delete != null
    fun decide(choice: Boolean) = work.run {
        if (approval.status != "pending" || choice && unread) return@run
        val why = reason.trim().ifEmpty { null }
        try {
            onDecided(decidedWords(choice, here.api.approvals.decide(approval.id, choice, why), bot, why != null))
        } finally {
            here.all.approvals.refresh()
        }
    }
    Sheet(
        approval.title.trim().ifEmpty { "Approve this request?" }, onClose, kindLine(approval, bot), if (deletes) SheetTone.CALM else SheetTone.NORMAL,
        busy = work.busy, error = work.error,
        out = { PlainButton("Not now", enabled = !work.busy, onClick = onClose) },
        more = yes?.let { { PlainButton("Back", enabled = !work.busy) { yes = null } } },
        main = {
            when (yes) {
                null -> {
                    OutlineButton("Reject") { yes = false }
                    if (deletes) OutlineButton("Approve", enabled = !unread) { yes = true } else MainButton("Approve", enabled = !unread) { yes = true }
                }
                true -> {
                    val label = if (work.busy) "Saving…" else "Confirm approval"
                    if (deletes) OutlineButton(label, enabled = !work.busy && !unread) { decide(true) }
                    else MainButton(label, enabled = !work.busy && !unread) { decide(true) }
                }
                false -> OutlineButton(if (work.busy) "Saving…" else "Confirm rejection", enabled = !work.busy) { decide(false) }
            }
        },
    ) {
        ApprovalBody(here, approval, bot, exact)
        TextLink("Open the approval", Modifier.padding(top = 8.dp)) {
            onClose()
            here.go(ApprovalRoute(approval.id))
        }
        Field("Reason (optional)", hint = if (tracker != null) "Saved in the approval record for your audit trail." else "$bot is shown this the next time it runs.") {
            Input(reason, { reason = it.take(MAX_REASON) }, "Reason (optional)", enabled = !work.busy, rows = 3)
        }
        DictateButton(here, enabled = !work.busy) { reason = (reason + it).take(MAX_REASON) }
        yes?.let {
            val question = if (approval.kind == "tracker_write") {
                val target = tracker?.let { "${trackerProvider(it.kind)} (${it.externalKey})" } ?: "the external tracker"
                if (it) "Approve this request? Zerohead will send this update to $target." else "Reject this request? Nothing will be sent to $target."
            } else if (approval.external?.connectorId == TOOL_ACTION) {
                if (it) "Allow this, once? $bot waits for your answer and goes on with it." else "Say no to this? $bot goes on without it."
            } else "${if (it) "Approve" else "Reject"} this request? $bot will be woken once and told your decision."
            TicketText(question)
        }
    }
}
