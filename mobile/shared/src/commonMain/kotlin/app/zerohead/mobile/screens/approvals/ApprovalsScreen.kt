package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Act
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.Room
import app.zerohead.mobile.desktop.TwoParts
import app.zerohead.mobile.desktop.idOf
import app.zerohead.mobile.desktop.standsBeside
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.approvalKind
import app.zerohead.mobile.lib.decisionPage
import app.zerohead.mobile.lib.requestLine
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.lib.trackerWriteLine
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.parts.Empty
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Top
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
fun ApprovalsScreen(here: Here) = Room { ApprovalList(here, it) }

@Composable
private fun ApprovalList(here: Here, width: Dp) {
    val desk = Zh.desk
    val beside = here.standsBeside()
    val opened = beside.idOf<ApprovalRoute> { it.id }
    val all = rememberLive(here.computer, here.key("approvals/all"), ApprovalChanges::list) {
        here.api.approvals.all()
    }
    val waiting = here.all.approvals
    if (desk && beside == null && width >= 900.dp) return Screen(here.onBack, wide = Wide.LIST) {
        item { Top("Approvals", ABOUT) {} }
        item {
            TwoParts(one = {
                Loaded(waiting, "Loading approvals…") { pending ->
                    Label("Waiting for you · ${pending.size}")
                    if (pending.isEmpty()) NothingWaits(here)
                    for (approval in pending) key(approval.id) { ApprovalListCard(here, approval) }
                }
            }) {
                Label("Decided")
                Loaded(all, "Loading decisions…") { approvals ->
                    val decided = approvals.filter { it.status != "pending" }
                    if (decided.isEmpty()) Note(NONE_DECIDED)
                    for (approval in decided) key(approval.id) { ApprovalLine(here, approval, false, alone = true) }
                }
            }
        }
    }
    Screen(here.onBack) {
        if (desk) {
            item { if (beside == null) Top("Approvals", ABOUT) {} else Text("Approvals", Modifier.semantics { heading() }, Zh.type.label) }
            live(waiting, "Loading approvals…") { pending ->
                item { Label("Waiting for you · ${pending.size}") }
                if (pending.isEmpty()) item { if (beside == null) NothingWaits(here) else Note("Nothing is waiting for you") }
                items(pending, key = { "pending/${it.id}" }) {
                    if (beside == null) ApprovalListCard(here, it) else ApprovalLine(here, it, opened == it.id, alone = false)
                }
            }
            item { Label("Decided") }
            live(all, "Loading decisions…") { approvals ->
                val decided = approvals.filter { it.status != "pending" }
                if (decided.isEmpty()) item { Note(NONE_DECIDED) }
                items(decided, key = { "decided/${it.id}" }) { ApprovalLine(here, it, opened == it.id, alone = beside == null) }
            }
            return@Screen
        }
        item {
            Say("Approvals", ABOUT, Modifier.padding(bottom = 18.dp))
        }
        live(waiting, "Loading approvals…") { pending ->
            item("waiting") { PathName(if (pending.isEmpty()) "Nothing is waiting for you" else "Waiting for you", pending.size, first = true) }
            if (pending.isEmpty()) item("none") {
                PathStep {
                    Note("When an agent asks for a decision, it shows up here and on this device if notifications are on.")
                    TextLink("Notifications settings") { here.go(SettingsRoute("notifications")) }
                }
            }
            itemsIndexed(pending, key = { _, one -> "pending/${one.id}" }) { at, one ->
                PathStep(at, node = { PathFace(one.agentId.ifBlank { null }, approvalActor(one, here.all::nameOf), true) }) { ApprovalListCard(here, one) }
            }
        }
        item("decided") { PathName("Decided") }
        live(all, "Loading decisions…") { approvals ->
            val decided = approvals.filter { it.status != "pending" }
            if (decided.isEmpty()) item("decided/none") { PathStep(last = true) { Note(NONE_DECIDED, Modifier.padding(top = 2.dp)) } }
            itemsIndexed(decided, key = { _, one -> "decided/${one.id}" }) { at, one ->
                PathStep(at, last = at == decided.lastIndex, node = { PathFace(one.agentId.ifBlank { null }, approvalActor(one, here.all::nameOf), false) }) { ApprovalListCard(here, one) }
            }
        }
    }
}

private const val ABOUT = "Agents ask here before doing something you want to decide yourself."
private const val NONE_DECIDED = "Nothing decided yet. Approvals you approve or reject are kept here."

@Composable
private fun NothingWaits(here: Here) =
    Empty("Nothing is waiting for you", "When an agent asks for a decision, it shows up here and on this device if notifications are on.") {
        TextLink("Notifications settings") { here.go(SettingsRoute("notifications")) }
    }

/** What a request came to, or that it waits: over its title. */
private fun standing(here: Here, approval: Approval, bot: String): String {
    val kind = approvalKind(approval.kind)
    if (approval.status == "pending") return "$kind · $bot asked ${agoWords(approval.createdAt, here.all.now)}"
    val outcome = if (approval.status == "approved") "Approved" else "Rejected"
    val who = actorWords(approval.decidedBy, here.all::nameOf)
    val whenWords = approval.decidedAt?.let { " ${agoWords(it, here.all.now)}" }.orEmpty()
    return "$outcome by $who$whenWords · $bot · $kind"
}

/** In a window: one line of a list, which opens the request beside it. */
@Composable
private fun ApprovalLine(here: Here, approval: Approval, on: Boolean, alone: Boolean) {
    val bot = approvalActor(approval, here.all::nameOf)
    val pending = approval.status == "pending"
    val words = standing(here, approval, bot)
    val first = words.substringBefore(" · ").takeIf { pending } ?: words.substringBefore(" by ")
    val ink = if (pending) Zh.colors.light else Zh.colors.textSecondary
    val taskId = trackerWrite(approval)?.taskId ?: approval.taskId
    val page = if (pending) null else decisionPage(approval.id, here.all.pages.value.orEmpty().map { it.path })
    DeskRow(
        AnnotatedString(approval.title), { here.go(ApprovalRoute(approval.id)) },
        over = rich { colored(first, ink); append(words.removePrefix(first)) },
        note = if (pending) null else approval.reason?.takeIf(String::isNotBlank)?.let { "Reason: $it" },
        acts = listOfNotNull(
            taskId?.let { Act("Open the task", Lucide.ListChecks) { here.go(TaskRoute(it)) } },
            page?.let { Act("Open the decision in memory", Lucide.FileText) { here.go(MemoryPageRoute(it)) } },
        ),
        on = on, alone = alone, leading = { AgentFace(approval.agentId.ifBlank { null }, bot, size = 30.dp) },
    )
}

@Composable
private fun ApprovalListCard(here: Here, approval: Approval) {
    val bot = approvalActor(approval, here.all::nameOf)
    val task = here.all.task(approval.taskId)
    val tracker = trackerWrite(approval)
    val pending = approval.status == "pending"
    val meta = standing(here, approval, bot)
    var expanded by remember(approval.id) { mutableStateOf(false) }
    var answer by remember(approval.id) { mutableStateOf<String?>(null) }
    val card: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { content ->
        if (Zh.desk) Raised(Modifier.padding(bottom = 8.dp), content)
        else Column(if (pending) Modifier.padding(bottom = 16.dp).needs().padding(14.dp) else Modifier.padding(start = 2.dp, top = 6.dp, bottom = 10.dp), content = content)
    }
    card {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Note(meta)
            Text(approval.title, Modifier.fillMaxWidth().press { here.go(ApprovalRoute(approval.id)) }.heightIn(min = Finger).wrapContentHeight(), if (!Zh.desk && pending) Zh.type.slip else Zh.type.strong)
            if (pending && approval.ask != null) {
                ApprovalBody(here, approval, bot, null)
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
                if (expanded) ApprovalBody(here, approval, bot, null)
            }
            if (!pending) approval.reason?.takeIf(String::isNotBlank)?.let { Note("Reason: $it") }
            val taskId = tracker?.taskId ?: approval.taskId
            taskId?.let { TextLink(task?.let(::taskLabel) ?: "Task ${it.take(8)}") { here.go(TaskRoute(it)) } }
        }
    }
}
