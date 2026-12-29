package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.ConnectorCall
import app.zerohead.mobile.model.ConnectorTestError
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.model.TriggerEvent

/* What an app may do, what became of its calls and events: `web/src/lib/{connectors,appSignIn,triggers}.ts`. */

/** What bots may do with an app, as facts. [asks] is the company's own rule for everything outside. */
fun whatBotsMay(connector: Connector, asks: Boolean?): List<Pair<String, String>> {
    val freely = asks == false
    val rule = connector.approval.type
    return listOfNotNull(
        "Read" to if (freely || rule != "always") "Allowed" else "They ask you first",
        "Change something" to when {
            freely -> "Allowed without asking, as your company's settings say"
            rule == "never" -> "Allowed without asking"
            rule == "always" -> "They ask you first"
            else -> "They ask you first, except where you turned that off below"
        },
        ("Something new from ${connector.name}" to "Off until you allow it").takeIf { connector.signIn != null },
    )
}

/** What bots may do with an app right after it was connected. */
fun startingRule(connector: Connector, asks: Boolean?): String = when {
    asks == false -> "Your bots may read and change things in it without asking you, as your company's settings say."
    connector.approval.type == "always" -> "Your bots ask you before everything they do in it."
    connector.approval.type == "never" -> "Your bots may read and change things in it without asking you."
    else -> "Your bots may read in it. They ask you before they change anything."
}

/** Which calls need the owner, for a server that was added by hand. */
fun approvalRule(connector: Connector): String = connector.approval.let { rule ->
    when (rule.type) {
        "never" -> "No call needs your approval."
        "only" -> if (rule.tools.isEmpty()) "No call needs your approval." else "Only these need your approval: ${rule.tools.joinToString(", ")}."
        "all_except" -> if (rule.tools.isEmpty()) "Every call needs your approval." else "Everything needs your approval except: ${rule.tools.joinToString(", ")}."
        else -> "Every call needs your approval."
    }
}

/** How much of the day's allowance is used, for an app that has one. */
fun dailyCalls(connector: Connector): String? {
    val used = connector.signIn?.callsLastDay ?: return null
    val name = connector.name
    val made = "Your bots used $name ${if (used == 1) "once" else "$used times"} in the last 24 hours."
    val free = connector.signIn.freeCallsPerDay ?: return made
    return "$made $name's free plan allows $free" + if (used >= free) ", so on that plan it may refuse more for a while." else "."
}

fun callStatus(call: ConnectorCall): String = callStatus(call.status, call.approved)

fun callStatus(status: String, approved: Boolean): String = when (status) {
    "ok" -> "Done"
    "tool_error" -> "The tool reported an error"
    "denied" -> "Refused"
    "needs_approval" -> "Waiting for your approval"
    "failed" -> "Failed"
    "timed_out" -> "Timed out"
    "cancelled" -> "Cancelled"
    else -> capitalize(status.replace('_', ' '))
} + if (approved) ", ran on your approval" else ""

/** "240 ms", "1.2 s". */
fun tookWords(ms: Long): String = if (ms < 1000) "$ms ms" else "${ms / 1000}.${ms % 1000 / 100} s"

/** Why a connection could not be tested, in the app's words and then in the computer's. */
fun testFailure(error: ConnectorTestError?, name: String): String {
    val lead = when (error?.kind) {
        "timed_out" -> "$name took too long to answer. Try again."
        "cancelled" -> "The test was cancelled."
        "unauthorized" -> "$name did not accept the sign-in or key it was given."
        "not_found" -> "$name could not find that address."
        "unreachable" -> "$name could not be reached. Try again later."
        "protocol" -> "$name gave an answer zerohead could not read."
        "too_large" -> "$name sent more than zerohead accepts."
        "unsupported" -> "$name asked for something this version of zerohead cannot do."
        else -> "Could not connect to $name."
    }
    return listOf(lead, error?.detail.orEmpty().trim()).filter(String::isNotEmpty).joinToString(" ")
}

private fun tasks(n: Int) = if (n == 1) "1 task" else "$n tasks"

/** What a trigger does, how many tasks it made today and when it last heard something. */
fun triggerLine(trigger: Trigger, agent: String?, now: Long): String = listOfNotNull(
    if (trigger.rule == "record") "Records events" else if (agent == null) "Creates a task" else "Creates a task for $agent",
    "${trigger.tasksToday} of ${tasks(trigger.perDay)} today".takeIf { trigger.rule == "create_task" },
    if (trigger.paused) "Paused" else trigger.lastEventAt?.let { "Last event ${agoWords(it, now)}" } ?: "No event yet",
).joinToString(" · ")

/** The hold and how it ends, or null when nothing holds it. */
fun triggerHold(trigger: Trigger): String? {
    val held = trigger.held?.takeIf { showsHold(trigger) } ?: return null
    val ends = when {
        trigger.resume == "owner" -> "creates no task until you let it"
        held.cap == "day" -> "creates tasks again when the day starts (UTC)"
        else -> "creates tasks again within the hour"
    }
    return "Reached its limit of ${tasks(held.limit)} ${if (held.cap == "day") "today" else "this hour"}. It records events and $ends."
}

/** What became of one event. */
fun eventOutcome(event: TriggerEvent, number: (String) -> Long?): String {
    val task = event.taskId?.let(number)
    return when (event.outcome) {
        "recorded" -> "Recorded" + event.detail?.let { ": $it" }.orEmpty()
        "added_to_task" -> if (task == null) "Added to a task" else "Added to task #$task"
        "created_task" -> if (task == null) "Created a task" else "Created task #$task"
        "held_by_cap" -> "Held by its cap"
        "own_action" -> "Recorded: it came from an agent's own action"
        "not_handled" -> "Not handled" + event.detail?.let { ": $it" }.orEmpty()
        else -> listOfNotNull(capitalize(event.outcome.replace('_', ' ')), event.detail).joinToString(": ")
    }
}
