package app.zerohead.mobile.data

import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.ApprovalPayload
import app.zerohead.mobile.model.Inbox
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val CompanyApi.inbox get() = InboxApi(this)
val CompanyApi.approvals get() = ApprovalsApi(this)

class InboxApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): Inbox = company.read("inbox.list").whole()

    suspend fun markRead(item: String) {
        company.change("inbox.mark_read") { put("item_id", item) }
    }

    suspend fun markTarget(task: String? = null, run: String? = null) {
        require(task != null || run != null)
        company.change("inbox.mark_read") {
            task?.let { put("task_id", it) }
            run?.let { put("run_id", it) }
        }
    }

    suspend fun markAllRead() {
        company.change("inbox.mark_all_read")
    }

    /** As [AgentsApi.files]. */
    suspend fun botFiles(agent: String, path: String? = null): JsonObject = company.read("bot_files.get") {
        put("agent_id", agent)
        path?.let { put("path", it) }
    }.whole()

    suspend fun resolveBotFile(agent: String, review: String, revision: Long, observed: String?, decision: String): JsonObject =
        company.change("bot_files.resolve") {
            put("agent_id", agent)
            put("review_id", review)
            put("expected_revision", revision)
            observed?.let { put("observed_hash", it) }
            put("decision", decision)
        }.whole()

    suspend fun decideProposal(proposal: String, agent: String?, approve: Boolean) {
        if (approve) company.change("memory.approve") {
            put("proposal_id", proposal)
            agent?.let { put("agent_id", it) }
        } else company.change("memory.reject") {
            put("proposal_id", proposal)
            agent?.let { put("agent_id", it) }
        }
    }

    /** Also closes the item. A decision needs one of its options as [choice]. */
    suspend fun answer(item: String, choice: String?, body: String?): InboxItem = company.change("inbox.answer") {
        put("item_id", item)
        choice?.let { put("choice", it) }
        body?.let { put("body", it) }
    }.field("item")

    /** Allows more runs for something that reached its limit. A second press for the same limit adds nothing. */
    suspend fun continueRuns(root: String, revision: Long) {
        company.change("roots.continue") {
            put("root_id", root)
            put("expected_revision", revision)
            put("request_id", "continue:$revision")
        }
    }
}

private val approvalFields = setOf(
    "id", "kind", "title", "details", "agent_id", "run_id", "task_id", "blocked_task", "status", "decided_by", "decided_at", "reason",
    "external", "hire", "delete", "handoff", "ask", "routine_times", "created_at", "updated_at",
)

/** What stands inside a request, as far as this app knows it. A hire is kept whole and shows what it has no words for. */
private val insideApproval = mapOf(
    "external" to setOf("connector_id", "connector_name", "tool", "exposed_name", "arguments_summary", "arguments_digest", "used_at", "expires_at", "source_note_path"),
    "delete" to setOf("agent_id", "name", "title"),
    "handoff" to setOf("handoff_id", "generation", "asked_by", "task_id", "task_number", "task_title", "destination"),
)

/** For the test that holds them to what the computer sends. */
internal val knownApprovalFields = insideApproval + ("" to approvalFields)

private fun JsonObject.beyond(known: Set<String>) = filterValues { it != JsonNull }.keys - known

/** Keeps the names of what this app does not know, because nobody may say yes to what they cannot read. */
internal fun readApproval(from: JsonObject): Approval = from.whole<Approval>().copy(
    unknown = from.beyond(approvalFields) + insideApproval.flatMap { (name, known) -> (from[name] as? JsonObject)?.beyond(known).orEmpty().map { "$name.$it" } },
)

class ApprovalsApi internal constructor(private val company: CompanyApi) {
    /** Those that wait for him. */
    suspend fun pending(): List<Approval> = company.read("approvals.list") {
        put("status", "pending")
        put("limit", 500)
    }.field<List<JsonObject>>("approvals").map(::readApproval)

    /** The newest, decided or not. The computer has no word for all of them: it is asked without a status. */
    suspend fun all(): List<Approval> = company.read("approvals.list") { put("limit", 200) }.field<List<JsonObject>>("approvals").map(::readApproval)

    suspend fun get(approval: String): Approval = readApproval(company.read("approvals.get") { put("approval_id", approval) }.field("approval"))

    /** Every word an approval would send. */
    suspend fun payload(approval: String): ApprovalPayload = company.read("approvals.payload") {
        put("approval_id", approval)
        put("whole", true)
    }.whole()

    /** The approval as it is afterwards: approving a hire can come back rejected, with why. */
    suspend fun decide(approval: String, approve: Boolean, reason: String? = null): Approval = readApproval(company.change("approvals.decide") {
        put("approval_id", approval)
        put("decision", if (approve) "approved" else "rejected")
        reason?.let { put("reason", it) }
    }.field("approval"))

    /** Whether one bot may ask another: `once`, `always` or `no`. */
    suspend fun decideAsk(approval: String, decision: String) {
        company.change("handoffs.decide") {
            put("approval_id", approval)
            put("decision", decision)
        }
    }
}

/**
 * The computer sends one event for what happened, and not one for each thing that follows from it:
 * a new approval is in the Inbox too, and only `approval.requested` says so.
 */
object InboxChanges {
    private val NAMES = setOf(
        "inbox.updated", "inbox.bulk_read", "root.updated", "bot_files.changed",
        "task.created", "task.updated", "comment.created", "run.updated", "run.finished",
        "approval.requested", "approval.decided", "approval.updated",
        "memory.proposal_created", "memory.proposal_resolved",
        "connector.created", "connector.updated", "connector.deleted", "app_sign_in.changed",
        "routine.updated", "routine.deleted", "trigger.updated", "tracker.updated", "tracker.synced",
        "ui_block.created", "ui_block.updated",
    )

    fun list(event: ServerEvent) = event.name in NAMES
}

object ApprovalChanges {
    private val ALSO = setOf("connector.created", "connector.updated", "connector.deleted", "tracker.updated", "tracker.deleted", "tracker.synced", "task.updated")

    fun list(event: ServerEvent) = event.name.startsWith("approval.") || event.name in ALSO

    fun one(event: ServerEvent, approval: String) = when (event.name) {
        "approval.requested", "approval.decided" -> event.idOf("approval") == approval
        "approval.updated" -> event.id("approval_id") == approval
        else -> event.name in ALSO
    }
}
