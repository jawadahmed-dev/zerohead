package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.ProjectChanges
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.lib.PlanNames
import app.zerohead.mobile.lib.PlanResult
import app.zerohead.mobile.lib.PlanStep
import app.zerohead.mobile.lib.UPDATE_TO_ANSWER
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.objectAt
import app.zerohead.mobile.lib.objects
import app.zerohead.mobile.lib.planDrift
import app.zerohead.mobile.lib.planResults
import app.zerohead.mobile.lib.planStep
import app.zerohead.mobile.lib.planSummary
import app.zerohead.mobile.lib.word
import app.zerohead.mobile.lib.words
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fold
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** What the computer said to a press on Apply: either what changed meanwhile, or how the plan stands now. */
class PlanAnswer(val drift: JsonObject?, val status: String, val resolution: JsonObject?)

private val pretty = Json { prettyPrint = true }

/**
 * Changes that an agent or the operator proposes: each step in words with everything it would save,
 * which of them to make, and what became of them. A plan with a step this app cannot read whole is
 * shown as it was written and can only be dismissed.
 */
@Composable
fun PlanCard(
    here: Here, id: String, payload: JsonObject, status: String, resolution: JsonObject?, resolvedAt: Long?,
    /** False where it can only be read: another conversation's, or while something else goes on. */
    open: Boolean,
    apply: suspend (steps: List<Int>, force: Boolean) -> PlanAnswer,
    dismiss: suspend () -> Unit,
    /** Said under a plan that waits and cannot be answered here. */
    closedWords: String? = null,
) {
    val operations = remember(payload) { payload.objects("operations") }
    val whole = operations.size == (payload["operations"] as? JsonArray)?.size && operations.isNotEmpty()
    val names = rememberPlanNames(here, operations, resolution)
    val steps = operations.map { planStep(it, names) }
    val readable = whole && steps.all { it != null }
    var checked by remember(id) { mutableStateOf(operations.indices.toSet()) }
    var drift by remember(id) { mutableStateOf<JsonObject?>(null) }
    var settled by remember(id) { mutableStateOf<PlanAnswer?>(null) }
    var uncertain by remember(id) { mutableStateOf(false) }
    val work = rememberWork()
    val now = settled?.status ?: status
    payload.word("title")?.let { Label(it, top = 0.dp) }
    payload.word("rationale")?.takeIf(String::isNotBlank)?.let { Text(it, color = Zh.colors.textSecondary) }
    if (now != "active" && !uncertain) {
        Settled(here, now, planResults((settled?.resolution ?: resolution)), resolvedAt, steps, operations, names)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, step) in steps.withIndex()) {
            if (step == null) {
                Label(capitalize(operations[i].word("op").orEmpty().replace('_', ' ')).ifEmpty { "Step ${i + 1}" }, top = 6.dp)
                Exact(pretty.encodeToString(JsonObject.serializer(), JsonObject(operations[i] - "op")))
                continue
            }
            Check(step.title, i in checked, {
                checked = if (it) checked + i else checked - i
                drift = null
            }, hint = step.detail, enabled = open && readable && !uncertain && !work.busy)
            Texts(step)
        }
    }
    for (note in payload.words("impact_notes")) Note(note)
    if (!readable) Alert(UPDATE_TO_ANSWER)
    if (uncertain) {
        Alert("It is not known whether these changes were made. Look at your company before you apply another plan.")
        return
    }
    drift?.let { changed ->
        Alert((listOf("Some of what this plan is about has changed since it was written.") + planDrift(changed)).joinToString("\n"))
    }
    Trouble(work.error)
    if (!open) {
        closedWords?.let { Note(it) }
        return
    }
    fun answer() = work.run {
        try {
            val said = apply(checked.sorted(), drift != null)
            if (said.drift != null) drift = said.drift
            else {
                drift = null
                settled = said
                here.all.tasks.refresh()
                here.all.agents.refresh()
                here.all.approvals.refresh()
            }
        } catch (lost: LostError) {
            if (!lost.mayBeSaved) throw lost
            uncertain = true
        }
    }
    Actions {
        val count = "${checked.size} ${if (checked.size == 1) "change" else "changes"}"
        if (readable) MainButton(if (work.busy) "Applying…" else "Apply $count${if (drift == null) "" else " anyway"}", enabled = !work.busy && checked.isNotEmpty()) { answer() }
        PlainButton("Dismiss plan", enabled = !work.busy) {
            work.run {
                dismiss()
                settled = PlanAnswer(null, "dismissed", null)
            }
        }
    }
}

@Composable
private fun Texts(step: PlanStep) {
    for (text in step.texts) {
        Note(text.label, Modifier.padding(top = 2.dp))
        if (text.value.isEmpty()) Note(if (text.clears) "(empty, clears what is there)" else "(empty)") else Exact(text.value)
    }
}

/** What became of a plan in one line, the ways to what it made, and all of it behind Details. */
@Composable
private fun Settled(
    here: Here, status: String, results: List<PlanResult>, at: Long?, steps: List<PlanStep?>, operations: List<JsonObject>, names: PlanNames,
) {
    val words = when (status) {
        "resolved", "submitted" -> planSummary(results)
        "dismissed" -> "Proposal dismissed"
        "expired" -> "Proposal expired"
        else -> capitalize(status.replace('_', ' '))
    }
    Note(listOfNotNull(words, at?.let { agoWords(it, here.all.now) }).joinToString(" · "))
    for (result in results) {
        val approval = result.approval
        val made = result.id
        when {
            approval != null -> TextLink("Review approval") { here.go(ApprovalRoute(approval)) }
            made != null -> when (result.kind) {
                "task" -> TextLink(names.task(made)?.let { "Task $it" } ?: "Task") { here.go(TaskRoute(made)) }
                "agent" -> TextLink(names.agent(made) ?: "Agent") { here.go(AgentRoute(made)) }
                "team" -> TextLink(names.team(made)?.let { "Team $it" } ?: "Team") { here.go(TeamRoute) }
                "routine" -> TextLink(names.routine(made) ?: "Routine") { here.go(RoutineRoute(made)) }
                "connector" -> TextLink(names.connector(made) ?: "Connector") { here.go(ConnectorRoute(made)) }
                "budget" -> TextLink("Budget") { here.go(SpendingRoute) }
            }
        }
    }
    var details by remember { mutableStateOf(false) }
    Fold("Details", details, { details = it }) {
        for ((i, step) in steps.withIndex()) {
            val result = results.firstOrNull { it.index == i }
            Text(step?.title ?: capitalize(operations[i].word("op").orEmpty().replace('_', ' ')), Modifier.padding(top = 8.dp))
            Note(listOfNotNull(result?.word, step?.detail, result?.message).joinToString(" · "))
            if (step != null) Texts(step) else Exact(pretty.encodeToString(JsonObject.serializer(), JsonObject(operations[i] - "op")))
        }
    }
}

@Composable
private fun rememberPlanNames(here: Here, operations: List<JsonObject>, resolution: JsonObject?): PlanNames {
    // Only a plan about a routine that exists needs their names.
    val asks = operations.any { it.word("op") == "toggle_routine" } ||
        resolution?.objectAt("result")?.objects("steps").orEmpty().any { it.objectAt("entity")?.word("kind") == "routine" }
    val routines = rememberLive(here.computer, here.key("routines"), ProjectChanges::routines, ask = asks) { here.api.projects.routines() }
    val all = here.all
    return PlanNames(
        agent = { id -> all.agentList.firstOrNull { it.id == id }?.name },
        team = { id -> all.teams.value.orEmpty().firstOrNull { it.id == id }?.name },
        task = { id -> all.task(id)?.let { "#${it.number} ${it.title}" } },
        routine = { id -> routines.value.orEmpty().firstOrNull { it.id == id }?.title },
        connector = { id -> all.connectors.value.orEmpty().firstOrNull { it.id == id }?.name },
        project = { id -> all.projects.value.orEmpty().firstOrNull { it.id == id }?.name },
    )
}
