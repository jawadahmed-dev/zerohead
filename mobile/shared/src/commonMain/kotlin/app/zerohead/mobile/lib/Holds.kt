package app.zerohead.mobile.lib

import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotWait
import app.zerohead.mobile.parts.Tone

/* Why a bot does not answer yet, and how work is that one bot asked another for. As `wait.ts`, `chatWords.ts` and `handoffWords.ts` of the web app. */

/** What a press on a reason does or where it leads. */
enum class Way(val word: String) {
    CONTINUE("Continue"), BUDGET("Raise budget"), RESUME("Resume"), TOOLS("Open Agent tools"), OPENROUTER("Set it up"),
    SPENDING("Open Spending"), RUN_LIMIT("Change the limit"), HANDOFFS("Open the setting"),
}

/** [needsYou]: it goes on only when the owner does something. Everything else ends by itself. */
data class Hold(val words: String, val needsYou: Boolean = false, val way: Way? = null)

/** How much more **Continue** allows (`roots.continue`). */
private const val CONTINUE_ALLOWS = 12

private const val KEPT = "Your message is kept"
private const val CHECKED = "It could not be checked whether this may start. It is tried again by itself."

private fun BotWait.budget(bot: String) = when (scope) {
    "company" -> "The company’s monthly budget"
    "team" -> "The team’s monthly budget"
    else -> "$bot’s monthly budget"
}

private fun BotWait.tool() = adapter?.let(::adapterLabel) ?: "The tool"

/** Why the next message is not answered yet. */
fun holdOf(wait: BotWait, bot: String, now: Long): Hold = when (wait.why) {
    "next_pass" -> Hold("$bot starts in a moment.")
    "run_limit" -> Hold("$bot worked ${wait.root?.used?.takeIf { it > 0 }?.let { "$it times" } ?: "as often as it may"} on one message, which is the limit. Continue allows $CONTINUE_ALLOWS more.", true, Way.CONTINUE)
    "unknown_start" -> Hold("zerohead can’t tell what started this, so it does not begin. Write to $bot again.", true)
    "updating" -> Hold("zerohead is being updated. It starts by itself after that.")
    "on_hold" -> Hold("All agents on this computer are on hold. It starts by itself once they may work again.")
    "paused" -> Hold("$bot is paused. It answers what you write once you resume it.", way = Way.RESUME)
    "project_folder" -> Hold("Choose the folder of ${wait.project ?: "this project"} in Projects.", true)
    "lane_busy" -> Hold("Waiting for what $bot does before it. It starts by itself.")
    "threads_busy" -> Hold("Waiting: three threads are working already. It starts by itself.")
    "folder_in_use" -> Hold("Waiting: $bot already works in the folder of this project. It starts by itself.")
    "owner_limit" -> when {
        wait.perHour == 0 -> Hold("$bot is set to answer no messages. You can change that in $bot’s settings, beside this chat.", true)
        else -> Hold("You sent $bot ${wait.perHour?.let { "$it messages" } ?: "as many messages as it answers"} in an hour, which is the limit. $KEPT and answered ${wait.until?.let { "after ${pointWords(it, now)}" } ?: "a little later"}.")
    }
    "automatic_limit" -> Hold("$bot worked ${wait.perHour?.let { "$it times" } ?: "as often as it may"} by itself in an hour, which is the limit. It goes on ${wait.until?.let { "after ${pointWords(it, now)}" } ?: "a little later"}.")
    "spend_fault" -> Hold("What was spent could not be recorded, so nothing starts until you have looked at it.", true, Way.SPENDING)
    "budget_reached" ->
        if (wait.budgetId == null) Hold("The budget could not be checked, so nothing starts. It is tried again by itself.")
        else Hold("${wait.budget(bot)} is used up. $KEPT.", true, Way.BUDGET)
    "budget_reserved" -> Hold("Waiting for room in the budget. It starts when something else has ended.")
    "sandbox_required" -> Hold("$bot can’t chat. This company lets bots you trust less work only in a sandbox, and a chat has none.", true)
    "not_connected" -> Hold("${wait.tool()} is not connected, so $bot can’t answer. $KEPT.", true, Way.TOOLS)
    "key_missing" -> Hold("OpenRouter is not set up on this computer, so $bot can’t answer. $KEPT.", true, Way.OPENROUTER)
    "usage_full" -> Hold(
        wait.until?.let { "${wait.tool()} has no usage left until ${pointWords(it, now)}. $KEPT and answered then." }
            ?: "${wait.tool()} has no usage left for now. $KEPT and answered when there is some again.",
    )
    "computer_full" -> Hold("Waiting: this computer already runs as much at once as you allow. It starts by itself.", way = Way.RUN_LIMIT)
    else -> Hold(CHECKED)
}

/** The same in a few words, for the line under a bot's name. */
fun waitLine(wait: BotWait, now: Long): String {
    fun until(words: String) = wait.until?.let { "Waits until ${pointWords(it, now)}, $words" } ?: "Waits, $words"
    return when (wait.why) {
        "next_pass" -> "Starts in a moment"
        "run_limit" -> "Stopped at its limit, waiting on you"
        "unknown_start" -> "Waiting on you"
        "updating" -> "Waits for the update"
        "on_hold" -> "On hold"
        "paused" -> "Paused"
        "project_folder" -> "Choose the folder of ${wait.project ?: "its project"}"
        "lane_busy" -> "Waits for its turn"
        "threads_busy", "computer_full" -> "Waits for room"
        "folder_in_use" -> "Waits for the project folder"
        "owner_limit" -> if (wait.perHour == 0) "Set to answer no messages" else until("message limit")
        "automatic_limit" -> until("hourly limit")
        "spend_fault" -> "Held until you look at Spending"
        "budget_reached" -> if (wait.budgetId == null) "Held, budget not checked" else "Held, ${wait.scope?.takeIf { it != "agent" }?.let { "$it " }.orEmpty()}budget used up"
        "budget_reserved" -> "Waits for room in the budget"
        "sandbox_required" -> "Can’t chat without a sandbox"
        "not_connected" -> "${wait.tool()} is not connected"
        "key_missing" -> "OpenRouter is not set up"
        "usage_full" -> until("no usage left")
        else -> "Waits, tried again soon"
    }
}

/** The line under "Ada asked Bo: …". */
data class AskLine(
    /** "asked", "wants to ask" or "wanted to ask", between the two names. */
    val verb: String,
    val words: String,
    val tone: Tone,
    /** It has not ended yet. */
    val live: Boolean,
    /** A second sentence under it. */
    val more: String? = null,
    val way: Way? = null,
    val stop: Boolean = false,
)

/** What it cost. An unknown price is said and never shown as $0. */
fun askCost(cost: Long, unpriced: Boolean, estimated: Boolean): String? = when {
    cost > 0 -> if (unpriced) "At least ${money(cost)}" else if (estimated) "About ${money(cost)}" else money(cost)
    unpriced -> "Price not known"
    else -> null
}

/** What work waits for that a bot was asked for. Null when the line says it without a reason. */
private fun askHold(wait: BotWait, bot: String, now: Long): Hold? = when (wait.why) {
    // It starts in a moment.
    "next_pass" -> null
    "lane_busy", "threads_busy" -> Hold("Waiting: $bot does other work first. It starts by itself.")
    "computer_full" -> Hold("Waiting: this computer already does as much at once as you allow. It starts by itself.", way = Way.RUN_LIMIT)
    "usage_full" -> Hold(
        wait.until?.let { "${wait.tool()} has no usage left until ${pointWords(it, now)}. It goes on by itself then." }
            ?: "${wait.tool()} has no usage left for now. It goes on by itself when there is some again.",
    )
    "budget_reached" -> if (wait.budgetId == null) holdOf(wait, bot, now) else Hold("${wait.budget(bot)} is used up. The work is kept and goes on when there is room.", true, Way.BUDGET)
    "run_limit" -> Hold("The bots worked ${wait.root?.used?.takeIf { it > 0 }?.let { "$it times" } ?: "as often as they may"} on your message, which is the limit. Continue allows $CONTINUE_ALLOWS more.", true, Way.CONTINUE)
    "not_connected" -> Hold("${wait.tool()} is not connected, so $bot can’t work.", true, Way.TOOLS)
    "paused" -> Hold("$bot is paused. It goes on once you resume $bot.", way = Way.RESUME)
    "sandbox_required" -> Hold("$bot may only work in a sandbox, and this work has none.", true)
    else -> holdOf(wait, bot, now)
}

fun askLine(ask: BotAsk, asker: String, nameOf: (String) -> String, now: Long): AskLine {
    val bot = nameOf(ask.bot)
    val late = "This takes more than 24 hours already. You can leave it or stop it.".takeIf { ask.late }
    fun live(words: String, tone: Tone) = AskLine("asked", words, tone, live = true, more = late, stop = true)
    fun ended(words: String, verb: String = "asked"): AskLine {
        val said = askCost(ask.cost, ask.unpriced, ask.estimated)?.let { "${words.removeSuffix(".")} · $it" } ?: words
        return AskLine(
            verb, said, if (ask.state == "done") Tone.DONE else Tone.NONE, live = false,
            more = if (ask.resultHeld) "You paused bots that ask each other, so $asker gets this when you turn it on again."
                else if (ask.reopened) "Its task was opened again later. $asker is not told." else null,
            way = Way.HANDOFFS.takeIf { ask.resultHeld },
        )
    }
    val took = ask.endedAt?.takeIf { ask.sentAt > 0 }?.let { spanWords(ask.sentAt, it) }
    if (ask.state == "asking") return AskLine("wants to ask", "Waiting for your yes", Tone.YOU, live = true, more = late)
    if (!ask.over) {
        ask.needs?.let { need ->
            val what = need.title.trim().trimEnd('.', '!')
            return live(
                when (need.kind) {
                    "approval" -> if (what.isEmpty()) "Waiting for your approval" else "Waiting on you: $what"
                    "question", "decision" -> if (what.isEmpty()) "$bot asks you something" else "$bot asks you: $what"
                    else -> if (what.isEmpty()) "$bot needs you" else "$bot needs you: $what"
                },
                Tone.YOU,
            )
        }
        val hold = ask.wait?.takeIf { ask.state != "working" }?.let { askHold(it, bot, now) }
        if (hold != null) return live(hold.words, if (hold.needsYou) Tone.YOU else Tone.NONE).copy(way = hold.way)
    }
    return when (ask.state) {
        "waiting" -> live("Waiting for its turn. It starts by itself.", Tone.NONE)
        "working" -> live((if (ask.sentAt > 0) "Working, ${spanWords(ask.sentAt, now)}" else "Working") + ask.step?.let { STEP_WORDS[it] }?.let { ": $it" }.orEmpty(), Tone.ALIVE)
        "needs" -> live("Waiting on you", Tone.YOU)
        "held" -> live("Held", Tone.YOU)
        "review" -> live("In review, waiting on you", Tone.YOU)
        "done" ->
            if (ask.reply == "advice") ended(took?.let { "Gave advice in $it" } ?: "Gave advice")
            else ended((took?.let { "Finished in $it" } ?: "Finished") + if (ask.reply == "none") ". $asker wanted no answer." else "")
        "failed" -> ended((took?.let { "Failed after $it" } ?: "Failed") + ask.failed?.let { ": ${failureWords(it)}" }.orEmpty())
        "stopped" -> ended("${ask.stoppedBy?.let(nameOf) ?: "You"} stopped this${took?.let { " after $it" }.orEmpty()}")
        "refused" -> ended("You said no, so $bot was not asked", "wanted to ask")
        "archived" -> ended("$bot was archived, so this ended without a result")
        "deleted" -> ended("$bot was deleted, so this ended without a result")
        else -> live(capitalize(ask.state.replace('_', ' ')), Tone.NONE)
    }
}

/** What stops together with work that is stopped. [below] is what its bot asked others. */
fun stopWords(ask: BotAsk, below: List<BotAsk>, nameOf: (String) -> String): String {
    val bot = nameOf(ask.bot)
    val open = below.filter { !it.over }
    val others = open.filter { it.state != "asking" }.map { nameOf(it.bot) }.distinct()
    val requests = (listOf(ask) + open).count { it.needs != null || it.state == "asking" }
    return listOfNotNull(
        "$bot asked ${nameList(others)} for help, and ${if (others.size > 1) "their work" else "that work"} stops too.".takeIf { others.isNotEmpty() },
        when (requests) {
            0 -> null
            1 -> "What waits for your answer is closed, and nothing is sent."
            else -> "The $requests things that wait for your answer are closed, and nothing is sent."
        },
        "What ${if (others.isEmpty()) "$bot has" else "they have"} so far is kept.${ask.askedBy.takeIf { it.isNotEmpty() }?.let { " ${nameOf(it)} is told that it was stopped." }.orEmpty()}",
    ).joinToString(" ")
}
