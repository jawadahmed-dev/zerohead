package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team

/* Where a team sits and the order agents are drawn in, as `web/src/lib/teams.ts`. */

private val teamByAge = compareBy<Team>({ it.createdAt }, { it.name }, { it.id })

/** One row of the org tree. [depth] is 0 at the top, and one more for each agent or team it sits under. */
sealed interface OutlineRow {
    val depth: Int

    data class OfAgent(val agent: Agent, override val depth: Int, val manager: Agent?, val reports: List<Agent>, val team: Team?) : OutlineRow

    data class OfTeam(val team: Team, override val depth: Int, val members: List<Agent>, val underAgent: Agent?, val insideTeam: Team?) : OutlineRow
}

/**
 * The org tree with its teams, in the order it is drawn. Under an agent: its reports that are in no
 * team, then its teams. Inside a team: its people, each with what is under them, then its teams.
 * The agents keep the order they came in, which the owner chooses, and the teams go by age. Agents on their own are not in it, and what a loop would lose stands at the top.
 */
fun teamOutline(all: List<Agent>, allTeams: List<Team>): List<OutlineRow> {
    val agents = all.filter { !it.independent }
    val teams = allTeams.sortedWith(teamByAge)
    val agentById = agents.associateBy { it.id }
    val teamById = teams.associateBy { it.id }
    fun teamOf(agent: Agent) = agent.teamId?.let(teamById::get)
    fun managerOf(agent: Agent) = agent.reportsTo?.takeIf { it != agent.id }?.let(agentById::get)
    fun placeOf(team: Team) = team.parentAgentId?.let(agentById::get)?.id ?: team.parentTeamId?.let(teamById::get)?.id

    val members = agents.filter { teamOf(it) != null }.groupBy { it.teamId }
    val loose = agents.filter { teamOf(it) == null }
    val reports = loose.filter { managerOf(it) != null }.groupBy { it.reportsTo }
    val inside = teams.groupBy(::placeOf)

    val rows = mutableListOf<OutlineRow>()
    val seen = mutableSetOf<String>()
    fun visit(team: Team, depth: Int, visitAgent: (Agent, Int) -> Unit) {
        if (!seen.add(team.id)) return
        val people = members[team.id].orEmpty()
        rows += OutlineRow.OfTeam(team, depth, people, team.parentAgentId?.let(agentById::get), team.parentTeamId?.let(teamById::get))
        people.forEach { visitAgent(it, depth + 1) }
        inside[team.id].orEmpty().forEach { visit(it, depth + 1, visitAgent) }
    }
    fun visit(agent: Agent, depth: Int) {
        if (!seen.add(agent.id)) return
        val under = reports[agent.id].orEmpty()
        rows += OutlineRow.OfAgent(agent, depth, agent.reportsTo?.let(agentById::get), under, teamOf(agent))
        under.forEach { visit(it, depth + 1) }
        inside[agent.id].orEmpty().forEach { visit(it, depth + 1, ::visit) }
    }
    loose.filter { managerOf(it) == null }.forEach { visit(it, 0) }
    inside[null].orEmpty().forEach { visit(it, 0, ::visit) }
    agents.forEach { visit(it, 0) }
    teams.forEach { visit(it, 0, ::visit) }
    return rows
}

/** A row, and for a team everything under it, which moves in with it. */
class OutlineBox(val row: OutlineRow, val inside: List<OutlineBox>)

fun teamBoxes(rows: List<OutlineRow>): List<OutlineBox> {
    val boxes = mutableListOf<OutlineBox>()
    var at = 0
    while (at < rows.size) {
        val row = rows[at]
        var end = at + 1
        if (row is OutlineRow.OfTeam) while (end < rows.size && rows[end].depth > row.depth) end++
        boxes += OutlineBox(row, teamBoxes(rows.subList(at + 1, end)))
        at = end
    }
    return boxes
}

/**
 * All agents in their new order when [agent] goes one place up (-1) or down (1) among those it stands
 * with: its team, or the ones in no team under the same agent. Null when it is first or last there.
 */
fun stepped(agents: List<Agent>, teams: List<Team>, agent: Agent, by: Int): List<String>? {
    val known = agents.map { it.id }.toSet()
    fun boss(one: Agent) = one.reportsTo?.takeIf { it in known }
    val sections = agentsByTeam(agents, teams)
    val section = sections.first { part -> part.agents.any { it.id == agent.id } }
    val mates = section.agents.filter { it.independent == agent.independent && (section.team != null || boss(it) == boss(agent)) }
    val target = mates.getOrNull(mates.indexOfFirst { it.id == agent.id } + by) ?: return null
    return placeBeside(sections.flatMap { part -> part.agents.map(Agent::id) }, agent.id, target.id, after = by > 0)
}

/** [order] with [id] taken out and put right before or after [target]. */
fun placeBeside(order: List<String>, id: String, target: String, after: Boolean): List<String> {
    val rest = order - id
    val at = rest.indexOf(target)
    return if (at < 0) order else rest.take(if (after) at + 1 else at) + id + rest.drop(if (after) at + 1 else at)
}

/** Whether [agent] can go to [team], or out of every team for null. Never into one it is itself above of, and never one that works on its own. */
fun canJoin(agent: Agent, team: Team?, teams: List<Team>): Boolean = when {
    agent.independent || agent.teamId == team?.id -> false
    team == null -> teams.any { it.id == agent.teamId }
    else -> agentAboveTeam(team.id, teams) != agent.id
}

/** A team's name with the teams it sits inside: "Developers › Frontend". */
fun teamPath(team: Team, teams: List<Team>): String {
    val path = mutableListOf(team)
    while (true) {
        val parent = path.first().parentTeamId?.let { id -> teams.firstOrNull { it.id == id } } ?: break
        if (path.any { it.id == parent.id }) break
        path.add(0, parent)
    }
    return path.joinToString(" › ") { it.name }
}

class TeamSection(val team: Team?, val agents: List<Agent>)

/** Agents in no team first, then each team that has people, all in the order of the tree. */
fun agentsByTeam(agents: List<Agent>, teams: List<Team>): List<TeamSection> {
    val rows = teamOutline(agents, teams)
    val order = rows.filterIsInstance<OutlineRow.OfAgent>().withIndex().associate { (at, row) -> row.agent.id to at }
    val sorted = agents.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    val known = teams.map { it.id }.toSet()
    val sections = listOf(TeamSection(null, sorted.filter { it.teamId !in known })) +
        rows.filterIsInstance<OutlineRow.OfTeam>().map { row -> TeamSection(row.team, sorted.filter { it.teamId == row.team.id }) }
    return sections.filter { it.agents.isNotEmpty() }
}

/** The agent above a team: the nearest one it sits under, going up. Null is the owner. */
fun agentAboveTeam(team: String, teams: List<Team>): String? {
    val seen = mutableSetOf<String>()
    var now = teams.firstOrNull { it.id == team }
    while (now != null && seen.add(now.id)) {
        now.parentAgentId?.let { return it }
        val parent = now.parentTeamId
        now = teams.firstOrNull { it.id == parent }
    }
    return null
}

/** The people a team's budget counts: those in it and in the teams inside it. */
fun teamPeople(team: String, agents: List<Agent>, teams: List<Team>): List<Agent> {
    val inside = mutableSetOf(team)
    do {
        val more = teams.filter { it.parentTeamId in inside && it.id !in inside }.onEach { inside += it.id }
    } while (more.isNotEmpty())
    return agents.filter { it.teamId in inside }
}

class TeamTask(val task: Task, val team: Team)

/**
 * Tasks given to a team that wait for the owner to pick somebody: open, and there is no agent above
 * the team that is active and was asked.
 */
fun teamTasksWaiting(tasks: List<Task>, agents: List<Agent>, teams: List<Team>): List<TeamTask> = tasks.mapNotNull { task ->
    val team = task.takeIf { it.open }?.assigneeTeamId?.let { id -> teams.firstOrNull { it.id == id } } ?: return@mapNotNull null
    val above = agentAboveTeam(team.id, teams)
    val asked = agents.firstOrNull { it.id == task.askedAgentId && it.status == "active" }
    if (above != null && asked?.id == above) null else TeamTask(task, team)
}

/** One open task as work given on: who it came from, and what it is a part of. [routing] is the agent asked to place a team's task. */
class Handoff(val task: Task, val detail: String, val routing: String? = null)

/** The open work that was given on, as `web/src/lib/orgFlow.ts` picks it. An agent's own task without parts is not. */
fun handoffs(tasks: List<Task>, agents: List<Agent>, teams: List<Team>): List<Handoff> {
    val agentById = agents.associateBy { it.id }
    val teamById = teams.associateBy { it.id }
    val taskById = tasks.associateBy { it.id }
    val open = tasks.filter { it.open && it.kind != "chat" }
    val parts = open.mapNotNull { it.parentTaskId }.groupingBy { it }.eachCount()
    val waiting = teamTasksWaiting(tasks, agents, teams).mapTo(mutableSetOf()) { it.task.id }
    fun name(id: String) = agentById[id]?.name ?: "An agent"
    return open.mapNotNull { task ->
        val parent = task.parentTaskId?.let(taskById::get)
        val creator = task.createdBy.takeIf { it.startsWith("agent:") }?.removePrefix("agent:")
        val owner = task.createdBy == "user"
        val subtasks = parts[task.id] ?: 0
        val team = task.assigneeTeamId?.let(teamById::get)
        val from = if (team != null) creator?.let(::name) ?: if (owner) "You" else parent?.assigneeAgentId?.let(::name)
        else {
            val assignee = task.assigneeAgentId?.let(agentById::get) ?: return@mapNotNull null
            val other = creator?.takeIf { it != assignee.id }
            if (!owner && other == null && task.parentTaskId == null && subtasks == 0) return@mapNotNull null
            other?.let(::name)
                ?: parent?.assigneeAgentId?.takeIf { it != assignee.id }?.let(::name)
                ?: parent?.assigneeTeamId?.let(teamById::get)?.name
                ?: if (owner) "You" else null
        }
        Handoff(
            task,
            listOfNotNull(
                from?.let { "From $it" },
                parent?.let { "Subtask of #${it.number}" },
                "$subtasks open ${if (subtasks == 1) "subtask" else "subtasks"}".takeIf { subtasks > 0 },
            ).joinToString(" · "),
            task.askedAgentId?.takeIf { team != null && task.id !in waiting }?.let(agentById::get)?.name,
        )
    }
}
