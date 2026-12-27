package app.zerohead.mobile.lib

import app.zerohead.mobile.model.InboxItem

/* What Inbox, tasks and chats say about states. */

private fun plain(word: String): String = capitalize(word.replace('_', ' '))

fun inboxKind(kind: String): String = when (kind) {
    "team_task" -> "Pick an agent"
    "failed_run" -> "Run failed"
    "routine_result" -> "Routine"
    "expired_account" -> "Account expired"
    "spend_anomaly" -> "Spend spike"
    "bot_file" -> "Agent file"
    else -> plain(kind)
}

fun taskStatus(status: String): String = if (status == "todo") "To do" else plain(status)

/** A bot's state. Null when there is nothing to say. */
fun botState(state: String): String? = when (state) {
    "needs" -> "Needs you"
    "idle" -> null
    "held" -> "On hold"
    else -> plain(state)
}

fun threadState(state: String): String = if (state == "needs") "Needs you" else plain(state)

/** Why a message has no answer yet. */
fun waitWords(why: String, bot: String): String = when (why) {
    "next_pass" -> "$bot starts in a moment."
    "run_limit" -> "$bot reached its limit of runs for this. Continue it from the Inbox."
    "unknown_start" -> "zerohead can’t tell what started this, so it does not begin. Write to $bot again."
    "updating" -> "zerohead is being updated. It starts by itself after that."
    "paused" -> "$bot is paused. It answers once you resume it."
    "lane_busy" -> "Waiting for what $bot does before it. It starts by itself."
    "threads_busy" -> "Three threads are working already. It starts by itself."
    "folder_in_use" -> "Waiting: $bot already works in the folder of this project. It starts by itself."
    "owner_limit", "automatic_limit" -> "$bot reached its limit for this hour. Your message is kept."
    "spend_fault" -> "What was spent could not be recorded, so nothing starts until you have looked at it."
    "budget_reached" -> "The monthly budget is used up. Your message is kept."
    "budget_reserved" -> "Waiting for room in the budget. It starts when something else has ended."
    "not_connected", "sandbox_required" -> "$bot’s tool needs attention on the computer. Your message is kept."
    "key_missing" -> "OpenRouter is not set up on this computer, so $bot can’t answer. Your message is kept."
    "usage_full" -> "No usage left for now. Your message is kept and answered later."
    "computer_full" -> "The computer runs as much at once as you allow. It starts by itself."
    else -> "It could not be checked whether this may start. It is tried again by itself."
}

/** One line under an Inbox item: what it is, who asked and when. */
fun inboxNote(item: InboxItem, agent: String?, now: Long): String = listOfNotNull(inboxKind(item.kind), agent, clockTime(item.createdAt, now)).joinToString(" · ")
