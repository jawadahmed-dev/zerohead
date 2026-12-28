package app.zerohead.mobile.lib

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.InboxItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/* Watching and using the bots' browser with a finger, as `BrowserViewerDrawer.tsx` does it with a mouse. */

/** One thing the owner does on the page. The places are the page's own. */
sealed interface PageInput {
    data class Click(val at: Offset) : PageInput

    data class Down(val at: Offset) : PageInput

    data class Move(val at: Offset) : PageInput

    data class Up(val at: Offset) : PageInput

    /** How far the page moves on, so a finger that goes up gives a [by] that goes down. */
    data class Scroll(val at: Offset, val by: Offset) : PageInput

    data class Type(val text: String) : PageInput

    data class Press(val key: String) : PageInput

    data class Go(val url: String) : PageInput

    /** `back`, `forward` or `reload`. */
    data class Turn(val way: String) : PageInput

    fun json(): JsonObject = buildJsonObject {
        fun at(place: Offset) {
            put("x", place.x.roundToInt())
            put("y", place.y.roundToInt())
        }
        when (val input = this@PageInput) {
            is Click -> { put("type", "click"); at(input.at); put("button", "left"); put("click_count", 1) }
            is Down -> { put("type", "mouse_down"); at(input.at); put("button", "left"); put("click_count", 1) }
            is Move -> { put("type", "mouse_move"); at(input.at); put("buttons", 1) }
            is Up -> { put("type", "mouse_up"); at(input.at); put("button", "left"); put("click_count", 1) }
            is Scroll -> { put("type", "wheel"); at(input.at); put("delta_x", input.by.x.roundToInt()); put("delta_y", input.by.y.roundToInt()) }
            is Type -> { put("type", "char"); put("text", input.text) }
            is Press -> { put("type", "press"); put("key", input.key) }
            is Go -> { put("type", "navigate"); put("url", input.url) }
            is Turn -> put("type", input.way)
        }
    }
}

/**
 * What was done and is not sent yet, in order. A finger does more than a connection carries: while
 * one goes out, scrolling adds up and only the last place of a drag is kept.
 */
class PageInputs {
    private val waiting = ArrayDeque<PageInput>()

    fun add(input: PageInput) {
        val last = waiting.lastOrNull()
        when {
            input is PageInput.Scroll && last is PageInput.Scroll -> waiting[waiting.lastIndex] = PageInput.Scroll(input.at, last.by + input.by)
            input is PageInput.Move && last is PageInput.Move -> waiting[waiting.lastIndex] = input
            else -> waiting += input
        }
    }

    fun next(): PageInput? = waiting.removeFirstOrNull()

    fun clear() = waiting.clear()
}

/**
 * The [page] on a [stage] of the screen: as large as fits, times [zoom], and moved by [shift] from
 * the middle. It never leaves a gap that it could fill.
 */
data class PageView(val stage: Size = Size.Zero, val page: Size = Size(1280f, 720f), val zoom: Float = 1f, val shift: Offset = Offset.Zero) {
    val scale: Float get() = if (stage.isEmpty() || page.isEmpty()) 0f else minOf(stage.width / page.width, stage.height / page.height) * zoom
    val topLeft: Offset get() = Offset(stage.width - page.width * scale, stage.height - page.height * scale) / 2f + shift

    /** Null beside the page, where a press is not for it. */
    fun onPage(point: Offset): Offset? {
        if (scale == 0f) return null
        val at = (point - topLeft) / scale
        return at.takeIf { it.x in 0f..page.width && it.y in 0f..page.height }
    }

    /** The same, or the nearest place of the page for a finger that slid off it. */
    fun nearest(point: Offset): Offset {
        if (scale == 0f) return Offset.Zero
        val at = (point - topLeft) / scale
        return Offset(at.x.coerceIn(0f, page.width), at.y.coerceIn(0f, page.height))
    }

    fun with(stage: Size = this.stage, page: Size = this.page): PageView = copy(stage = stage, page = page).kept()

    /** What is under [center] stays there. */
    fun moved(center: Offset, by: Offset, times: Float): PageView {
        val next = (zoom * times).coerceIn(1f, MAX_ZOOM)
        val fromMiddle = center - Offset(stage.width, stage.height) / 2f
        return copy(zoom = next, shift = fromMiddle - (fromMiddle - shift) * (next / zoom) + by).kept()
    }

    private fun kept(): PageView {
        val x = ((page.width * scale - stage.width) / 2f).coerceAtLeast(0f)
        val y = ((page.height * scale - stage.height) / 2f).coerceAtLeast(0f)
        return copy(shift = Offset(shift.x.coerceIn(-x, x), shift.y.coerceIn(-y, y)))
    }

    private companion object {
        const val MAX_ZOOM = 6f
    }
}

/** What he typed as an address, or null for nothing. */
fun pageAddress(typed: String): String? = typed.trim().takeIf(String::isNotEmpty)
    ?.let { if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(it)) it else "https://$it" }

/** Whether [item] is the bot's request to take its browser over. */
fun asksForBrowser(item: InboxItem, session: BrowserSession?): Boolean = session != null && session.takeover != "none" &&
    (session.inboxItemId == item.id || item.kind == "action_needed" && item.taskId != null && session.taskId == item.taskId)
