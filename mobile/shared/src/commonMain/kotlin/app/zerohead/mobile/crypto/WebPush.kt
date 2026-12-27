package app.zerohead.mobile.crypto

private const val SALT = 16
private const val HEADER = SALT + 4 + 1

/**
 * Opens one notification: Web Push encryption (RFC 8291) in one record of `aes128gcm` (RFC 8188),
 * as the computer seals it for every device. [key] and [auth] are what this phone gave the computer.
 * Throws for anything that was not sealed for them.
 */
internal suspend fun openWebPush(message: ByteArray, key: AgreementKey, auth: ByteArray): ByteArray {
    require(message.size > HEADER + PUBLIC_KEY_BYTES + 16 && message[SALT + 4].toInt() == PUBLIC_KEY_BYTES) { "not a sealed notification" }
    val salt = message.copyOfRange(0, SALT)
    val sender = message.copyOfRange(HEADER, HEADER + PUBLIC_KEY_BYTES)
    val sealed = message.copyOfRange(HEADER + PUBLIC_KEY_BYTES, message.size)

    val shared = Crypto.hmacSha256(auth, key.agree(sender))
    val secret = Crypto.hmacSha256(shared, concat("WebPush: info\u0000".encodeToByteArray(), key.publicKey, sender, byteArrayOf(1)))
    val keys = Crypto.hmacSha256(salt, secret)
    suspend fun derive(name: String, size: Int) =
        Crypto.hmacSha256(keys, "Content-Encoding: $name\u0000\u0001".encodeToByteArray()).copyOf(size)

    val padded = Crypto.aesGcmOpen(derive("aes128gcm", 16), derive("nonce", 12), ByteArray(0), sealed)
    // Zeros may follow the text, after the byte that ends the last record.
    val end = padded.indexOfLast { it != 0.toByte() }
    require(end >= 0 && padded[end] == 2.toByte()) { "not one whole record" }
    return padded.copyOf(end)
}
