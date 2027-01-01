package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.lib.THREAD_WORDS
import app.zerohead.mobile.lib.TOOL_ACTION
import app.zerohead.mobile.lib.UPDATE_TO_ANSWER
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.agoWords
import app.zerohead.mobile.lib.askedBy
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.externalStanding
import app.zerohead.mobile.lib.hireLines
import app.zerohead.mobile.lib.plainRequest
import app.zerohead.mobile.lib.plainValue
import app.zerohead.mobile.lib.saysWhom
import app.zerohead.mobile.lib.sourceNote
import app.zerohead.mobile.lib.taskLabel
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.lib.trackerProvider
import app.zerohead.mobile.lib.trackerWrite
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.ApprovalPayload
import app.zerohead.mobile.model.AskRequest
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.InputShape
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Selectable
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.tasks.externalHttpUrl
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonObject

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

/**
 * Approve is only offered when all of a request is on the screen. Each kind with something of its own
 * is named here, and [plainRequest] tells a request in an agent's own words from one of a newer computer.
 */
fun canApprove(request: Approval, exact: Live<ApprovalPayload>?): Boolean = request.unknown.isEmpty() && when (request.kind) {
    "tracker_write" -> trackerWrite(request) != null
    "external_action" -> request.external?.let { it.connectorId == THREAD_WORDS || (exact?.value?.let { all -> !all.more && !all.onlyNo } == true && exact.error == null) } == true
    "hire_agent" -> request.hire?.let { saysWhom(it) } == true
    "delete_agent" -> request.delete != null
    "ask_bot" -> false
    "automation_change" -> request.details.isNotBlank() && request.routineTimes?.let { times ->
        times.isNotBlank() && request.details.substringBefore("\n\nBefore\n").contains("\n$times (")
    } != false
    else -> plainRequest(request) && listOf(request.external, request.hire, request.delete, request.ask).all { it == null }
}

/** Everything the owner says yes or no to. [exact] is from [rememberExact]. */
@Composable
fun ApprovalBody(here: Here, approval: Approval, bot: String, exact: Live<ApprovalPayload>?) {
    val now = here.all.now
    val task = here.all.task(approval.taskId)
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
        approval.kind == "tracker_write" -> TrackerBody(here, approval, lead)
        approval.external?.connectorId == TOOL_ACTION && exact != null -> {
            Facts(lead + Fact("Tool", approval.external.connectorName) + Fact("Counts for", "This one time"))
            Sent(exact, "This is everything ${approval.external.connectorName} said about it.", code = true)
        }
        approval.external != null && exact != null -> {
            Facts(lead + Fact("Goes to", approval.handoff?.destination ?: approval.external.connectorName) +
                Fact("Tool", approval.external.tool) + Fact("Counts for", "This one time"))
            Sent(exact)
        }
        approval.external != null -> External(approval, lead)
        approval.hire != null -> Hire(here, approval.hire, bot, lead)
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
    externalStanding(approval, now)?.let { Small(it) }
    sourceNote(approval.external?.sourceNotePath)?.let { path -> TextLink("Source note: $path") { here.go(MemoryPageRoute(path)) } }
    if (approval.status == "pending" && approval.ask == null && !understood(approval)) Trouble(UPDATE_TO_ANSWER, Modifier.padding(top = 10.dp))
}

/** False for a request this app cannot show whole, whatever else is still loading. */
private fun understood(approval: Approval): Boolean =
    approval.kind == "external_action" && approval.external != null && approval.unknown.isEmpty() || canApprove(approval, null)

@Composable
private fun Small(text: String) = Note(text, Modifier.padding(top = 10.dp))

@Composable
private fun Part(title: String, text: String, /** What a computer reads, where each letter counts. */ code: Boolean = false) = Column(Modifier.padding(top = 14.dp)) {
    Note(title, Modifier.padding(bottom = 6.dp).semantics { heading() })
    // A letter reads as one. Every word of it is there either way, and can be selected.
    if (Zh.desk || code) Exact(text)
    else Box(Modifier.fillMaxWidth().background(Zh.colors.page, InputShape).padding(horizontal = 14.dp, vertical = 11.dp)) { Selectable { Text(text) } }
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
private fun Sent(exact: Live<ApprovalPayload>, whole: String = "This is exactly what is sent.", code: Boolean = false) {
    val payload = exact.value
    when {
        payload != null && !payload.more && exact.error == null -> {
            for (part in payload.parts) Part(part.label ?: "What is sent", part.text, code)
            Small(
                when {
                    payload.missing != null -> payload.missing
                    payload.hidden -> "A stored sign-in was taken out here. Everything else is word for word."
                    payload.parts.isEmpty() -> "No words are sent with it."
                    else -> whole
                } + if (payload.onlyNo) "" else " It allows this one time and nothing else.",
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
        Part("Arguments, as the agent gave them (secrets removed, long values cut)", external.argumentsSummary.ifEmpty { "(no arguments)" }, code = true)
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
    for (file in ask.files) Part("A file goes with it", plainValue(file))
    if (ask.canAlways) Small("Always means $bot may ask ${ask.botName} from now on, not the other way round. It never approves an outside action.")
}

/** The new agent, every setting of it in words. */
@Composable
private fun Hire(here: Here, hire: JsonObject, bot: String, lead: List<Fact>) {
    val name = hire.text("name").orEmpty()
    val team = hire.text("team_name") ?: hire.text("team_id")
    val lines = hireLines(hire) { id -> here.all.projects.value.orEmpty().firstOrNull { it.id == id }?.name }
    Facts(lead + lines.map { (label, value) -> Fact(label, value, long = '\n' in value || value.length > 60) } + Fact("Why", hire.text("reason").orEmpty(), long = true))
    Part("First instructions, as $bot wrote them", hire.text("instructions").orEmpty())
    val made = hire.text("agent_id")
    if (made != null) TextLink("Open $name") { here.go(AgentRoute(made)) }
    else Small(
        "Approving makes $name paused, ${if (team != null) "in $team" else "reporting to $bot"}. Its introduction starts when you resume it." +
            if (hire.text("heartbeat_interval_s") != null) " Approving this hire also approves these check-ins." else "",
    )
}

@Composable
private fun TrackerBody(here: Here, approval: Approval, lead: List<Fact>) {
    val request = trackerWrite(approval)
    if (request == null) {
        Part("As the computer sent it", approval.details, code = true)
        return
    }
    val provider = trackerProvider(request.kind)
    val action = request.action
    val waiting = approval.status == "pending"
    val browser = LocalUriHandler.current
    Facts(lead + listOf(
        Fact("Tracker", "$provider · ${request.integrationName}"),
        Fact("External ticket", request.externalKey),
        Fact("Zerohead task", "Task #${request.taskNumber}"),
        Fact("Triggered by", actorWords(request.actor, here.all::nameOf)),
    ) + if (action.type == "update_status") {
        listOf(
            Fact(if (waiting) "Proposed status change" else "Status change", "${taskStatus(action.fromStatus.orEmpty())} → ${taskStatus(action.toStatus.orEmpty())}"),
            Fact("External state in $provider", action.externalStateName.orEmpty()),
        )
    } else emptyList())
    externalHttpUrl(request.externalUrl)?.takeIf { it.startsWith("https://", true) }?.let { address -> TextLink("Open ${request.externalKey} in $provider") { browser.openUri(address) } }
    if (action.type == "post_comment") Part(if (waiting) "Proposed comment to post" else "Comment", action.body.orEmpty())
    Small(when (approval.status) {
        "approved" -> "Approval was recorded for this $provider update. Check the task or Settings → Project trackers for delivery status."
        "rejected" -> "This $provider update was rejected and was not sent to ${request.externalKey}."
        else -> "Approving sends this exact update to $provider once. Rejecting leaves ${request.externalKey} unchanged."
    })
}
