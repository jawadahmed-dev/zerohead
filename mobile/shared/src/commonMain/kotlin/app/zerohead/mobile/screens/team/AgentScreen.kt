package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.approvals.ApprovalsRoute
import app.zerohead.mobile.screens.memory.MemoryRoute
import app.zerohead.mobile.screens.spending.BudgetSheet
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskDock
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.work.NewRoutineSheet
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.RoutineRow
import app.zerohead.mobile.screens.work.rememberRoutines
import app.zerohead.mobile.shell.Here

internal fun agentSpendWords(here: Here, agent: String, budget: Budget?): String {
    val totals = totalCosts(here.all.costs.value.orEmpty().filter { it.agentId == agent })
    val amount = if (totals.countedE7 == 0L && totals.hasUnpriced) "no priced usage" else money(totals.countedE7)
    return if (budget == null) "$amount this month · No budget of its own" else "$amount of ${money(budget.limitE7)} this month"
}

@Composable
fun AgentScreen(here: Here, id: String) {
    val liveAgent = rememberLive(here.computer, here.key("agent/$id"), AgentChanges::list) { here.api.agents.get(id) }
    val routines = rememberRoutines(here)
    val defaults = rememberLive(here.computer, here.key("work/settings"), ProjectChanges::settings) { here.api.projects.settings() }
    var changed by remember(here.api, id) { mutableStateOf<Agent?>(null) }
    val actual = liveAgent.value
    LaunchedEffect(actual) { if (actual != null) changed = null }
    val agent = changed ?: actual
    val files = rememberLive(here.computer, here.key("agent/$id/files"), { AgentChanges.files(it, id) }, ask = agent != null && agent.deletedAt == null) {
        here.api.agents.files(id)
    }
    val work = rememberWork()
    var asking by remember(here.api, id) { mutableStateOf<String?>(null) }
    var notice by remember(here.api, id) { mutableStateOf<String?>(null) }
    var stopping by remember(here.api, id) { mutableStateOf<Run?>(null) }
    var allTasks by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    var allRuns by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    var runLimit by rememberSaveable(here.company.id, id) { mutableIntStateOf(100) }
    var details by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    val liveTasks = here.all.tasks
    val liveRuns = here.all.runs
    val itsTasks = liveTasks.value.orEmpty().filter { it.assigneeAgentId == id }.sortedWith(compareByDescending<app.zerohead.mobile.model.Task> { it.open }.thenByDescending { it.updatedAt })
    val allAgentRuns = rememberLive(here.computer, here.key("agent/$id/runs/$runLimit"), RunChanges::list, ask = allRuns) {
        here.api.agents.recentRuns(id, runLimit)
    }
    val itsRuns = if (allRuns) allAgentRuns.value ?: liveRuns.value.orEmpty().filter { it.agentId == id }
        else liveRuns.value.orEmpty().filter { it.agentId == id }.take(5)
    val budget = here.all.budgets.value?.budgets?.find { it.agentId == id }
    val reports = here.all.agentList.filter { it.reportsTo == id }
    val manager = agent?.reportsTo?.let(here.all::nameOf)
    val retired = agent?.archivedAt != null || agent?.deletedAt != null
    fun refresh() { liveAgent.refresh(); here.all.agents.refresh() }
    fun saved(updated: Agent) { changed = updated; refresh() }
    Screen(here.onBack, "Team", dock = if (agent != null && !retired) { { TaskDock(here, fixed = agent) } } else null) {
        if (agent == null) live(liveAgent, "Loading this agent.", "agent") { } else {
            val line = here.all.lines[id]
            val waiting = waitingFor(agent, here.all.tools.value)
            val title = if (agent.deletedAt != null) "${agent.name}, deleted" else agent.name
            val config = agent.adapterConfig as? kotlinx.serialization.json.JsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
            val with = openRouterModel(agent)?.let { "${adapterLabel(agent.adapter)} · OpenRouter · $it" } ?:
                listOf(adapterLabel(agent.adapter), config.setting("model")).filter(String::isNotEmpty).joinToString(", ")
            val meta = listOfNotNull(
                agent.title.takeIf(String::isNotBlank), line?.short, with,
                if (agent.independent) "Works on its own" else manager?.let { "Reports to $it" } ?: "Reports to you",
                agentSpendWords(here, agent.id, budget),
            ).joinToString(" · ")
            item {
                Say(title) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AgentFace(id, agent.name, ring = line?.ring, mood = Mood.SLEEP.takeIf { retired }, size = 31.dp)
                        Note(meta, Modifier.weight(1f))
                    }
                }
                Actions(Modifier.padding(top = 12.dp)) {
                    val chat = here.all.bots.value?.bots?.find { it.agentId == id }
                    if (agent.adapter !in listOf("http", "process") && agent.deletedAt == null && (!retired || chat?.taskId != null)) {
                        OutlineButton(if (retired) "Read the chat" else "Talk to ${agent.name}", enabled = !work.busy) {
                            val task = chat?.taskId
                            if (task != null) here.openChat(task, here.all.nameOf(id)) else work.run {
                                here.openChat(here.api.chats.open(id).taskId, here.all.nameOf(id))
                            }
                        }
                    }
                    if (!retired) {
                        OutlineButton("Run now", enabled = agent.status != "paused" && waiting == null && !work.busy) {
                            notice = null
                            work.run { here.api.agents.run(id); notice = "Wakeup queued for ${agent.name}."; liveRuns.refresh() }
                        }
                        PlainButton(if (agent.status == "active") "Pause" else "Resume", enabled = !work.busy) {
                            work.run {
                                saved(here.api.agents.update(id, agentPatch("status", if (agent.status == "active") "paused" else "active")))
                            }
                        }
                        PlainButton("Archive", enabled = !work.busy) { asking = "archive" }
                    }
                }
                if (agent.archivedAt != null && agent.deletedAt == null) Raised(Modifier.padding(top = 14.dp)) {
                    Text("Deleted for good on ${utcDay(agent.archivedAt + ARCHIVE_DAYS)}.")
                    Note("${agent.name} is archived and does no work. Restore it to keep it.")
                    Actions {
                        OutlineButton("Restore", enabled = !work.busy) {
                            work.run { saved(here.api.agents.restore(id)); notice = "${agent.name} is back, paused. Resume it when you are ready." }
                        }
                        PlainButton("Delete now", enabled = !work.busy) { asking = "delete" }
                    }
                }
                if (agent.deletedAt != null) Note("${agent.name} was deleted for good. Its past runs and costs keep its name.")
                notice?.let { Alert(it, tone = AlertTone.SUCCESS) }
                Trouble(work.error)
                Trouble(liveAgent.error)
                if (!retired) {
                    waiting?.let { tool ->
                        Raised(Modifier.padding(top = 12.dp)) {
                            Text("${agent.name} is waiting for ${tool.label}.")
                            TextLink("Agent tools in Settings") { here.go(app.zerohead.mobile.screens.settings.SettingsRoute("tools")) }
                        }
                    }
                    val pending = here.all.approvals.value.orEmpty().count { it.agentId == id && it.status == "pending" }
                    if (pending > 0) Raised(Modifier.padding(top = 12.dp)) {
                        Text("Waiting for you: $pending pending ${if (pending == 1) "approval" else "approvals"}.")
                        Note("The agent runs again, once, after you decide.")
                        MainButton("Open approvals") { here.go(ApprovalsRoute) }
                    }
                    agent.holds.map { it.type }.distinct().forEach { hold ->
                        when (hold) {
                            "spend_fault", "budget_exceeded", "budget_reserved" -> Raised(Modifier.padding(top = 12.dp)) {
                                Text(if (hold == "spend_fault") "Spend could not be recorded." else "A monthly budget holds this agent.")
                                TextLink("Open Spending") { here.go(SpendingRoute) }
                            }
                            "usage_exhausted" -> Raised(Modifier.padding(top = 12.dp)) {
                                Text("Its subscription usage window is full.")
                                TextLink("Open usage") { here.go(UsageRoute) }
                            }
                        }
                    }
                }
                Label("Its tasks")
                if (liveTasks.value == null) Loaded(liveTasks, "Loading its tasks.") {}
                else if (itsTasks.isEmpty()) Note("None yet.")
                else Hairline()
            }
            items(if (allTasks) itsTasks else itsTasks.take(5), key = { "agent-task/${it.id}" }) { task ->
                ListRow(task.title, "Task ${task.number}.", { here.go(TaskRoute(task.id)) }, noteLines = Int.MAX_VALUE,
                    leading = { AgentFace(id, agent.name) }, under = {
                        val asks = here.all.approvals.value.orEmpty().any { it.taskId == task.id && it.status == "pending" }
                        val runs = task.open && here.all.runs.value.orEmpty().any { it.taskId == task.id && it.status == "running" }
                        StateWords(if (asks) Tone.YOU else if (runs) Tone.ALIVE else Tone.NONE,
                            if (asks) "Waiting on you" else if (runs) "Running" else if (task.status == "done") "Finished ${agoWords(task.updatedAt, here.all.now)}" else taskStatus(task.status))
                    })
            }
            if (itsTasks.size > 5) item { TextLink(if (allTasks) "Recent tasks" else "All its tasks") { allTasks = !allTasks } }
            if (!retired) {
                item { Label("Routines") }
                live(routines, "Loading routines…") { list ->
                    val own = list.filter { it.agentId == id }
                    if (own.isEmpty()) item { Note("None yet.") }
                    items(own, key = { "agent-routine/${it.id}" }) { RoutineRow(here, it, includeAgent = false) }
                }
                item { TextLink("New routine") { asking = "routine" } }
            }
            item {
                Label("Recent runs")
                if (allRuns && allAgentRuns.value == null) Loaded(allAgentRuns, "Loading its runs.") {}
                else if (liveRuns.value == null) Loaded(liveRuns, "Loading its runs.") {}
                else if (itsRuns.isEmpty()) Note("None yet.")
                else Hairline()
            }
            items(itsRuns, key = { "agent-run/${it.id}" }) { run ->
                val task = here.all.task(run.taskId)
                val name = if (run.purpose == "chat") "A reply in a chat" else task?.title ?: run.taskId?.let { "Task ${it.take(8)}" } ?: "Run ${run.id.take(8)}"
                ListRow(name, capitalize(run.status.replace('_', ' ')), { here.go(RunRoute(run.id)) }, noteLines = Int.MAX_VALUE)
                if (run.status == "running") OutlineButton("Stop the run") { stopping = run }
            }
            if (allRuns || itsRuns.isNotEmpty()) item { TextLink(if (allRuns) "Recent runs" else "All its runs") { allRuns = !allRuns } }
            if (allRuns && (allAgentRuns.value?.size ?: 0) >= runLimit && runLimit < 500) item {
                PlainButton("Load older runs") { runLimit = (runLimit + 100).coerceAtMost(500) }
            }
            item {
                Label("Instructions and settings")
                AgentLines(here, agent, defaults.value, files.value, retired, budget, { asking = "budget" }, files::refresh, { saved(it) })
                if (agent.deletedAt == null) Loaded(files, "Loading files…") { view ->
                    BotFiles(here, agent.name, view, retired) { notice = it; files.refresh() }
                }
                if (agent.deletedAt == null) {
                    FallbackLine(here, agent, defaults.value?.defaultFallbackChain.orEmpty(), retired, { saved(it) })
                    Label("Memory")
                    Note(if (agent.independent || agent.trust == "low") "${agent.name} has a memory of its own. Only ${agent.name} reads it."
                        else "${agent.name} uses company memory.")
                    TextLink(if (agent.independent || agent.trust == "low") "Open its memory" else "Open company memory") {
                        here.go(MemoryRoute(id.takeIf { agent.independent || agent.trust == "low" }))
                    }
                }
                PlainButton("Details") { details = !details }
                if (details) Facts(listOf(Fact("ID", id), Fact("Created", utcWords(agent.createdAt)), Fact("Status", capitalize(agent.status))))
                if (reports.isNotEmpty()) Label("Direct reports")
            }
            items(reports, key = { "report/${it.id}" }) { report -> ListRow(report.name, report.title, { here.go(AgentRoute(report.id)) }, noteLines = Int.MAX_VALUE) }
            if (agent.deletedAt == null) item { AgentConnectors(here, agent, defaults.value) }
        }
    }
    if (agent != null) {
        val close = { asking = null }
        when (asking) {
            "archive" -> {
                val open = itsTasks.count { it.open }
                val changes = listOfNotNull(
                    when (open) { 0 -> null; 1 -> "Its open task becomes unassigned."; else -> "Its $open open tasks become unassigned." },
                    reports.takeIf { it.isNotEmpty() }?.let { "${nameList(it.map(Agent::name))} now ${if (it.size == 1) "reports" else "report"} to ${manager ?: "you"}." },
                ).joinToString(" ")
                ConfirmSheet("Archive ${agent.name}?", "${agent.name} stops working. $changes ${agent.name} is deleted for good on ${utcDay(here.all.now + ARCHIVE_DAYS)}; until then you can restore it.",
                    "Archive", close, calm = true) { saved(here.api.agents.archive(id)); close() }
            }
            "delete" -> ConfirmSheet("Delete ${agent.name} for good?", "Its settings, instructions and own files are removed now. Past runs and costs keep its name.",
                "Delete for good", close, calm = true) {
                here.api.agents.delete(id)
                refresh()
                close()
                here.back()
            }
            "routine" -> NewRoutineSheet(here, id, close) { routines.refresh(); here.go(RoutineRoute(it.id)) }
            "budget" -> BudgetSheet(here, "agent", id, agent.name, agent.name, budget, close) { here.all.budgets.refresh(); refresh() }
        }
    }
    stopping?.let { run ->
        ConfirmSheet("Stop the run?", "The run ends and its work so far is kept.", "Stop the run", { stopping = null }, calm = true) {
            here.api.runs.cancel(run.id)
            stopping = null
            liveRuns.refresh()
            if (allRuns) allAgentRuns.refresh()
        }
    }
}
