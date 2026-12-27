package app.zerohead.mobile.data

import app.zerohead.mobile.model.ActivityEntry
import app.zerohead.mobile.model.EnvironmentCheck
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.ProjectGit
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.WorkSettings
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

val CompanyApi.projects get() = ProjectsApi(this)

class ProjectsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Project> = company.read("projects.list").field("projects")

    suspend fun settings(): WorkSettings = company.read("companies.settings").field("settings")

    suspend fun create(fields: JsonObject): Project = company.change("projects.create") {
        fields.forEach { (key, value) -> put(key, value) }
    }.field("project")

    suspend fun update(project: String, fields: JsonObject): Project = company.change("projects.update") {
        fields.forEach { (key, value) -> put(key, value) }
        put("project_id", project)
    }.field("project")

    suspend fun inspect(path: String): ProjectGit = company.computer.read("projects.inspect_git") {
        put("path", path)
    }.whole()

    suspend fun check(kind: String, config: JsonObject?): EnvironmentCheck = company.computer.read("environments.check") {
        put("kind", kind)
        if (config != null) put("config", config)
    }.whole()

    suspend fun routines(): List<Routine> = company.read("routines.list").field("routines")

    suspend fun routineTasks(routine: String): List<Task> = company.read("tasks.list") {
        put("routine_id", routine)
    }.field("tasks")

    suspend fun createRoutine(fields: JsonObject): Routine = company.change("routines.create") {
        fields.forEach { (key, value) -> put(key, value) }
    }.field("routine")

    suspend fun updateRoutine(routine: String, fields: JsonObject): Routine = company.change("routines.update") {
        fields.forEach { (key, value) -> put(key, value) }
        put("routine_id", routine)
    }.field("routine")

    suspend fun pause(routine: String): Routine = company.change("routines.pause") {
        put("routine_id", routine)
    }.field("routine")

    suspend fun resume(routine: String): Routine = company.change("routines.resume") {
        put("routine_id", routine)
    }.field("routine")

    suspend fun run(routine: String): Task = company.change("routines.run_now") {
        put("routine_id", routine)
    }.field("task")

    suspend fun deleteRoutine(routine: String) {
        company.change("routines.delete") { put("routine_id", routine) }
    }

    suspend fun activity(limit: Int): List<ActivityEntry> = company.read("activity.list") {
        put("limit", limit)
    }.field("activity")
}

object ProjectChanges {
    fun list(event: ServerEvent) = event.name == "project.created" || event.name == "project.updated"

    fun settings(event: ServerEvent) = event.name == "company.settings_updated"

    fun routines(event: ServerEvent) = event.name == "routine.updated" || event.name == "routine.deleted"

    fun activity(event: ServerEvent): Boolean = event.name in activityEvents

    private val activityEvents = setOf(
        "company.settings_updated", "project.created", "project.updated", "agent.created", "agent.updated",
        "agent.deleted", "task.created", "task.updated", "comment.created",
        "run.finished", "run.event", "memory.changed", "memory.proposal_created", "memory.proposal_resolved",
        "tracker.synced", "approval.decided", "connector.created", "connector.updated", "connector.deleted",
        "connector.revoked", "routine.updated", "routine.deleted", "team.updated", "team.deleted",
        "trigger.event", "connector.call", "budget.incident", "budget.fault_raised", "budget.fault_cleared",
    )
}
