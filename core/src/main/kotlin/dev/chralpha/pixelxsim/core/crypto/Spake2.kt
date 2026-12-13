package dev.chralpha.pixelxsim.core.crypto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

enum class Spake2Role { ALICE, BOB }

class Spake2Context(
    role: Spake2Role,
    myName: ByteArray,
    theirName: ByteArray,
) {
    private val role = role
    private val myName = myName.copyOf()
    private val theirName = theirName.copyOf()
    private var privateKey: java.math.BigInteger? = null
    private var passwordScalar: java.math.BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var myMessage: ByteArray? = null
    private var processed = false

    fun generateMessage(
        password: ByteArray,
        privateScalarOverride: ByteArray? = null,
    ): ByteArray {
        check(privateKey == null) { "SPAKE2 message already generated" }
        val privateScalar =
            if (privateScalarOverride == null) {
                Ed25519
                    .fromLittleEndian(
                        ByteArray(64).also { SecureRandom().nextBytes(it) },
                    ).mod(Ed25519.L)
                    .shiftLeft(3)
            } else {
                require(privateScalarOverride.size == 32)
                Ed25519.fromLittleEndian(privateScalarOverride)
            }
        val hash = MessageDigest.getInstance("SHA-512").digest(password)
        var w = Ed25519.fromLittleEndian(hash).mod(Ed25519.L)
        for (bit in 0..2) if (w.testBit(bit)) w += Ed25519.L.shiftLeft(bit)
        val mask = Ed25519.scalarMult(w, if (role == Spake2Role.ALICE) M else N)
        val message = Ed25519.encodePoint(Ed25519.add(Ed25519.scalarMultBase(privateScalar), mask))
        privateKey = privateScalar
        passwordHash = hash
        passwordScalar = w
        myMessage = message
        return message.copyOf()
    }

    fun processMessage(theirMsg: ByteArray): ByteArray {
        val privateScalar = checkNotNull(privateKey) { "Generate a SPAKE2 message first" }
        check(!processed) { "SPAKE2 peer message already processed" }
        require(theirMsg.size == 32)
        val peer = Ed25519.decodePoint(theirMsg)
        val mask = Ed25519.scalarMult(checkNotNull(passwordScalar), if (role == Spake2Role.ALICE) N else M)
        val shared = Ed25519.encodePoint(Ed25519.scalarMult(privateScalar, Ed25519.sub(peer, mask)))
        val fields =
            if (role == Spake2Role.ALICE) {
                listOf(myName, theirName, checkNotNull(myMessage), theirMsg, shared, checkNotNull(passwordHash))
            } else {
                listOf(theirName, myName, theirMsg, checkNotNull(myMessage), shared, checkNotNull(passwordHash))
            }
        val digest = MessageDigest.getInstance("SHA-512")
        for (field in fields) {
            digest.update(
                ByteBuffer
                    .allocate(8)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(field.size.toLong())
                    .array(),
            )
            digest.update(field)
        }
        processed = true
        return digest.digest()
    }

    companion object {
        private fun decode(hex: String): Ed25519.Point =
            Ed25519.decodePoint(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())

        private val M = decode("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
        private val N = decode("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")
    }
}
