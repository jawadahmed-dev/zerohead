package app.zerohead.mobile.data

import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

/** The company's memory, or with [agent] that agent's own. */
fun CompanyApi.memory(agent: String? = null) = MemoryApi(this, agent)

/** Memory pages and skills. */
class MemoryApi internal constructor(private val company: CompanyApi, private val agent: String?) {
    suspend fun pages(): List<MemoryPageInfo> = company.read("memory.list") { whose() }.field("pages")

    suspend fun proposals(): List<MemoryProposal> = company.read("memory.proposals") { whose() }.field("proposals")

    private fun kotlinx.serialization.json.JsonObjectBuilder.whose() {
        agent?.let { put("agent_id", it) }
    }
}

object MemoryChanges {
    /** [agent] as in [memory]: null is the company's. */
    fun pages(event: ServerEvent, agent: String?) = event.name == "memory.changed" && event.id("agent_id") == agent || event.name == "approval.decided"

    fun proposals(event: ServerEvent) =
        event.name == "memory.changed" || event.name == "memory.proposal_created" || event.name == "memory.proposal_resolved"
}
