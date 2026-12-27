package app.zerohead.mobile.lib

import app.zerohead.mobile.model.BotLivePart

/** The server counts UTF-8 bytes, including when a delta contains an emoji. */
internal class ChatLiveText {
    private val words = StringBuilder()
    var offset = 0L
        private set

    val text get() = words.toString()

    /** False asks the caller to catch up from [offset]. Replayed bytes are already on screen. */
    fun append(part: BotLivePart): Boolean {
        if (part.seq <= offset) return true
        if (offset + part.text.encodeToByteArray().size != part.seq) return false
        words.append(part.text)
        offset = part.seq
        return true
    }
}
