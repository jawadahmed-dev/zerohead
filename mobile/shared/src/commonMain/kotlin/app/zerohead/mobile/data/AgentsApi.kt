package app.zerohead.mobile.data

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.agents get() = AgentsApi(this)
val CompanyApi.teams get() = TeamsApi(this)

class AgentsApi internal constructor(private val company: CompanyApi) {
    /** Those that can work. Archived and deleted ones are not in it. */
    suspend fun list(): List<Agent> = company.read("agents.list").field("agents")

    /** Archived and deleted ones, whose names old runs and tasks still need. */
    suspend fun gone(): List<Agent> = listOf("archived", "deleted").flatMap { which ->
        company.read("agents.list") { put(which, true) }.field<List<Agent>>("agents")
    }
}

class TeamsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Team> = company.read("teams.list").field("teams")
}

object AgentChanges {
    /** Also what holds them, which budgets, usage and the fallback models decide. */
    fun list(event: ServerEvent) = event.name.startsWith("agent.") || event.name.startsWith("budget.") ||
        event.name.startsWith("usage.") || event.name == "fallback.changed" || event.name.startsWith("team.")

    fun gone(event: ServerEvent) = event.name.startsWith("agent.")

    fun teams(event: ServerEvent) = event.name == "team.updated" || event.name == "team.deleted"
}
