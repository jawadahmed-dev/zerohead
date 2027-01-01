package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.TwoParts
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.fell
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.approvals.ApprovalsRoute
import app.zerohead.mobile.screens.memory.MemoryProposalsRoute
import app.zerohead.mobile.screens.memory.MemoryRoute
import app.zerohead.mobile.screens.spending.BudgetSheet
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.RunsRoute
import app.zerohead.mobile.screens.tasks.CreateTaskSheet
import app.zerohead.mobile.screens.tasks.rememberAttempt
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.tasks.runActs
import app.zerohead.mobile.screens.work.NewRoutineSheet
import app.zerohead.mobile.screens.work.ProjectsRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.RoutineRow
import app.zerohead.mobile.screens.work.rememberRoutines
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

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
    val routerKey = rememberLive(here.computer, "openrouter", InstallChanges::openRouter) { here.computer.install.openRouter() }
    val work = rememberWork { runRefusal(it, here.all.now) }
    var asking by remember(here.api, id) { mutableStateOf<String?>(null) }
    var notice by remember(here.api, id) { mutableStateOf<String?>(null) }
    var stopping by remember(here.api, id) { mutableStateOf<Run?>(null) }
    var allTasks by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    var allRuns by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    var runLimit by rememberSaveable(here.company.id, id) { mutableIntStateOf(100) }
    var details by rememberSaveable(here.company.id, id) { mutableStateOf(false) }
    val liveTasks = here.all.tasks
    val liveRuns = here.all.runs
    val chats = rememberLive(here.computer, here.key("agent/$id/chats"), TaskChanges::list, ask = agent != null && agent.instructions.isEmpty()) { here.api.tasks.chatsOf(id) }
    val itsWork = liveTasks.value.orEmpty() + chats.value.orEmpty()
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
    val desk = Zh.desk

    /** The name of a part of the page. */
    @Composable
    fun Part(text: String, count: Int = 0) = if (desk) GroupName(text, count) else Label(text)

    @Composable
    fun TaskLine(task: Task) {
        val asks = here.all.approvals.value.orEmpty().any { it.taskId == task.id && it.status == "pending" }
        val runs = task.open && here.all.runs.value.orEmpty().any { it.taskId == task.id && it.status == "running" }
        val tone = if (asks) Tone.YOU else if (runs) Tone.ALIVE else Tone.NONE
        val words = if (asks) "Waiting on you" else if (runs) "Running" else if (task.status == "done") "Finished ${agoWords(task.updatedAt, here.all.now)}" else taskStatus(task.status)
        if (desk) DeskRow(AnnotatedString(task.title), { here.go(TaskRoute(task.id)) }, note = "Task ${task.number}.", line = false, columns = { StateWords(tone, words, Modifier.width(150.dp)) })
        else ListRow(task.title, "Task ${task.number}.", { here.go(TaskRoute(task.id)) }, noteLines = Int.MAX_VALUE,
            leading = { AgentFace(id, agent?.name.orEmpty()) }, under = { StateWords(tone, words) })
    }

    @Composable
    fun RunLine(run: Run) {
        val task = here.all.task(run.taskId)
        val name = if (run.purpose == "chat") "A reply in a chat" else task?.title ?: run.taskId?.let { "Task ${it.take(8)}" } ?: "Run ${run.id.take(8)}"
        val going = run.status == "running"
        if (desk) {
            val took = if (run.status == "queued") null else spanWords(run.startedAt ?: run.createdAt, run.finishedAt ?: here.all.now)
            val cost = run.costE7?.let(::money) ?: run.estimatedCostE7?.let { "${money(it)} (estimate)" }
            return DeskRow(AnnotatedString(name), { here.go(RunRoute(run.id)) }, note = listOfNotNull(task?.let { "Task ${it.number}" }, took, cost).joinToString(" · "),
                acts = runActs(here, run) { stopping = run }.filter { it.label != "Open ${here.all.nameOf(id)}" }, line = false,
                columns = {
                    StateWords(if (run.fell && run.seenAt == null) Tone.YOU else if (going) Tone.ALIVE else Tone.NONE, capitalize(run.status.replace('_', ' ')), Modifier.width(110.dp))
                    if (going && !retired) PlainButton("Stop", Modifier.semantics { contentDescription = "Stop: $name" }) { stopping = run }
                })
        }
        ListRow(name, capitalize(run.status.replace('_', ' ')), { here.go(RunRoute(run.id)) }, noteLines = Int.MAX_VALUE)
        if (going) OutlineButton("Stop the run") { stopping = run }
    }

    @Composable
    fun Settings(agent: Agent) {
        Part("Instructions and settings")
        AgentLines(here, agent, defaults.value, files.value, retired, budget, { asking = "budget" }, files::refresh, { saved(it) },
            none = if (introductionUnderway(agent, itsWork, liveRuns.value.orEmpty(), held = waitingFor(agent, here.all.tools.value) != null || agent.holds.isNotEmpty()))
                "${agent.name} is reading ${memoryOf(agent)} and writing its instructions."
            else "No instructions yet. ${agent.name} works from the task and from what is in memory.")
        if (agent.deletedAt == null) Loaded(files, "Loading files…") {}
        if (agent.deletedAt == null) {
            FallbackLine(here, agent, defaults.value?.defaultFallbackChain.orEmpty(), retired, { saved(it) })
            Part("Memory")
            Note("${agent.name} has a memory of its own. Only ${agent.name} reads it. " + when {
                agent.archivedAt != null -> "It is kept for you to read, and nothing writes to it until you restore ${agent.name}."
                !agent.independent -> "It uses company memory as well."
                files.value?.companyRead == true -> "You let it read company memory as well."
                else -> "It does not read company memory."
            })
            TextLink("Open its memory") { here.go(MemoryRoute(id)) }
            val review = here.all.ownProposalsOf(id)
            if (review > 0) TextLink("$review ${if (review == 1) "page waits" else "pages wait"} for your review") { here.go(MemoryProposalsRoute(id)) }
            if (!agent.independent) TextLink("Open company memory") { here.go(MemoryRoute()) }
            Note(PRIVATE_FILES_WARNING)
        }
        PlainButton("Details") { details = !details }
        if (details) Facts(listOf(Fact("ID", id), Fact("Created", utcWords(agent.createdAt)), Fact("Status", capitalize(agent.status))))
    }

    @Composable
    fun Report(report: Agent) = if (desk) DeskRow(AnnotatedString(report.name), { here.go(AgentRoute(report.id)) }, note = report.title, line = false, leading = { AgentFace(report.id, report.name, size = 30.dp) })
        else ListRow(report.name, report.title, { here.go(AgentRoute(report.id)) }, noteLines = Int.MAX_VALUE)

    /** In a window its work is on the left, and what it is on the right, where both have room. */
    @Composable
    fun Parts(agent: Agent) = TwoParts(first = 1.25f, one = {
        GroupName("Its tasks", itsTasks.size)
        if (liveTasks.value == null) Loaded(liveTasks, "Loading its tasks.") {}
        else if (itsTasks.isEmpty()) Note("${agent.name} has no tasks.")
        for (task in if (allTasks) itsTasks else itsTasks.take(8)) key(task.id) { TaskLine(task) }
        if (itsTasks.size > 8) TextLink(if (allTasks) "Recent tasks" else "All its tasks") { allTasks = !allTasks }
        if (agent.deletedAt == null) {
            GroupName("Routines")
            Loaded(routines, "Loading routines…") { list ->
                val own = list.filter { it.agentId == id }
                if (own.isEmpty()) Note("No routine gives ${agent.name} work on a schedule.")
                for (routine in own) key(routine.id) {
                    DeskRow(AnnotatedString(routine.title), { here.go(RoutineRoute(routine.id)) }, noteLines = Int.MAX_VALUE, line = false,
                        note = "${scheduleWords(routine.schedule)} (${routine.timeZone}) · ${nextWords(routine, here.all.now)}")
                }
            }
            if (!retired) TextLink("New routine") { asking = "routine" }
        }
        GroupName("Recent runs")
        if (allRuns && allAgentRuns.value == null) Loaded(allAgentRuns, "Loading its runs.") {}
        else if (liveRuns.value == null) Loaded(liveRuns, "Loading its runs.") {}
        else if (itsRuns.isEmpty()) Note("${agent.name} has not run yet.")
        for (run in itsRuns) key(run.id) { RunLine(run) }
        if (allRuns || itsRuns.isNotEmpty()) TextLink(if (allRuns) "Recent runs" else "All its runs") { allRuns = !allRuns }
        if (allRuns && (allAgentRuns.value?.size ?: 0) >= runLimit && runLimit < 500) PlainButton("Load older runs") { runLimit = (runLimit + 100).coerceAtMost(500) }
        if (reports.isNotEmpty()) GroupName("Direct reports", reports.size)
        for (report in reports) key(report.id) { Report(report) }
        if (agent.deletedAt == null) Column(Modifier.padding(top = 26.dp)) { AgentConnectors(here, agent, defaults.value) }
    }) { Settings(agent) }

    var creating by rememberSaveable { mutableStateOf(false) }
    val attempt = rememberAttempt(here, id)
    val taskFiles = rememberFiles(here, "new-task/$id")
    if (creating && agent != null) CreateTaskSheet(here, agent, null, "", taskFiles, attempt, { creating = false }) {
        creating = false
        here.go(TaskRoute(it.id))
    }

    Screen(here.onBack, "Team", wide = if (desk) Wide.LIST else Wide.WORDS) {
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
                val acts: @Composable () -> Unit = {
                    val chat = here.all.bots.value?.bots?.find { it.agentId == id }
                    if (agent.adapter !in listOf("http", "process") && agent.deletedAt == null && (!retired || chat?.taskId != null)) {
                        OutlineButton(if (retired) "Read the chat" else "Talk to ${agent.name}", enabled = !work.busy) {
                            val task = chat?.taskId
                            if (task != null) here.openChat(task, here.all.nameOf(id)) else work.run {
                                here.openChat(here.api.chats.open(id).taskId, here.all.nameOf(id))
                            }
                        }
                    }
                    // It has no chat to start one in.
                    if (!retired && agent.adapter in listOf("http", "process")) OutlineButton("Create task", enabled = !work.busy) { creating = true }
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
                if (desk) Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    AgentFace(id, agent.name, ring = line?.ring, mood = Mood.SLEEP.takeIf { retired }, size = 72.dp)
                    Top(title, meta, Modifier.weight(1f)) { acts() }
                } else Say(title) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AgentFace(id, agent.name, ring = line?.ring, mood = Mood.SLEEP.takeIf { retired }, size = 31.dp)
                        Note(meta, Modifier.weight(1f))
                    }
                }
                if (!desk) Actions(Modifier.padding(top = 12.dp)) { acts() }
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
                    if (routerKey.value?.key?.set == false && needsInstallKey(agent)) Raised(Modifier.padding(top = 12.dp)) {
                        Text("Waiting for an OpenRouter key.")
                        Note("${agent.name} starts no run until you add one.")
                        TextLink("Add your OpenRouter key in Settings") { here.go(app.zerohead.mobile.screens.settings.SettingsRoute("tools")) }
                    }
                    if (introductionWaits(agent, itsWork, liveRuns.value.orEmpty())) Note(
                        "${agent.name} is paused. Resume starts its introduction: it reads ${memoryOf(agent)} and writes its instructions." +
                            if (agent.adapter in listOf("http", "process")) "" else " What it says is in its chat.",
                        Modifier.padding(top = 12.dp),
                    )
                    files.value?.let { FileQuestions(here, agent.name, it) { said -> notice = said; files.refresh() } }
                    for (hold in agentHolds(agent, here.all.now)) {
                        val way = { here.go(hold.place.route()) }
                        // One that ends by itself is only said.
                        if (hold.needsYou) Raised(Modifier.padding(top = 12.dp)) {
                            Text(hold.title)
                            Note(hold.ends)
                            OutlineButton(hold.words, onClick = way)
                        } else {
                            Note("${hold.title} ${hold.ends}", Modifier.padding(top = 12.dp))
                            TextLink(hold.words, onClick = way)
                        }
                    }
                }
                if (desk) return@item
                Label("Its tasks")
                if (liveTasks.value == null) Loaded(liveTasks, "Loading its tasks.") {}
                else if (itsTasks.isEmpty()) Note("None yet.")
                else Hairline()
            }
            if (desk) {
                item("parts") { Parts(agent) }
                return@Screen
            }
            items(if (allTasks) itsTasks else itsTasks.take(5), key = { "agent-task/${it.id}" }) { TaskLine(it) }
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
            items(itsRuns, key = { "agent-run/${it.id}" }) { RunLine(it) }
            if (allRuns || itsRuns.isNotEmpty()) item { TextLink(if (allRuns) "Recent runs" else "All its runs") { allRuns = !allRuns } }
            if (allRuns && (allAgentRuns.value?.size ?: 0) >= runLimit && runLimit < 500) item {
                PlainButton("Load older runs") { runLimit = (runLimit + 100).coerceAtMost(500) }
            }
            item {
                Settings(agent)
                if (reports.isNotEmpty()) Label("Direct reports")
            }
            items(reports, key = { "report/${it.id}" }) { Report(it) }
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

private fun memoryOf(agent: Agent) = if (agent.independent) "its own memory" else "company memory"

/** Where what holds an agent is ended. */
internal fun HoldPlace.route(): Any = when (this) {
    HoldPlace.SPENDING -> SpendingRoute
    HoldPlace.USAGE -> UsageRoute
    HoldPlace.RUNS -> RunsRoute
    HoldPlace.PROJECTS -> ProjectsRoute()
}
