package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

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
    val print: (suspend (text: String) -> Boolean)? = null,
)

@Composable
expect fun rememberKeepText(): KeepText
