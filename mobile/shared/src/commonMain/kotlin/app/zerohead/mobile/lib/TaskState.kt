package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Tone

/* A port of `taskState` and `groupByState` in `web/src/lib/tasks.ts`. */

data class TaskState(val text: String, val tone: Tone = Tone.NONE, val failed: Boolean = false)

class TaskStateFacts(
    val now: Long,
    val agent: Agent? = null,
    /** An approval of this task waits. */
    val approval: Boolean = false,
    /** A run of it failed and the owner did not open it yet. */
    val failedUnseen: Boolean = false,
    /** Its runs, the newest first. */
    val runs: List<Run> = emptyList(),
    /** It was given to a team and the owner has to say who does it. */
    val pickAgent: Boolean = false,
)

/** A run whose work goes on by itself after its time was over (`plan/57`). */
const val OUT_OF_TIME_CONTINUING = "Ran out of time, continuing"

/**
 * What a task is doing, in words, first match wins: waiting on the owner, a failed run not yet opened,
 * a run going, its agent held, then its own status. One that is over says so and nothing else.
 */
fun taskState(task: Task, facts: TaskStateFacts): TaskState {
    fun you(text: String) = TaskState(text, Tone.YOU)
    if (task.kind == "personal") return TaskState(taskStatus(task.status))
    if (facts.approval) return you("Waiting on you")
    if (facts.failedUnseen) return TaskState("Failed", Tone.YOU, failed = true)
    if (facts.pickAgent && task.open) return you("Pick an agent")
    if (!task.open) return TaskState(if (task.status == "cancelled") "Cancelled" else "Finished ${agoWords(task.updatedAt, facts.now)}")
    facts.runs.firstOrNull { it.status == "running" }?.let {
        return TaskState("Running, ${shortDuration(it.startedAt ?: it.createdAt, facts.now).replaceFirstChar(Char::lowercase)}", Tone.ALIVE)
    }
    if (facts.runs.any { it.status == "queued" }) return TaskState("Starting")
    facts.agent?.let { agent ->
        if (heldBySpendFault(agent)) return you("Held until you acknowledge")
        if (heldByCompanyBudget(agent)) return you("Held, company budget used up")
        if (heldByTeamBudget(agent)) return you("Held, team budget used up")
        if (heldByOwnBudget(agent)) return you("Held, budget used up")
    }
    facts.runs.firstOrNull()?.takeIf { it.status == "timed_out" && task.status != "blocked" && task.status != "in_review" }?.let {
        return if (it.continues) TaskState(OUT_OF_TIME_CONTINUING) else TaskState("Ran out of time")
    }
    if (facts.runs.firstOrNull()?.status == "failed") return TaskState("Last run failed", failed = true)
    val waits = task.status == "backlog" || task.status == "todo"
    return TaskState(
        when {
            waits && task.assigneeAgentId == null -> if (task.assigneeTeamId != null) "With its team" else "Needs an agent"
            task.status == "todo" -> "Next up"
            else -> taskStatus(task.status)
        },
    )
}

/** By what a task needs: the owner, nobody because it goes on, a second try, or a start. */
enum class TaskNeed(val label: String) {
    WAITING("Needs you"), WORKING("Working now"), FAILED("Couldn’t finish"), PERSONAL("My todos"), NEXT("Next"), OVER("Finished")
}

/** It says what [state] says of the row, so a heading and its rows never disagree. Each keeps the order of [tasks]. */
fun groupByState(tasks: List<Task>, state: (Task) -> TaskState): List<Pair<TaskNeed, List<Task>>> = tasks.groupBy { task ->
    val now = state(task)
    when {
        task.kind == "personal" -> if (task.open) TaskNeed.PERSONAL else TaskNeed.OVER
        // One that is done can still ask something.
        !task.open && now.tone != Tone.YOU -> TaskNeed.OVER
        now.failed -> TaskNeed.FAILED
        now.tone == Tone.YOU -> TaskNeed.WAITING
        now.tone == Tone.ALIVE -> TaskNeed.WORKING
        else -> TaskNeed.NEXT
    }
}.toList().sortedBy { it.first }
