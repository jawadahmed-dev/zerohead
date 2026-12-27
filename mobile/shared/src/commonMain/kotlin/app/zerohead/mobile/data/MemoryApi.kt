package app.zerohead.mobile.data

import app.zerohead.mobile.model.MemoryChangePage
import app.zerohead.mobile.model.MemoryHit
import app.zerohead.mobile.model.MemoryGraph
import app.zerohead.mobile.model.MemoryPage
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

    suspend fun graph(): MemoryGraph = company.read("memory.graph").whole()

    suspend fun page(path: String): MemoryPage = company.read("memory.read") {
        whose()
        put("path", path)
    }.field("page")

    suspend fun search(query: String, folder: String? = null, recall: Boolean = false): List<MemoryHit> =
        company.read("memory.search") {
            whose()
            put("query", query)
            if (agent != null) put("both", true)
            folder?.let { put("folder", it) }
            if (recall) put("recency_weighted", true)
        }.field("hits")

    suspend fun changes(path: String? = null, before: String? = null): MemoryChangePage =
        company.read("memory.changes") {
            whose()
            path?.let { put("path", it) }
            before?.let { put("before", it) }
        }.whole()

    suspend fun diff(id: String): String = company.read("memory.change_diff") {
        whose()
        put("change_id", id)
    }.field("diff")

    suspend fun write(path: String, text: String, revision: String, note: String) {
        company.change("memory.write") {
            whose()
            put("path", path)
            put("content", text)
            put("base_revision", revision)
            if (note.isNotBlank()) put("message", note.trim())
        }
    }

    suspend fun delete(path: String, revision: String) {
        company.change("memory.delete") {
            whose()
            put("path", path)
            put("base_revision", revision)
        }
    }

    suspend fun undo(id: String) {
        company.change("memory.undo") {
            whose()
            put("change_id", id)
        }
    }

    suspend fun review(id: String, approve: Boolean, reason: String = "") {
        company.change(if (approve) "memory.approve" else "memory.reject") {
            whose()
            put("proposal_id", id)
            if (!approve && reason.isNotBlank()) put("reason", reason.trim())
        }
    }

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
