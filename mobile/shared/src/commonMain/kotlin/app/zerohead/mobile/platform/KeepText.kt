package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import kotlin.time.Duration.Companion.minutes

/**
 * What the person can do with a short text that is only on the screen, such as a recovery code. It is
 * written nowhere else, also not for a moment. Each gives false when they changed their mind.
 */
class KeepText(
    /** Asks where, and writes a file. */
    val save: (suspend (name: String, text: String) -> Boolean)? = null,
    /** Hands it to another app. */
    val share: (suspend (text: String) -> Boolean)? = null,
    /** Why [share] is not for something secret, when the person has to know that first. */
    val shareWarns: String? = null,
    /** Puts it on the clipboard of this device alone, and takes it off again after [COPIED_FOR]. */
    val copy: (suspend (text: String) -> Unit)? = null,
    /** This system or a program on it can have a history of the clipboard that nobody can keep the text out of. */
    val copyIsKept: Boolean = false,
    val print: (suspend (text: String) -> Boolean)? = null,
)

internal val COPIED_FOR = 2.minutes

@Composable
expect fun rememberKeepText(): KeepText
