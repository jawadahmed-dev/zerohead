package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.NextStep
import app.zerohead.mobile.model.Occasion
import app.zerohead.mobile.model.OccasionStep
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/* Steps that follow each other (`plan/59`), with the words and rules of `web/src/lib/steps.ts`. */

const val MAX_NEXT_STEPS = 5
const val STEP_CHARS = 4_000

private fun characters(text: String) = text.count { !it.isLowSurrogate() }

/** Why the computer would refuse these steps, or null. [first] does the task before them. */
fun stepsProblem(steps: List<NextStep>, first: String?, agents: List<Agent>): String? {
    var before = agents.firstOrNull { it.id == first }
    steps.forEachIndexed { index, step ->
        val number = index + 2
        if (step.agentId.isBlank()) return "Choose who does step $number."
        if (step.instructions.isBlank()) return "Say what step $number should do."
        if (characters(step.instructions) > STEP_CHARS) return "What step $number should do is at most $STEP_CHARS characters."
        val agent = agents.firstOrNull { it.id == step.agentId }
        val from = before
        if (from?.trust == "low" && from.id != step.agentId) {
            return "${from.name} has low trust, so its words are not handed to ${agent?.name ?: "another agent"}. Put it last, or change its trust on its page."
        }
        before = agent
    }
    return null
}

/** The steps as they are sent. */
fun stepsWire(steps: List<NextStep>) = buildJsonArray {
    steps.forEach { step -> addJsonObject { put("agent_id", step.agentId); put("instructions", step.instructions.trim()) } }
}

/** The list with the step at [from] moved by one place, up (-1) or down (1). */
fun moveStep(steps: List<NextStep>, from: Int, by: Int): List<NextStep> {
    val to = from + by
    if (to !in steps.indices) return steps
    return steps.toMutableList().apply { this[from] = steps[to]; this[to] = steps[from] }
}

fun stepStateWords(step: OccasionStep): String = when (step.state) {
    "waiting" -> "Not started"
    "done" -> "Done"
    "cancelled" -> "Cancelled"
    else -> step.taskStatus?.let(::taskStatus) ?: "Open"
}

/** One sentence about an occasion: how far it came, and why it stopped. */
fun occasionWords(occasion: Occasion): String {
    val total = occasion.steps.size
    val at = occasion.position + 1
    return when (occasion.state) {
        "done" -> "All $total steps are done."
        "stopped" -> "Stopped at step $at of $total. ${occasion.why.orEmpty()}".trim()
        else -> "At step $at of $total."
    }
}
