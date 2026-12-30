package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.BotWait
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.model.TaskFile
import app.zerohead.mobile.model.UiBlock

/* A task as a conversation (`plan/63` §2): what was said and done in it, one below the other in the order of time. */

sealed interface TalkPart {
    val key: String
    val at: Long
}

/** Words of somebody, with the files and cards that came with them. [by] is `user`, `system` or `agent:<id>`. */
data class Said(
    override val key: String, override val at: Long, val by: String, val text: String,
    val run: Run? = null, val files: List<Attachment> = emptyList(), val blocks: List<UiBlock> = emptyList(),
) : TalkPart {
    val owner: Boolean get() = by == "user"
}

/** Files and cards that came without words. */
data class Shown(override val key: String, override val at: Long, val files: List<Attachment>, val blocks: List<UiBlock>) : TalkPart

/** What was decided, or what zerohead notes. */
data class Noted(override val key: String, override val at: Long, val text: String) : TalkPart

/** A run that ended before it was done. */
data class Ended(override val key: String, override val at: Long, val run: Run) : TalkPart

/** What one agent did between two messages, for the closed line under its answer. */
data class Did(override val key: String, override val at: Long, val agent: String, val runs: List<Run>) : TalkPart

/** A part of the task that was handed on. */
data class Handed(override val key: String, override val at: Long, val task: Task) : TalkPart

val Run.isOver: Boolean get() = status != "queued" && status != "running"

private val Run.end: Long get() = finishedAt ?: updatedAt.takeIf { it > 0 } ?: createdAt

/** zerohead writes these beside a run, which says it itself. */
private val RUN_COMMENT = Regex("^Run (failed|timed out): ")

/** Files that were given with the task are saved in the moment it is made. */
private const val WITH_THE_TASK = 5_000L

private fun plain(text: String) = text.replace(Regex("\\s+"), " ").trim()

/** The one says what the other says too. */
private fun repeats(one: String, other: String): Boolean {
    val (a, b) = plain(one) to plain(other)
    return a.isNotEmpty() && b.isNotEmpty() && (a in b || b in a)
}

private fun decided(approval: Approval): Noted? {
    val at = approval.decidedAt?.takeIf { approval.status != "pending" } ?: return null
    val how = if (approval.status == "approved") "approved" else if (approval.status == "rejected") "declined" else "decided"
    return Noted("decided/${approval.id}", at, "You $how: ${approval.title.trim().trimEnd('.', '!', '?')}")
}

/** When the owner last said something that an agent can answer: the request, a message or a decision. */
fun lastSpoken(task: Task, comments: List<TaskComment>, approvals: List<Approval>): Long =
    (comments.filter { it.author == "user" }.map { it.createdAt } + approvals.mapNotNull { it.decidedAt?.takeIf { _ -> it.status != "pending" } }).maxOrNull() ?: task.createdAt

/** [stories] are of the runs whose log was read. An answer that only stands there is found with them. */
fun taskTalk(
    task: Task, comments: List<TaskComment>, approvals: List<Approval>, runs: List<Run>, files: List<TaskFile>, blocks: List<UiBlock>,
    stories: Map<String, RunStory> = emptyMap(), handed: List<Task> = emptyList(),
): List<TalkPart> {
    val parts = mutableListOf<TalkPart>()
    val over = runs.filter { it.isOver }.sortedBy { it.createdAt }
    val known = over.map { it.id }.toSet()
    val said = comments.map { it.id }.toSet()
    fun commented(id: String?) = id != null && id in said
    val loose = files.filter { !commented(it.commentId) }
    val cards = blocks.filter { !commented(it.commentId) }
    val given = loose.filter { it.runId == null && it.createdAt <= task.createdAt + WITH_THE_TASK }

    parts += Said("asked", task.createdAt, task.createdBy, task.description.trim().ifEmpty { task.title }, files = given.map { it.attachment })
    for (comment in comments) {
        val own = files.filter { it.commentId == comment.id }.map { it.attachment }
        val shown = blocks.filter { it.commentId == comment.id }
        if (comment.body.isBlank() && own.isEmpty() && shown.isEmpty()) continue
        if (comment.author != "system") parts += Said("comment/${comment.id}", comment.createdAt, comment.author, comment.body.trim(), files = own, blocks = shown)
        else if (!RUN_COMMENT.containsMatchIn(comment.body)) parts += Noted("comment/${comment.id}", comment.createdAt, comment.body.trim())
    }
    parts += approvals.mapNotNull(::decided)
    parts += handed.map { Handed("part/${it.id}", it.createdAt, it) }
    for (run in over) {
        val own = loose.filter { it.runId == run.id }
        val shown = cards.filter { it.runId == run.id }
        val answer = (stories[run.id]?.let { runAnswer(run, it) } ?: run.resultText?.trim())?.takeIf { it.isNotBlank() && it != run.error?.trim() }
        val told = answer != null && comments.any {
            it.author == "agent:${run.agentId}" && it.createdAt in (run.startedAt ?: run.createdAt)..run.end && repeats(it.body, answer)
        }
        if (answer != null && !told) parts += Said("answer/${run.id}", run.end, "agent:${run.agentId}", answer, run, own.map { it.attachment }, shown)
        else if (own.isNotEmpty() || shown.isNotEmpty()) {
            parts += Shown("of/${run.id}", (own.map { it.createdAt } + shown.map { it.createdAt }).min(), own.map { it.attachment }, shown)
        }
        if (run.status != "succeeded") parts += Ended("ended/${run.id}", run.end, run)
    }
    // Of a run that still goes, or added to the task by hand.
    for (file in loose - given.toSet()) if (file.runId !in known) parts += Shown("file/${file.attachment.id}", file.createdAt, listOf(file.attachment), emptyList())
    for (card in cards) if (card.runId !in known) parts += Shown("card/${card.id}", card.createdAt, emptyList(), listOf(card))

    // One line for all that an agent did until somebody said something again.
    val spoken = comments.filter { it.author == "user" }.map { it.createdAt } + approvals.mapNotNull { it.decidedAt }
    val stretches = mutableListOf<MutableList<Run>>()
    for (run in over) {
        val last = stretches.lastOrNull()
        val before = last?.last()
        if (before != null && before.agentId == run.agentId && spoken.none { it > before.createdAt && it <= run.createdAt }) last += run
        else stretches += mutableListOf(run)
    }
    for (stretch in stretches) {
        parts += Did("did/${stretch.first().id}", stretch.maxOf { it.end }, stretch.first().agentId, stretch)
    }
    fun rank(part: TalkPart) = when (part) {
        is Said -> if (part.key == "asked") 0 else 1
        is Shown, is Noted, is Handed -> 2
        is Ended -> 3
        is Did -> 4
    }
    return parts.sortedWith(compareBy({ if (rank(it) == 0) 0 else 1 }, { it.at }, { rank(it) }))
}

/** The tasks that [task] is a part of, the nearest first. */
fun partOf(task: Task, all: List<Task>): List<Task> {
    val byId = all.associateBy { it.id }
    val seen = mutableSetOf(task.id)
    return generateSequence(byId[task.parentTaskId]) { byId[it.parentTaskId] }.takeWhile { it.kind != "chat" && seen.add(it.id) }.toList()
}

/** "2 of 5 done". Null without parts. */
fun partsWords(parts: List<Task>): String? = if (parts.isEmpty()) null else "${parts.count { it.status == "done" }} of ${parts.size} done"

/** "Ada gave Milo", over the title of the part. [to] is an agent or a team. */
fun handedWords(part: Task, to: String?, nameOf: (String) -> String): String =
    actorWords(part.createdBy, nameOf).let { by -> if (to == null) "$by added a part" else "$by gave $to" }

/** What to press so that somebody starts on a task. */
enum class TaskPress(val word: String) { REOPEN("Reopen"), GIVE("Choose an agent") }

/** Why nobody works on a task he wrote to. */
data class TaskWait(val hold: Hold, val press: TaskPress? = null, val note: HoldNote? = null)

/** How long a start usually takes. */
private const val SOON = 90_000L

/**
 * Null while somebody works on [task], or when everything he said was answered. [agent] is also one
 * that is archived or deleted, and [elsewhere] says that it does other work now.
 */
fun taskWait(
    task: Task, spoken: Long, runs: List<Run>, agent: Agent?, team: String?, project: Project?,
    /** The tool it needs is not connected. */ unconnected: Boolean, keyMissing: Boolean, elsewhere: Boolean, now: Long,
): TaskWait? {
    if (task.kind == "personal" || runs.any { !it.isOver || it.createdAt >= spoken }) return null
    fun says(words: String, press: TaskPress? = null) = TaskWait(Hold(words, press == TaskPress.GIVE), press)
    if (!task.open) return says("This task is ${if (task.status == "cancelled") "cancelled" else "finished"}, so nobody starts on it.", TaskPress.REOPEN)
    if (agent == null) return if (team != null) says("Given to $team. The agent above it picks who does this.")
        else says("Nobody has this task yet, so nobody starts on it.", TaskPress.GIVE)
    val name = agent.name
    if (agent.deletedAt != null) return says("$name was deleted, so nobody starts on this.", TaskPress.GIVE)
    if (agent.archivedAt != null) return says("$name is archived, so nobody starts on this.", TaskPress.GIVE)
    fun held(wait: BotWait) = TaskWait(holdOf(wait, name, now))
    if (agent.status == "paused") return TaskWait(Hold("$name is paused. It goes on with this once you resume it.", way = Way.RESUME))
    if (project != null && project.path.isBlank()) return held(BotWait("project_folder", project = project.name))
    if (unconnected) return TaskWait(Hold("${adapterLabel(agent.adapter)} is not connected, so $name can’t start. What you wrote is kept.", true, Way.TOOLS))
    if (keyMissing) return TaskWait(Hold("OpenRouter is not set up on this computer, so $name can’t start. What you wrote is kept.", true, Way.OPENROUTER))
    agentHolds(agent, now).firstOrNull()?.let { return TaskWait(Hold("${it.title} ${it.ends}", it.needsYou), note = it) }
    if (task.status == "backlog" && spoken == task.createdAt) return says("This is in the backlog. $name starts when its status is To do, or when you write here.")
    if (elsewhere) return says("$name works on something else. It starts on this after that.")
    return says(if (now - spoken < SOON) "$name starts in a moment." else "$name has not started yet. It is tried again by itself.")
}
