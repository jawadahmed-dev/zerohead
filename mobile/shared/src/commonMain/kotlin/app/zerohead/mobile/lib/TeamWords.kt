package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team

internal fun teamHeading(agents: List<Agent>, lines: Map<String, AgentLine>): HomeSentence {
    fun people(n: Int) = "${countWord(n)} ${if (n == 1) "agent" else "agents"}"
    val total = agents.size
    val needs = agents.count { lines[it.id]?.needsYou == true }
    val working = agents.count { lines[it.id]?.ring == Ring.WORKING }
    val paused = agents.count { it.status == "paused" }.takeIf { it > 0 }?.let { "${countWord(it)} paused" }
    val inAll = "${capitalize(people(total))} in all"
    return when {
        total == 0 -> HomeSentence("No agents yet.", sub = "Add one, give it a role, and it picks up tasks.")
        needs > 0 -> HomeSentence("", capitalize(people(needs)), if (needs == 1) " needs you." else " need you.",
            listOfNotNull(inAll, working.takeIf { it > 0 }?.let { "${countWord(it)} working" }, paused).joinToString(", ") + ".")
        working > 0 -> HomeSentence("${capitalize(people(working))} ${if (working == 1) "is" else "are"} at work.",
            sub = listOfNotNull(inAll, paused).joinToString(", ") + ". No agent needs you.")
        else -> HomeSentence("${capitalize(people(total))} ${if (total == 1) "is" else "are"} quiet.",
            sub = paused?.let { "Nobody is working, $it. Each reports to you, directly or through its manager." } ?: "Nobody is working and no agent needs you.")
    }
}

internal fun teamRowWords(count: Int, under: Agent?, inside: Team?): String {
    val who = if (count == 0) "Nobody yet" else "${capitalize(countWord(count))} ${if (count == 1) "agent" else "agents"}"
    val where = inside?.let { "inside ${it.name}" } ?: under?.let { "under ${it.name}" } ?: "under you"
    return "$who, $where."
}

internal fun teamDeleteWords(name: String, count: Int, inner: Int, above: String): String {
    val stay = when (count) {
        0 -> "Nobody is in $name."
        1 -> "Its one agent stays, reporting to $above."
        else -> "Its $count agents stay, reporting to $above."
    }
    return stay + when (inner) {
        0 -> ""
        1 -> " Its team moves up to its place."
        else -> " Its teams move up to its place."
    }
}

internal fun agentSubtree(agents: List<Agent>, id: String): Set<String> {
    val inside = mutableSetOf(id)
    do {
        val added = agents.filter { it.reportsTo in inside && it.id !in inside }
        inside.addAll(added.map { it.id })
    } while (added.isNotEmpty())
    return inside
}

internal fun teamSubtree(teams: List<Team>, id: String?): Set<String> {
    if (id == null) return emptySet()
    val inside = mutableSetOf(id)
    do {
        val added = teams.filter { it.parentTeamId in inside && it.id !in inside }
        inside.addAll(added.map { it.id })
    } while (added.isNotEmpty())
    return inside
}
