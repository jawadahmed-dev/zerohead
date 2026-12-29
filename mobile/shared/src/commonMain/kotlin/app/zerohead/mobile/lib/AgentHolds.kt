package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.data.words
import app.zerohead.mobile.rpc.ApiError

/* Why an agent starts nothing, as `agentHolds` of `web/src/lib/governance.ts` says it. */

enum class HoldPlace { SPENDING, USAGE, RUNS, PROJECTS }

/** [ends] is what ends it, and [place] where, with the [words] of the way there. One that ends by itself does not need the owner. */
class HoldNote(val title: String, val ends: String, val place: HoldPlace, val words: String, val needsYou: Boolean = false, /** Spending says it too. */ val spending: Boolean = place == HoldPlace.SPENDING)

private fun budgetName(scope: String?, monthly: String) = when (scope) {
    "company" -> "the company ${monthly}budget"
    "team" -> "its team's ${monthly}budget"
    else -> "this agent's ${monthly}budget"
}

fun agentHolds(agent: Agent, now: Long): List<HoldNote> {
    val tool = adapterLabel(agent.adapter)
    val typed = agent.holds.mapNotNull { hold ->
        when (hold.type) {
            "spend_fault" -> HoldNote(
                "Held: spend could not be recorded for this company.",
                "No run starts in this company until you acknowledge the fault on Spending. Missing spend is not reconstructed.",
                HoldPlace.SPENDING, "Open budgets to acknowledge", needsYou = true,
            )
            "budget_reached" -> budgetName(hold.scope, "monthly ").let {
                HoldNote(
                    "Held by $it. No new run starts for this agent.",
                    "This ends when the month rolls over (${utcWords(utcMonthStart(now, 1))}) or when you raise or remove $it, or lower the amount held back per run.",
                    HoldPlace.SPENDING, "Open budgets", needsYou = true,
                )
            }
            "budget_reserved" -> HoldNote(
                "Waiting for a running run to finish under ${budgetName(hold.scope, "")}.",
                "No action needed. This agent starts once a run in progress records its cost or finishes, if the limit still allows it.",
                HoldPlace.RUNS, "See running runs", spending = true,
            )
            "usage_exhausted" -> hold.resetsAt?.takeIf { it > now }?.let {
                HoldNote(
                    "Held: the ${hold.adapter?.let(::adapterLabel) ?: tool} ${windowLabel(hold.label.orEmpty()).lowercase().ifBlank { "usage window" }} is full.",
                    "Agents of this type run again when the window resets at ${utcWords(it)}, or earlier if you clear the limit.",
                    HoldPlace.USAGE, "Open usage",
                )
            }
            "fallback_exhausted" -> hold.earliestRetryAt?.takeIf { it > now }?.let {
                HoldNote(
                    "Held: primary and fallback models are unavailable${if (hold.reasons.isEmpty()) "" else " (${hold.reasons.joinToString("; ")})"}.",
                    "Runs resume automatically at ${utcWords(it)}, or earlier if you clear a cooldown or usage limit.",
                    HoldPlace.USAGE, "Open usage",
                )
            }
            "sandbox_required" -> HoldNote(
                "Held: low-trust agents require a Docker or SSH sandbox.",
                "Assign this agent's work to a project using Docker or SSH, or turn off the low-trust sandbox rule in Settings.",
                HoldPlace.PROJECTS, "Open projects", needsYou = true,
            )
            else -> HoldNote("Held: ${hold.type.replace('_', ' ')}.", "zerohead starts no run for this agent until that ends.", HoldPlace.RUNS, "See recent runs", needsYou = true, spending = true)
        }
    }
    val usage = agent.usageLimitedUntil?.takeIf { it > now && typed.none { note -> note.place == HoldPlace.USAGE } }?.let {
        HoldNote(
            "Held: the $tool subscription usage window is full.",
            "Agents of this type run again when the window resets at ${utcWords(it)}, or earlier if you clear the limit.", HoldPlace.USAGE, "Open usage",
        )
    }
    val hourly = agent.limitedUntil?.takeIf { it > now }?.let {
        HoldNote(
            "Held by the hourly run limit. It started too many runs in the last hour.",
            "Runs can start again at ${utcWords(it)}. To allow more, raise Runs per agent per hour in Settings, General.", HoldPlace.RUNS, "See recent runs",
        )
    }
    return typed.distinctBy { it.title } + listOfNotNull(usage, hourly)
}

/** The task in which it introduces itself, while that is still to do (`openIntroduction` of `web/src/lib/team.ts`). */
private fun introduction(agent: Agent, tasks: List<Task>): Task? {
    if (agent.archivedAt != null || agent.deletedAt != null) return null
    // A first draft that another agent wrote does not end it.
    val draft = agent.instructionsAuthor?.let { it.startsWith("agent:") && it != "agent:${agent.id}" } == true
    if (agent.instructions.isNotEmpty() && !draft) return null
    return tasks.find { it.assigneeAgentId == agent.id && it.createdBy == "user" && it.createdAt == agent.createdAt }?.takeIf { it.open }
}

/** Made with "Wait before its first run", so that Resume is what starts its introduction. */
fun introductionWaits(agent: Agent, tasks: List<Task>, runs: List<Run>): Boolean =
    agent.status == "paused" && introduction(agent, tasks)?.let { task -> runs.none { it.agentId == agent.id && it.taskId == task.id } } == true

/** It reads what is in memory and writes its instructions now. */
fun introductionUnderway(agent: Agent, tasks: List<Task>, runs: List<Run>, held: Boolean): Boolean {
    if (held || agent.status != "active") return false
    val task = introduction(agent, tasks) ?: return false
    val its = runs.filter { it.agentId == agent.id && it.taskId == task.id }
    val going = its.count { it.status == "queued" || it.status == "running" }
    return going > 0 && (task.kind != "chat" || going == its.size)
}

/** Why a run was refused, with what ends it where a budget is the reason (`runNowErrorMessage`). */
fun runRefusal(problem: Throwable, now: Long): String = when ((problem as? ApiError)?.code) {
    "budget_fault" -> "Spend could not be recorded for this company, so no run can start. Open Spending to review the fault and acknowledge it. Missing spend is not reconstructed."
    "budget_exceeded" -> "${problem.message.orEmpty().trim().ifEmpty { "A monthly budget holds this agent." }} It stays held until the month rolls over (${utcWords(utcMonthStart(now, 1))}) " +
        "or you raise or remove the budget, or lower the amount held back per run, on Spending."
    else -> problem.words()
}
