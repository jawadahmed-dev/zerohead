package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.approvalKind
import app.zerohead.mobile.lib.requestLine
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.lib.trackerWriteLine
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.parts.Empty
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Sub
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
fun ApprovalsScreen(here: Here) {
    val all = rememberLive(here.computer, here.key("approvals/all"), ApprovalChanges::list) {
        here.api.approvals.list("all")
    }
    Screen(here.onBack) {
        item {
            Text("Approvals", style = Zh.type.cardTitle.copy(fontSize = 18.sp, lineHeight = 25.sp))
            Sub("Agents ask here before doing something you want to decide yourself.")
        }
        live(here.all.approvals, "Loading approvals…") { pending ->
            item { Label("Waiting for you · ${pending.size}") }
            if (pending.isEmpty()) item {
                Empty("Nothing is waiting for you", "When an agent asks for a decision, it shows up here and on this device if notifications are on.") {
                    TextLink("Notifications settings") { here.go(SettingsRoute("notifications")) }
                }
            }
            items(pending, key = { "pending/${it.id}" }) { ApprovalListCard(here, it) }
        }
        item { Label("Decided") }
        live(all, "Loading decisions…") { approvals ->
            val decided = approvals.filter { it.status != "pending" }
            if (decided.isEmpty()) item { Note("Nothing decided yet. Approvals you approve or reject are kept here.") }
            items(decided, key = { "decided/${it.id}" }) { ApprovalListCard(here, it) }
        }
    }
}

@Composable
private fun ApprovalListCard(here: Here, approval: Approval) {
    val bot = approvalActor(approval, here.all::nameOf)
    val task = here.all.task(approval.taskId)
    val kind = approvalKind(approval.kind)
    val tracker = trackerWrite(approval)
    val pending = approval.status == "pending"
    val meta = if (pending) "$kind · $bot asked ${agoWords(approval.createdAt, here.all.now)}" else {
        val outcome = if (approval.status == "approved") "Approved" else "Rejected"
        val who = actorWords(approval.decidedBy, here.all::nameOf)
        val whenWords = approval.decidedAt?.let { " ${agoWords(it, here.all.now)}" }.orEmpty()
        "$outcome by $who$whenWords · $bot · $kind"
    }
    var expanded by remember(approval.id) { mutableStateOf(false) }
    var answer by remember(approval.id) { mutableStateOf<String?>(null) }
    Raised(Modifier.padding(bottom = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Note(meta)
            Text(approval.title, Modifier.fillMaxWidth().press { here.go(ApprovalRoute(approval.id)) }.heightIn(min = 44.dp).wrapContentHeight(), Zh.type.strong)
            if (pending && approval.ask != null) {
                ApprovalBody(approval, bot, task, here.all.now, null)
                if (answer == null) AskAnswers(here, approval, bot) { answer = it; here.all.inbox.refresh() }
                answer?.let { Note(it) }
            }
            val detail = when {
                tracker != null -> trackerWriteLine(tracker)
                approval.kind == "automation_change" -> approval.details
                else -> requestLine(approval, bot, null)
            }
            if (detail.isNotBlank()) Note(detail)
            if (tracker != null) {
                PlainButton(if (expanded) "Hide details" else "Details") { expanded = !expanded }
                if (expanded) ApprovalBody(approval, bot, task, here.all.now, null)
            }
            if (!pending) approval.reason?.takeIf(String::isNotBlank)?.let { Note("Reason: $it") }
            val taskId = tracker?.taskId ?: approval.taskId
            taskId?.let { TextLink(task?.let(::taskLabel) ?: "Task ${it.take(8)}") { here.go(TaskRoute(it)) } }
        }
    }
}
