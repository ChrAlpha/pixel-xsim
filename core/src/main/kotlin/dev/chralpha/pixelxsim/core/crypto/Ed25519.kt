package dev.chralpha.pixelxsim.core.crypto

import java.math.BigInteger

/** Edwards25519 arithmetic for SPAKE2. BigInteger operations are variable-time. */
object Ed25519 {
    private val TWO = BigInteger.valueOf(2)
    val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    val L: BigInteger = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
    val D: BigInteger = (-BigInteger.valueOf(121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val sqrtMinusOne = TWO.modPow((P - BigInteger.ONE) / BigInteger.valueOf(4), P)

    class Point internal constructor(
        internal val x: BigInteger,
        internal val y: BigInteger,
        internal val z: BigInteger,
        internal val t: BigInteger,
    )

    val IDENTITY: Point = point(BigInteger.ZERO, BigInteger.ONE)
    val B: Point =
        run {
            val y = (BigInteger.valueOf(4) * BigInteger.valueOf(5).modInverse(P)).mod(P)
            point(recoverX(y, false), y)
        }

    fun fromLittleEndian(bytes: ByteArray): BigInteger = BigInteger(1, bytes.reversedArray())

    fun toLittleEndian(
        value: BigInteger,
        size: Int = 32,
    ): ByteArray {
        require(value.signum() >= 0 && value.bitLength() <= size * 8)
        val bytes = value.toByteArray().reversedArray()
        return ByteArray(size) { bytes.getOrElse(it) { 0 } }
    }

    private fun point(
        x: BigInteger,
        y: BigInteger,
    ): Point = Point(x, y, BigInteger.ONE, (x * y).mod(P))

    private fun recoverX(
        y: BigInteger,
        odd: Boolean,
    ): BigInteger {
        val yy = (y * y).mod(P)
        val xx = ((yy - BigInteger.ONE) * (D * yy + BigInteger.ONE).mod(P).modInverse(P)).mod(P)
        var x = xx.modPow((P + BigInteger.valueOf(3)) / BigInteger.valueOf(8), P)
        if ((x * x).mod(P) != xx) x = (x * sqrtMinusOne).mod(P)
        require((x * x).mod(P) == xx) { "Point is not on Edwards25519" }
        require(x.signum() != 0 || !odd) { "Non-canonical x sign" }
        if (x.testBit(0) != odd) x = P - x
        return x
    }

    fun decodePoint(encoded: ByteArray): Point {
        require(encoded.size == 32)
        val bytes = encoded.copyOf()
        val odd = (bytes[31].toInt() and 128) != 0
        bytes[31] = (bytes[31].toInt() and 127).toByte()
        val y = fromLittleEndian(bytes)
        require(y < P) { "Non-canonical y coordinate" }
        return point(recoverX(y, odd), y)
    }

    fun encodePoint(point: Point): ByteArray {
        val inverse = point.z.modInverse(P)
        val x = (point.x * inverse).mod(P)
        val y = (point.y * inverse).mod(P)
        return toLittleEndian(y).also { if (x.testBit(0)) it[31] = (it[31].toInt() or 128).toByte() }
    }

    fun add(
        a: Point,
        b: Point,
    ): Point {
        val aa = ((a.y - a.x) * (b.y - b.x)).mod(P)
        val bb = ((a.y + a.x) * (b.y + b.x)).mod(P)
        val cc = (TWO * D * a.t * b.t).mod(P)
        val dd = (TWO * a.z * b.z).mod(P)
        val e = bb - aa
        val f = dd - cc
        val g = dd + cc
        val h = bb + aa
        return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
    }

    fun negate(point: Point): Point = Point((-point.x).mod(P), point.y, point.z, (-point.t).mod(P))

    fun sub(
        a: Point,
        b: Point,
    ): Point = add(a, negate(b))

    fun scalarMult(
        scalar: BigInteger,
        point: Point,
    ): Point {
        require(scalar.signum() >= 0)
        var result = IDENTITY
        var current = point
        for (bit in 0 until scalar.bitLength()) {
            if (scalar.testBit(bit)) result = add(result, current)
            current = add(current, current)
        }
        return result
    }

    fun scalarMultBase(scalar: BigInteger): Point = scalarMult(scalar, B)
}
