package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.NextStep
import app.zerohead.mobile.model.Occasion
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.shell.Here

/** What follows a task, set up in sentences: "Then Bo does this". It only holds the draft. */
@Composable
internal fun StepsField(here: Here, steps: List<NextStep>, set: (List<NextStep>) -> Unit, enabled: Boolean) {
    val agents = here.all.agentList
    steps.forEachIndexed { index, step ->
        val number = index + 2
        fun change(next: NextStep) = set(steps.mapIndexed { at, one -> if (at == index) next else one })
        val known = agents.map { Option(it.id, it.name) }
        val options = if (known.any { it.value == step.agentId }) known
            else listOf(Option(step.agentId, if (step.agentId.isBlank()) "Choose…" else here.all.nameOf(step.agentId))) + known
        PickRow("Step $number: then", options, step.agentId, { change(step.copy(agentId = it)) }, enabled = enabled)
        Input(step.instructions, { change(step.copy(instructions = it)) }, "What step $number should do", rows = 2, enabled = enabled,
            placeholder = "does this: check the text for mistakes and correct it.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Lucide.ArrowUp, "Move step $number up", enabled = enabled && index > 0) { set(moveStep(steps, index, -1)) }
            IconButton(Lucide.ArrowDown, "Move step $number down", enabled = enabled && index < steps.lastIndex) { set(moveStep(steps, index, 1)) }
            IconButton(Lucide.X, "Remove step $number", enabled = enabled) { set(steps.filterIndexed { at, _ -> at != index }) }
        }
    }
    if (steps.size < MAX_NEXT_STEPS) PlainButton("Add a step", enabled = enabled && agents.isNotEmpty(), icon = Lucide.Plus) {
        // Somebody else usually takes over.
        val last = steps.lastOrNull()?.agentId
        set(steps + NextStep((agents.firstOrNull { it.id != last } ?: agents.first()).id))
    } else Note("That is the most: $MAX_NEXT_STEPS steps can follow.")
}

internal fun stepsHint(steps: List<NextStep>) =
    if (steps.isEmpty()) "Another agent can take over when the task is done."
    else "Each step gets its own task when the one before is done, and is given its result."

internal fun stepsText(here: Here, steps: List<NextStep>) =
    steps.joinToString("\n") { "Then ${here.all.nameOf(it.agentId)}: ${it.instructions}" }

/**
 * The steps of one occasion, each with who does it, how it stands and its task, and Go on when it
 * stopped. [task] is the task whose page it stands on. Go on is one call per press.
 */
@Composable
internal fun OccasionSteps(here: Here, occasion: Occasion, task: String? = null, changed: () -> Unit) {
    Note(occasionWords(occasion), Modifier.padding(top = 8.dp))
    occasion.steps.forEachIndexed { index, step ->
        val number = step.taskNumber?.let { " · task $it" }.orEmpty()
        val open = step.taskId?.takeIf { it != task }
        ListRow(
            "${index + 1}. ${here.all.nameOf(step.agentId)}",
            stepStateWords(step) + number + if (task != null && step.taskId == task) " · this task" else "",
            open?.let { { here.go(TaskRoute(it)) } }, line = false,
        )
        Hairline()
    }
    if (!occasion.canGoOn) return
    // Once it is sent the button stays off until the occasion itself changed.
    key(occasion.id, occasion.updatedAt) {
        val work = rememberWork()
        var sent by remember { mutableStateOf(false) }
        var agent by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        val next = occasion.steps.getOrNull(occasion.position + 1)
        if (occasion.needsAgent && next != null) {
            val label = "In place of ${here.all.nameOf(next.agentId)}"
            Select(label, listOf(Option("", "$label…")) + here.all.agentList.map { Option(it.id, it.name) }, agent, { agent = it }, enabled = !work.busy && !sent)
        }
        OutlineButton("Go on", Modifier.padding(top = 8.dp), enabled = !work.busy && !sent) {
            problem = if (occasion.needsAgent && agent.isBlank()) "Choose who does the next step." else null
            if (problem == null) work.run {
                here.api.tasks.goOn(occasion.id, agent.takeIf { occasion.needsAgent })
                sent = true
                changed()
            }
        }
        Trouble(problem ?: work.error)
    }
}
