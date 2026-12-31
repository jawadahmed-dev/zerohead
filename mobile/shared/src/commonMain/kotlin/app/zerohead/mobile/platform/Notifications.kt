package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow

/** A notification the owner pressed. [company] and [computer], which sent it, are null when nobody can tell. */
data class Pressed(val path: String, val company: String? = null, val computer: String? = null)

/** How this phone gets notifications while the app is closed. */
interface PhoneNotifications {
    /** A key pair of its own, so that what opens a notification can open nothing else. */
    val key: DeviceKeyStore

    /** Whether the owner lets this app show any. */
    val allowed: Boolean

    /** Set by a press on one, until the app is there. */
    val pressed: MutableStateFlow<Pressed?>

    /** Counts what the service said about the account while the app is there, so that it looks at once. */
    val accountNews: MutableStateFlow<Int>

    /** Asks the phone's own push service for this app's address. Fails with words for the owner. */
    suspend fun register(): String

    /** Gives the address back. */
    suspend fun unregister()

    /** Takes away what is shown. */
    fun clear()

    /** The phone's own settings for this app's notifications. */
    fun openSettings()
}

/** Asks the owner once whether this app may show notifications, and gives the answer. */
@Composable
expect fun rememberAskToNotify(): suspend () -> Boolean
