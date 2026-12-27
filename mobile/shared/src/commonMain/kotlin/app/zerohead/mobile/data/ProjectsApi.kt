package app.zerohead.mobile.data

import app.zerohead.mobile.model.Project
import app.zerohead.mobile.rpc.ServerEvent

val CompanyApi.projects get() = ProjectsApi(this)

/** Projects and routines. */
class ProjectsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Project> = company.read("projects.list").field("projects")
}

object ProjectChanges {
    fun list(event: ServerEvent) = event.name == "project.created" || event.name == "project.updated"

    fun routines(event: ServerEvent) = event.name == "routine.updated" || event.name == "routine.deleted"
}
