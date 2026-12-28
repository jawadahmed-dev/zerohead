package app.zerohead.mobile.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import app.zerohead.mobile.data.rememberUiBlocks
import app.zerohead.mobile.lib.Need
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.asSentence
import app.zerohead.mobile.lib.authorName
import app.zerohead.mobile.lib.cleanInboxWords
import app.zerohead.mobile.lib.errorFirst
import app.zerohead.mobile.lib.heldTriggerSentence
import app.zerohead.mobile.lib.inboxPreview
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.proposalTitle
import app.zerohead.mobile.lib.questionWords
import app.zerohead.mobile.lib.requestLine
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.teamPeople
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.lib.untilDecided
import app.zerohead.mobile.lib.utcDay
import app.zerohead.mobile.lib.utcMonthStart
import app.zerohead.mobile.lib.waitingWords
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.SpendFault
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.bold
import app.zerohead.mobile.parts.colored
import app.zerohead.mobile.parts.rich
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.inbox.InboxAnswer
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.memory.MemoryProposalsRoute
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** What a card on Home opens in place. */
internal sealed interface HomeSheet {
    data class Approve(val approval: Approval) : HomeSheet
    data class Acknowledge(val fault: SpendFault) : HomeSheet

    /** [scope] is `company`, `team` or `agent`, with the [id] of the latter two. */
    data class RaiseBudget(val scope: String, val id: String?, val name: String, val budget: Budget?) : HomeSheet
}

/** One thing that needs the owner: what, why, and the button for it. The [first] has the main one. */
@Composable
internal fun NeedCard(here: Here, need: Need, first: Boolean, open: (HomeSheet) -> Unit) {
    val all = here.all
    val now = all.now
    val budgets = all.budgets.value?.budgets.orEmpty()
    val blocks = rememberUiBlocks(here, ask = need is Need.Asked)

    @Composable
    fun card(say: AnnotatedString, meta: String, action: String, more: (@Composable () -> Unit)? = null, onClick: () -> Unit) =
        Slip(say, AnnotatedString(meta), first, action, more, onClick = onClick)

    when (need) {
        is Need.Fault -> card(
            AnnotatedString("Spend could not be recorded."), "No run starts until you acknowledge it. The missing spend is not reconstructed.", "Acknowledge",
        ) { open(HomeSheet.Acknowledge(need.fault)) }

        is Need.CompanyBudget -> card(
            AnnotatedString("Raise the monthly budget to start again."), "Or wait: it resets on ${utcDay(utcMonthStart(now, 1))}.", "Raise budget",
        ) { open(HomeSheet.RaiseBudget("company", null, "the whole company", budgets.firstOrNull { it.scope == "company" })) }

        is Need.ToolNotConnected -> card(
            rich { bold(need.tool.label); append(" is not connected.") },
            waitingWords(need.tool.label, need.agents, need.runs) + if (need.tool.state == "not_installed") " Install it first, then connect it." else "",
            "Open Agent tools",
        ) { here.go(AgentToolsRoute) }

        is Need.OpenRouterKey -> card(rich { bold("OpenRouter key is not set") }, waitingWords("OpenRouter", need.agents, need.runs, "add a key"), "Add key") {
            here.go(SettingsRoute("tools"))
        }

        is Need.ToApprove -> ApprovalCard(here, need.approval, first, open)

        is Need.Asked -> {
            val item = need.item
            val bot = item.agentId?.let(all::nameOf) ?: "zerohead"
            val names = all.agentList.associate { it.id to it.name }
            val title = cleanInboxWords(item.title, names, fallback = true)
            val body = cleanInboxWords(item.body, names).takeIf { it != title }.orEmpty()
            var answering by rememberSaveable(item.id) { mutableStateOf(first) }
            val look = {
                val chat = all.chatOf(item.taskId)
                if (chat != null) here.openChat(item.taskId!!, chat.name) else here.go(item.taskId?.takeIf { all.task(it) != null }?.let(::TaskRoute) ?: ItemRoute(item.id))
            }
            SlipWords(AnnotatedString(title), AnnotatedString((if (item.kind == "time_limit") "$bot ran out of time." else "$bot asks this.") + if (first || body.isEmpty()) "" else " ${inboxPreview(body, title, true).text}")) {
                if (first && body.isNotEmpty()) MarkdownText(body)
                // A decision with several fields has its own controls in the Inbox.
                if (blocks.value.orEmpty().any { it.inboxItemId == item.id && it.kind == "decision_card" && it.status == "active" }) {
                    OutlineButton("Decide") { here.go(ItemRoute(item.id)) }
                } else {
                    if (answering || item.kind == "decision" || item.kind == "run_limit" || item.kind == "time_limit") InboxAnswer(here, item)
                    Actions {
                        if (!answering && (item.kind == "question" || item.kind == "action_needed")) OutlineButton("Answer") { answering = true }
                        PlainButton("Look first", onClick = look)
                    }
                }
            }
        }

        is Need.PickAgent -> card(
            rich { append("Pick an agent in "); bold(need.team.name); append(".") },
            "${taskLabel(need.task)} was given to the team, and nobody above it can pick who does it.", "Pick an agent",
        ) { here.go(TaskRoute(need.task.id)) }

        is Need.ComposioExpired -> card(
            rich { bold(need.connector.name); append(" needs you to sign in again.") }, "Calls to this app fail until you reconnect your account.", "Reconnect",
        ) { here.go(ConnectorRoute(need.connector.id)) }

        is Need.AppSignedOut -> card(
            rich { bold(need.connector.name); append(" needs you to sign in again.") }, "Your bots cannot use it until you do.", "Sign in",
        ) { here.go(ConnectorRoute(need.connector.id)) }

        is Need.TriggerHeld -> card(
            AnnotatedString(heldTriggerSentence(need.trigger, need.app)),
            if (need.trigger.resume == "owner") "It keeps recording events and creates no task until you let it."
            else "It keeps recording events and creates tasks again when the hour or day turns.",
            "Look",
        ) { here.go(ConnectorRoute(need.trigger.connectorId)) }

        is Need.HeldTeam -> {
            val spent = teamPeople(need.team.id, all.agentList, all.teams.value.orEmpty()).sumOf { all.spentBy(it.id) ?: 0 }
            val name = need.team.name
            card(
                rich { bold(name); append(" has used up its budget, and its agents are held.") },
                "${money(spent)} of ${money(need.budget.limitE7)} this month. No new run starts for them until you raise $name's budget or the month ends.",
                "Raise $name’s budget",
            ) { open(HomeSheet.RaiseBudget("team", need.team.id, name, need.budget)) }
        }

        is Need.HeldAgent -> {
            val budget = budgets.firstOrNull { it.scope == "agent" && it.agentId == need.agent.id }
            val spent = all.spentBy(need.agent.id)
            card(
                rich { bold(need.agent.name); append(" has used up its budget and is held.") },
                (if (budget != null && spent != null) "${money(spent)} of ${money(budget.limitE7)} this month. " else "") +
                    "No new run starts for it until you raise its budget or the month ends.",
                "Raise budget",
            ) { open(HomeSheet.RaiseBudget("agent", need.agent.id, need.agent.name, budget)) }
        }

        is Need.AgentFiles -> card(
            rich { bold(need.agent.name); append(questionWords(need.questions)) }, untilDecided(need.agent.name, need.questions), "Look at it",
        ) { here.go(AgentRoute(need.agent.id)) }

        is Need.Proposal -> {
            val owner = all.proposalAgent(need.proposal.id)
            card(
                rich { bold(authorName(need.proposal.author, all.agentList)); append(" wrote a memory page, ${proposalTitle(need.proposal)}.") },
                "It waits for your review before ${if (owner != null) all.nameOf(owner) else "agents"} can read it.", "Read it",
            ) { here.go(MemoryProposalsRoute(owner)) }
        }

        is Need.FailedRun -> {
            val run = need.run
            val task = all.task(run.taskId)
            val why = errorFirst(run.error)
            val amber = Zh.colors.light
            Slip(
                rich { bold(all.nameOf(run.agentId)); append("'s run${task?.let { " on ${it.title}" }.orEmpty()} failed.") },
                rich {
                    colored("Failed", amber)
                    append(" ${agoWords(run.finishedAt ?: run.updatedAt, now)}.${if (why.isEmpty()) "" else " $why"}")
                },
                first, "Open", null,
            ) { here.openWork(run.id, run.taskId) }
        }
    }
}

@Composable
private fun ApprovalCard(here: Here, approval: Approval, first: Boolean, open: (HomeSheet) -> Unit) {
    val all = here.all
    val bot = all.nameOf(approval.agentId)
    val ask = approval.ask
    // It has three answers and words to read first, so it is answered on its own screen.
    if (ask != null) {
        return Slip(
            rich { bold(bot); append(" wants to ask "); bold(ask.botName); append(".") }, AnnotatedString("Asked ${agoWords(approval.createdAt, all.now)}."), first, "Answer", null,
        ) { here.go(ApprovalRoute(approval.id)) }
    }
    val where = requestLine(approval, bot, all.task(approval.taskId))
    val look = {
        val chat = all.chatOf(approval.taskId)
        val task = all.task(approval.taskId)
        if (chat != null) here.openChat(approval.taskId!!, chat.name) else here.go(if (task != null) TaskRoute(task.id) else ApprovalRoute(approval.id))
    }
    val say = rich { bold(bot); append(" asks: ${asSentence(approval.title)}") }
    // What goes outside, a hire or a tracker has its exact words in the dialog, the only place that approves.
    val plain = approval.kind != "automation_change" && trackerWrite(approval) == null && approval.external == null && approval.hire == null && approval.delete == null && approval.handoff == null
    val preview = if (plain) approval.details.trim() else ""
    val meta = AnnotatedString("${if (where.isEmpty()) "" else "$where "}Asked ${agoWords(approval.createdAt, all.now)}.")
    if (approval.kind == "tracker_write" && trackerWrite(approval) == null) Slip(say, meta, first, "Look first", null) { here.go(ApprovalRoute(approval.id)) }
    else Slip(say, meta, first, "Approve", { PlainButton("Look first", onClick = look) }, preview) { open(HomeSheet.Approve(approval)) }
}

/** The chat a run answers in, or its task, or the run itself. */
internal fun Here.openWork(run: String, task: String?) {
    val chat = all.chatOf(task)
    if (chat != null) openChat(task!!, chat.name) else go(if (all.task(task) != null) TaskRoute(task!!) else RunRoute(run))
}
