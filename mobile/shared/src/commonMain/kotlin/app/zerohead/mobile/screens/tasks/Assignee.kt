package app.zerohead.mobile.screens.tasks

import app.zerohead.mobile.lib.teamPath
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.Option

/** Who has a task. [key] is an agent's ID, `team:` and a team's, or empty for nobody. */
class Assignee private constructor(val key: String) {
    val agent: String? get() = key.takeIf { it.isNotEmpty() && !it.startsWith(TEAM) }
    val team: String? get() = key.takeIf { it.startsWith(TEAM) }?.removePrefix(TEAM)

    companion object {
        private const val TEAM = "team:"

        fun of(key: String) = Assignee(key)

        fun options(agents: List<Agent>, teams: List<Team>): List<Option<String>> = listOf(Option("", "Unassigned")) +
            agents.map { Option(it.id, it.name, group = "Agents") } + teams.map { Option(TEAM + it.id, teamPath(it, teams), group = "Teams") }
    }
}
