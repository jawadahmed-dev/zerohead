package app.zerohead.mobile.lib

import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.model.BotLook
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * What the live notification is drawn from, where the computer says it (`crates/server/src/live_card.rs`).
 * [chip] stands beside the clock. [pieces] are the bar: what is finished, what waits for the owner and
 * what goes on, and [at] is where the character stands on it.
 */
class LiveCard(
    val title: String,
    val text: String,
    val look: CharacterLook?,
    val mood: Mood,
    val chip: String?,
    val pieces: List<Piece>,
    val at: Int,
    val button: Button?,
) {
    class Piece(val kind: Kind, val length: Int)

    enum class Kind { DONE, NEEDS, GOING }

    /** [path] is null for the place of the notification itself. */
    enum class Button(val label: String, val path: String?) { DECIDE("Read and decide", null), BUDGET("See spending", "/budgets") }
}

/** Above this many pieces the bar has one for each kind, as long as their number. */
private const val MOST_PIECES = 12
private const val LENGTH = 10
private const val MOST = 999

/** Null for a card this app cannot read: the plain words are shown then. */
internal fun readCard(card: JsonObject?): LiveCard? {
    val state = card?.text("state") ?: return null
    val title = card.text("title").clip(120, "").ifEmpty { return null }
    val face = card["face"] as? JsonObject
    val look = face?.text("id")?.let { id -> CharacterLook.of(face.text("shape")?.let { BotLook(it, face.text("color").orEmpty()) }, id) }
    val done = card.number("done")
    val going = card.number("going")
    val needs = card.number("needs")
    val mood = when (state) {
        "working" -> stepMood(face?.text("step"))
        "needs" -> Mood.NEEDS
        "budget" -> Mood.BROKE
        "stopped" -> Mood.FAILED
        else -> return null
    }
    val steps = (card["steps"] as? JsonObject)?.let { it.number("at") to it.number("of") }?.takeIf { (at, of) -> at in 1..of && of <= MOST_PIECES }
    val pieces = when {
        steps != null -> List(steps.second) { LiveCard.Piece(if (it < steps.first - 1) LiveCard.Kind.DONE else LiveCard.Kind.GOING, LENGTH) }
        state == "budget" || state == "stopped" -> emptyList()
        else -> {
            val kinds = listOf(LiveCard.Kind.DONE to done, LiveCard.Kind.NEEDS to needs, LiveCard.Kind.GOING to going)
            if (done + needs + going <= MOST_PIECES) kinds.flatMap { (kind, count) -> List(count) { LiveCard.Piece(kind, LENGTH) } }
            else kinds.filter { it.second > 0 }.map { (kind, count) -> LiveCard.Piece(kind, count * LENGTH) }
        }
    }
    return LiveCard(
        title, card.text("text").clip(200, ""), look, mood,
        // Android shows at most seven characters for certain.
        chip = when {
            state == "budget" || state == "stopped" -> "Stopped"
            needs > 0 -> if (needs == 1) "1 waits" else "$needs wait"
            going > 0 -> "$going busy"
            else -> null
        },
        pieces,
        at = if (steps != null) (steps.first - 1) * LENGTH + LENGTH / 2 else pieces.filter { it.kind != LiveCard.Kind.GOING }.sumOf { it.length },
        button = when (state) {
            "needs" -> LiveCard.Button.DECIDE
            "budget", "stopped" -> LiveCard.Button.BUDGET
            else -> null
        },
    )
}

private fun JsonObject.number(name: String) = ((this[name] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, MOST)
