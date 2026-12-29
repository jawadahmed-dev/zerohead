package app.zerohead.mobile.presence

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.PUBLIC_KEY_BYTES
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.SigningKeyStore
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.presence.PresenceHelper.Answer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.fromHex
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.encoding.Base64

private const val MIN_CHARACTERS = 10
private const val MAX_PASSWORD_BYTES = 1024
private const val MAX_MESSAGES = 8

/**
 * The approval key of a desktop. AI agents run as the same user on this computer, so the key is never
 * just a file: it is behind Touch ID, Windows Hello or an approval password, and only [helper] uses it.
 *
 * Making a key asks for a new approval password, or with Windows Hello. After that every signature asks, also
 * the first one, because an unlocked key is never kept for later. Where the first signature is known when the
 * key is made, [createFirst] does both with one question.
 *
 * [SigningKeyStore.loadOrCreate]'s words are for the question about the approval password, which the app draws.
 * The system's own question says what the entries do, and [helper] makes those words itself.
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
            key == null -> create(why, status.ways, null).key
            key.publicKey != null -> AskedKey(why, key.publicKey.point(), confirmation(key.way))
            key.problem == "file" -> throw cannotKeep()
            else -> throw SigningRefused.gone()
        }
    }

    /**
     * A key that was made just now, for a device that joins with new keys. One that is there already is
     * refused and never taken: after [delete] only another program can have put it there.
     */
    suspend fun createNew(why: String): SigningKey = createHere(why, null).key

    /** A new key and the first entry of a list, signed with it. */
    class First(val key: SigningKey, val entry: ByteArray)

    /**
     * As [createNew], and signs [start] in the same step, so that the person is asked once for both. The key of
     * the device in [start] is not known before, so what stands there does not matter. [at] is the time of the
     * entry in Unix milliseconds.
     */
    suspend fun createFirst(why: String, at: Long, start: Body.Start): First {
        val made = createHere(why, start to at)
        val entry = made.entry ?: throw PresenceHelper.broken()
        val right = try {
            // The signature, and that it is what was asked for.
            TrustList.start(entry)
            val read = readEntry(entry).entry
            read.at == at && read.body == start.copy(device = start.device.copy(signKey = made.key.publicKey.toHex()))
        } catch (_: TrustException) {
            false
        }
        if (!right) throw PresenceHelper.broken()
        return First(made.key, entry)
    }

    private suspend fun createHere(why: String, start: Pair<Body.Start, Long>?): Made = lock.withLock {
        val status = status()
        if (status.key != null) throw planted()
        create(why, status.ways, start)
    }

    private class Made(val key: SigningKey, val entry: ByteArray?)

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

    private suspend fun create(why: String, ways: List<String>, start: Pair<Body.Start, Long>?): Made {
        if (ways.firstOrNull() != "password") {
            // The system can turn out not to be able after all, and then the password is what is left.
            make(why, "system", null, start)?.let { return it }
        }
        var trouble: String? = null
        while (true) {
            val chosen = password.ask(why, new = true, trouble)
            trouble = problemOf(chosen)
            if (trouble == null) return make(why, "password", chosen, start) ?: throw PresenceHelper.broken()
        }
    }

    /** Null when the system cannot ask in this [way]. */
    private suspend fun make(why: String, way: String, chosen: String?, start: Pair<Body.Start, Long>?): Made? {
        withContext(Dispatchers.IO) {
            try {
                Files.createDirectories(file.parent)
            } catch (_: IOException) {
                throw cannotKeep()
            }
        }
        val answer = helper.use {
            val asked = request(
                "create", asksPerson = chosen == null,
                "file" to path, "way" to JsonPrimitive(way), "window" to windowField(), "start" to start?.let { (body, at) -> body.json(at) },
            )
            if (chosen != null && asked.need == "password") password(chosen.encodeToByteArray()) else asked
        }
        return when {
            answer.outcome == "ok" -> Made(AskedKey(why, answer.publicKey.point(), confirmation(answer.way)), answer.entry?.bytes())
            answer.outcome == "unavailable" -> null
            answer.detail == "exists" -> throw planted()
            else -> throw answer.refused(null)
        }
    }

    private inner class AskedKey(
        private val why: String,
        override val publicKey: ByteArray,
        private val asks: Confirmation,
    ) : SigningKey {
        override suspend fun sign(message: ByteArray): ByteArray = signAll(listOf(message)).single()

        override suspend fun signAll(messages: List<ByteArray>): List<ByteArray> {
            if (messages.isEmpty()) return emptyList()
            require(messages.size <= MAX_MESSAGES) { "at most $MAX_MESSAGES messages with one question" }
            val answer = helper.use { answer(messages) }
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

    private fun planted() = SigningRefused.failed("Another program put a key in the place of the new one, so nothing was made. Try again. If it happens again, look at what runs on this computer.")

    private fun cannotKeep() = SigningRefused.failed("zerohead cannot use the file with the key of this computer: $file")
}

// TODO: Confirmation.MAC_PASSWORD, once it is here (822c4180 on feature/shared-account has it). It is found by
// its name until then, so that a Mac without Touch ID is named rightly from the merge on.
private val macPassword = Confirmation.entries.find { it.name == "MAC_PASSWORD" } ?: Confirmation.TOUCH_ID

private fun confirmation(way: String?): Confirmation = when (way) {
    "windows_hello" -> Confirmation.WINDOWS_HELLO
    "touch_id" -> Confirmation.TOUCH_ID
    "mac_password" -> macPassword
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

/** All of a first entry but the key that is about to be made. */
private fun Body.Start.json(at: Long) = JsonObject(
    mapOf(
        "at" to JsonPrimitive(at),
        "account_id" to JsonPrimitive(accountId),
        "service" to JsonPrimitive(service),
        "name" to JsonPrimitive(device.name),
        "platform" to JsonPrimitive(device.platform),
        "agree_key" to JsonPrimitive(device.agreeKey.fromHex().text()),
        "recovery_key" to JsonPrimitive(recoveryKey.fromHex().text()),
    ),
)

private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

private fun ByteArray.text() = base64.encode(this)

private fun String.bytes(): ByteArray = try {
    base64.decode(this)
} catch (_: IllegalArgumentException) {
    throw PresenceHelper.broken()
}

private fun String?.point(): ByteArray = this?.bytes()?.takeIf { it.size == PUBLIC_KEY_BYTES && it[0] == 0x04.toByte() } ?: throw PresenceHelper.broken()
