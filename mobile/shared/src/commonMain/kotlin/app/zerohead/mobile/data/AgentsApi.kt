package app.zerohead.mobile.data

import app.zerohead.mobile.model.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.agents get() = AgentsApi(this)
val CompanyApi.teams get() = TeamsApi(this)
val Computer.models get() = AgentModelsApi(this)

class AgentsApi internal constructor(private val company: CompanyApi) {
    /** Those that can work. Archived and deleted ones are not in it. */
    suspend fun list(): List<Agent> = company.read("agents.list").field("agents")

    internal suspend fun archived(): List<Agent> = company.read("agents.list") { put("archived", true) }.field("agents")

    suspend fun get(agent: String): Agent = company.read("agents.get") { put("agent_id", agent) }.field("agent")

    suspend fun create(fields: JsonObject): Agent = company.change("agents.create") {
        fields.forEach { (key, value) -> put(key, value) }
    }.field("agent")

    suspend fun update(agent: String, fields: JsonObject): Agent = company.change("agents.update") {
        fields.forEach { (key, value) -> put(key, value) }
        put("agent_id", agent)
    }.field("agent")

    suspend fun archive(agent: String): Agent = company.change("agents.archive") { put("agent_id", agent) }.field("agent")

    suspend fun restore(agent: String): Agent = company.change("agents.restore") { put("agent_id", agent) }.field("agent")

    suspend fun delete(agent: String) {
        company.change("agents.delete") { put("agent_id", agent) }
    }

    /** The order they are listed in on every device: all of them, first to last. */
    suspend fun arrange(agents: List<String>) {
        company.change("agents.arrange") { put("agent_ids", JsonArray(agents.map(::JsonPrimitive))) }
    }

    suspend fun run(agent: String) {
        company.change("agents.run_now") { put("agent_id", agent) }
    }

    suspend fun recentRuns(agent: String, limit: Int): List<Run> = company.read("runs.list") {
        put("agent_id", agent)
        put("limit", limit)
    }.field("runs")

    suspend fun connectorGrants(agent: String): List<AgentConnectorGrant> = company.read("connectors.grants") {
        put("agent_id", agent)
    }.field("grants")

    suspend fun connectorCalls(agent: String, before: String? = null): AgentConnectorCalls = company.read("connectors.calls") {
        put("agent_id", agent)
        if (before != null) put("before", before)
    }.whole()

    /** Both files, or with [path] that one alone with all it holds, which a computer below level 90 does not know. */
    suspend fun files(agent: String, path: String? = null): AgentBotFiles = company.read("bot_files.get") {
        put("agent_id", agent)
        path?.let { put("path", it) }
    }.whole()

    suspend fun fileAccess(agent: String, revision: Long, companyRead: Boolean): AgentBotFiles = company.change("bot_files.set_access") {
        put("agent_id", agent)
        put("expected_revision", revision)
        put("company_read", companyRead)
    }.whole()

    suspend fun resolveFile(agent: String, revision: Long, review: String, hash: String?, decision: String): AgentBotFiles =
        company.change("bot_files.resolve") {
            put("agent_id", agent)
            put("expected_revision", revision)
            put("review_id", review)
            if (hash != null) put("observed_hash", hash)
            put("decision", decision)
        }.whole()

    suspend fun saveNotes(agent: String, shown: String, content: String) {
        val path = "memory.md"
        val page = company.read("memory.read") {
            put("agent_id", agent)
            put("path", path)
        }.jsonObject.getValue("page").jsonObject
        require(page.getValue("content").jsonPrimitive.content == shown) { "These notes changed in the meantime. Look at them again." }
        company.change("memory.write") {
            put("agent_id", agent)
            put("path", path)
            put("content", content)
            put("base_revision", page.getValue("revision"))
        }
    }

    /** Archived and deleted ones, whose names old runs and tasks still need. */
    suspend fun gone(): List<Agent> = listOf("archived", "deleted").flatMap { which ->
        company.read("agents.list") { put(which, true) }.field<List<Agent>>("agents")
    }
}

class TeamsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Team> = company.read("teams.list").field("teams")

    suspend fun create(name: String, place: JsonObject): Team = company.change("teams.create") {
        put("name", name)
        put("place", place)
    }.field("team")

    suspend fun update(team: String, name: String?, place: JsonObject?): Team = company.change("teams.update") {
        put("team_id", team)
        if (name != null) put("name", name)
        if (place != null) put("place", place)
    }.field("team")

    suspend fun delete(team: String) {
        company.change("teams.delete") { put("team_id", team) }
    }
}

class AgentModelsApi internal constructor(private val computer: Computer) {
    suspend fun catalogs(refresh: Boolean = false): List<AgentModelCatalog> = computer.read("harness.models") {
        if (refresh) put("refresh", true)
    }.field("catalogs")

    suspend fun openRouter(refresh: Boolean = false): AgentModelCatalog {
        val said = computer.read("openrouter.models") { if (refresh) put("refresh", true) }.whole<JsonObject>()
        return JsonObject(said + ("harness" to JsonPrimitive("openrouter"))).whole()
    }
}

object AgentChanges {
    fun grants(event: ServerEvent) = event.name == "connector.granted" || event.name == "connector.revoked" || event.name == "connector.deleted"

    fun calls(event: ServerEvent) = event.name == "connector.call"

    fun files(event: ServerEvent, agent: String) = event.name == "bot_files.changed" && event.id("agent_id") == agent

    fun models(event: ServerEvent) = event.name == "harness.models_updated" || event.name == "openrouter.models_updated"
    /** Also what holds them, which budgets, usage and the fallback models decide. */
    fun list(event: ServerEvent) = event.name.startsWith("agent.") || event.name.startsWith("budget.") ||
        event.name.startsWith("usage.") || event.name == "fallback.changed" || event.name.startsWith("team.")

    fun gone(event: ServerEvent) = event.name.startsWith("agent.")

    fun teams(event: ServerEvent) = event.name == "team.updated" || event.name == "team.deleted"
}
