package app.zerohead.mobile.trust

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.concat

/** 32 characters without I, L, O and U, which are easily misread. */
private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val LENGTH = 30
private val SALT = "zerohead-recovery-v1".encodeToByteArray()

/** The recovery code as it is shown, `XXXXX-…` six times, from 30 fresh random bytes. */
fun recoveryCode(random: ByteArray): String {
    require(random.size == LENGTH)
    return random.map { LETTERS[it.toInt() and 31] }.chunked(5).joinToString("-") { it.joinToString("") }
}

/**
 * The key a typed code makes (PROTOCOL.md §17.4), or null when it is no recovery code at all. The
 * key is made each time, and only its public half is in the list. The device that began the list
 * ([TrustList.firstDevice]) is mixed in: the service can read that half and put it into a list of
 * its own, and this code does not fit such a list.
 */
suspend fun recoveryKey(typed: String, accountId: String, firstDevice: Hex): SigningKey? {
    val code = typed.uppercaseAscii().filterNot { it.isWhitespace() || it == '-' || it in '\u2010'..'\u2015' || it == '\u2212' }.map {
        when (it) {
            'O' -> '0'
            'I', 'L' -> '1'
            else -> it
        }
    }
    if (code.size != LENGTH || code.any { it !in LETTERS }) return null
    val list = concat(accountId.encodeToByteArray(), byteArrayOf(0), firstDevice.fromHex().also { require(it.size == 32) })
    val seed = Crypto.hmacSha256(SALT, code.joinToString("").encodeToByteArray())
    // The first try is a valid key in all but one of four billion cases.
    for (attempt in 0..255) {
        val secret = Crypto.hmacSha256(seed, concat(list, byteArrayOf(attempt.toByte(), 1)))
        if (P256.isPrivateKey(secret)) return Crypto.signingKey(secret).also { secret.fill(0) }
    }
    return null
}

private fun String.uppercaseAscii() = map { if (it in 'a'..'z') it - 32 else it }.joinToString("")
