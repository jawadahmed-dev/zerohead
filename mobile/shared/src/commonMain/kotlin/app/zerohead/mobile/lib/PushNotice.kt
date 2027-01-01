package app.zerohead.mobile.lib

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull


/**
 * One notification. [path] is the place in the app it leads to. The live status has a [tag]: it
 * takes the place of the one with the same tag without a sound, or with [close] takes it away.
 * [computer] sent it, or null when nobody can tell. [from] is its name, where there are several.
 * [card] is how a phone draws the live status, and null from a computer that does not say.
 */
class PushNotice(
    val title: String,
    val body: String,
    val path: String,
    val tag: String? = null,
    val close: Boolean = false,
    val computer: String? = null,
    val from: String? = null,
    val card: LiveCard? = null,
) {
    fun sentBy(computer: String?, from: String?) = PushNotice(title, body, path, tag, close, computer, from, card)

    /** Only the live status says which company it is about. */
    val company: String? get() = tag?.removePrefix(LIVE)
}

private const val LIVE = "live:"
private val liveTag = Regex("live:[0-9a-fA-F-]{8,80}")

/** For a message that could not be read. It says no more than that there is something. */
val unreadableNotice = PushNotice("zerohead", "Something needs your attention.", "/")

/** Null when there is nothing to show for it. */
fun readNotice(text: String): PushNotice? {
    val message = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return unreadableNotice
    val shape = message["notification"] as? JsonObject
    val path = safePath(shape?.text("navigate"))
    if ((message["live"] as? JsonPrimitive)?.booleanOrNull != true) {
        return PushNotice(shape?.text("title").clip(200, unreadableNotice.title), shape?.text("body").clip(200, unreadableNotice.body), path)
    }
    val tag = message.text("tag")?.takeIf(liveTag::matches) ?: return null
    val close = (message["close"] as? JsonPrimitive)?.booleanOrNull == true
    return PushNotice(shape?.text("title").clip(200, "zerohead"), shape?.text("body").clip(600, ""), path, tag, close, card = readCard(message["card"] as? JsonObject))
}

internal fun String?.clip(most: Int, otherwise: String): String {
    val clean = this?.map { if (it < ' ' && it != '\n' || it == '\u007f') ' ' else it }?.joinToString("")?.trim()
    return if (clean.isNullOrEmpty()) otherwise else if (clean.length > most) clean.take(most - 1) + "…" else clean
}

private val place = Regex("/[A-Za-z0-9/_-]*")

private val chatPlace = Regex("/chats/[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)?\\?at=([1-9][0-9]{0,18})")

/** A chat may name an entry. No other words after a question mark reach a screen. */
internal fun chatPosition(path: String) = chatPlace.matchEntire(path)?.groupValues?.get(1)?.toLongOrNull()

fun safePath(path: String?): String {
    if (path != null && chatPosition(path) != null) return path
    return path?.substringBefore('?')?.takeIf { place.matches(it) && !it.startsWith("//") } ?: "/"
}
