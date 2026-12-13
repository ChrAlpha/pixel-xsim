package dev.chralpha.pixelxsim.core.crypto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PairingAuth private constructor(
    private val spake: Spake2Context,
    password: ByteArray,
) {
    val message: ByteArray = spake.generateMessage(password)
    private var key: SecretKeySpec? = null
    private var encSeq = 0L
    private var decSeq = 0L

    fun processMessage(theirMessage: ByteArray) {
        check(key == null) { "Pairing key already established" }
        val shared = spake.processMessage(theirMessage)
        key = SecretKeySpec(HkdfSha256.deriveKey(shared, null, HKDF_INFO, HKDF_KEY_LENGTH), "AES")
    }

    fun encrypt(plaintext: ByteArray): ByteArray = crypt(Cipher.ENCRYPT_MODE, plaintext, encSeq).also { encSeq++ }

    fun decrypt(ciphertext: ByteArray): ByteArray = crypt(Cipher.DECRYPT_MODE, ciphertext, decSeq).also { decSeq++ }

    private fun crypt(
        mode: Int,
        data: ByteArray,
        sequence: Long,
    ): ByteArray {
        val aesKey = checkNotNull(key) { "Process the peer SPAKE2 message first" }
        val iv =
            ByteBuffer
                .allocate(GCM_IV_LENGTH)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(sequence)
                .array()
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            doFinal(data)
        }
    }

    companion object {
        val CLIENT_NAME: ByteArray = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
        val SERVER_NAME: ByteArray = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
        val HKDF_INFO: ByteArray = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)
        const val HKDF_KEY_LENGTH = 16
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128

        fun createClient(password: ByteArray): PairingAuth =
            PairingAuth(Spake2Context(Spake2Role.ALICE, CLIENT_NAME, SERVER_NAME), password)

        fun createServer(password: ByteArray): PairingAuth =
            PairingAuth(Spake2Context(Spake2Role.BOB, SERVER_NAME, CLIENT_NAME), password)
    }
}
