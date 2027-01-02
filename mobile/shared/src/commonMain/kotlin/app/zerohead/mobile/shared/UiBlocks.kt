package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.uiBlocks
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.lib.UPDATE_TO_ANSWER
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A file or block on an already raised surface needs a line instead of a second fill. */
internal val LocalInTaskCard = compositionLocalOf { false }

@Composable
internal fun AnswerFrame(content: @Composable ColumnScope.() -> Unit) {
    if (LocalInTaskCard.current) Card(pad = 12.dp, content = content) else Raised(content = content)
}

/** [old] is for the cards of an old chat, which can only be read. */
@Composable
fun UiBlocks(here: Here, blocks: List<UiBlock>, old: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in blocks) {
            if (block.companyId != null && block.companyId != here.company.id) continue
            key(here.company.id, block.id, block.status, block.resolvedAt) {
                AnswerFrame {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        when (block.kind) {
                            "decision_card" -> DecisionBlock(here, block, old)
                            "action_proposal" -> ProposalBlock(here, block)
                            "entity_snapshot" -> SnapshotBlock(here, block.payload)
                            "metric_table" -> MetricBlock(block.payload)
                            "page" -> PageBlock(here, block, old)
                            "chart" -> Chart(block.payload)
                            "checklist_card" -> ChecklistBlock(here, block)
                            "connect_app" -> ConnectCard(here, block, old)
                            else -> Note(UPDATE_TO_ANSWER)
                        }
                    }
                }
            }
        }
    }
}

private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
private fun JsonElement.words(): String = when (this) {
    is JsonObject -> entries.joinToString("\n") { (label, value) -> "${capitalize(label.replace('_', ' '))}: ${value.words()}" }
    is JsonArray -> joinToString("\n") { it.words() }
    is JsonPrimitive -> contentOrNull ?: "—"
}
private val INPUTS = setOf("single_choice", "multi_choice", "text", "toggle")
private fun UiBlock.canChange(here: Here) = status == "active" && companyId == here.company.id

@Composable
private fun CardTitle(payload: JsonObject, fallback: String) = Label(payload.text("title") ?: fallback, top = if (LocalInTaskCard.current || !Zh.desk) 0.dp else 26.dp)

@Composable
private fun DecisionBlock(here: Here, block: UiBlock, old: Boolean) {
    val payload = block.payload
    val fields = payload.objects("fields")
    val work = rememberWork()
    var closed by remember { mutableStateOf<String?>(null) }
    val active = block.canChange(here) && closed == null
    CardTitle(payload, "Decision")
    payload.text("summary")?.let { Note(it) }
    if (old && block.status == "active") {
        for (field in fields) {
            val options = field.objects("options").mapNotNull { it.text("label") }
            Note(field.text("label").orEmpty() + if (options.isEmpty()) "" else ": ${options.joinToString(", ")}")
        }
        Note("Unanswered")
        return
    }
    if (!active) {
        Note(closed ?: when (block.status) {
            "active" -> "Open this decision in its original conversation."
            "submitted", "resolved" -> "Decision submitted"
            "dismissed" -> "Dismissed"
            else -> capitalize(block.status.replace('_', ' '))
        })
        val saved = block.resolution?.get("answers") as? JsonObject
        if (saved != null) Facts(fields.mapNotNull { field ->
            val value = saved[field.text("key")] ?: return@mapNotNull null
            val options = field.objects("options").associate { it.text("value") to it.text("label") }
            val text = if (value is JsonArray) value.joinToString(", ") { options[it.words()] ?: it.words() }
            else options[value.words()] ?: value.words()
            Fact(field.text("label").orEmpty(), text, long = true)
        })
        return
    }
    Note("Decision needed")
    val values = remember(block.id, fields) {
        mutableStateMapOf<String, JsonElement>().apply {
            for (field in fields) {
                val key = field.text("key") ?: continue
                val initial = field["default_value"]
                if (initial != null && initial != JsonNull) put(key, initial)
                else if (field.text("input") == "toggle") put(key, JsonPrimitive(false))
            }
        }
    }
    HoldRestart { fields.any { it.text("input") == "text" && values[it.text("key")]?.words().orEmpty() != it.text("default_value").orEmpty() } }
    for (field in fields) {
        val fieldKey = field.text("key") ?: continue
        val label = field.text("label") ?: fieldKey
        val hint = "Required".takeIf { field.text("required") == "true" }
        val options = field.objects("options")
        when (field.text("input")) {
            "single_choice" -> {
                Label(label)
                hint?.let { Note(it) }
                for (option in options) {
                    val value = option.text("value") ?: continue
                    Choice(option.text("label") ?: value, option.text("hint"), values[fieldKey]?.words() == value, !work.busy) {
                        values[fieldKey] = JsonPrimitive(value)
                    }
                }
            }
            "multi_choice" -> {
                Label(label)
                hint?.let { Note(it) }
                for (option in options) {
                    val value = option.text("value") ?: continue
                    val selected = (values[fieldKey] as? JsonArray).orEmpty().map { it.words() }
                    Check(option.text("label") ?: value, value in selected, { on ->
                        values[fieldKey] = JsonArray((if (on) selected + value else selected - value).map(::JsonPrimitive))
                    }, hint = option.text("hint"), enabled = !work.busy)
                }
            }
            "text" -> Field(label, hint = hint) {
                Input(values[fieldKey]?.words().orEmpty(), { values[fieldKey] = JsonPrimitive(it) }, label,
                    placeholder = field.text("placeholder").orEmpty(), rows = if (field.text("multiline") == "true") 3 else 1, enabled = !work.busy)
            }
            "toggle" -> Check(label, values[fieldKey]?.words() == "true", { values[fieldKey] = JsonPrimitive(it) }, enabled = !work.busy)
            else -> Note("$label: $UPDATE_TO_ANSWER")
        }
    }
    Actions {
        MainButton(payload.text("submit_label") ?: "Submit decision", enabled = !work.busy && fields.all { it.text("input") in INPUTS }) {
            work.run {
                val answers = mutableMapOf<String, JsonElement>()
                for (field in fields) {
                    val name = field.text("key") ?: error("This app cannot read a field in this decision.")
                    val label = field.text("label") ?: name
                    val required = field.text("required") == "true"
                    val raw = values[name]
                    val answer = when (field.text("input")) {
                        "single_choice" -> raw?.takeIf { pick -> field.objects("options").any { it.text("value") == pick.words() } }
                            ?: if (required) error("Choose an option for “$label”.") else null
                        "multi_choice" -> (raw as? JsonArray)?.takeUnless { it.isEmpty() }
                            ?: if (required) error("Select at least one option for “$label”.") else null
                        "text" -> {
                            val text = raw?.words().orEmpty()
                            val cap = field.text("max_len")?.toIntOrNull() ?: 2000
                            val count = text.length - text.count { it.isLowSurrogate() }
                            if (count > cap) error("“$label” must be $cap characters or fewer.")
                            if (text.isNotBlank()) JsonPrimitive(text.trim()) else if (required) error("Enter a response for “$label”.") else null
                        }
                        "toggle" -> JsonPrimitive(raw?.words() == "true")
                        else -> error("This app cannot submit the field “$label”.")
                    }
                    if (answer != null) answers[name] = answer
                }
                here.api.uiBlocks.resolve(block.id, "submit", answers = JsonObject(answers))
                closed = "Decision submitted"
                here.all.inbox.refresh()
            }
        }
        PlainButton("Dismiss", enabled = !work.busy) {
            work.run {
                here.api.uiBlocks.resolve(block.id, "dismiss")
                closed = "Dismissed"
                here.all.inbox.refresh()
            }
        }
    }
    Trouble(work.error)
}

@Composable
private fun ProposalBlock(here: Here, block: UiBlock) = PlanCard(
    here, block.id, block.payload, block.status, block.resolution, block.resolvedAt, open = block.canChange(here),
    apply = { steps, force ->
        val said = here.api.uiBlocks.resolve(block.id, "apply", selected = steps, force = force)
        val now = said["block"] as? JsonObject
        PlanAnswer(
            if (said.text("drifted") == "true") said["drift"] as? JsonObject ?: JsonObject(emptyMap()) else null,
            now?.text("status") ?: "resolved", now?.get("resolution") as? JsonObject,
        )
    },
    dismiss = { val _ = here.api.uiBlocks.resolve(block.id, "dismiss") },
)

@Composable
private fun MetricBlock(payload: JsonObject) {
    CardTitle(payload, "Metrics")
    val headers = payload.array("columns").map { it.words() }
    for (row in payload.array("rows").filterIsInstance<JsonArray>()) {
        Facts(row.mapIndexed { i, value -> Fact(headers.getOrNull(i).orEmpty(), value.words(), long = true) })
    }
    payload.text("footnote")?.let { Note(it) }
}

@Composable
private fun ChecklistBlock(here: Here, block: UiBlock) {
    var current by remember(block) { mutableStateOf(block) }
    val work = rememberWork()
    CardTitle(current.payload, "Checklist")
    for ((i, item) in current.payload.objects("items").withIndex()) {
        val label = item.text("label").orEmpty()
        val checked = item.text("checked") == "true"
        if (current.canChange(here) && current.payload.text("interactive") == "true") {
            Check(label, checked, { on -> work.run { current = here.api.uiBlocks.toggle(current.id, i, on) } },
                hint = item.text("note"), enabled = !work.busy)
        } else {
            Note("${if (checked) "Done" else "To do"} · $label")
            item.text("note")?.let { Note(it) }
        }
    }
    Trouble(work.error)
}

@Composable
private fun SnapshotBlock(here: Here, payload: JsonObject) {
    CardTitle(payload, "Current state")
    for (ref in payload.objects("refs")) {
        val id = ref.text("id") ?: continue
        when (ref.text("kind")) {
            "task" -> {
                val task = here.all.task(id)?.takeIf { it.kind != "personal" }
                if (task == null) Note("Task is no longer available.")
                else {
                    TextLink(taskLabel(task)) { here.go(TaskRoute(id)) }
                    Note(taskStatus(task.status))
                }
            }
            "agent" -> {
                val agent = here.all.agentList.firstOrNull { it.id == id }
                if (agent == null) Note("Agent is no longer available.")
                else {
                    TextLink(agent.name) { here.go(AgentRoute(id)) }
                    here.all.lines[id]?.text?.let { Note(it) }
                }
            }
            "team" -> {
                val team = here.all.teams.value.orEmpty().firstOrNull { it.id == id }
                Note(team?.name ?: "Team is no longer available.")
            }
            "routine" -> TextLink("Open routine") { here.go(RoutineRoute(id)) }
            "connector" -> {
                val connector = here.all.connectors.value.orEmpty().firstOrNull { it.id == id }
                Note(connector?.name ?: "Connector is no longer available.")
            }
            "budget" -> Note("Budget ${id.take(8)}")
        }
    }
}
