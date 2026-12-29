package app.zerohead.mobile.presence

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.PUBLIC_KEY_BYTES
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.SigningKeyStore
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.presence.PresenceHelper.Answer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.lang.ref.Cleaner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.encoding.Base64

private const val MIN_CHARACTERS = 10
private const val MAX_PASSWORD_BYTES = 1024
private const val MAX_MESSAGES = 8
private const val MAX_REASON = 200

/**
 * The approval key of a desktop. AI agents run as the same user on this computer, so the key is never
 * just a file: it is behind Touch ID, Windows Hello or an approval password, and only [helper] uses it.
 *
 * Making a key asks for a new approval password, or with Windows Hello, which asks twice. The new key then
 * signs once without another question (`Fresh`), so that the first entry of a list does not ask again.
 */
class DesktopSigningKeys(
    /** Where the key is kept. Other programs of this user can read it, and it is of no use to them. */
    file: Path,
    private val helper: PresenceHelper,
    /** `DesktopWindow::handle`: Windows Hello asks in front of this window. 0 while there is none. */
    private val window: () -> Long = { 0 },
) : SigningKeyStore {
    override val password = ApprovalPassword()
    private val file = file.toAbsolutePath()
    private val path = JsonPrimitive(this.file.toString())
    private val lock = Mutex()

    override suspend fun asks(): Confirmation {
        val status = status()
        return confirmation(status.key?.way ?: status.ways.firstOrNull())
    }

    override suspend fun loadOrCreate(why: String): SigningKey = lock.withLock {
        val status = status()
        val key = status.key
        when {
            key == null -> create(why, status.ways)
            key.publicKey != null -> AskedKey(why, key.publicKey.point(), confirmation(key.way))
            key.problem == "file" -> throw cannotKeep()
            else -> throw SigningRefused.gone()
        }
    }

    override suspend fun delete() = lock.withLock {
        try {
            helper.use { request("forget", asksPerson = false, "file" to path) }
        } catch (_: SigningRefused) {
            // The file goes in any case. What Windows Hello may still have is of no use without it.
        }
        withContext(Dispatchers.IO) {
            try {
                Files.deleteIfExists(file)
            } catch (_: IOException) {
                throw cannotKeep()
            }
        }
        Unit
    }

    private suspend fun status(): Answer = helper.use { request("status", asksPerson = false, "file" to path) }.also { if (it.outcome != "ok") throw it.refused(null) }

    private suspend fun create(why: String, ways: List<String>): SigningKey {
        if (ways.firstOrNull() != "password") {
            // The system can turn out not to be able after all, and then the password is what is left.
            make(why, "system", null)?.let { return it }
        }
        var trouble: String? = null
        while (true) {
            val chosen = password.ask(why, new = true, trouble)
            trouble = problemOf(chosen)
            if (trouble == null) return make(why, "password", chosen) ?: throw PresenceHelper.broken()
        }
    }

    /** Null when the system cannot ask in this [way]. */
    private suspend fun make(why: String, way: String, chosen: String?): SigningKey? {
        withContext(Dispatchers.IO) {
            try {
                Files.createDirectories(file.parent)
            } catch (_: IOException) {
                throw cannotKeep()
            }
        }
        val talk = helper.start()
        var kept = false
        try {
            var answer = talk.request(
                "create", asksPerson = chosen == null,
                "file" to path, "way" to JsonPrimitive(way), "window" to windowField(), "sign_once" to JsonPrimitive(true),
            )
            if (chosen != null && answer.need == "password") answer = talk.password(chosen.encodeToByteArray())
            if (answer.outcome == "unavailable") return null
            if (answer.outcome != "ok") throw answer.refused(null)
            val key = AskedKey(why, answer.publicKey.point(), confirmation(answer.way), if (answer.signOnce) helper.Fresh(talk) else null)
            kept = answer.signOnce
            return key
        } finally {
            if (!kept) talk.close()
        }
    }

    private inner class AskedKey(
        private val why: String,
        override val publicKey: ByteArray,
        private val asks: Confirmation,
        private val fresh: PresenceHelper.Fresh? = null,
    ) : SigningKey {
        init {
            if (fresh != null) cleaner.register(this, fresh)
        }

        override suspend fun sign(message: ByteArray): ByteArray = signAll(listOf(message)).single()

        override suspend fun signAll(messages: List<ByteArray>): List<ByteArray> {
            if (messages.isEmpty()) return emptyList()
            require(messages.size <= MAX_MESSAGES) { "at most $MAX_MESSAGES messages with one question" }
            // A new key signs once with the yes that made it. After that, and in every other object, it asks.
            val answer = (fresh?.take() ?: helper.start()).use { it.answer(messages) }
            val signatures = answer.signatures.map { it.bytes() }
            val right = signatures.size == messages.size && signatures.zip(messages).all { (signature, message) -> signature.size == 64 && Crypto.verifyEs256(publicKey, message, signature) }
            if (!right) throw PresenceHelper.broken()
            return signatures
        }

        private suspend fun PresenceHelper.Talk.answer(messages: List<ByteArray>): Answer {
            // What was typed while the person had to wait. It is given to the helper once and dropped.
            var typed: String? = null
            while (true) {
                var answer = request(
                    "sign",
                    asksPerson = asks != Confirmation.PASSWORD,
                    "file" to path,
                    "public_key" to JsonPrimitive(publicKey.text()),
                    "reason" to JsonPrimitive(reason(why)),
                    "messages" to JsonArray(messages.map { JsonPrimitive(it.text()) }),
                    "window" to windowField(),
                )
                if (answer.need == "password") {
                    val given = typed ?: askUntilUsable(null)
                    typed = null
                    answer = password(given.encodeToByteArray())
                }
                val wait = answer.waitSeconds ?: 0
                typed = when {
                    answer.outcome == "ok" -> return answer
                    asks != Confirmation.PASSWORD -> throw answer.refused(asks)
                    answer.outcome == "wrong_password" && wait == 0L -> askUntilUsable("That is not the approval password. Try again.")
                    answer.outcome == "wrong_password" -> askUntilUsable("That is not the approval password. ${waitWords(wait)}")
                    answer.outcome == "locked" -> askUntilUsable("There were too many wrong tries. ${waitWords(wait)}")
                    else -> throw answer.refused(asks)
                }
            }
        }

        /** Something that could never be a password is not sent: a line break in it would end the line. */
        private suspend fun askUntilUsable(trouble: String?): String {
            var said = trouble
            while (true) {
                val typed = password.ask(why, trouble = said)
                if (typed.isNotEmpty() && problemOf(typed) == null) return typed
                said = "That is not the approval password. Try again."
            }
        }
    }

    private fun windowField() = window().takeIf { it > 0 }?.let(::JsonPrimitive)

    private fun Answer.refused(asks: Confirmation?): SigningRefused = when (outcome) {
        "cancelled" -> SigningRefused.saidNo()
        "unavailable" -> SigningRefused(
            SigningRefused.Reason.NOT_SET_UP,
            if (asks == Confirmation.WINDOWS_HELLO) {
                "Windows Hello is not ready on this computer. Set it up in Windows under Settings, Accounts, Sign-in options. Then try again."
            } else {
                "This computer cannot ask whether it is you right now. Unlock it, open its lid, and try again."
            },
        )
        "locked" -> SigningRefused.failed("There were too many wrong tries, so ${(asks ?: Confirmation.WINDOWS_HELLO).words} is locked. Lock this computer, unlock it with your PIN or password, and try again.")
        "failed" -> when (detail) {
            "gone", "damaged", "missing", "other_key" -> SigningRefused.gone()
            "file" -> cannotKeep()
            else -> PresenceHelper.broken()
        }
        else -> PresenceHelper.broken()
    }

    private fun cannotKeep() = SigningRefused.failed("zerohead cannot use the file with the key of this computer: $file")
}

private val cleaner = Cleaner.create()

/** A Mac without Touch ID asks for its own password in the same dialog, so it counts as the same way. */
private fun confirmation(way: String?): Confirmation = when (way) {
    "windows_hello" -> Confirmation.WINDOWS_HELLO
    "touch_id", "mac_password" -> Confirmation.TOUCH_ID
    "password" -> Confirmation.PASSWORD
    else -> throw PresenceHelper.broken()
}

/** Why [password] cannot be an approval password, by the helper's own rules. */
private fun problemOf(password: String): String? = when {
    password.codePointCount(0, password.length) < MIN_CHARACTERS -> "Use at least $MIN_CHARACTERS characters."
    password.any(Char::isISOControl) -> "Use only characters that you can type in one line."
    password.encodeToByteArray().run { (size > MAX_PASSWORD_BYTES).also { fill(0) } } -> "This is too long."
    else -> null
}

private fun waitWords(seconds: Long) = "Wait ${if (seconds < 90) "$seconds seconds" else "${(seconds + 59) / 60} minutes"}, then try again."

/** [why] as the Mac shows it, after "zerohead is trying to". The name of a device in it can be anything. */
private fun reason(why: String): String {
    val shown = StringBuilder()
    why.codePoints().filter {
        when (Character.getType(it).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false
            else -> true
        }
    }.limit(MAX_REASON.toLong()).forEach(shown::appendCodePoint)
    return shown.trim().toString().replaceFirstChar(Char::lowercase).ifEmpty { "confirm that it is you" }
}

private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

private fun ByteArray.text() = base64.encode(this)

private fun String.bytes(): ByteArray = try {
    base64.decode(this)
} catch (_: IllegalArgumentException) {
    throw PresenceHelper.broken()
}

private fun String?.point(): ByteArray = this?.bytes()?.takeIf { it.size == PUBLIC_KEY_BYTES && it[0] == 0x04.toByte() } ?: throw PresenceHelper.broken()
