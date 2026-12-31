package app.zerohead.mobile.account

import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.Refusal
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.recoveryCode
import app.zerohead.mobile.trust.recoveryKey
import app.zerohead.mobile.trust.toHex
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.time.Instant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A step that ended for a reason a person has to read. */
open class AccountProblem(message: String) : Exception(message)

/** The list has something that the person did not see when they chose. Nothing was signed, and [list] is to be shown. */
class ListChanged(val list: TrustList) : AccountProblem("The list of your devices changed while you looked at it, so nothing was changed. Look at it again. What is new is marked.")

/**
 * A way back in that was signed before goes out again first, and it takes more away than what is ticked now, or
 * [leavesAgents] at work that should stop now. Nothing was sent. The person says yes with [devices], [computers] and
 * [stopsAgents] ticked again, and the stopping of agents not ticked for [leavesAgents].
 */
class TakesMore(val devices: Set<Hex>, val computers: Boolean, val stopsAgents: Boolean, val leavesAgents: Boolean, message: String) : AccountProblem(message)

internal class FreshCode(val words: String, val key: Hex)

/** A new code for the list that [firstDevice] began. It fits no other one. */
internal suspend fun freshCode(accountId: String, firstDevice: Hex): FreshCode {
    val words = recoveryCode(CryptographyRandom.nextBytes(30))
    return FreshCode(words, checkNotNull(recoveryKey(words, accountId, firstDevice)).publicKey.toHex())
}

internal fun freshRandom(): ByteArray = CryptographyRandom.nextBytes(32)

/** What the way back from the browser compares (PROTOCOL.md §16): 43 letters each. */
internal fun freshSecret(): String = freshRandom().toBase64Url()

/** "Windows" for `windows`. One that is not known is shown as it is. */
fun systemName(system: String): String = when (system) {
    "windows" -> "Windows"
    "macos" -> "Mac"
    "linux" -> "Linux"
    "android" -> "Android"
    "ios" -> "iPhone"
    else -> shown(system)
}

fun isPhone(system: String) = system == "android" || system == "ios"

/** "phone" or "computer", for "this phone". */
val Platform.noun: String get() = if (isPhone(system)) "phone" else "computer"

/** A name somebody else chose, without letters that are not seen or turn the line around. */
fun shown(name: String): String =
    name.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().let { if (it.length > 60) it.take(59) + "…" else it }.ifEmpty { "A device without a name" }

/** "Pixel 9", "Pixel 9 or Office PC", "Pixel 9, Office PC or iPad". */
fun either(names: List<String>): String =
    if (names.size <= 1) names.firstOrNull() ?: "one of your devices" else names.dropLast(1).joinToString(", ") + " or " + names.last()

/** A request before the other device has shown what it is. The name the service gives for it is not said, because it could be any. */
const val NEW_DEVICE = "A new device wants to sign in"

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

/** "29 December", with the time "29 December, 14:05", or with the year "29 December 2026". */
fun dayWords(at: Long, time: Boolean = false, year: Boolean = false): String {
    val then = Instant.fromEpochMilliseconds(at).toLocalDateTime(app.zerohead.mobile.lib.here)
    val day = "${then.day} ${MONTHS[then.month.ordinal]}" + if (year) " ${then.year}" else ""
    return if (time) "$day, ${then.hour.toString().padStart(2, '0')}:${then.minute.toString().padStart(2, '0')}" else day
}

/** Why the service did not take an entry (PROTOCOL.md §17.3 and §18.4). */
private val ServiceError.refused: String? get() = (details?.get("reason") as? JsonPrimitive)?.contentOrNull

/** A no with one of these names is about what was sent. */
private val ANSWERS = setOf(
    "approval_not_found", "approval_expired", "approval_needed", "plan_limit_exceeded", "not_allowed", "fresh_session_needed", "email_not_confirmed",
    "computer_credential_needed", "device_not_registered",
)

/**
 * The service looked at what was sent and said no to it. A plain "I do not know you" or "there is no such
 * thing" says nothing about it, and neither does an outage: it may have been taken all the same (PROTOCOL.md
 * §17.3), so nothing is given up for those.
 */
internal val ServiceError.definite: Boolean
    get() = when (status) {
        401, 403, 404 -> code in ANSWERS
        408, 429 -> false
        else -> status in 400..499
    }

/** What went wrong with an account, for people who are not developers. */
fun Throwable.accountTrouble(): String = when (this) {
    is AccountProblem, is SigningRefused -> message.orEmpty()
    is TrustException -> when (refusal) {
        Refusal.TooManyTrusted -> "3 devices can approve others already, and more are not possible. Take the right from one of them first."
        Refusal.NoneTrusted -> "One device has to be able to approve others. Give another one the right first."
        Refusal.NotAllowed -> "This device cannot change that. Do it on a device that can approve others."
        Refusal.Closed -> "This account was deleted."
        else -> "The list of your devices changed in between. Look at it again."
    }
    is ServiceError -> when (code) {
        "INVALID_EMAIL_OR_PASSWORD" -> "The email or the password is wrong."
        "INVALID_PASSWORD" -> "That is not your password now."
        "USER_ALREADY_EXISTS", "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL" -> "There is an account with this email already. Choose Sign in instead."
        "INVALID_EMAIL", "invalid_email" -> "That is not an email address."
        "PASSWORD_TOO_SHORT", "password_too_short" -> "The password needs at least 8 letters or digits."
        "PASSWORD_TOO_LONG", "password_too_long" -> "The password can have at most 128 letters or digits."
        "CREDENTIAL_ACCOUNT_NOT_FOUND" -> "This account has no password yet. Use “Set a password by email”."
        "invalid_code" -> "That code is not right, or it ran out. Check it, or ask for a new one."
        "rate_limited" -> "Too many tries. Wait a while and try again."
        "reset_incomplete" -> "Ask for new digits and set the password again."
        "email_unavailable" -> "This service sends no emails."
        "email_failed" -> "The email could not be sent. Try again."
        "email_not_confirmed" -> "Confirm your email address first."
        "plan_limit_exceeded" -> "Your account has as many devices as it can have. Choose one that goes."
        "approval_taken" -> "Another one of your devices is looking at it already."
        "approval_waiting" -> "Another sign-in to your account is waiting already. Wait until it is over, at most 10 minutes, and try again."
        "approval_expired", "approval_not_found", "approval_state" -> "The request is over. Start it again."
        "restart_waiting" -> "Starting again was asked for already. It can be stopped on one of your devices."
        "deletion_waiting" -> "Deleting the account was asked for already."
        "fresh_session_needed" -> "Sign in once more, then try again."
        "computer_credential_needed" -> "This account was used with zerohead before. Sign in on your computer first."
        "too_many_waiting_computers" -> "Several computers wait to be added already. Try again tomorrow, or approve one of them."
        "no_list" -> "This account has no list of devices yet. Sign in on the computer you used it with."
        "entry_refused" if refused == "computer_did_not_agree" -> "The zerohead on that computer did not confirm this app. Try again on that computer."
        "entry_refused" if refused == "list_full" -> "This list of devices is full. Devices can still be removed. For anything else, start again with a new list: sign in and choose “I cannot use any of my other devices”."
        "entry_refused" if refused == "clock" -> "The date on this device is wrong. Set it right and try again."
        "entry_refused", "entry_not_here" -> "zerohead Connect does not take this change. Look at the list of your devices again."
        "list_moved" -> "The list of your devices changed in between. Try again."
        "device_removed" -> "This device was signed out of your account."
        else -> if (status == 401) "You are signed out. Sign in again." else "The service did not do it. Try again later."
    }
    is app.zerohead.mobile.rpc.ApiError, is app.zerohead.mobile.rpc.LostError -> message.orEmpty()
    else -> "zerohead Connect could not be reached. Check your connection and try again."
}
