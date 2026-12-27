package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Task

val taskStatuses = listOf("backlog", "todo", "in_progress", "in_review", "blocked", "done", "cancelled")
val taskPriorities = listOf("low", "medium", "high", "urgent")
val taskKinds = listOf("work", "chat", "routine_run")

fun taskKind(kind: String): String = when (kind) {
    "routine_run" -> "Routine run"
    "personal" -> "Personal todo"
    else -> capitalize(kind)
}

data class TaskFilters(
    val status: String = "",
    val owner: String = "",
    val project: String = "",
    val title: String = "",
    val priority: String = "",
    val hierarchy: String = "",
) {
    fun matches(task: Task): Boolean {
        val taskOwner = when {
            task.kind == "personal" -> "personal"
            task.assigneeAgentId != null -> task.assigneeAgentId
            task.assigneeTeamId != null -> null
            else -> "unassigned"
        }
        val needle = title.trim()
        val number = needle.takeIf { it.matches(Regex("#[0-9]+")) }?.drop(1)?.toLongOrNull()
        return task.kind != "chat" &&
            (status.isEmpty() || task.status == status) &&
            (priority.isEmpty() || task.priority == priority) &&
            (owner.isEmpty() || taskOwner == owner) &&
            (project.isEmpty() || (task.projectId ?: "none") == project) &&
            (hierarchy != "top" || task.parentTaskId == null) &&
            (hierarchy != "subtasks" || task.parentTaskId != null) &&
            (if (number != null) task.number == number else task.title.contains(needle, ignoreCase = true))
    }
}

fun taskDescendants(tasks: List<Task>, parent: String): Set<String> {
    val children = tasks.filter { it.kind != "chat" }.groupBy { it.parentTaskId }
    val seen = mutableSetOf(parent)
    val pending = ArrayDeque(listOf(parent))
    while (pending.isNotEmpty()) {
        for (child in children[pending.removeFirst()].orEmpty()) {
            if (seen.add(child.id)) pending.add(child.id)
        }
    }
    return seen - parent
}

fun taskCompletionBlocker(tasks: List<Task>, task: Task, includeSubtasks: Boolean): Pair<Task, Task>? {
    val descendants = if (includeSubtasks) taskDescendants(tasks, task.id) else emptySet()
    val closing = descendants + task.id
    val byId = tasks.associateBy { it.id }
    for (candidate in listOf(task) + tasks.filter { it.id in descendants && it.open }) {
        val blocker = candidate.blockedBy.firstNotNullOfOrNull { id -> byId[id]?.takeIf { it.open && id !in closing } }
        if (blocker != null) return candidate to blocker
    }
    return null
}
