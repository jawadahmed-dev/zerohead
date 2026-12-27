package app.zerohead.mobile.data

import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.tasks get() = TasksApi(this)

/** What a new task says. Only [title] is needed. */
class NewTask(
    val title: String,
    val description: String = "",
    val agent: String? = null,
    val team: String? = null,
    /** A todo of the owner himself: nobody runs for it. */
    val personal: Boolean = false,
    /** Null is none. [inheritProject] leaves it to the agent's own default. */
    val project: String? = null,
    val inheritProject: Boolean = true,
)

class TasksApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Task> = company.read("tasks.list").field("tasks")

    suspend fun get(task: String): Task = company.read("tasks.get") { put("task_id", task) }.field("task")

    suspend fun comments(task: String): List<TaskComment> = company.read("tasks.comments") { put("task_id", task) }.field("comments")

    suspend fun create(new: NewTask): Task = company.change("tasks.create") {
        put("title", new.title)
        put("description", new.description)
        put("kind", if (new.personal) "personal" else "work")
        new.agent?.let { put("assignee_agent_id", it) }
        new.team?.let { put("assignee_team_id", it) }
        if (!new.inheritProject) put("project_id", new.project)
    }.field("task")

    suspend fun comment(task: String, body: String) {
        company.change("tasks.comment") {
            put("task_id", task)
            put("body", body)
        }
    }

    suspend fun setStatus(task: String, status: String) {
        company.change("tasks.update") {
            put("task_id", task)
            put("status", status)
        }
    }
}

object TaskChanges {
    fun list(event: ServerEvent) = event.name == "task.created" || event.name == "task.updated" ||
        event.name == "approval.decided" || event.name == "tracker.synced" || event.name == "task.worktree_updated"

    /** One task. */
    fun one(event: ServerEvent, task: String) = when (event.name) {
        "task.updated" -> event.idOf("task") == task
        "task.worktree_updated" -> event.id("task_id") == task
        "approval.decided" -> true
        else -> false
    }

    fun comments(event: ServerEvent) = event.name == "comment.created"
}
