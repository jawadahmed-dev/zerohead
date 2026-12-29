import type { Activity, Actor } from "../api/types";

/**
 * What an entry of the activity log says, as the words between who did it and what it was done to:
 * "You" + "created the task" + "#3 Close the books". The code of the action and its details stay
 * one press away on the screen.
 */
const WORDS: Readonly<Record<string, string>> = {
  "agent.archived": "archived",
  "agent.created": "made the agent",
  "agent.deleted": "deleted the agent",
  "agent.hired": "hired",
  "agent.restored": "brought back",
  "agent.run_requested": "asked for a run of",
  "agent.team_changed": "changed the team of",
  "agent.updated": "changed the settings of",
  "approval.decided": "answered a request",
  "approval.withdrawn": "took back a request",
  "bot_file.access_changed": "changed what may be read by",
  "bot_file.decided": "answered a question about the files of",
  "bot_file.proposed": "suggested a change to the files of",
  "bot_file.saved": "changed the files of",
  "browser.policy_updated": "changed the browser rules",
  "browser.profile_reset": "reset the browser",
  "browser.takeover_handed_back": "handed the browser back",
  "browser.takeover_requested": "asked you to take over the browser",
  "browser.takeover_started": "took over the browser",
  "budget.fault_acknowledged": "acknowledged that spending could not be recorded",
  "chat.cleared": "cleared the chat",
  "chat.deleted": "deleted a chat",
  "comment.created": "commented on",
  "company.settings_updated": "changed the company’s settings",
  "composio.account_status": "checked the account of",
  "composio.connected": "connected",
  "composio.disconnected": "disconnected",
  "composio.expired": "found that the sign-in ended for",
  "composio.imported": "added the connected apps",
  "composio.reconnected": "connected again",
  "composio.remote_delete_failed": "could not remove the account at Composio for",
  "composio.version_updated": "updated",
  "connector.created": "added the app",
  "connector.credential_replaced": "replaced the sign-in of",
  "connector.deleted": "removed the app",
  "connector.granted": "let an agent use",
  "connector.revoked": "stopped an agent from using",
  "connector.signed_out": "was signed out of",
  "connector.updated": "changed the app",
  "inbox.answered": "answered in the Inbox",
  "lens.deleted": "deleted a view",
  "memory.deleted": "deleted the page",
  "memory.proposal_approved": "approved a change to",
  "memory.proposal_rejected": "rejected a change to",
  "memory.undone": "undid a change to",
  "memory.written": "wrote the page",
  "project.created": "added the project",
  "project.updated": "changed the project",
  "routine.created": "made a routine",
  "routine.deleted": "deleted a routine",
  "routine.paused": "paused a routine",
  "routine.resumed": "resumed a routine",
  "routine.skipped": "skipped a routine this time",
  "routine.task_created": "started a routine’s task",
  "routine.updated": "changed a routine",
  "run.continued": "let work that ran out of time go on",
  "run.fallback_selected": "went on with another model",
  "run.feedback": "said how a run went",
  "skill_source.added": "linked a skills folder",
  "skill_source.removed": "unlinked a skills folder",
  "task.auto_done": "marked as done",
  "task.created": "created the task",
  "task.updated": "changed the task",
  "task.worktree_discarded": "discarded the changes of",
  "task.worktree_merged": "merged the changes of",
  "team.created": "made a team",
  "team.deleted": "deleted a team",
  "team.updated": "changed a team",
  "tool.approval_request": "asked for your approval",
  "tool.approval_run": "did what you approved",
  "tool.delete_agent": "asked to delete an agent",
  "tool.flag_for_owner": "asked you something",
  "tool.hire_agent": "asked to hire an agent",
  "tool.present_ui": "showed a card",
  "tool.report_up": "reported to its manager",
  "tool.set_my_instructions": "wrote its own instructions",
  "tool.task_comment": "commented on",
  "tool.task_create": "created the task",
  "tool.task_set_status": "changed the status of",
  "tool.task_update": "changed the task",
  "tracker.created": "connected a project tracker",
  "tracker.deleted": "removed a project tracker",
  "tracker.updated": "changed a project tracker",
  "tracker.write_requested": "asked to change something in a project tracker",
  "steps.stopped": "stopped steps that follow each other",
  "steps.task_created": "started the next step",
  "steps.went_on": "let the steps go on",
  "trigger.created": "added a trigger",
  "trigger.deleted": "deleted a trigger",
  "trigger.event": "got an event from an app",
  "trigger.released": "let a trigger go on",
  "trigger.updated": "changed a trigger",
  "ui_block.applied": "applied a suggested plan",
  "usage.window_cleared": "cleared a usage window",
};

/** What became of a run, for the agent that ran it. */
const RUN_ENDED: Readonly<Record<string, string>> = {
  succeeded: "finished a run",
  failed: "could not finish a run",
  timed_out: "ran out of time in a run",
  cancelled: "was stopped in a run",
};

const detail = (entry: Activity, name: string): string | undefined => {
  const { details } = entry;
  if (!details || typeof details !== "object" || Array.isArray(details)) return undefined;
  const value = (details as Record<string, unknown>)[name];
  return typeof value === "string" ? value : undefined;
};

export function activityWords(entry: Activity): string {
  if (entry.action === "run.finished") {
    const status = detail(entry, "status");
    return (status && RUN_ENDED[status]) || "ended a run";
  }
  const known = Object.hasOwn(WORDS, entry.action) ? WORDS[entry.action] : undefined;
  if (known) return known;
  const [thing, ...rest] = entry.action.split(".");
  const plain = rest.join(" ").replaceAll("_", " ");
  // Newer computers may record what this app has no words for.
  return thing === "tool" && plain ? `used ${plain}` : `${thing} ${plain}`.replaceAll("_", " ").trim();
}

/** Who an entry is about: a run is ended by zerohead, but it was its agent that worked. */
export function activityActor(entry: Activity): Actor {
  const agent = entry.action === "run.finished" ? detail(entry, "agent_id") : undefined;
  return agent ? `agent:${agent}` : entry.actor;
}
