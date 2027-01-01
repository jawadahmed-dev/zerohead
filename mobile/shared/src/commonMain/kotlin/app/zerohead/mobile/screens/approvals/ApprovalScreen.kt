package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.PaneHead
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.approvalActor
import app.zerohead.mobile.lib.decisionPage
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** One request of an agent, with everything it would allow. */
@Composable
fun ApprovalScreen(here: Here, id: String) {
    val approval = rememberLive(here.computer, here.key("approval/$id"), { ApprovalChanges.one(it, id) }) { here.api.approvals.get(id) }
    var deciding by remember { mutableStateOf<Boolean?>(null) }
    var decided by remember { mutableStateOf<String?>(null) }
    val back = here.onBack
    val desk = Zh.desk
    Screen(if (desk) null else back, "Back") {
        if (desk) item("head") {
            val request = approval.value
            val bot = request?.let { approvalActor(it, here.all::nameOf) }.orEmpty()
            val open = request?.status == "pending" && decided == null
            PaneHead(
                request?.title.orEmpty(), back, sub = request?.let { AnnotatedString(decided ?: (kindLine(it, bot) + ".")) },
                leading = request?.agentId?.takeIf(String::isNotBlank)?.let { who -> { PathFace(who, bot, open) } },
            )
        }
        live(approval, "Loading…", "request") { request ->
            val bot = approvalActor(request, here.all::nameOf)
            val task = here.all.task(request.taskId)
            if (!desk) item {
                AskerFace(request.agentId, bot, request.status == "pending" && decided == null)
                Say(request.title, kindLine(request, bot) + ".") {
                    decided?.let { Note(it) }
                }
            }
            item {
                Plate(raised = request.status == "pending" && decided == null) {
                    val exact = rememberExact(here, request)
                    ApprovalBody(here, request, bot, exact)
                    request.agentId.takeIf(String::isNotBlank)?.let { asker -> TextLink("Open $bot") { here.go(AgentRoute(asker)) } }
                    request.taskId?.let { taskId ->
                        TextLink(task?.let(::taskLabel) ?: "Task ${taskId.take(8)}") { here.go(TaskRoute(taskId)) }
                    }
                    request.runId?.takeIf { it.isNotBlank() && request.kind != "tracker_write" }?.let { run ->
                        TextLink("The run that asked") { here.go(RunRoute(run)) }
                    }
                    when {
                        request.status != "pending" -> {
                            Label("The decision")
                            Facts(listOf(
                                Fact("Decided by", actorWords(request.decidedBy, here.all::nameOf)),
                                Fact("When", request.decidedAt?.let { agoWords(it, here.all.now) } ?: "—"),
                                Fact("Reason", request.reason ?: "No reason given.", long = true),
                            ))
                            if (Zh.desk) decisionPage(id, here.all.pages.value.orEmpty().map { it.path })?.let { page ->
                                TextLink("Decision page in company memory") { here.go(MemoryPageRoute(page)) }
                            }
                        }
                        decided != null -> Unit
                        request.ask != null -> AskAnswers(here, request, bot) {
                            decided = it
                            approval.refresh()
                        }
                        else -> Actions {
                            if (canApprove(request, exact)) MainButton("Approve") { deciding = true }
                            OutlineButton("Reject") { deciding = false }
                        }
                    }
                }
            }
        }
    }
    val request = approval.value
    if (request?.status == "pending") deciding?.let { yes ->
        ApproveSheet(here, request, yes, { deciding = null }) {
            decided = it
            deciding = null
            approval.refresh()
        }
    }
}

/** What waits lies over the page, and what is decided is a part of it. */
@Composable
private fun Plate(raised: Boolean, content: @Composable ColumnScope.() -> Unit) = when {
    raised -> Column(Modifier.padding(top = 18.dp).needs().padding(if (Zh.desk) 18.dp else 16.dp), Arrangement.spacedBy(10.dp), content = content)
    else -> Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), content = content)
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
