package app.zerohead.mobile.data

import app.zerohead.mobile.model.AgentsHold
import app.zerohead.mobile.model.AgentsHoldStatus
import app.zerohead.mobile.model.BackupPlan
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.RestoreCheck
import app.zerohead.mobile.model.RestoreChecklist
import app.zerohead.mobile.model.SuggestedPassword
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.hours

val Computer.yourData get() = YourDataApi(this)

/** It reads everything there is, or the whole file, before it answers. */
private val LONG = 2.hours

/** An agent that is at work now, with the company it is in. */
class AtWork(val agent: String, val company: String, val since: Long)

/** A company with what in it needs a hand after a move. */
class CompanyThings(val company: Company, val projects: List<Project>, val connectors: List<Connector>)

/**
 * Everything of one zerohead in a file, and back (`backup.*`, `restore.*`), and why all of its agents wait.
 * Only an app on the same computer may call these, except [holds]. A password is in one request and is
 * kept by nobody.
 */
class YourDataApi internal constructor(private val computer: Computer) {
    /** Everything that is begun here gets an ID from [newKey]: [status] and [cancel] are about that one only. */
    suspend fun plan(id: String): BackupPlan = computer.read("backup.plan", LONG) { put("id", id) }.whole()

    suspend fun suggestPassword(): String = computer.read("backup.suggest_password").whole<SuggestedPassword>().password

    suspend fun save(id: String, path: String, password: String, stopRuns: Boolean): BackupStatus = computer.change("backup.start") {
        put("id", id)
        put("path", path)
        put("password", password)
        put("stop_runs", stopRuns)
    }.whole()

    /**
     * How far the one with [id] is, or how it ended. When zerohead knows of no such one the answer has no ID:
     * it was started again since, or that one never began. Without [id] it is whatever goes on or was last.
     */
    suspend fun status(id: String? = null): BackupStatus = computer.read("backup.status") { if (id != null) put("id", id) }.whole()

    /** Stops the one with [id], a look into a file too, and nothing else. What it became is said by [status]. */
    suspend fun cancel(id: String): BackupStatus = computer.change("backup.cancel") { put("id", id) }.whole()

    suspend fun check(id: String, path: String, password: String): RestoreCheck = computer.read("restore.check", LONG) {
        put("id", id)
        put("path", path)
        put("password", password)
    }.whole()

    suspend fun setUp(id: String, path: String, password: String, replace: Boolean): BackupStatus = computer.change("restore.start") {
        put("id", id)
        put("path", path)
        put("password", password)
        put("replace", replace)
    }.whole()

    suspend fun checklist(): RestoreChecklist = computer.read("restore.checklist").whole()

    /** Only after the person was asked whether the other computer still works. */
    suspend fun startHere(): RestoreChecklist = computer.change("restore.start_here") { put("confirmed", true) }.whole()

    suspend fun holds(): List<AgentsHold> = computer.read("agents.hold_status").whole<AgentsHoldStatus>().holds

    /** Only for a hold that a person may simply end: `signed_out`, `removed` and `closed`. */
    suspend fun release(reason: String): List<AgentsHold> = computer.change("agents.release_hold") { put("reason", reason) }.whole<AgentsHoldStatus>().holds

    /** Who works now, in every company. */
    suspend fun atWork(): List<AtWork> = computer.companies().flatMap { company ->
        val api = computer.company(company.id)
        val runs = api.runs.list().filter { it.status == "running" }
        if (runs.isEmpty()) return@flatMap emptyList()
        val names = api.agents.list().associate { it.id to it.name }
        runs.map { AtWork(names[it.agentId] ?: "An agent", company.name, it.startedAt ?: it.createdAt) }
    }

    /**
     * Whether an agent or a person did something after [then], in milliseconds. The newest runs and the newest line of
     * each company's activity say so. A yes is certain. A no is not, because neither of them tells everything.
     */
    suspend fun workSince(then: Long): Boolean = computer.companies().any { company ->
        val api = computer.company(company.id)
        api.runs.list(limit = 20).any { it.status == "running" || maxOf(it.createdAt, it.startedAt ?: 0, it.finishedAt ?: 0) > then } ||
            api.projects.activity(limit = 1).any { it.createdAt > then }
    }

    suspend fun things(): List<CompanyThings> = computer.companies().map { company ->
        val api = computer.company(company.id)
        CompanyThings(company, api.projects.list(), api.connectors.list())
    }
}

object YourDataChanges {
    /** Something that a saved file may not have. */
    fun work(event: ServerEvent): Boolean = RunChanges.list(event) || ProjectChanges.activity(event)

    /** How far a file is. An event tells it, and nothing has to be asked. */
    fun status(event: ServerEvent): BackupStatus? =
        if (event.name == "backup.changed") runCatching { event.data.field<BackupStatus>("status") }.getOrNull() else null

    /** A save holds the agents, and lets go of them at its end. How far it is changes nothing. */
    fun holds(event: ServerEvent): Boolean = event.name == "account.changed" || status(event)?.phase in turns

    fun things(event: ServerEvent): Boolean = ProjectChanges.list(event) || ConnectorChanges.list(event)

    private val turns = setOf("waiting_for_runs", "done", "cancelled", "failed")
}
