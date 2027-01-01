package app.zerohead.mobile.lib

import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.model.BotRow

/* What a bot acts out and says. */

private val STEP = mapOf(
    "reading" to Mood.READ, "remembering" to Mood.READ, "searching" to Mood.SEARCH, "looking_up" to Mood.SEARCH, "browsing" to Mood.SEARCH,
    "writing" to Mood.WRITE, "planning" to Mood.WRITE, "running" to Mood.BUILD, "using_app" to Mood.BUILD, "thinking" to Mood.THINK,
)

/** What one that works acts out. */
internal fun stepMood(step: String?): Mood = STEP[step ?: "thinking"] ?: Mood.THINK

/** In a thread only its own state counts. */
fun threadMood(state: String): Mood = when (state) {
    "needs" -> Mood.NEEDS
    "failed" -> Mood.FAILED
    "working" -> Mood.THINK
    else -> Mood.IDLE
}

/** The limits that the owner has to do something about. The others end by themselves. */
private val WAITS_FOR_YOU = setOf("run_limit", "unknown_start", "spend_fault", "budget_reached", "sandbox_required", "not_connected", "key_missing", "project_folder")

/** The computer says `held` for every limit. Only one that needs the owner is shown as such. */
fun shownState(bot: BotRow): String =
    if (bot.state == "held" && bot.doing?.kind == "waits" && bot.doing.wait?.why !in WAITS_FOR_YOU) "waiting" else bot.state

/** What waits for the owner, what it does at this moment, or how it went. */
fun botMood(bot: BotRow): Mood {
    val doing = bot.doing
    val why = doing?.takeIf { it.kind == "waits" }?.wait?.why
    return when (shownState(bot)) {
        "archived", "paused" -> Mood.SLEEP
        "needs" -> Mood.NEEDS
        "held" -> if (why == "budget_reached") Mood.BROKE else Mood.NEEDS
        "waiting" -> if (why in setOf("usage_full", "owner_limit", "automatic_limit")) Mood.TIRED else Mood.IDLE
        "working" -> when {
            doing?.kind != "run" -> Mood.BUILD
            doing.asking -> Mood.ASK
            doing.purpose == "summary" -> Mood.READ
            else -> stepMood(doing.step)
        }
        else -> when {
            bot.preview?.kind == "failure" -> Mood.FAILED
            // Something new that he has not read: it is proud of it until he has.
            bot.unread > 0 -> Mood.DONE
            else -> Mood.IDLE
        }
    }
}

/** What work does now. Only the kind is known, never what it reads or writes. */
val STEP_WORDS = mapOf(
    "reading" to "Reading", "searching" to "Searching", "writing" to "Writing", "running" to "Running a command", "browsing" to "Using the browser",
    "looking_up" to "Looking something up", "using_app" to "Using an app", "remembering" to "Using its memory", "planning" to "Planning", "thinking" to "Thinking",
)

/** Chats and threads with something new, without those of a muted bot. */
fun unreadChats(bots: List<BotRow>): Int =
    bots.filter { !it.muted }.sumOf { bot -> (if (bot.unread > 0) 1 else 0) + bot.threads.count { it.unread > 0 } }
