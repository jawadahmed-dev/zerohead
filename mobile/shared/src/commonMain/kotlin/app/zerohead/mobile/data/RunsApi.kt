package app.zerohead.mobile.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.RunLogEntry
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val CompanyApi.runs get() = RunsApi(this)

/** Runs, and what the audit log says (`activity.*`). */
class RunsApi internal constructor(private val company: CompanyApi) {
    /** The newest first. With [unseenFailed] only the failed ones the owner has not opened. */
    suspend fun list(task: String? = null, limit: Int = 50, unseenFailed: Boolean = false, agent: String? = null): List<Run> = company.read("runs.list") {
        task?.let { put("task_id", it) }
        agent?.let { put("agent_id", it) }
        if (unseenFailed) put("unseen_failed", true)
        put("limit", limit)
    }.field("runs")

    suspend fun get(run: String): Run = company.read("runs.get") { put("run_id", run) }.field("run")

    suspend fun log(run: String): List<RunLogEntry> = company.read("runs.log") { put("run_id", run) }.field("entries")

    suspend fun skillContext(run: String): JsonObject = company.read("skills.run_context") { put("run_id", run) }.whole()

    suspend fun feedback(run: String, rating: String, inbox: String? = null, note: String? = null, skill: String? = null, memory: String? = null) {
        company.change("skills.feedback") {
            put("run_id", run)
            put("rating", rating)
            inbox?.let { put("inbox_item_id", it) }
            note?.let { put("note", it) }
            skill?.let { put("skill_path", it) }
            memory?.let { put("skill_memory", it) }
        }
    }

    suspend fun saveSkill(path: String, frontmatter: JsonObject, body: String, run: String, agent: String?) {
        company.change("skills.save") {
            put("path", path)
            put("frontmatter", frontmatter)
            put("body", body)
            put("message", "Save skill from run $run")
            agent?.let { put("agent_id", it) }
        }
    }

    suspend fun cancel(run: String) {
        company.change("runs.cancel") { put("run_id", run) }
    }

    /** Lets work that ran out of time go on. Each run can go on once, so a second press starts nothing. */
    suspend fun goOn(run: String) {
        company.change("runs.continue") {
            put("run_id", run)
            put("request_id", "continue:$run")
        }
    }

    /** Only when the owner opened that run or its task. */
    suspend fun markSeen(run: String) {
        company.change("runs.mark_seen") { put("run_id", run) }
    }
}

/** Read the saved log on entry and reconnect, then append the live frames for this run. */
@Composable
fun rememberRunLog(here: Here, run: String): Live<List<RunLogEntry>> {
    val computer = here.computer
    val company = here.company.id
    val key = here.key("run-log/$run")
    val arrivals = remember(computer, key) { mutableMapOf<Long, RunLogEntry>() }
    fun merge(saved: List<RunLogEntry>) = (saved + arrivals.values).distinctBy { it.seq }.sortedBy { it.seq }
    val log = rememberLive(computer, key, { it.companyId == company && it.name == "run.finished" && RunChanges.one(it, run) }) {
        val merged = merge(here.api.runs.log(run))
        arrivals.clear()
        merged
    }
    LaunchedEffect(computer, key, log) {
        computer.rpc.events.collect { event ->
            if (event.companyId == company && event.name == "run.event" && event.id("run_id") == run) {
                val entry = runCatching { event.data.field<RunLogEntry>("entry") }.getOrNull()
                if (entry != null) {
                    arrivals[entry.seq] = entry
                    val merged = merge(log.value.orEmpty())
                    log.value = merged
                    computer.kept[key] = merged
                }
            }
        }
    }
    return log
}

object RunChanges {
    fun one(event: ServerEvent, run: String): Boolean = list(event) &&
        (event.idOf("run") == run || event.id("run_id") == run)

    fun feedback(event: ServerEvent): Boolean = event.name.startsWith("skill.")

    fun list(event: ServerEvent) = event.name == "run.started" || event.name == "run.updated" || event.name == "run.finished"
}
