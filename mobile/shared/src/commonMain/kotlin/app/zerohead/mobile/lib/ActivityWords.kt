package app.zerohead.mobile.lib

import app.zerohead.mobile.model.ActivityEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What an entry of the activity log says, as the words between who did it and what it was done to:
 * "You" + "created the task" + "#3 Close the books". A test holds it to `web/src/lib/activityWords.ts`.
 */
internal val ACTIVITY_WORDS = mapOf(
    "agent.archived" to "archived",
    "agent.created" to "made the agent",
    "agent.deleted" to "deleted the agent",
    "agent.hired" to "hired",
    "agent.restored" to "brought back",
    "agent.run_requested" to "asked for a run of",
    "agent.team_changed" to "changed the team of",
    "agent.updated" to "changed the settings of",
    "approval.decided" to "answered a request",
    "approval.withdrawn" to "took back a request",
    "bot_file.access_changed" to "changed what may be read by",
    "bot_file.decided" to "answered a question about the files of",
    "bot_file.proposed" to "suggested a change to the files of",
    "bot_file.saved" to "changed the files of",
    "browser.policy_updated" to "changed the browser rules",
    "browser.profile_reset" to "reset the browser",
    "browser.takeover_handed_back" to "handed the browser back",
    "browser.takeover_requested" to "asked you to take over the browser",
    "browser.takeover_started" to "took over the browser",
    "budget.fault_acknowledged" to "acknowledged that spending could not be recorded",
    "chat.cleared" to "cleared the chat",
    "chat.deleted" to "deleted a chat",
    "comment.created" to "commented on",
    "company.settings_updated" to "changed the company’s settings",
    "composio.account_status" to "checked the account of",
    "composio.connected" to "connected",
    "composio.disconnected" to "disconnected",
    "composio.expired" to "found that the sign-in ended for",
    "composio.imported" to "added the connected apps",
    "composio.reconnected" to "connected again",
    "composio.remote_delete_failed" to "could not remove the account at Composio for",
    "composio.version_updated" to "updated",
    "connector.created" to "added the app",
    "connector.credential_replaced" to "replaced the sign-in of",
    "connector.deleted" to "removed the app",
    "connector.granted" to "let an agent use",
    "connector.revoked" to "stopped an agent from using",
    "connector.signed_out" to "was signed out of",
    "connector.updated" to "changed the app",
    "inbox.answered" to "answered in the Inbox",
    "lens.deleted" to "deleted a view",
    "memory.deleted" to "deleted the page",
    "memory.proposal_approved" to "approved a change to",
    "memory.proposal_rejected" to "rejected a change to",
    "memory.undone" to "undid a change to",
    "memory.written" to "wrote the page",
    "project.created" to "added the project",
    "project.updated" to "changed the project",
    "routine.created" to "made a routine",
    "routine.deleted" to "deleted a routine",
    "routine.paused" to "paused a routine",
    "routine.resumed" to "resumed a routine",
    "routine.skipped" to "skipped a routine this time",
    "routine.task_created" to "started a routine’s task",
    "routine.updated" to "changed a routine",
    "run.continued" to "let work that ran out of time go on",
    "run.fallback_selected" to "went on with another model",
    "run.feedback" to "said how a run went",
    "skill_source.added" to "linked a skills folder",
    "skill_source.removed" to "unlinked a skills folder",
    "task.auto_done" to "marked as done",
    "task.created" to "created the task",
    "task.updated" to "changed the task",
    "task.worktree_discarded" to "discarded the changes of",
    "task.worktree_merged" to "merged the changes of",
    "team.created" to "made a team",
    "team.deleted" to "deleted a team",
    "team.updated" to "changed a team",
    "tool.approval_request" to "asked for your approval",
    "tool.approval_run" to "did what you approved",
    "tool.delete_agent" to "asked to delete an agent",
    "tool.flag_for_owner" to "asked you something",
    "tool.hire_agent" to "asked to hire an agent",
    "tool.present_ui" to "showed a card",
    "tool.report_up" to "reported to its manager",
    "tool.set_my_instructions" to "wrote its own instructions",
    "tool.task_comment" to "commented on",
    "tool.task_create" to "created the task",
    "tool.task_set_status" to "changed the status of",
    "tool.task_update" to "changed the task",
    "tracker.created" to "connected a project tracker",
    "tracker.deleted" to "removed a project tracker",
    "tracker.updated" to "changed a project tracker",
    "tracker.write_requested" to "asked to change something in a project tracker",
    "steps.stopped" to "stopped steps that follow each other",
    "steps.task_created" to "started the next step",
    "steps.went_on" to "let the steps go on",
    "trigger.created" to "added a trigger",
    "trigger.deleted" to "deleted a trigger",
    "trigger.event" to "got an event from an app",
    "trigger.released" to "let a trigger go on",
    "trigger.updated" to "changed a trigger",
    "ui_block.applied" to "applied a suggested plan",
    "usage.window_cleared" to "cleared a usage window",
)

/** What became of a run, for the agent that ran it. */
internal val RUN_ENDED = mapOf(
    "succeeded" to "finished a run",
    "failed" to "could not finish a run",
    "timed_out" to "ran out of time in a run",
    "cancelled" to "was stopped in a run",
)

private fun ActivityEntry.detail(name: String): String? = ((details as? JsonObject)?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

fun activityWords(entry: ActivityEntry): String {
    if (entry.action == "run.finished") return RUN_ENDED[entry.detail("status")] ?: "ended a run"
    ACTIVITY_WORDS[entry.action]?.let { return it }
    val thing = entry.action.substringBefore('.')
    val plain = entry.action.substringAfter('.', "").replace('.', ' ').replace('_', ' ')
    // Newer computers may record what this app has no words for.
    return if (thing == "tool" && plain.isNotEmpty()) "used $plain" else "${thing.replace('_', ' ')} $plain".trim()
}

/** Who an entry is about: a run is ended by zerohead, but it was its agent that worked. */
fun activityActor(entry: ActivityEntry): String =
    entry.detail("agent_id")?.takeIf { entry.action == "run.finished" }?.let { "agent:$it" } ?: entry.actor
