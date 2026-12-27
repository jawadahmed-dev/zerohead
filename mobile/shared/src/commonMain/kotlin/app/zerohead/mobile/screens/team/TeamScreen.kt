package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun TeamScreen(here: Here) {
    val agents = here.all.agents
    val teams = here.all.teams.value.orEmpty()
    val archived = here.all.archivedAgents
    var sheet by remember(here.company.id) { mutableStateOf<String?>(null) }
    var showingArchive by rememberSaveable(here.company.id) { mutableStateOf(false) }
    var view by rememberSaveable(here.company.id) { mutableStateOf("outline") }
    val roster = agents.value.orEmpty()
    val outline = teamOutline(roster, teams)
    val own = roster.filter { it.independent }
    val heading = if (here.all.result != null) teamHeading(roster, here.all.lines) else null
    Screen(here.onBack) {
        item {
            Say(
                underlined(heading?.before ?: if (here.all.failed) "Team" else "One moment.", heading?.underlined.orEmpty(), heading?.after.orEmpty()),
                heading?.sub ?: "Loading your team.",
            ) {
                Actions(Modifier.padding(top = 16.dp)) {
                    PlainButton("New team") { sheet = "" }
                    MainButton("New agent") { here.go(NewAgentRoute) }
                }
            }
        }
        if (here.all.failed && heading == null) item { Failed("Could not load your team.", onRetry = here.all::retry) }
        live(agents, "Loading your team.") {
            if (outline.isNotEmpty() || own.isNotEmpty()) item {
                Segmented(listOf(Option("outline", "Outline"), Option("flow", "Delegation flow")), view, { view = it }, Modifier.padding(top = 16.dp, bottom = 20.dp))
            }
            if (outline.isNotEmpty()) {
                item {
                    Hairline()
                    ListRow("You", "The owner. Approvals and budgets end with you.", null, noteLines = Int.MAX_VALUE)
                }
                items(outline, key = { row -> when (row) { is OutlineRow.OfAgent -> "agent/${row.agent.id}"; is OutlineRow.OfTeam -> "team/${row.team.id}" } }) { row ->
                    val inset = (row.depth + 1).coerceAtMost(4) * 18
                    when (row) {
                        is OutlineRow.OfAgent -> {
                            val reports = row.manager?.let { manager -> "Reports to ${manager.name}." }
                            val leads = row.reports.takeIf { it.isNotEmpty() }?.let { "Leads ${nameList(it.map(Agent::name))}." }
                            val task = if (view == "flow") here.all.tasks.value.orEmpty().filter { it.open && it.assigneeAgentId == row.agent.id }.size else null
                            TeamAgentRow(here, row.agent, listOfNotNull(reports, leads, task?.let { "$it open ${if (it == 1) "task" else "tasks"}" }), inset)
                        }
                        is OutlineRow.OfTeam -> ListRow(
                            row.team.name, teamRowWords(row.members.size, row.underAgent, row.insideTeam),
                            { sheet = row.team.id }, Modifier.padding(start = inset.dp), noteLines = Int.MAX_VALUE,
                            leading = { Badge(row.team.name.take(1).uppercase()) },
                        )
                    }
                }
            }
            if (own.isNotEmpty()) {
                item { Label("On their own"); Hairline() }
                items(own, key = { "own/${it.id}" }) { agent -> TeamAgentRow(here, agent, listOf("Works for you, with its own memory."), 0) }
            }
        }
        if (archived.isNotEmpty()) item {
            PlainButton("Archived (${archived.size})", Modifier.padding(top = 12.dp)) { showingArchive = !showingArchive }
        }
        if (showingArchive) {
            items(archived, key = { "archived/${it.id}" }) { agent ->
                TeamAgentRow(here, agent,
                    listOfNotNull(agent.archivedAt?.let { "Deleted for good on ${utcDay(it + ARCHIVE_DAYS)}" }), 0, archived = true)
            }
        }
    }
    sheet?.let { selected ->
        val team = teams.find { it.id == selected }
        if (selected.isEmpty() || team != null) TeamSheet(here, team, { sheet = null })
    }
}

internal const val ARCHIVE_DAYS = 30L * 86_400_000L

@Composable
private fun TeamAgentRow(here: Here, agent: Agent, reports: List<String>, inset: Int, archived: Boolean = false) {
    val line = here.all.lines[agent.id]
    val role = listOfNotNull(agent.title.takeIf(String::isNotBlank)?.let(::asSentence)) + reports
    ListRow(agent.name, (role + listOfNotNull(line?.text?.takeIf(String::isNotBlank))).joinToString("\n"),
        { here.go(AgentRoute(agent.id)) }, Modifier.padding(start = inset.dp), noteLines = Int.MAX_VALUE,
        noteColor = if (line?.needsYou == true) Zh.colors.light else Zh.colors.textMuted,
        leading = { AgentFace(agent.id, agent.name, ring = line?.ring, mood = Mood.SLEEP.takeIf { archived }, size = 34.dp) })
}

@Composable
private fun TeamSheet(here: Here, team: Team?, close: () -> Unit) {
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
