package app.zerohead.mobile.data

import app.zerohead.mobile.model.Run
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.runs get() = RunsApi(this)

/** Runs, and what the audit log says (`activity.*`). */
class RunsApi internal constructor(private val company: CompanyApi) {
    /** The newest first. With [unseenFailed] only the failed ones the owner has not opened. */
    suspend fun list(task: String? = null, limit: Int = 50, unseenFailed: Boolean = false): List<Run> = company.read("runs.list") {
        task?.let { put("task_id", it) }
        if (unseenFailed) put("unseen_failed", true)
        put("limit", limit)
    }.field("runs")

    suspend fun cancel(run: String) {
        company.change("runs.cancel") { put("run_id", run) }
    }

    /** Only when the owner opened that run or its task. */
    suspend fun markSeen(run: String) {
        company.change("runs.mark_seen") { put("run_id", run) }
    }
}

object RunChanges {
    fun list(event: ServerEvent) = event.name == "run.started" || event.name == "run.updated" || event.name == "run.finished"
}
