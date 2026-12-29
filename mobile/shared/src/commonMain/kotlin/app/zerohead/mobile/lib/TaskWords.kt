package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.RunLogEntry
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment

/* What one task's page says, a port of `web/src/lib/{taskLinks,taskRelations,approvals}.ts` and of `roundWords`. */

/** An address an agent wrote on a task. */
data class TaskLink(val url: String, val label: String, val pullRequest: Boolean, val at: Long)

private val ADDRESS = Regex("https?://[^\\s<>\"'`]+")
private val TRAILING = Regex("[.,;:!?\\]}*_]+$")

// GitHub `/pull/N`, GitLab `/-/merge_requests/N`, Bitbucket `/pull-requests/N`.
private val PULL = Regex("^/([^/]+/[^/]+(?:/[^/-][^/]*)*?)/(?:pull|-/merge_requests|pull-requests)/(\\d+).*")

private fun cleanAddress(raw: String): String? {
    var url = raw
    var before = ""
    // Punctuation after the address goes. A closing bracket only when it was not opened inside it.
    while (before != url) {
        before = url
        url = url.replace(TRAILING, "")
        if (url.endsWith(")") && url.count { it == '(' } < url.count { it == ')' }) url = url.dropLast(1)
    }
    val host = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    return url.takeIf { host.isNotEmpty() && '@' !in host }
}

private fun described(url: String): Pair<String, Boolean> {
    val rest = url.substringAfter("://").substringBefore('?').substringBefore('#')
    val host = rest.substringBefore('/').lowercase()
    val path = rest.removePrefix(rest.substringBefore('/')).trimEnd('/')
    PULL.matchEntire(path)?.let { return "${it.groupValues[1]} #${it.groupValues[2]}" to true }
    return shorter(host + path) to false
}

private fun shorter(text: String) = if (text.length > 48) text.take(47) + "…" else text

/**
 * The links agents wrote on a task: in comments, in their words during a run, in the answers of its
 * runs and as attachments. What the owner wrote is left out. Pull requests come first, then the newest.
 */
fun taskLinks(comments: List<TaskComment>, logs: List<List<RunLogEntry>>, runs: List<Run>, attached: List<TaskLink> = emptyList()): List<TaskLink> {
    val found = linkedMapOf<String, TaskLink>()
    fun add(link: TaskLink) {
        val seen = found[link.url]
        if (seen == null) found[link.url] = link else if (link.at > seen.at) found[link.url] = seen.copy(at = link.at)
    }
    fun scan(text: String, at: Long) {
        for (match in ADDRESS.findAll(text)) {
            val url = cleanAddress(match.value) ?: continue
            val (label, pull) = described(url)
            add(TaskLink(url, label, pull, at))
        }
    }
    for (link in attached) {
        val url = cleanAddress(link.url) ?: continue
        val (label, pull) = described(url)
        add(TaskLink(url, if (pull || link.label.isBlank()) label else shorter(link.label.trim()), pull, link.at))
    }
    for (comment in comments) if (comment.author.startsWith("agent:")) scan(comment.body, comment.createdAt)
    for (log in logs) for (entry in log) if (entry.event.text("type") == "text") scan(entry.event.text("text").orEmpty(), entry.at)
    for (run in runs) run.resultText?.let { scan(it, run.finishedAt ?: run.createdAt) }
    return found.values.sortedWith(compareByDescending<TaskLink> { it.pullRequest }.thenByDescending { it.at })
}

/** Tasks that wait for [task]. One that is over holds nobody up any more. */
fun unblockedBy(task: Task, all: List<Task>): List<Task> =
    if (!task.open) emptyList() else all.filter { it.id != task.id && it.open && it.kind != "chat" && task.id in it.blockedBy }

fun subtasksWords(subtasks: List<Task>): String {
    val done = subtasks.count { it.status == "done" }
    val open = subtasks.count { it.open }
    return "Subtasks · " + if (done > 0) "$done of ${subtasks.size} done" else if (open > 0) "$open open" else "All closed"
}

/** [missing]: how many of them are gone, which does not say that they are done. */
fun blockersWords(blockers: List<Task>, missing: Int): String {
    val open = blockers.count { it.open } + missing
    return "Blocked by · " + if (open > 0) "$open open" else "All resolved"
}

fun unblocksWords(count: Int): String = if (count == 1) "Unblocks 1 task" else "Unblocks $count tasks"

/** The agent that had another one do this work, or null. */
fun askedForBy(task: Task): String? =
    task.createdBy.takeIf { task.kind == "work" && task.assigneeAgentId != null && it.startsWith("agent:") }
        ?.removePrefix("agent:")?.takeIf { it != task.assigneeAgentId }

/** What a round cost. Null where nothing is known to have cost anything, and never $0 for a run with no price. */
fun roundCost(runs: List<Run>): String? {
    val priced = runs.mapNotNull { it.costE7 }
    val unpriced = runs.any { it.costE7 == null && it.status !in setOf("queued", "running") }
    if (priced.isEmpty()) return "cost unknown".takeIf { unpriced }
    return money(priced.sum()) + if (unpriced) "+" else ""
}

fun roundTime(runs: List<Run>, now: Long): Long = runs.filter { it.status != "queued" }.sumOf { run ->
    ((run.finishedAt ?: if (run.status == "running") now else run.updatedAt) - (run.startedAt ?: run.createdAt)).coerceAtLeast(0)
}

/** "Ada · 4 min · $0.12". */
fun roundWords(round: TaskRound, nameOf: (String) -> String, now: Long): String {
    if (round.runs.isEmpty()) return "No run"
    val who = round.runs.map { nameOf(it.agentId) }.distinct().joinToString(", ")
    if (round.runs.any { it.status == "running" }) return "$who · working"
    if (round.runs.last().let { it.status == "queued" || it.continues }) return "$who · starting"
    val time = roundTime(round.runs, now)
    return listOfNotNull(who, spanWords(0, time).takeIf { time > 0 }, roundCost(round.runs)).joinToString(" · ")
}

/** What a request on the task's page asks: a sentence of why, and the exact command where there is one. */
class RequestAsk(val reason: String, val command: String?, val more: Int)

private val FENCE = Regex("```[^\\n]*\\n([\\s\\S]*?)```")

fun requestAsk(approval: Approval): RequestAsk {
    approval.external?.let { return RequestAsk("It ${externalLine(approval).orEmpty().replaceFirstChar(Char::lowercase)}", it.argumentsSummary.trim().ifEmpty { null }, 0) }
    trackerWrite(approval)?.let { return RequestAsk(trackerWriteLine(it), it.action.body.takeIf { _ -> it.action.type == "post_comment" }, 0) }
    requestLine(approval, "", null).takeIf { approval.hire != null || approval.delete != null || approval.handoff != null }?.let { return RequestAsk(it, null, 0) }
    val fences = FENCE.findAll(approval.details).toList()
    val rest = plainLine(if (fences.isEmpty()) approval.details else approval.details.replaceFirst(fences[0].value, " "))
    val sentence = Regex("^(.+?[.!?])(\\s|$)").find(rest)?.groupValues?.get(1) ?: rest
    return RequestAsk(
        (if (sentence.length > 240) sentence.take(240).trimEnd() + "…" else sentence).ifBlank { "The agent gave no details." },
        fences.firstOrNull()?.groupValues?.get(1)?.trim()?.ifEmpty { null }, (fences.size - 1).coerceAtLeast(0),
    )
}

/** What sending a comment does, said before it is sent. [assignee] also when it is archived or deleted. */
fun commentHint(task: Task, assignee: Agent?): String? {
    if (assignee == null || task.kind == "personal") return if (task.status == "cancelled") "This task is cancelled. Sending adds a note." else null
    val name = assignee.name
    val paused = assignee.status == "paused"
    return when {
        assignee.deletedAt != null -> "$name was deleted. Sending adds a note without waking it."
        assignee.archivedAt != null -> "$name is archived. Sending adds a note without waking it."
        task.status == "done" -> if (paused) "Sending this reopens the task. $name is paused and will run when resumed." else "Sending this reopens the task and wakes $name."
        task.status == "cancelled" -> "This task is cancelled. Sending adds a note without waking $name."
        paused -> "$name is paused. Sending saves your message until it is resumed."
        else -> "Sending wakes $name, which starts a run."
    }
}

/** What became of a comment that was sent. */
fun commentSent(task: Task, assignee: Agent?): String {
    val live = assignee?.takeIf { it.archivedAt == null && it.deletedAt == null && task.kind != "personal" } ?: return "Comment added."
    val paused = live.status == "paused"
    return when {
        task.status == "done" -> if (paused) "Reopened for ${live.name} (paused)." else "Reopened and sent to ${live.name}."
        task.status == "cancelled" -> "Comment added."
        paused -> "Saved for ${live.name} (paused)."
        else -> "Sent to ${live.name}."
    }
}
