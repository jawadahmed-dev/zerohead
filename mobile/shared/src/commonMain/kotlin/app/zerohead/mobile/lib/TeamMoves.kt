package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team

/* Where an agent can be dragged on the page of the teams, as `web/src/components/team/useArrange.tsx`. */

private fun bossOf(agent: Agent, agents: List<Agent>) = agent.reportsTo?.takeIf { id -> agents.any { it.id == id } }

/** Those [agent] can change places with, itself among them: its team, or who is in none and reports to the same one. */
fun matesOf(agents: List<Agent>, teams: List<Team>, agent: Agent): List<Agent> {
    val section = agentsByTeam(agents, teams).firstOrNull { part -> part.agents.any { it.id == agent.id } } ?: return emptyList()
    return section.agents.filter { it.independent == agent.independent && (section.team != null || bossOf(it, agents) == bossOf(agent, agents)) }
}

/** Whether [agent] can go to [team], or to no team when that is null. */
fun canJoin(agents: List<Agent>, teams: List<Team>, agent: Agent, team: Team?): Boolean = when {
    agent.independent || agent.teamId == team?.id -> false
    team == null -> teams.any { it.id == agent.teamId }
    // It cannot report to itself, nor to somebody below it.
    else -> agentAboveTeam(team.id, teams) !in agentSubtree(agents, agent.id)
}

/** All agents in their new order when [agent] is put before or after [target]. */
fun placedBeside(agents: List<Agent>, teams: List<Team>, agent: String, target: String, after: Boolean): List<String> {
    val order = agentsByTeam(agents, teams).flatMap { part -> part.agents.map(Agent::id) }.filter { it != agent }.toMutableList()
    order.add(order.indexOf(target) + if (after) 1 else 0, agent)
    return order
}

/** What moving [agent] to [team] changes, for the question before it. */
fun moveWords(agents: List<Agent>, teams: List<Team>, agent: Agent, team: Team?): Pair<String, String> {
    fun name(id: String?) = agents.firstOrNull { it.id == id }?.name ?: "you"
    return if (team == null) "Take ${agent.name} out of the team?" to "${agent.name} still reports to ${name(bossOf(agent, agents))}."
    else "Move ${agent.name} to ${team.name}?" to "${agent.name} will report to ${name(agentAboveTeam(team.id, teams))}."
}
