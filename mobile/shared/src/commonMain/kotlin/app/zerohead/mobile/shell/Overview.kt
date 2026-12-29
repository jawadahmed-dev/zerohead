package app.zerohead.mobile.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.zerohead.mobile.character.CastMember
import app.zerohead.mobile.character.castOf
import app.zerohead.mobile.data.AgentChanges
import app.zerohead.mobile.data.ApprovalChanges
import app.zerohead.mobile.data.BotChatChanges
import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.ConnectorChanges
import app.zerohead.mobile.data.InboxChanges
import app.zerohead.mobile.data.InstallChanges
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.MemoryChanges
import app.zerohead.mobile.data.ProjectChanges
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.SpendingChanges
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.connectors
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.memory
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.spending
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.data.teams
import app.zerohead.mobile.data.waiting
import app.zerohead.mobile.lib.AgentContext
import app.zerohead.mobile.lib.AgentLine
import app.zerohead.mobile.lib.AgentsStateInput
import app.zerohead.mobile.lib.AgentsStateResult
import app.zerohead.mobile.lib.CostTotals
import app.zerohead.mobile.lib.Need
import app.zerohead.mobile.lib.SetupStep
import app.zerohead.mobile.lib.agentLine
import app.zerohead.mobile.lib.agentsByTeam
import app.zerohead.mobile.lib.computeAgentsState
import app.zerohead.mobile.lib.fileQuestion
import app.zerohead.mobile.lib.needsByAgent
import app.zerohead.mobile.lib.needsInstallKey
import app.zerohead.mobile.lib.setupSteps
import app.zerohead.mobile.lib.teamTasksWaiting
import app.zerohead.mobile.lib.totalCosts
import app.zerohead.mobile.lib.unconnectedTools
import app.zerohead.mobile.lib.unreadChats
import app.zerohead.mobile.lib.utcMonthStart
import app.zerohead.mobile.lib.waitingFor
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.BotList
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.CostRow
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.Inbox
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.model.OpenRouterStatus
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.model.WaitingRuns
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the whole app shows of one company, kept current for as long as it is open: the lists that
 * several screens need, and from them the agents' state, each agent's line and the counts. A port of
 * `useAgentsState` and `useAgentRows`, so Today, the team and the numbers never disagree.
 */
@Stable
class Overview internal constructor(
    val agents: Live<List<Agent>>,
    /** Archived and deleted ones, for their names. */
    private val gone: Live<List<Agent>>,
    val teams: Live<List<Team>>,
    val tasks: Live<List<Task>>,
    /** The newest hundred. */
    val runs: Live<List<Run>>,
    val unseenFailed: Live<List<Run>>,
    val inbox: Live<Inbox>,
    /** The pending ones. */
    val approvals: Live<List<Approval>>,
    val bots: Live<BotList>,
    val budgets: Live<Budgets>,
    /** This month's, by agent. */
    val costs: Live<List<CostRow>>,
    val projects: Live<List<Project>>,
    val pages: Live<List<MemoryPageInfo>>,
    /** In the company's memory. */
    val proposals: Live<List<MemoryProposal>>,
    /** In the memories of agents that have their own, by agent. */
    private val ownProposals: State<Live<Map<String, List<MemoryProposal>>>>,
    val connectors: Live<List<Connector>>,
    val triggers: Live<List<Trigger>>,
    val tools: Live<List<HarnessInfo>>,
    private val toolWaiting: Live<List<WaitingRuns>>,
    private val openRouter: Live<OpenRouterStatus>,
    private val openRouterWaiting: Live<List<WaitingRuns>>,
    time: State<Long>,
) {
    /** The time in epoch milliseconds, renewed twice a minute. */
    val now by time

    val agentList: List<Agent> get() = agents.value.orEmpty()

    val archivedAgents: List<Agent> get() = gone.value.orEmpty().filter { it.archivedAt != null && it.deletedAt == null }


    /** Also one that is archived or deleted. */
    fun known(agent: String?): Agent? = agentList.firstOrNull { it.id == agent } ?: gone.value.orEmpty().firstOrNull { it.id == agent }

    private val names by derivedStateOf { (gone.value.orEmpty() + agentList).associate { it.id to it.name } }

    /** Also of an agent that is archived or deleted. */
    fun nameOf(agent: String?): String = names[agent] ?: "An agent"

    private val tasksById by derivedStateOf { tasks.value.orEmpty().associateBy { it.id } }

    /** Work only: the list leaves chats out. */
    fun task(id: String?): Task? = tasksById[id]

    private val needed get() = listOf(agents, approvals, proposals, budgets, unseenFailed, runs)

    /** Part of the state could not be read, so it may be incomplete. */
    val failed: Boolean get() = needed.any { it.value == null && it.error != null } || ownProposals.value.let { it.value == null && it.error != null }

    fun retry() = (needed + ownProposals.value).filter { it.error != null }.forEach { it.refresh() }

    /** The agent whose own memory a proposal waits in, or null for the company's. */
    fun proposalAgent(proposal: String): String? =
        ownProposals.value.value.orEmpty().entries.firstOrNull { (_, all) -> all.any { it.id == proposal } }?.key

    /** How many pages wait for him in the memory of this agent alone. */
    fun ownProposalsOf(agent: String): Int = ownProposals.value.value.orEmpty()[agent].orEmpty().size

    /** Null until everything it is made of has answered. */
    val result: AgentsStateResult? by derivedStateOf {
        if (!needed.all { it.settled } || !ownProposals.value.settled) return@derivedStateOf null
        fun runsOf(waiting: List<WaitingRuns>?) = waiting.orEmpty().associate { it.agentId to it.runs }
        computeAgentsState(
            AgentsStateInput(
                agents = agentList,
                approvals = approvals.value.orEmpty(),
                proposals = proposals.value.orEmpty() + ownProposals.value.value.orEmpty().values.flatten(),
                budgets = budgets.value ?: Budgets(),
                inbox = inbox.value?.items.orEmpty(),
                unseenFailed = unseenFailed.value.orEmpty(),
                runs = runs.value.orEmpty(),
                tools = tools.value,
                toolWaiting = runsOf(toolWaiting.value),
                openRouterKeySet = openRouter.value?.key?.set,
                openRouterWaiting = runsOf(openRouterWaiting.value),
                connectors = connectors.value.orEmpty(),
                triggers = triggers.value.orEmpty(),
                teamTasks = teamTasksWaiting(tasks.value.orEmpty(), agentList, teams.value.orEmpty()),
                teams = teams.value.orEmpty(),
                fileQuestions = inbox.value?.items.orEmpty().mapNotNull { item -> item.agentId?.let { id -> fileQuestion(item)?.let { id to it } } }
                    .groupBy({ it.first }, { it.second }).mapValues { (_, all) -> all.distinctBy { it.path } },
            ),
        )
    }

    /** What each agent does now, by its ID. */
    val lines: Map<String, AgentLine> by derivedStateOf {
        val runsBy = result?.running.orEmpty().groupBy { it.agentId }
        val pending = approvals.value.orEmpty().filter { it.status == "pending" }.groupingBy { it.agentId }.eachCount()
        val files = result?.needs.orEmpty().filterIsInstance<Need.AgentFiles>().associate { it.agent.id to it.questions }
        agentList.associate { agent ->
            agent.id to agentLine(
                agent,
                AgentContext(
                    runsBy[agent.id].orEmpty(), ::task, pending[agent.id] ?: 0, now,
                    if (agent.status == "active") waitingFor(agent, tools.value) else null, files[agent.id].orEmpty(),
                ),
            )
        }
    }

    /** All agents in the order of the org tree. */
    val inOrder: List<Agent> by derivedStateOf { agentsByTeam(agentList, teams.value.orEmpty()).flatMap { it.agents } }

    /** The order the computer has just saved, at once and not only after the list was read again. */
    internal fun arranged(ids: List<String>) {
        agents.value = agents.value?.sortedBy { agent -> ids.indexOf(agent.id).takeIf { it >= 0 } ?: ids.size }
        agents.refresh()
    }

    /** How many things each agent waits for. */
    val needsOf: Map<String, Int> by derivedStateOf { needsByAgent(result?.needs.orEmpty()) }

    val month: CostTotals? by derivedStateOf { costs.value?.let(::totalCosts) }

    /** This month's spend of one agent, or null when there is no row for it. */
    fun spentBy(agent: String): Long? = costs.value?.firstOrNull { it.agentId == agent }?.let { it.costE7 + it.estimatedCostE7 }

    val cast: Map<String, CastMember> by derivedStateOf { castOf(bots.value?.bots.orEmpty()) }

    val unreadChats: Int by derivedStateOf { unreadChats(bots.value?.bots.orEmpty()) }

    /** The bot whose main chat or thread a task is, or null when it is work. */
    fun chatOf(task: String?): BotRow? = task?.let { id -> bots.value?.bots?.firstOrNull { bot -> bot.taskId == id || bot.threads.any { it.taskId == id } } }

    /** Null until it is known what exists. */
    val setup: List<Pair<SetupStep, Boolean>>? by derivedStateOf {
        val (agents, tasks, pages) = Triple(agents.value, tasks.value, pages.value)
        if (agents == null || tasks == null || pages == null) null else setupSteps(agents.size, tasks.size, pages.size)
    }
}

/** The time in epoch milliseconds, renewed again and again while it is on the screen. */
@Composable
fun rememberNow(every: Duration = 30.seconds): State<Long> = produceState(Clock.System.now().toEpochMilliseconds(), every) {
    while (true) {
        delay(every)
        value = Clock.System.now().toEpochMilliseconds()
    }
}

@Composable
internal fun rememberOverview(api: CompanyApi): Overview {
    val computer = api.computer
    val companyOpen = api.id.isNotEmpty()
    fun key(name: String) = "${api.id}/$name"
    val agents = rememberLive(computer, key("agents"), AgentChanges::list, ask = companyOpen) { api.agents.list() }
    val gone = rememberLive(computer, key("agents/gone"), AgentChanges::gone, ask = companyOpen) { api.agents.gone() }
    val teams = rememberLive(computer, key("teams"), AgentChanges::teams, ask = companyOpen) { api.teams.list() }
    val tasks = rememberLive(computer, key("tasks"), TaskChanges::list, ask = companyOpen) { api.tasks.list() }
    val runs = rememberLive(computer, key("runs"), RunChanges::list, ask = companyOpen) { api.runs.list(limit = 100) }
    val unseenFailed = rememberLive(computer, key("runs/unseen"), RunChanges::list, ask = companyOpen) { api.runs.list(limit = 500, unseenFailed = true) }
    val inbox = rememberLive(computer, key("inbox"), InboxChanges::list, ask = companyOpen) { api.inbox.list() }
    val approvals = rememberLive(computer, key("approvals/pending"), ApprovalChanges::list, ask = companyOpen) { api.approvals.pending() }
    val bots = rememberLive(computer, key("bots"), BotChatChanges::list, ask = companyOpen) { api.chats.list() }
    val budgets = rememberLive(computer, key("budgets"), SpendingChanges::budgets, ask = companyOpen) { api.spending.budgets() }
    val projects = rememberLive(computer, key("projects"), ProjectChanges::list, ask = companyOpen) { api.projects.list() }
    val pages = rememberLive(computer, key("memory"), { MemoryChanges.pages(it, null) }, ask = companyOpen) { api.memory().pages() }
    val proposals = rememberLive(computer, key("memory/proposals"), MemoryChanges::proposals, ask = companyOpen) { api.memory().proposals() }
    val connectors = rememberLive(computer, key("connectors"), ConnectorChanges::list, ask = companyOpen) { api.connectors.list() }
    val triggers = rememberLive(computer, key("triggers"), ConnectorChanges::triggers, ask = companyOpen) { api.connectors.triggers() }
    // No event says that a tool was connected, so an agent's event and time do.
    val tools = rememberLive(computer, "tools", { it.name.startsWith("agent.") }, every = 60.seconds) { computer.install.tools() }
    val openRouter = rememberLive(computer, "openrouter", InstallChanges::openRouter) { computer.install.openRouter() }

    val time = rememberNow()
    val from = utcMonthStart(time.value)
    val costs = rememberLive(computer, key("costs/$from"), SpendingChanges::costs, ask = companyOpen) { api.spending.costs(from, utcMonthStart(from, 1)) }

    val everyone = agents.value.orEmpty()
    // Only these propose into a memory of their own: the others write into it at once.
    val own = everyone.filter { it.independent || it.trust == "low" }.map { it.id }
    val ownProposals = rememberLive(computer, key("memory/proposals/$own"), MemoryChanges::proposals, ask = agents.settled) {
        own.associateWith { api.memory(it).proposals() }
    }
    val toolWaiting = rememberLive(computer, key("tools/waiting"), AgentChanges::list, unconnectedTools(everyone, tools.value).isNotEmpty(), 60.seconds) {
        api.waiting.forTools()
    }
    val needsKey = openRouter.value?.key?.set == false && everyone.any { it.status == "active" && needsInstallKey(it) }
    val openRouterWaiting = rememberLive(computer, key("openrouter/waiting"), AgentChanges::list, needsKey, 60.seconds) { api.waiting.forOpenRouter() }

    val currentOwn = androidx.compose.runtime.rememberUpdatedState(ownProposals)
    return remember(api, costs) {
        Overview(
            agents, gone, teams, tasks, runs, unseenFailed, inbox, approvals, bots, budgets, costs, projects, pages, proposals, currentOwn,
            connectors, triggers, tools, toolWaiting, openRouter, openRouterWaiting, time,
        )
    }
}
