package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun TeamScreen(here: Here) {
    if (Zh.desk) return DeskTeam(here)
    val agents = here.all.agents
    val teams = here.all.teams.value.orEmpty()
    val archived = here.all.archivedAgents
    var sheet by remember(here.company.id) { mutableStateOf<String?>(null) }
    var showingArchive by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var view by rememberSaveable(here.company.id) { mutableStateOf("outline") }
    val roster = agents.value.orEmpty()
    val outline = teamOutline(roster, teams)
    val own = roster.filter { it.independent }
    val openWork = here.all.tasks.value.orEmpty().filter { it.open && it.kind != "chat" }
    val given = remember(here.all.tasks.value, roster, teams) { handoffs(here.all.tasks.value.orEmpty(), roster, teams) }
    val runningTasks = here.all.runs.value.orEmpty().filter { it.status == "running" }.mapNotNull { it.taskId }.toSet()
    val waitingTasks = (here.all.approvals.value.orEmpty().filter { it.status == "pending" }.mapNotNull { it.taskId } +
        teamTasksWaiting(openWork, roster, teams).map { it.task.id }).toSet()
    val arrange = rememberArrange(here)

    fun moves(agent: Agent): (@Composable () -> Unit)? = if (!arrange.on || view == "flow") null else { -> arrange.Arrows(agent) }
    val heading = if (here.all.result != null) teamHeading(roster, here.all.lines) else null
    Screen(here.onBack) {
        item {
            Say(
                underlined(heading?.before ?: if (here.all.failed) "Team" else "One moment.", heading?.underlined.orEmpty(), heading?.after.orEmpty()),
                heading?.sub ?: "Loading your team.",
            ) {
                Actions(Modifier.padding(top = 16.dp)) {
                    MainButton("New agent") { here.go(NewAgentRoute) }
                    PlainButton("New team") { sheet = "" }
                    PlainButton(MOVE_BOT) { here.go(MoveBotRoute) }
                }
            }
        }
        if (here.all.failed && heading == null) item { Failed("Could not load your team.", onRetry = here.all::retry) }
        live(agents, "Loading your team.") {
            if (outline.isNotEmpty() || own.isNotEmpty()) item {
                Actions(Modifier.padding(top = 16.dp, bottom = 10.dp)) {
                    Inset(listOf(Option("outline", "Outline"), Option("flow", "Delegation flow")), view, { view = it })
                    if (view == "outline") arrange.Toggle()
                }
                arrange.error?.let { Note(it, Modifier.padding(bottom = 8.dp)) }
                if (view == "flow" && outline.isNotEmpty()) {
                    val going = given.count { it.task.id in runningTasks }
                    val waiting = given.count { it.task.id in waitingTasks }
                    Note(if (given.isEmpty()) "No active delegations right now. Reporting lines and teams are shown below." else listOfNotNull(
                        "${given.size} active ${if (given.size == 1) "handoff" else "handoffs"}",
                        "$going running".takeIf { going > 0 }, "$waiting needs you".takeIf { waiting > 0 },
                    ).joinToString(" · "), Modifier.padding(bottom = 8.dp))
                }
            }
            if (outline.isNotEmpty()) {
                item("you") {
                    Box(Modifier.fillMaxWidth().dotted(Zh.colors.fieldLine, lineAt(0), from = 16.dp)) {
                        Knot(Modifier.padding(start = lineAt(0) - 6.5.dp, top = 9.dp), strong = true)
                        Column(Modifier.padding(start = lineAt(0) + 20.dp, top = 4.dp, bottom = 6.dp)) {
                            Text("You", style = Zh.type.label.copy(fontSize = 17.sp))
                            Note("The owner. Approvals and budgets end with you.")
                        }
                    }
                }
                itemsIndexed(outline, key = { _, row -> row.key }) { at, row ->
                    when (row) {
                        is OutlineRow.OfAgent -> {
                            val reports = row.manager?.let { manager -> "Reports to ${manager.name}." }
                            val leads = row.reports.takeIf { it.isNotEmpty() }?.let { "Leads ${nameList(it.map(Agent::name))}." }
                            Column(Modifier.onTree(outline, at, TURN)) {
                                TeamAgentRow(here, row.agent, listOfNotNull(reports, leads), moves = moves(row.agent))
                                if (view == "flow") Handoffs(here, given.filter { it.task.assigneeAgentId == row.agent.id }, runningTasks, waitingTasks, 24, line = false)
                            }
                        }
                        is OutlineRow.OfTeam -> Column(Modifier.onTree(outline, at, null)) {
                            Column(Modifier.fillMaxWidth().press { sheet = row.team.id }.heightIn(min = Finger).padding(start = 4.dp, top = 11.dp, bottom = 8.dp)) {
                                Text(row.team.name, style = Zh.type.label.copy(fontSize = 17.sp))
                                Note(teamRowWords(row.members.size, row.underAgent, row.insideTeam))
                            }
                            if (view == "flow") Handoffs(here, given.filter { it.task.assigneeTeamId == row.team.id }, runningTasks, waitingTasks, 0, line = false)
                        }
                    }
                }
            }
            if (own.isNotEmpty()) {
                item { Label("On their own") }
                items(own, key = { "own/${it.id}" }) { agent ->
                    TeamAgentRow(here, agent, listOf("Works for you, with its own memory."), moves = moves(agent))
                    if (view == "flow") Handoffs(here, given.filter { it.task.assigneeAgentId == agent.id }, runningTasks, waitingTasks, 24, line = false)
                }
            }
        }
        if (archived.isNotEmpty()) item {
            PlainButton("Archived (${archived.size})", Modifier.padding(top = 12.dp)) { showingArchive = !showingArchive }
        }
        if (showingArchive) {
            items(archived, key = { "archived/${it.id}" }) { agent ->
                TeamAgentRow(here, agent,
                    listOfNotNull(agent.archivedAt?.let { "Deleted for good on ${utcDay(it + ARCHIVE_DAYS)}" }), archived = true)
            }
        }
    }
    sheet?.let { selected ->
        val team = teams.find { it.id == selected }
        if (selected.isEmpty() || team != null) TeamSheet(here, team, { sheet = null })
    }
}

internal const val ARCHIVE_DAYS = 30L * 86_400_000L

/** Where the line of the ones at [depth] comes down. The deepest ones share one. */
@Composable
private fun lineAt(depth: Int): Dp = 9.dp + (if (largeLetters) 14.dp else 26.dp) * depth.coerceAtMost(4)

/** The lines that go past this row of the tree, the branch to it, and where those under it begin. [face] is where its face stands, or null for a team. */
@Composable
private fun Modifier.onTree(rows: List<OutlineRow>, at: Int, face: Dp?): Modifier {
    val depth = rows[at].depth
    val color = Zh.colors.fieldLine
    fun goesOn(level: Int) = rows.drop(at + 1).firstOrNull { it.depth <= level }?.depth == level
    val turn = face ?: 23.dp
    var lines: Modifier = this.fillMaxWidth()
    for (level in 0..<depth) if (goesOn(level) && lineAt(level) != lineAt(depth)) lines = lines.dotted(color, lineAt(level))
    lines = lines.dotted(color, lineAt(depth), to = if (goesOn(depth)) null else turn, until = if (face == null) null else lineAt(depth) + 16.dp, turn = turn)
    if (rows.getOrNull(at + 1)?.let { it.depth > depth } == true && lineAt(depth + 1) != lineAt(depth)) lines = lines.dotted(color, lineAt(depth + 1), from = if (face == null) 46.dp else turn + 30.dp)
    val here = lineAt(depth)
    val page = Zh.colors.page
    if (face == null) lines = lines.drawBehind {
        val middle = Offset(here.toPx(), turn.toPx())
        drawCircle(page, 6.5.dp.toPx(), middle)
        drawCircle(color, 5.25.dp.toPx(), middle, style = Stroke(2.5.dp.toPx()))
    }
    return lines.padding(start = here + 18.dp)
}

@Composable
private fun TeamAgentRow(here: Here, agent: Agent, reports: List<String>, archived: Boolean = false, moves: (@Composable () -> Unit)? = null) {
    val line = here.all.lines[agent.id]
    val role = listOfNotNull(agent.title.takeIf(String::isNotBlank)?.let(::asSentence)) + reports
    Row(Modifier.fillMaxWidth().press(shape = CardShape) { here.go(AgentRoute(agent.id)) }.heightIn(min = TURN * 2), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(44.dp, TURN * 2), Alignment.Center) { AgentFace(agent.id, agent.name, ring = line?.ring, mood = Mood.SLEEP.takeIf { archived }, size = 34.dp) }
        Column(Modifier.weight(1f).padding(top = 11.dp, bottom = 10.dp), Arrangement.spacedBy(1.dp)) {
            Text(agent.name, style = Zh.type.body.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(650)))
            if (role.isNotEmpty()) Note(role.joinToString(" "))
            if (line != null && line.short.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                if (line.ring == Ring.WORKING) Dot(Tone.ALIVE)
                Text(line.short, style = Zh.type.body.copy(fontSize = 14.sp, lineHeight = 19.sp), color = if (line.needsYou) Zh.colors.light else Zh.colors.textSecondary)
            }
        }
        if (moves != null) Row(Modifier.padding(top = 12.dp)) { moves() }
    }
}

private val OutlineRow.key get() = when (this) {
    is OutlineRow.OfAgent -> "agent/${agent.id}"
    is OutlineRow.OfTeam -> "team/${team.id}"
}

internal val OutlineBox.key get() = when (val row = row) {
    is OutlineRow.OfAgent -> "agent/${row.agent.id}"
    is OutlineRow.OfTeam -> "team/${row.team.id}"
}

@Composable
internal fun branch(inset: Int): Modifier {
    if (inset == 0) return Modifier
    val line = Zh.colors.line
    return Modifier.drawBehind {
        val left = (inset.dp - 11.dp).toPx()
        val top = minOf(size.height, 33.dp.toPx())
        drawLine(line, Offset(left, 0f), Offset(left, top), strokeWidth = 1.dp.toPx())
        drawLine(line, Offset(left, top), Offset(inset.dp.toPx() - 3.dp.toPx(), top), strokeWidth = 1.dp.toPx())
    }.padding(start = inset.dp)
}

@Composable
internal fun Handoffs(here: Here, work: List<Handoff>, running: Set<String>, waiting: Set<String>, inset: Int, line: Boolean = true) {
    val ordered = work.sortedWith(compareBy<Handoff> {
        when (it.task.id) { in waiting -> 0; in running -> 1; else -> 2 }
    }.thenByDescending { it.task.updatedAt })
    for (given in ordered) {
        val task = given.task
        val status = when (task.id) {
            in waiting -> if (task.assigneeTeamId != null && task.askedAgentId == null) "Pick an agent" else "Waiting on you"
            in running -> "Working"
            else -> given.routing?.let { "Routing via $it" } ?: taskStatus(task.status)
        }
        ListRow(task.title, listOf("Task ${task.number}", given.detail, status).filter(String::isNotEmpty).joinToString(" · "), { here.go(TaskRoute(task.id)) },
            Modifier.padding(start = (inset + 20).dp), noteLines = Int.MAX_VALUE, line = line,
            noteColor = if (task.id in waiting) Zh.colors.light else if (task.id in running) Zh.colors.water else Zh.colors.textMuted)
    }
}

@Composable
internal fun TeamSheet(here: Here, team: Team?, close: () -> Unit) {
    val work = rememberWork()
    val teams = here.all.teams.value.orEmpty()
    val agents = here.all.agentList
    val inside = teamSubtree(teams, team?.id)
    val initial = team?.parentTeamId?.let { "team:$it" } ?: team?.parentAgentId?.let { "agent:$it" } ?: "top"
    var name by remember(team?.id) { mutableStateOf(team?.name.orEmpty()) }
    var place by remember(team?.id) { mutableStateOf(initial) }
    var error by remember(team?.id) { mutableStateOf<String?>(null) }
    var delete by remember(team?.id) { mutableStateOf(false) }
    val members = agents.filter { team != null && it.teamId == team.id }
    fun refresh() { here.all.teams.refresh(); here.all.agents.refresh() }
    if (delete && team != null) {
        val above = agentAboveTeam(team.id, teams)?.let(here.all::nameOf) ?: "you"
        ConfirmSheet("Delete ${team.name}?", teamDeleteWords(team.name, members.size, teams.count { it.parentTeamId == team.id }, above),
            "Delete team", { delete = false }, calm = true) {
            here.api.teams.delete(team.id)
            refresh()
            close()
        }
    } else {
        Sheet(
            team?.name ?: "New team", close,
            lead = if (team == null) "Its people report to the agent it sits under." else teamRowWords(
                members.size, agents.find { it.id == team.parentAgentId }, teams.find { it.id == team.parentTeamId },
            ),
            busy = work.busy, error = error ?: work.error,
            out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
            more = if (team == null) null else { { PlainButton("Delete team", enabled = !work.busy) { delete = true } } },
            main = {
                MainButton(if (team == null) "Create team" else "Save", enabled = !work.busy) {
                    val clean = name.trim()
                    error = if (clean.isEmpty()) "A team needs a name." else null
                    if (error == null) {
                        if (team != null && clean == team.name && place == initial) close()
                        else work.run {
                            val wire = buildJsonObject {
                                if (place.startsWith("agent:")) put("agent_id", place.substringAfter(':'))
                                if (place.startsWith("team:")) put("team_id", place.substringAfter(':'))
                            }
                            if (team == null) here.api.teams.create(clean, wire)
                            else here.api.teams.update(team.id, clean.takeIf { it != team.name }, wire.takeIf { place != initial })
                            refresh()
                            close()
                        }
                    }
                }
            },
        ) {
            Field("Name") { Input(name, { name = it.take(80) }, "Name", enabled = !work.busy) }
            val options = listOf(Option("top", "You, at the top")) +
                agents.filter { !it.independent && it.teamId !in inside }.sortedBy { it.createdAt }.map { Option("agent:${it.id}", it.name, group = "Under an agent") } +
                teams.filter { it.id !in inside }.sortedBy { it.createdAt }.map { Option("team:${it.id}", teamPath(it, teams), group = "Inside a team") }
            PickRow("Sits under", options, place, { place = it }, hint = "Everyone in it reports to the nearest agent above it.", enabled = !work.busy)
            if (team != null) {
                val people = teamPeople(team.id, agents, teams).map(Agent::id).toSet()
                val total = totalCosts(here.all.costs.value.orEmpty().filter { it.agentId in people })
                val amount = if (total.countedE7 == 0L && total.hasUnpriced) "no priced usage" else money(total.countedE7)
                val budget = here.all.budgets.value?.budgets?.find { it.teamId == team.id }
                Note(if (budget == null) "No budget. $amount this month." else "Budget: $amount of ${money(budget.limitE7)} this month")
                TextLink(if (budget == null) "Set one in Spending" else "Change it in Spending") { close(); here.sections.open(Section.SPENDING) }
            }
        }
    }
}
