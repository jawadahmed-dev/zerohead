package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.lib.THREAD_WORDS
import app.zerohead.mobile.lib.TOOL_ACTION
import app.zerohead.mobile.lib.adapterLabel
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.askedBy
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.ApprovalPayload
import app.zerohead.mobile.model.AskRequest
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The words used when a request cannot be displayed. */
const val ON_THE_WEB = "Answer this one in zerohead on your computer, or at connect.zerohead.app in the browser."

/** What kind of request it is, in the app's words: the agent wrote the title. */
fun kindLine(approval: Approval, bot: String): String = when {
    approval.kind == "automation_change" -> "This changes what runs automatically"
    approval.kind == "tracker_write" -> "This will update an outside tracker"
    approval.ask != null -> "$bot wants to ask ${approval.ask.botName}"
    approval.external?.connectorId == THREAD_WORDS -> "This text will leave its thread"
    approval.external?.connectorId == TOOL_ACTION -> "${approval.external.connectorName} asks before it does this"
    approval.external != null -> "This will call an outside tool"
    approval.hire != null -> "$bot asks to hire an agent"
    approval.delete != null -> "$bot asks to delete an agent for good"
    else -> "$bot asks for your approval"
}

/**
 * Every word that work one bot asked another for would send outside, or null for any other request.
 * Until it is there, such a request can only be rejected.
 */
@Composable
fun rememberExact(here: Here, approval: Approval?): Live<ApprovalPayload>? =
    if (approval?.external == null || approval.external.connectorId == THREAD_WORDS) null
    else rememberLive(here.computer, here.key("payload/${approval.id}"), { false }) { here.api.approvals.payload(approval.id) }

/** A structured request must be complete before offering approval. */
fun canApprove(request: Approval, exact: Live<ApprovalPayload>?): Boolean = when (request.kind) {
    "tracker_write" -> trackerWrite(request) != null
    "external_action" -> request.external?.let { it.connectorId == THREAD_WORDS || (exact?.value?.more == false && exact.error == null) } == true
    "hire_agent" -> request.hire != null
    "delete_agent" -> request.delete != null
    "ask_bot" -> false
    else -> true
}

/** Everything the owner says yes or no to. [exact] is from [rememberExact]. */
@Composable
fun ApprovalBody(approval: Approval, bot: String, task: Task?, now: Long, exact: Live<ApprovalPayload>?) {
    val lead = buildList {
        val handoff = approval.handoff
        if (handoff != null) {
            add(Fact("Asked", agoWords(approval.createdAt, now)))
            add(Fact("Asked by", askedBy(approval, bot)))
            add(Fact("For", "Task ${handoff.taskNumber}, ${handoff.taskTitle}"))
        } else {
            add(Fact("Asked by", "$bot, ${agoWords(approval.createdAt, now)}"))
            if (task != null) add(Fact("Task", taskLabel(task)))
        }
    }
    when {
        approval.kind == "automation_change" -> Facts(lead + automation(approval.details))
        approval.kind == "tracker_write" -> TrackerBody(approval, lead)
        approval.external?.connectorId == TOOL_ACTION && exact != null -> {
            Facts(lead + Fact("Tool", approval.external.connectorName) + Fact("Counts for", "This one time"))
            Sent(exact, "This is everything ${approval.external.connectorName} said about it.")
        }
        approval.external != null && exact != null -> {
            Facts(lead + Fact("Goes to", approval.handoff?.destination ?: approval.external.connectorName) +
                Fact("Tool", approval.external.tool) + Fact("Counts for", "This one time"))
            Sent(exact)
        }
        approval.external != null -> External(approval, lead)
        approval.hire != null -> Hire(approval.hire, bot, lead)
        approval.delete != null -> {
            Facts(
                lead + Fact("Agent", approval.delete.name) + Fact("Role", approval.delete.title) +
                    Fact("Why", approval.details.trim().ifEmpty { "No reason given." }, long = true),
            )
            Small(
                "Approving deletes ${approval.delete.name} for good: its settings, instructions and own memory go, and it cannot be restored. " +
                    "Its past runs and costs keep its name.",
            )
        }
        approval.ask != null -> Ask(approval.ask, bot)
        else -> {
            Facts(lead)
            if (approval.details.isBlank()) Small("The agent gave no details.") else MarkdownText(approval.details, Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun Small(text: String) = Note(text, Modifier.padding(top = 10.dp))

@Composable
private fun Part(title: String, text: String) = Column(Modifier.padding(top = 14.dp)) {
    Note(title, Modifier.padding(bottom = 6.dp).semantics { heading() })
    Exact(text)
}

/** "Proposed" and what it was before, where the computer says both. */
private fun automation(details: String): List<Fact> {
    val halves = details.split("\n\nBefore\n")
    return if (halves.size == 2 && halves[0].startsWith("Proposed\n")) {
        listOf(Fact("Proposed", halves[0].removePrefix("Proposed\n"), long = true), Fact("Before", halves[1], long = '\n' in halves[1]))
    } else {
        listOf(Fact("Automatic work", details, long = true))
    }
}

@Composable
private fun Sent(exact: Live<ApprovalPayload>, whole: String = "This is exactly what is sent.") {
    val payload = exact.value
    when {
        payload != null && !payload.more && exact.error == null -> {
            for (part in payload.parts) Part(part.label ?: "What is sent", part.text)
            Small(
                when {
                    payload.hidden -> "A stored sign-in was taken out here. Everything else is word for word."
                    payload.parts.isEmpty() -> "No words are sent with it."
                    else -> whole
                } + " It allows this one time and nothing else.",
            )
        }
        exact.error != null -> {
            Trouble("What would be sent could not be loaded, so you can’t approve it yet.", Modifier.padding(top = 10.dp))
            TextLink("Try again", onClick = exact::refresh)
        }
        payload?.more == true -> Small("The full request is unavailable.")
        else -> Small("Loading what would be sent…")
    }
}

@Composable
private fun External(approval: Approval, lead: List<Fact>) {
    val external = approval.external ?: return
    if (external.connectorId == THREAD_WORDS) {
        Facts(lead + Fact("Goes to", capitalize(external.connectorName)))
        Part("The whole text", external.argumentsSummary)
        Small("Only this text is sent, once. What else is said in the thread stays in it.")
    } else {
        Facts(lead + Fact("Connector", external.connectorName) + Fact("Tool", external.tool) + Fact("Counts for", "This one call, once"))
        Part("Arguments, as the agent gave them (secrets removed, long values cut)", external.argumentsSummary.ifEmpty { "(no arguments)" })
        Small("Approving lets this one call run, once, with exactly these arguments. A call with any other arguments needs a new approval.")
    }
}

@Composable
private fun Ask(ask: AskRequest, bot: String) {
    val reason = when (ask.because) {
        "other_team" -> "${ask.botName} is not in the team of $bot, so you are asked."
        "on_its_own" -> "One of these bots works on its own, so you are asked."
        "program" -> "${ask.botName} is your own script or web service. zerohead does not see what it does with this, so you are asked every time."
        "low_trust" -> "$bot has low trust, so you are asked every time. Read what it wants to send."
        else -> ask.because
    }
    if (reason.isNotBlank()) Small(reason)
    ask.reply?.let {
        Facts(listOf(Fact("What comes back", when (it) {
            "result" -> "The result"
            "advice" -> "Advice"
            "none" -> "Nothing"
            else -> it
        })))
    }
    Part("${ask.botName} would get exactly this:", ask.brief)
    ask.doneWhen?.let { Part("It counts as done when:", it) }
    for (file in ask.files) Part("A file goes with it", plain(file))
    if (ask.canAlways) Small("Always means $bot may ask ${ask.botName} from now on, not the other way round. It never approves an outside action.")
}

private val SAID = setOf("name", "title", "adapter", "model", "team_id", "team_name", "heartbeat_interval_s", "trust", "instructions", "reason", "agent_id")
private val LABELS = mapOf(
    "can_edit_own_instructions" to "Can change its own instructions", "use_all_connectors" to "Uses every connector", "fallback_mode" to "Fallback",
    "fallback_chain" to "Fallback models", "workspace_mode" to "Workspace", "paused" to "Starts paused", "project_ids" to "Projects",
    "default_project_id" to "Default project", "adapter_config" to "Tool settings",
)

/** The new agent. A setting this app has no words for is shown under its own name. */
@Composable
private fun Hire(hire: JsonObject, bot: String, lead: List<Fact>) {
    val name = hire.text("name").orEmpty()
    val seconds = hire.text("heartbeat_interval_s")?.toLongOrNull()
    val team = hire.text("team_name") ?: hire.text("team_id")
    Facts(
        lead + listOfNotNull(
            Fact("Name", name),
            Fact("Role", hire.text("title").orEmpty()),
            Fact("Tool", adapterLabel(hire.text("adapter").orEmpty()) + hire.text("model")?.let { ", model $it" }.orEmpty()),
            team?.let { Fact("Team", it) },
            seconds?.let { Fact("Wakes", "Every ${if (it % 3600 == 0L) "${it / 3600} h" else if (it % 60 == 0L) "${it / 60} min" else "$it s"}") },
            hire.text("trust")?.let { Fact("Memory trust", if (it == "trusted") "Trusted" else "Low") },
        ) + hire.filter { (key, value) -> key !in SAID && value != JsonNull }.map { (key, value) ->
            Fact(LABELS[key] ?: capitalize(key.replace('_', ' ')), plain(value), long = value is JsonObject || value is JsonArray)
        } + Fact("Why", hire.text("reason").orEmpty(), long = true),
    )
    Part("First instructions, as $bot wrote them", hire.text("instructions").orEmpty())
    Small(
        "Approving makes $name paused, ${if (team != null) "in $team" else "reporting to $bot"}. Its introduction starts when you resume it." +
            if (seconds != null) " Approving this hire also approves these check-ins." else "",
    )
}

/** Any value as words. A secret is only `{"set": true}` here already. */
private fun plain(value: JsonElement): String = when (value) {
    is JsonObject -> value.entries.joinToString("\n") { (key, inner) -> "${key.replace('_', ' ')}: ${plain(inner)}" }
    is JsonArray -> value.joinToString(", ") { plain(it) }
    is JsonPrimitive -> when (val text = value.contentOrNull) {
        "true" -> "On"
        "false" -> "Off"
        null -> "none"
        else -> text
    }
}

@Composable
private fun TrackerBody(approval: Approval, lead: List<Fact>) {
    val request = trackerWrite(approval)
    if (request == null) {
        Small("The tracker update could not be read. $ON_THE_WEB")
        return
    }
    val provider = trackerProvider(request.kind)
    val action = request.action
    Facts(lead + listOf(
        Fact("Tracker", "$provider · ${request.integrationName}"),
        Fact("External ticket", request.externalKey),
        Fact("Zerohead task", "Task #${request.taskNumber}"),
    ) + if (action.type == "update_status") {
        listOf(
            Fact("Proposed status change", "${taskStatus(action.fromStatus.orEmpty())} → ${taskStatus(action.toStatus.orEmpty())}"),
            Fact("External state in $provider", action.externalStateName.orEmpty()),
        )
    } else emptyList())
    if (action.type == "post_comment") Part("Proposed comment to post", action.body.orEmpty())
    Small(when (approval.status) {
        "approved" -> "Approval was recorded for this $provider update. Check the task or Settings → Project trackers for delivery status."
        "rejected" -> "This $provider update was rejected and was not sent to ${request.externalKey}."
        else -> "Approving sends this exact update to $provider once. Rejecting leaves ${request.externalKey} unchanged."
    })
}
