package app.zerohead.mobile.crypto

/**
 * As much of P-256 as the platforms' libraries do not offer: whether a point is on the curve,
 * which not all of them check, and the public half of a private key that was made from a recovery
 * code. Slow and not constant in time, so it is for a key a person has just typed in on their own
 * device, and never for one that answers to anybody else. `TrustVectorTest` checks it.
 */
internal object P256 {
    private const val LIMBS = 8
    private const val MASK = 0xffffffffL

    private val prime = number("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff")
    private val order = number("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551")
    private val b = number("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b")
    private val generator = Point(
        number("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296"),
        number("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5"),
        number("1"),
    )

    /** Little-endian limbs of 32 bits, each in a Long. Always smaller than the prime. */
    private class Point(val x: LongArray, val y: LongArray, val z: LongArray)

    fun isOnCurve(key: ByteArray): Boolean {
        if (key.size != PUBLIC_KEY_BYTES || key[0] != 0x04.toByte()) return false
        val x = number(key.copyOfRange(1, 33))
        val y = number(key.copyOfRange(33, 65))
        if (compare(x, prime) >= 0 || compare(y, prime) >= 0) return false
        // y² = x³ - 3x + b
        val right = add(subtract(multiply(multiply(x, x), x), triple(x)), b)
        return multiply(y, y).contentEquals(right)
    }

    /** From 1 to n - 1, which is also what each half of a signature has to be. */
    fun isPrivateKey(secret: ByteArray): Boolean {
        if (secret.size != 4 * LIMBS) return false
        val value = number(secret)
        return !isZero(value) && compare(value, order) < 0
    }

    fun publicKey(secret: ByteArray): ByteArray {
        require(isPrivateKey(secret)) { "not a private key" }
        var sum: Point? = null
        for (byte in secret) {
            for (bit in 7 downTo 0) {
                sum = sum?.let(::double)
                if ((byte.toInt() shr bit) and 1 == 1) sum = sum?.let { add(it, generator) } ?: generator
            }
        }
        val point = checkNotNull(sum)
        val inverse = invert(point.z)
        val square = multiply(inverse, inverse)
        return concat(byteArrayOf(4), bytes(multiply(point.x, square)), bytes(multiply(point.y, multiply(square, inverse))))
    }

    /** Jacobian coordinates, for a curve whose `a` is -3. */
    private fun double(p: Point): Point {
        val delta = multiply(p.z, p.z)
        val gamma = multiply(p.y, p.y)
        val beta = multiply(p.x, gamma)
        val alpha = triple(multiply(subtract(p.x, delta), add(p.x, delta)))
        val beta4 = twice(twice(beta))
        val x = subtract(multiply(alpha, alpha), twice(beta4))
        val sum = add(p.y, p.z)
        val z = subtract(subtract(multiply(sum, sum), gamma), delta)
        val gamma8 = twice(twice(twice(multiply(gamma, gamma))))
        return Point(x, subtract(multiply(alpha, subtract(beta4, x)), gamma8), z)
    }

    /** [q] has the z 1. Both are never the same point here: a sum is an even multiple of it. */
    private fun add(p: Point, q: Point): Point {
        val zz = multiply(p.z, p.z)
        val h = subtract(multiply(q.x, zz), p.x)
        val r = subtract(multiply(q.y, multiply(zz, p.z)), p.y)
        check(!isZero(h)) { "a sum that cannot be" }
        val hh = multiply(h, h)
        val hhh = multiply(hh, h)
        val v = multiply(p.x, hh)
        val x = subtract(subtract(multiply(r, r), hhh), twice(v))
        return Point(x, subtract(multiply(r, subtract(v, x)), multiply(p.y, hhh)), multiply(p.z, h))
    }

    private fun invert(a: LongArray): LongArray {
        // a^(p - 2)
        val exponent = bytes(prime.copyOf().also { it[0] -= 2 })
        var result = number("1")
        for (byte in exponent) {
            for (bit in 7 downTo 0) {
                result = multiply(result, result)
                if ((byte.toInt() shr bit) and 1 == 1) result = multiply(result, a)
            }
        }
        return result
    }

    private fun twice(a: LongArray) = add(a, a)
    private fun triple(a: LongArray) = add(twice(a), a)

    private fun add(a: LongArray, b: LongArray): LongArray {
        val sum = LongArray(LIMBS)
        var carry = 0L
        for (i in 0 until LIMBS) {
            carry += a[i] + b[i]
            sum[i] = carry and MASK
            carry = carry shr 32
        }
        return if (carry != 0L || compare(sum, prime) >= 0) minus(sum, prime) else sum
    }

    private fun subtract(a: LongArray, b: LongArray): LongArray =
        if (compare(a, b) >= 0) minus(a, b) else minus(a, minus(b, prime))

    /** Modulo 2^256. */
    private fun minus(a: LongArray, b: LongArray): LongArray {
        val rest = LongArray(LIMBS)
        var borrow = 0L
        for (i in 0 until LIMBS) {
            borrow += a[i] - b[i]
            rest[i] = borrow and MASK
            borrow = borrow shr 32
        }
        return rest
    }

    /** Bit by bit, which needs no product wider than a limb. */
    private fun multiply(a: LongArray, b: LongArray): LongArray {
        var product = LongArray(LIMBS)
        for (i in LIMBS - 1 downTo 0) {
            for (bit in 31 downTo 0) {
                product = add(product, product)
                if ((b[i] shr bit) and 1L == 1L) product = add(product, a)
            }
        }
        return product
    }

    private fun isZero(a: LongArray) = a.all { it == 0L }

    private fun compare(a: LongArray, b: LongArray): Int {
        for (i in LIMBS - 1 downTo 0) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }

    private fun number(bytes: ByteArray): LongArray {
        require(bytes.size == 4 * LIMBS)
        return LongArray(LIMBS) { limb ->
            val at = bytes.size - 4 * (limb + 1)
            (0 until 4).fold(0L) { value, i -> (value shl 8) or (bytes[at + i].toLong() and 0xff) }
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun number(hex: String) = number(hex.padStart(64, '0').hexToByteArray())

    private fun bytes(a: LongArray) = ByteArray(4 * LIMBS) { i ->
        (a[LIMBS - 1 - i / 4] ushr (24 - 8 * (i % 4))).toByte()
    }
}
