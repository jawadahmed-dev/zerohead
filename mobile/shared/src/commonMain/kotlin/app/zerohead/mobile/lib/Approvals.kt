package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TrackerWrite
import app.zerohead.mobile.model.UpdateStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/* What a request is about in one line, as `web/src/lib/{connectors,hiring,updates}.ts`. */

/** "Task 14, Fix the login redirect". */
fun taskLabel(task: Task): String = "Task ${task.number}, ${task.title}"

fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

/** Not an app: the words of a thread, on their way to another conversation. */
const val THREAD_WORDS = "__thread__"

/** Not an app either: something the agent's own tool wants to do. */
const val TOOL_ACTION = "__tool__"

/** What an outside call does, in one sentence. */
fun externalLine(approval: Approval): String? = approval.external?.let {
    when {
        it.connectorId == TOOL_ACTION -> "${it.connectorName} asks before it does this."
        it.connectorId != THREAD_WORDS -> "Calls ${it.tool} on ${it.connectorName}."
        it.tool == "report_up" -> "Sends a report from a thread to ${it.connectorName}."
        else -> "Writes a comment from a thread on ${it.connectorName}."
    }
}

/** Where an outside call stands (`externalState`). Only an approved one that is neither used nor too old still counts. */
fun externalStanding(approval: Approval, now: Long): String? {
    val external = approval.external?.takeIf { it.connectorId != TOOL_ACTION } ?: return null
    val words = external.connectorId == THREAD_WORDS
    val expires = external.expiresAt
    return when {
        approval.status == "rejected" -> if (words) "Rejected. Nothing was sent." else "Rejected. Nothing was called."
        external.usedAt != null -> if (words) "No longer usable: it was sent, or the thread was ended." else "No longer usable: it was used, or the connector changed or was removed."
        approval.status == "pending" -> if (words) "Waiting for your decision. Nothing has been sent." else "Waiting for your decision. Nothing has been called."
        expires != null && expires <= now -> if (words) "Expired. It was not sent in time, so it can no longer be sent." else "Expired. It was not used in time, so it authorises nothing."
        else -> (if (words) "Approved. The agent is told to send exactly this text, once." else "Approved. The agent is told to run exactly this call, once.") +
            expires?.let { " Good until ${clockTime(it, now)}." }.orEmpty()
    }
}

/** The note a call was made from, when its path can only be a note of company memory. */
fun sourceNote(path: String?): String? = path?.takeIf { note ->
    note.startsWith("notes/") && note.endsWith(".md") && note.none { it.isISOControl() || it in "\\<>:\"|?*" } &&
        note.split('/').all { it.isNotEmpty() && !it.startsWith('.') && !it.endsWith(' ') && !it.endsWith('.') }
}

/**
 * Whether everything in a request that an agent worded itself is in its title and details. An agent may
 * give it any name, so the name alone says nothing. What a newer computer adds does.
 */
fun plainRequest(approval: Approval): Boolean = approval.unknown.isEmpty() && !approval.runId.isNullOrBlank()

/** "Bo, for Ada, who works for Cora". */
fun askedBy(approval: Approval, bot: String): String {
    val names = approval.handoff?.askedBy.orEmpty().map { it.name }
    return (listOf(if (names.isEmpty()) bot else "$bot, for ${names[0]}") + names.drop(1).map { "who works for $it" }).joinToString(", ")
}

/** "Bo, for Ada. Task 41, Check the prices. Goes to Google Drive." */
private fun askedLine(approval: Approval, bot: String): String? = approval.handoff?.let { handoff ->
    listOfNotNull(askedBy(approval, bot), "Task ${handoff.taskNumber}, ${handoff.taskTitle}", handoff.destination?.let { "Goes to $it" })
        .joinToString(" ") { "${it.trimEnd('.', '!', '?')}." }
}

/** The line under a request on a list. Empty when there is nothing to say. */
fun requestLine(approval: Approval, bot: String, task: Task?): String = when {
    approval.kind == "automation_change" && approval.routineTimes != null ->
        approval.details.lineSequence().firstOrNull { it.startsWith("${approval.routineTimes} (") } ?: UPDATE_TO_ANSWER
    approval.kind == "automation_change" -> approval.details.lines().drop(1).take(2).joinToString(" · ") + "."
    approval.handoff != null -> askedLine(approval, bot).orEmpty()
    approval.external != null -> externalLine(approval).orEmpty()
    approval.hire != null -> approval.hire.let { "Wants to hire ${it.text("name")}, ${it.text("title")}, on ${adapterLabel(it.text("adapter").orEmpty())}." }
    approval.delete != null -> approval.delete.let { "Wants ${it.name}, ${it.title}, deleted for good." }
    task != null -> "${taskLabel(task)}."
    else -> ""
}

/** What the owner is told once a decision is saved, as the computer left it. */
fun decidedWords(approved: Boolean, saved: Approval, bot: String, withReason: Boolean): String {
    val again = "$bot will run again once${if (withReason) ", and is shown your reason" else ""}."
    val done = saved.status == "approved"
    val why = saved.reason?.trim().orEmpty()
    return when {
        saved.kind == "tracker_write" -> if (done) "Approved. Check the task for delivery status." else why.ifEmpty { "Rejected. Nothing was sent." }
        saved.kind == "automation_change" && approved && !done -> why.ifEmpty { "The change was not made." }
        saved.hire != null && approved ->
            if (done) "Approved. ${saved.hire.text("name")} is in the team, paused: resume it to start its introduction. $again"
            else "${why.ifEmpty { "Not hired." }} Nothing was made. $again"
        saved.delete != null && approved ->
            if (done) "Approved. ${saved.delete.name} is deleted for good. $again" else "${why.ifEmpty { "Not deleted." }} Nothing was deleted. $again"
        saved.external?.connectorId == TOOL_ACTION && approved && !done -> "${why.ifEmpty { "Not allowed." }} Nothing was done."
        saved.external?.connectorId == TOOL_ACTION -> if (approved) "Approved, for this one time. $bot goes on." else "Rejected. $bot goes on without it."
        else -> "${if (approved) "Approved" else "Rejected"}. $again"
    }
}

/** Who wrote a memory page. */
fun authorName(author: MemoryAuthor, agents: List<Agent>): String = when {
    author.id == "user" -> "You"
    author.id == "system" -> "zerohead"
    author.id.startsWith("agent:") -> author.id.removePrefix("agent:").let { id ->
        agents.firstOrNull { it.id == id }?.name ?: author.name.trim().ifEmpty { "Agent ${id.take(8)}" }
    }
    else -> author.name.trim().ifEmpty { author.id }
}

/** Why no new run starts while zerohead updates itself. Null when it does not. */
fun holdSentence(status: UpdateStatus?): String? = when (status?.phase?.state) {
    "waiting" -> "Holding new runs to update zerohead." +
        if (status.runsGoing > 0) " ${status.runsGoing} ${if (status.runsGoing == 1) "run is" else "runs are"} still going." else ""
    "restarting" -> "Holding new runs while zerohead restarts to update."
    "trial" -> "zerohead ${status.running} has just started. New runs begin again in a moment."
    else -> null
}

fun approvalKind(kind: String): String = when (kind) {
    "external_action" -> "Outside action"
    "hire_agent" -> "New agent"
    "delete_agent" -> "Delete an agent"
    "automation_change" -> "Automatic work"
    "tracker_write" -> "Tracker update"
    "ask_bot" -> "Asks another agent"
    "plan" -> "Plan"
    "approval" -> "Approval"
    else -> kind
}

fun trackerProvider(kind: String): String = when (kind) {
    "linear" -> "Linear"
    "clickup" -> "ClickUp"
    else -> kind
}

private val trackerJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
private val trackerStatusNames = setOf("todo", "in_progress", "in_review", "blocked", "done", "cancelled")

fun trackerWrite(approval: Approval): TrackerWrite? {
    if (approval.kind != "tracker_write") return null
    val request = try {
        trackerJson.decodeFromString<TrackerWrite>(approval.details)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val action = request.action
    if (request.kind !in setOf("linear", "clickup")) return null
    val complete = when (action.type) {
        "update_status" -> action.fromStatus in trackerStatusNames && action.toStatus in trackerStatusNames &&
            action.externalStateId != null && action.externalStateName != null
        "post_comment" -> action.body != null && action.commentId != null
        else -> false
    }
    return request.takeIf { complete }
}

fun trackerWriteLine(request: TrackerWrite): String {
    val target = "${trackerProvider(request.kind)} ${request.externalKey}"
    val action = request.action
    return if (action.type == "update_status") {
        "Update $target status (${taskStatus(action.fromStatus.orEmpty())} → ${taskStatus(action.toStatus.orEmpty())}, external: ${action.externalStateName})."
    } else {
        val body = action.body.orEmpty().replace(Regex("\\s+"), " ").trim()
        "Post comment to $target: “${if (body.length > 140) body.take(139) + "…" else body}”"
    }
}

fun actorWords(actor: String?, nameOf: (String) -> String): String = when (actor) {
    null, "system" -> "System"
    "user" -> "You"
    else -> if (actor.startsWith("agent:")) nameOf(actor.removePrefix("agent:")) else actor
}

fun approvalActor(approval: Approval, nameOf: (String) -> String): String =
    approval.agentId.takeIf(String::isNotBlank)?.let(nameOf)
        ?: trackerWrite(approval)?.let { actorWords(it.actor, nameOf) } ?: "You"

/**
 * The page of company memory in which a decision was written down, the newest when there are several
 * (`findApprovalDecisionPath`). Null when there is none.
 */
fun decisionPage(approval: String, paths: List<String>): String? {
    val page = "decisions/approval-$approval"
    return paths.filter { it.startsWith("$page-") && it.endsWith(".md") }
        .maxByOrNull { it.removePrefix("$page-").removeSuffix(".md").toIntOrNull() ?: -1 }?.takeIf { it.removePrefix("$page-").removeSuffix(".md").toIntOrNull() != null }
        ?: "$page.md".takeIf { it in paths }
}
