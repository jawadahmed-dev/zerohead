package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.SpendFault
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.model.Trigger
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/*
 * The agents' state of one company: a port of `web/src/lib/agentsState.ts` with its tests. It is the
 * sentence at the top of Today, and says what each agent does.
 */

/** When several apply, the first wins. */
enum class AgentsState { STOPPED, NEEDS, WORKING, QUIET }

/** One thing that needs the owner. */
sealed interface Need {
    val key: String

    data class Fault(val fault: SpendFault) : Need {
        override val key get() = "spend_fault"
    }

    data class CompanyBudget(val budget: Budget?) : Need {
        override val key get() = "company_budget"
    }

    /** Active agents start no run until this tool is connected. [runs] are the wake-ups that wait, by agent. */
    data class ToolNotConnected(val tool: HarnessInfo, val agents: List<Agent>, val runs: Map<String, Int>) : Need {
        override val key get() = "tool:${tool.harness}"
    }

    data class OpenRouterKey(val agents: List<Agent>, val runs: Map<String, Int>) : Need {
        override val key get() = "openrouter"
    }

    data class ToApprove(val approval: Approval) : Need {
        override val key get() = "approval:${approval.id}"
    }

    /** Something an agent asked and only the owner can answer. It is in the Inbox too. */
    data class Asked(val item: InboxItem) : Need {
        override val key get() = "asked:${item.id}"
    }

    data class PickAgent(val task: Task, val team: Team) : Need {
        override val key get() = "team_task:${task.id}"
    }

    data class ComposioExpired(val connector: Connector) : Need {
        override val key get() = "composio:${connector.id}"
    }

    data class AppSignedOut(val connector: Connector) : Need {
        override val key get() = "app:${connector.id}"
    }

    data class TriggerHeld(val trigger: Trigger, val app: String) : Need {
        override val key get() = "trigger:${trigger.id}"
    }

    data class HeldTeam(val team: Team, val budget: Budget) : Need {
        override val key get() = "held_team:${budget.id}"
    }

    data class HeldAgent(val agent: Agent) : Need {
        override val key get() = "held:${agent.id}"
    }

    data class AgentFiles(val agent: Agent, val questions: List<FileQuestion>) : Need {
        override val key get() = "files:${agent.id}"
    }

    data class Proposal(val proposal: MemoryProposal) : Need {
        override val key get() = "proposal:${proposal.id}"
    }

    data class FailedRun(val run: Run) : Need {
        override val key get() = "run:${run.id}"
    }
}

class AgentsStateInput(
    val agents: List<Agent>,
    /** Approvals of the company, of every kind. Only pending ones count. */
    val approvals: List<Approval> = emptyList(),
    val proposals: List<MemoryProposal> = emptyList(),
    val budgets: Budgets = Budgets(),
    /** The Inbox. Only what is asked there and nowhere else counts ([onlyAsked]). */
    val inbox: List<InboxItem> = emptyList(),
    /** Failed runs that the owner has not opened. */
    val unseenFailed: List<Run> = emptyList(),
    /** The newest runs. */
    val runs: List<Run> = emptyList(),
    /** Null while the computer has not said it: then nobody waits for a tool. */
    val tools: List<HarnessInfo>? = null,
    val toolWaiting: Map<String, Int> = emptyMap(),
    val openRouterKeySet: Boolean? = null,
    val openRouterWaiting: Map<String, Int> = emptyMap(),
    val connectors: List<Connector> = emptyList(),
    val triggers: List<Trigger> = emptyList(),
    val teamTasks: List<TeamTask> = emptyList(),
    val teams: List<Team> = emptyList(),
    val fileQuestions: Map<String, List<FileQuestion>> = emptyMap(),
)

enum class StoppedBy { SPEND_FAULT, COMPANY_BUDGET }

class AgentsStateResult(
    val state: AgentsState,
    val stoppedBy: StoppedBy?,
    /** Most urgent first. How many there are is Home's count. */
    val needs: List<Need>,
    /** Runs going now, the last to start first. One agent can have several. */
    val running: List<Run>,
) {
    /** The agents with a run going, each once. */
    val runningAgentIds: List<String> = running.map { it.agentId }.distinct()
}

private val ASKED = setOf("question", "action_needed", "decision", "run_limit", "time_limit")

/**
 * What waits for the owner in the Inbox and is no other need: a question, something to do, a decision,
 * a limit to raise, or work that ran out of time. Approvals, team tasks, proposals and files are asked on their own.
 */
fun onlyAsked(items: List<InboxItem>): List<InboxItem> = items.filter { it.doneAt == null && it.kind in ASKED }.sortedBy { it.createdAt }

/** Whose need it is. A run that failed is its agent's too, though it is no question of that agent. */
val Need.agentId: String?
    get() = when (this) {
        is Need.ToApprove -> approval.agentId
        is Need.Asked -> item.agentId
        is Need.HeldAgent -> agent.id
        is Need.AgentFiles -> agent.id
        is Need.FailedRun -> run.agentId
        else -> null
    }

/** How many of the needs are each agent's own, for the number beside its name. */
fun needsByAgent(needs: List<Need>): Map<String, Int> =
    needs.filter { it !is Need.FailedRun }.mapNotNull { it.agentId }.groupingBy { it }.eachCount()

private fun Agent.heldBy(scope: String) = holds.any { it.type == "budget_reached" && it.scope == scope }

fun heldByCompanyBudget(agent: Agent) = agent.heldBy("company")
fun heldByOwnBudget(agent: Agent) = agent.heldBy("agent")
fun heldByTeamBudget(agent: Agent) = agent.heldBy("team")
fun heldBySpendFault(agent: Agent) = agent.holds.any { it.type == "spend_fault" }

fun computeAgentsState(input: AgentsStateInput): AgentsStateResult {
    val agents = input.agents
    val budgets = input.budgets
    fun everyAgent(test: (Agent) -> Boolean) = agents.isNotEmpty() && agents.all(test)
    val stoppedBy = when {
        budgets.fault != null || everyAgent(::heldBySpendFault) -> StoppedBy.SPEND_FAULT
        everyAgent(::heldByCompanyBudget) -> StoppedBy.COMPANY_BUDGET
        else -> null
    }
    val needs = buildList {
        when (stoppedBy) {
            // The agents can say so before the budgets do. The fault's details follow.
            StoppedBy.SPEND_FAULT -> add(Need.Fault(budgets.fault ?: SpendFault(0)))
            StoppedBy.COMPANY_BUDGET -> add(Need.CompanyBudget(budgets.budgets.firstOrNull { it.scope == "company" }))
            null -> Unit
        }
        for (one in unconnectedTools(agents, input.tools)) add(Need.ToolNotConnected(one.tool, one.agents, input.toolWaiting))
        val onOpenRouter = if (input.openRouterKeySet == false) agents.filter { it.status == "active" && needsInstallKey(it) } else emptyList()
        if (onOpenRouter.isNotEmpty()) add(Need.OpenRouterKey(onOpenRouter, input.openRouterWaiting))
        input.approvals.filter { it.status == "pending" }.sortedBy { it.createdAt }.forEach { add(Need.ToApprove(it)) }
        onlyAsked(input.inbox).forEach { add(Need.Asked(it)) }
        input.teamTasks.forEach { add(Need.PickAgent(it.task, it.team)) }
        input.connectors.filter { it.kind == "composio" && it.enabled && it.composio?.accountStatus == "expired" }.sortedBy { it.name }
            .forEach { add(Need.ComposioExpired(it)) }
        connectorsToSignIn(input.connectors).sortedBy { it.name }.forEach { add(Need.AppSignedOut(it)) }
        for (trigger in input.triggers.filter(::showsHold)) {
            add(Need.TriggerHeld(trigger, input.connectors.firstOrNull { it.id == trigger.connectorId }?.name ?: trigger.toolkit))
        }
        // One line for a team's budget that holds anybody, and not one for each of them.
        for (budget in budgets.budgets.filter { it.scope == "team" }) {
            val holds = agents.any { agent -> agent.holds.any { it.type == "budget_reached" && it.budgetId == budget.id } }
            val team = input.teams.firstOrNull { it.id == budget.teamId }
            if (holds && team != null) add(Need.HeldTeam(team, budget))
        }
        agents.filter(::heldByOwnBudget).forEach { add(Need.HeldAgent(it)) }
        for (agent in agents) input.fileQuestions[agent.id]?.takeIf { it.isNotEmpty() }?.let { add(Need.AgentFiles(agent, it)) }
        input.proposals.sortedBy { it.createdAt }.forEach { add(Need.Proposal(it)) }
        input.unseenFailed.filter { it.status == "failed" && it.seenAt == null }.forEach { add(Need.FailedRun(it)) }
    }
    val running = goingRuns(input.runs)
    val state = when {
        stoppedBy != null -> AgentsState.STOPPED
        needs.isNotEmpty() -> AgentsState.NEEDS
        running.isNotEmpty() -> AgentsState.WORKING
        else -> AgentsState.QUIET
    }
    return AgentsStateResult(state, stoppedBy, needs, running)
}

/** Home's title. [underlined] is the thing counted, which has the amber line. */
data class HomeSentence(val before: String, val underlined: String = "", val after: String = "", val sub: String)

/** "Bo", "Bo and Ada", "Three agents". */
private fun namesOf(names: List<String>): String = when (names.size) {
    1 -> names[0]
    2 -> "${names[0]} and ${names[1]}"
    else -> "${capitalize(countWord(names.size))} agents"
}

fun homeSentence(result: AgentsStateResult, agentName: (String) -> String, now: Long): HomeSentence {
    val working = result.runningAgentIds.map(agentName)
    return when (result.state) {
        AgentsState.STOPPED -> HomeSentence(
            "Everything is ", "stopped", ".",
            when (val way = result.needs.firstOrNull()) {
                is Need.CompanyBudget ->
                    if (way.budget != null) "${monthName(now)}'s ${money(way.budget.limitE7)} budget is spent, so no agent will start a run."
                    else "The company's budget is spent, so no agent will start a run."
                else -> "Spend could not be recorded, so no agent will start a run until you acknowledge it."
            },
        )
        AgentsState.NEEDS -> {
            val n = result.needs.size
            HomeSentence(
                "", "${capitalize(countWord(n))} ${if (n == 1) "thing" else "things"}", if (n == 1) " needs you." else " need you.",
                if (working.isEmpty()) "No agent is working right now."
                else "${namesOf(working)} ${if (working.size == 1) "keeps" else "keep"} working in the meantime.",
            )
        }
        AgentsState.WORKING -> HomeSentence(
            if (working.size == 1) "One agent is at work." else "${capitalize(countWord(working.size))} agents are at work.",
            sub = "Nothing needs you right now.",
        )
        AgentsState.QUIET -> HomeSentence("All quiet.", sub = "Nobody is working and nothing needs you.")
    }
}

/** Today shows at most three things, then "Show all N". */
const val NEEDS_SHOWN = 3

/** Whether a face shows somebody at work, or one that waits for the owner. */
enum class Ring { WORKING, YOU }

/**
 * What an agent does, in a line. [more] is the end that says it does more than the line names: where
 * the line is cut to fit, this part stays and the task's title gives way. [short] is the line without
 * the agent's role, for a screen that has the role right beside it.
 */
data class AgentLine(val text: String, val needsYou: Boolean = false, val ring: Ring? = null, val more: String = "", val short: String = text)

/** The last to start first. The IDs settle a tie, so the same runs always come in the same order. */
fun goingRuns(runs: List<Run>): List<Run> =
    runs.filter { it.status == "running" }.sortedWith(compareByDescending<Run> { it.startedAt ?: it.createdAt }.thenByDescending { it.id })

enum class RunIs { TALK, WORK, SUMMARY }

/** From its task and itself. The lists of tasks leave chats out, so then the run says it. */
fun runIs(run: Run, task: Task?): RunIs = when {
    run.purpose == "summary" -> RunIs.SUMMARY
    (if (task != null) task.kind == "chat" else run.purpose == "chat") -> RunIs.TALK
    else -> RunIs.WORK
}

/** Its work, named by the task that started last, how much more there is, and that it also answers. */
fun doingWords(runs: List<Run>, taskOf: (String?) -> Task?): Pair<String, String>? {
    val going = goingRuns(runs).map { run -> taskOf(run.taskId).let { runIs(run, it) to it?.title } }
    if (going.isEmpty()) return null
    val talks = going.any { it.first == RunIs.TALK }
    val work = going.filter { it.first == RunIs.WORK }
    if (work.isEmpty()) return (if (talks) "Answering" else "Working") to ""
    val also = if (talks) " · also answering" else ""
    val title = work[0].second
    // The last one has no name to say, so the others are not made to look like the newest.
    if (title == null && work.size > 1) return "Working on ${countWord(work.size)} things" to also
    val more = (if (work.size > 1) " and ${work.size - 1} more" else "") + also
    val main = title ?: "Working"
    return (if (more.isEmpty()) main else main.trimEnd('.', ',', ';', ':', ' ', '\n', '\t')) to more
}

class AgentContext(
    /** The agent's own runs. Those that are not running say nothing here. */
    val runs: List<Run> = emptyList(),
    val taskOf: (String?) -> Task? = { null },
    val pendingApprovals: Int = 0,
    val now: Long,
    /** Its tool, when that is not connected. */
    val waitingFor: HarnessInfo? = null,
    val fileQuestions: List<FileQuestion> = emptyList(),
    val zone: TimeZone = here,
)

/** Held and waiting for the owner win over running, then the pauses that end by themselves, then idle. */
fun agentLine(agent: Agent, context: AgentContext): AgentLine {
    fun you(text: String) = AgentLine(text, needsYou = true, ring = Ring.YOU)
    val now = context.now
    context.waitingFor?.let { return you("${it.label} is not connected") }
    if (heldBySpendFault(agent)) return you("Held until you acknowledge")
    if (heldByCompanyBudget(agent)) return you("Held, company budget used up")
    if (heldByTeamBudget(agent)) return you("Held, team budget used up")
    if (heldByOwnBudget(agent)) return you("Held, budget used up")
    if (context.pendingApprovals > 0) return you("Waiting on you")
    if (context.fileQuestions.isNotEmpty()) return you(fileLineWords(context.fileQuestions))
    doingWords(context.runs, context.taskOf)?.let { (main, more) -> return AgentLine(main + more, ring = Ring.WORKING, more = more) }
    agent.holds.firstOrNull { it.type == "fallback_exhausted" && (it.earliestRetryAt ?: 0) > now }?.let {
        return AgentLine("Paused until ${clockTime(it.earliestRetryAt!!, now, context.zone)}, all models unavailable")
    }
    val usageUntil = agent.holds.firstOrNull { it.type == "usage_exhausted" && (it.resetsAt ?: 0) > now }?.resetsAt
        ?: agent.usageLimitedUntil?.takeIf { it > now }
    if (usageUntil != null) return AgentLine("Paused until ${clockTime(usageUntil, now, context.zone)}, usage window full")
    if (agent.holds.any { it.type == "budget_reserved" }) return AgentLine("Waiting for room in the budget")
    agent.limitedUntil?.takeIf { it > now }?.let { return AgentLine("Paused until ${clockTime(it, now, context.zone)}, hourly run limit") }
    val rest = if (agent.status == "paused") "paused" else "idle"
    return AgentLine("${agent.title.trim().ifEmpty { "Agent" }}, $rest", short = capitalize(rest))
}

/** The runs that ended today, by this phone's day, newest first. */
fun finishedToday(runs: List<Run>, now: Long, max: Int = 5, zone: TimeZone = here): List<Run> {
    fun day(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date
    val today = day(now)
    return runs.filter { run -> run.status != "running" && run.status != "queued" && run.finishedAt?.let { day(it) >= today } == true }
        .sortedByDescending { it.finishedAt }.take(max)
}

/** A memory proposal's title: its first heading, or else its file name. */
fun proposalTitle(proposal: MemoryProposal): String =
    proposal.content.lines().firstOrNull { it.startsWith("# ") && it.drop(2).isNotBlank() }?.drop(2)?.trim()
        ?: proposal.path.substringAfterLast('/').removeSuffix(".md").ifEmpty { proposal.path }

enum class SetupStep(val label: String) {
    AGENT("Add an agent"),
    TASK("Give an agent a task"),
    MEMORY("Write a memory page"),
}

/** The first steps, from what exists. The web's fourth, notifications, is not something this app has yet. */
fun setupSteps(agents: Int, tasks: Int, memoryPages: Int): List<Pair<SetupStep, Boolean>> =
    listOf(SetupStep.AGENT to (agents > 0), SetupStep.TASK to (tasks > 0), SetupStep.MEMORY to (memoryPages > 0))
