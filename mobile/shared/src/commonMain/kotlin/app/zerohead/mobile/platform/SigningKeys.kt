package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.SigningKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The key that signs for this device (PROTOCOL.md §17.1). It signs entries of the trust list and nothing
 * else, and only after the person at the device said yes in the way that [asks] names.
 */
interface SigningKeyStore {
    /** How the next signature asks. It can change, for example when Windows Hello is set up later. */
    suspend fun asks(): Confirmation

    /**
     * The key, made when there is none. This alone asks the person nothing. [why] is for the question that
     * signing asks, such as "Approve Laptop".
     *
     * [SigningKey.sign] and [SigningKey.signAll] suspend for as long as the person takes, which can be
     * minutes, and [SigningKey.signAll] asks once for all of its messages. When nothing is signed they
     * throw [SigningRefused]. A cancelled coroutine takes the question off the screen.
     */
    suspend fun loadOrCreate(why: String): SigningKey

    /** Forgets the key, and asks nobody. The next [loadOrCreate] makes another one, which is another device. */
    suspend fun delete()

    /** Where a store with [Confirmation.PASSWORD] asks for it. The screens draw the question. */
    val password: ApprovalPassword? get() = null
}

/** What the person does to say yes. [words] end a sentence, as in "Confirm with Windows Hello". */
enum class Confirmation(val words: String) {
    /** The phone's own question: the finger, the face or the screen lock. */
    SCREEN_LOCK("your fingerprint, your face or your screen lock"),
    WINDOWS_HELLO("Windows Hello"),
    TOUCH_ID("Touch ID"),

    /** A password that is only for this and only on this computer, asked with [ApprovalPassword]. */
    PASSWORD("your approval password"),
}

/** Nothing was signed, so nothing was changed. [message] is for the person. */
class SigningRefused(val reason: Reason, message: String) : Exception(message) {
    enum class Reason {
        /** The person said no or let the question run out. It can be asked again at once. */
        SAID_NO,

        /** This device has nothing to ask the person with yet, such as a phone without a screen lock. */
        NOT_SET_UP,

        /** The key cannot be used any more. Only signing in again makes another one. */
        GONE,
        FAILED,
    }

    companion object {
        fun saidNo() = SigningRefused(Reason.SAID_NO, "You did not confirm that it is you, so nothing was changed.")
        fun noLock() = SigningRefused(Reason.NOT_SET_UP, "Set a screen lock on this phone first, then try again. zerohead asks for it before it lets another device in.")
        fun gone() = SigningRefused(Reason.GONE, "The key of this device can no longer be used, for example because its lock was taken away. Sign out here and sign in again.")
        fun failed(why: String) = SigningRefused(Reason.FAILED, why)
    }
}

/**
 * How a store of keys asks for the approval password. The store calls [ask], waits, and calls it again
 * with the trouble when the password was wrong. The screen shows [question] and gives the [answer].
 * The password is kept nowhere here.
 */
class ApprovalPassword {
    /** [new]: there is no password yet, so the person chooses one and types it twice. */
    data class Question(val why: String, val new: Boolean, val trouble: String?)

    private val one = Mutex()
    private var waiting: CompletableDeferred<String?>? = null
    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question.asStateFlow()

    /** Throws [SigningRefused] with [SigningRefused.Reason.SAID_NO] when the person puts it away. */
    suspend fun ask(why: String, new: Boolean = false, trouble: String? = null): String = one.withLock {
        val answer = CompletableDeferred<String?>()
        waiting = answer
        _question.value = Question(why, new, trouble)
        try {
            answer.await() ?: throw SigningRefused.saidNo()
        } finally {
            waiting = null
            _question.value = null
        }
    }

    /** What was typed, or null for no. */
    fun answer(password: String?) {
        val _ = waiting?.complete(password)
    }
}
