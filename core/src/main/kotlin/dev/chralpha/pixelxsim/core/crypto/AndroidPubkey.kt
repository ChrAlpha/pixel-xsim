package dev.chralpha.pixelxsim.core.crypto

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

object AndroidPubkey {
    fun encode(
        publicKey: RSAPublicKey,
        name: String = "pixel-xsim",
    ): ByteArray {
        val n = publicKey.modulus
        require(n.bitLength() == 2048) { "ADB requires a 2048-bit RSA key" }
        val word = BigInteger.ONE.shiftLeft(32)
        val n0inv = (-n.mod(word).modInverse(word)).mod(word)
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        val data =
            ByteBuffer
                .allocate(524)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(64)
                .putInt(n0inv.toInt())
                .put(Ed25519.toLittleEndian(n, 256))
                .put(Ed25519.toLittleEndian(rr, 256))
                .put(Ed25519.toLittleEndian(publicKey.publicExponent, 4))
                .array()
        return (Base64.getEncoder().encodeToString(data) + " $name\u0000").toByteArray(Charsets.UTF_8)
    }

    fun signToken(
        privateKey: PrivateKey,
        token: ByteArray,
    ): ByteArray = AdbRsaSigner.signToken(privateKey, token)
}

object AdbRsaSigner {
    private val sha1DigestInfo = "3021300906052b0e03021a05000414".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun signToken(
        privateKey: PrivateKey,
        token: ByteArray,
    ): ByteArray {
        require(token.size == 20) { "ADB AUTH token must be a SHA-1 digest" }
        return Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.ENCRYPT_MODE, privateKey)
            doFinal(sha1DigestInfo + token)
        }
    }
}
