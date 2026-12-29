package app.zerohead.mobile.crypto

/**
 * An ECDSA signature on P-256 as the phones' key hardware gives it (DER: two numbers of any length)
 * as the 64 bytes `r || s` that an entry of the trust list has.
 */
internal fun rawSignature(der: ByteArray): ByteArray {
    fun fail(): Nothing = throw IllegalArgumentException("not an ECDSA signature")
    // Both numbers fit, so every length is one byte.
    if (der.size < 8 || der[0] != 0x30.toByte() || der[1].toInt() != der.size - 2) fail()
    val out = ByteArray(64)
    var at = 2
    for (half in 0..1) {
        if (at + 2 > der.size || der[at] != 0x02.toByte()) fail()
        val length = der[at + 1].toInt()
        val from = at + 2
        if (length !in 1..33 || from + length > der.size) fail()
        val zeros = (from until from + length).takeWhile { der[it] == 0.toByte() }.size
        val number = der.copyOfRange(from + zeros, from + length)
        if (number.size > 32) fail()
        number.copyInto(out, 32 * half + 32 - number.size)
        at = from + length
    }
    if (at != der.size) fail()
    return out
}
