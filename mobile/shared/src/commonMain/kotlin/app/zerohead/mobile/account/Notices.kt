package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.ConnectHttp
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.lib.PushNotice
import app.zerohead.mobile.platform.Platform
import kotlinx.coroutines.CancellationException

/** Where a pressed notice about the account leads. */
const val ACCOUNT_PATH = "/account"

/**
 * What a phone shows when the service says that something about the account changed (PROTOCOL.md §18.8).
 * The message itself says nothing, so the service is asked. It only reads, because the app may be open
 * beside it. Null when there is nothing for the person to do.
 */
suspend fun accountNotice(platform: Platform, service: AccountService = AccountService(ConnectHttp(platform))): PushNotice? {
    val saved = platform.saved<SavedMembership>(MEMBERSHIP) ?: return null
    return try {
        val changes = service.changes(saved.credential)
        val asked = if (changes.approval != null) service.approval(saved.credential)?.takeIf { it.state == "waiting" } else null
        when {
            asked != null -> PushNotice("New sign-in: ${shown(asked.name.orEmpty())}, ${systemName(asked.platform.orEmpty())}", "Is this you?", ACCOUNT_PATH)
            changes.restart -> PushNotice("Your list of devices is about to start again", "If this was not you, stop it now.", ACCOUNT_PATH)
            changes.deletion -> PushNotice("Your account is about to be deleted", "If this was not you, stop it now.", ACCOUNT_PATH)
            else -> null
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        PushNotice("zerohead", "Something about your account may need you.", ACCOUNT_PATH)
    }
}

/** Who this device is at the service, for its push address: in the list, or as it was before. */
internal suspend fun currentSignIn(platform: Platform, old: String): SignIn? =
    platform.saved<SavedMembership>(MEMBERSHIP)?.let { SignIn(it.credential, it.email, app.zerohead.mobile.connect.ConnectDevice(it.deviceId, "", "")) } ?: platform.saved<SignIn>(old)
