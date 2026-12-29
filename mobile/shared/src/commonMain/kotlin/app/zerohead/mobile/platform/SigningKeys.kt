package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.Hex
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The key that signs for this device (PROTOCOL.md §17.1). It signs entries of the trust list and nothing
 * else, and only after the person at the device said yes in the way that [asks] names.
 */
interface SigningKeyStore {
    /** How the key that is here asks. Only when there is none: how a new one would. It asks nobody. */
    suspend fun asks(): Confirmation

    /**
     * The key that is here, or null. It asks nobody, so its public half can be read at any time. [why] is for
     * the question that signing asks, such as "Approve Laptop".
     *
     * [SigningKey.sign] and [SigningKey.signAll] suspend for as long as the person takes, which can be
     * minutes, and [SigningKey.signAll] asks once for all of its messages. When nothing is signed they
     * throw [SigningRefused]. A cancelled coroutine takes the question off the screen.
     */
    suspend fun load(why: String): SigningKey?

    /**
     * Makes a key. It may ask the person, for the password that is to lock it or with Windows Hello, and
     * throws [SigningRefused] and leaves no key when they say no. One that is here already is refused and
     * never taken: after [delete] only another program can have put it there.
     */
    suspend fun createNew(why: String): SigningKey

    /**
     * Makes a key and signs the first entry of a list with it, with one question where that is possible, and
     * leaves no key when nothing was signed. [start] is that entry without the two keys that cannot be known
     * before: the new one, and the recovery key, which [recoveryKey] makes for the ID of the new one
     * (PROTOCOL.md §17.4). What stands in their places does not matter.
     */
    suspend fun createFirst(why: String, at: Long, start: Body.Start, recoveryKey: suspend (firstDevice: Hex) -> Hex): FirstEntry {
        val key = createNew(why)
        try {
            val whole = start.copy(device = start.device.copy(signKey = key.publicKey.toHex()), recoveryKey = recoveryKey(keyId(key.publicKey)))
            return FirstEntry(key.publicKey, TrustList.first(at, whole).sign(key))
        } catch (error: Throwable) {
            withContext(NonCancellable) { delete() }
            throw error
        }
    }

    /** Forgets the key, and asks nobody. */
    suspend fun delete()

    /**
     * Another approval password for the same key. Throws [SigningRefused] and changes nothing when [now] is
     * not the password, or [new] cannot be one. Who forgot it needs a new key, and to be let in again.
     */
    suspend fun changePassword(now: String, new: String): Unit = throw SigningRefused.failed("This device has no approval password.")

    /** Where a store with [Confirmation.PASSWORD] asks for it. The screens draw the question. */
    val password: ApprovalPassword? get() = null
}

/** A list that begins with the key that was made for it. */
class FirstEntry(val publicKey: ByteArray, val entry: ByteArray)

/** What the person does to say yes. [words] end a sentence, as in "Confirm with Windows Hello". */
enum class Confirmation(val words: String) {
    /** The phone's own question: the finger, the face or the screen lock. */
    SCREEN_LOCK("your fingerprint, your face or your screen lock"),
    WINDOWS_HELLO("Windows Hello"),
    TOUCH_ID("Touch ID"),

    /** A Mac without Touch ID. */
    MAC_PASSWORD("your Mac password"),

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
        fun gone() = SigningRefused(Reason.GONE, "This device can no longer confirm that it is you, so it cannot approve or change anything. On another trusted device, remove this one and add it again. Without one, your recovery code does it.")
        fun failed(why: String) = SigningRefused(Reason.FAILED, why)
    }
}

/**
 * How a store of keys asks for the approval password. The store calls [ask], waits, and calls it again
 * with the trouble when the password was wrong. The screen shows [question], and only that object takes the
 * answer to it. The password is kept nowhere here.
 */
class ApprovalPassword {
    /** One question. [new]: there is no password yet, so the person chooses one and types it twice. */
    class Question internal constructor(val why: String, val new: Boolean, val trouble: String?) {
        private val answered = CompletableDeferred<String?>()

        internal suspend fun wait(): String = answered.await() ?: throw SigningRefused.saidNo()

        /** What was typed, or null for no. Only the first answer counts, and one that comes too late counts for nothing. */
        fun answer(password: String?) {
            val _ = answered.complete(password)
        }

        /** The person does not know it any more. It cannot be reset, so the key is worth nothing. */
        fun forgotten() {
            val _ = answered.completeExceptionally(SigningRefused.gone())
        }
    }

    private val one = Mutex()
    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question.asStateFlow()

    /** Throws [SigningRefused] when the person says no ([SigningRefused.Reason.SAID_NO]) or forgot it ([SigningRefused.Reason.GONE]). */
    suspend fun ask(why: String, new: Boolean = false, trouble: String? = null): String = one.withLock {
        val question = Question(why, new, trouble)
        _question.value = question
        try {
            question.wait()
        } finally {
            _question.value = null
        }
    }
}
